package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why an agent stopped controlling a phone. */
enum class ControlEnd {
    /** The user pressed Take back (in the chip or on a notification). */
    TakenBack,

    /** The phone's mirror window closed. */
    WindowClosed,

    /** No session of the agent has been connected for [AGENT_GONE_GRACE_MS]. */
    AgentLeft,

    /** Control taken under Allow mode, met under Ask me: the agent must ask now. Shows no notice. */
    ModeChanged,

    /** Agent access was turned off in Settings › AI. */
    AccessOff,
}

/**
 * What [PermissionGate] reports as agents take and lose control of phones. An agent controls a phone from its first
 * allowed change there (an Ask me Allow, or any change under Allow) until a [ControlEnd]. Each start has one end.
 */
interface ControlEvents {
    /** [tool] took control of [serial]. [askedUser]: the user just pressed Allow in its window. */
    fun started(serial: String, tool: String, askedUser: Boolean)

    fun ended(serial: String, tool: String, end: ControlEnd)

    object None : ControlEvents {
        override fun started(serial: String, tool: String, askedUser: Boolean) = Unit

        override fun ended(serial: String, tool: String, end: ControlEnd) = Unit
    }
}

private fun logListenerFailure(e: Throwable) {
    System.getLogger("scrcpyviewer.ControlEvents").log(System.Logger.Level.WARNING, "A control listener failed", e)
}

/** These listeners and [other]: each event goes to both, this one first; one throwing never starves the other. */
operator fun ControlEvents.plus(other: ControlEvents): ControlEvents {
    val first = this
    return object : ControlEvents {
        override fun started(serial: String, tool: String, askedUser: Boolean) {
            runCatching { first.started(serial, tool, askedUser) }.onFailure(::logListenerFailure)
            runCatching { other.started(serial, tool, askedUser) }.onFailure(::logListenerFailure)
        }

        override fun ended(serial: String, tool: String, end: ControlEnd) {
            runCatching { first.ended(serial, tool, end) }.onFailure(::logListenerFailure)
            runCatching { other.ended(serial, tool, end) }.onFailure(::logListenerFailure)
        }
    }
}

/** A system notification: a title, a line, up to two buttons, and what clicking its body does. */
data class Notice(
    val title: String,
    val message: String,
    val buttons: List<NoticeButton> = emptyList(),
    val onClick: () -> Unit = {},
)

data class NoticeButton(val label: String, val onClick: () -> Unit)

/** Shows [Notice]s through the operating system. */
interface Notifier {
    /** Asks the system for permission to notify, once (macOS); a no-op where none is needed. */
    fun prepare() = Unit

    /** Shows [notice]; returns what takes it away again (screen and Notification Center), or null when not shown. */
    fun show(notice: Notice): (() -> Unit)?

    /**
     * Shows [notice] as a question with the buttons [DONT_ALLOW] (false) and [ALLOW] (true), in place of its own. The
     * first answer goes to [onAnswer] and takes the notice away. Returns what takes it away unanswered, or null when
     * not shown.
     */
    fun ask(notice: Notice, onAnswer: (Boolean) -> Unit): (() -> Unit)? {
        val answered = java.util.concurrent.atomic.AtomicBoolean()
        var dismiss: (() -> Unit)? = null
        fun answer(allowed: Boolean) {
            if (!answered.compareAndSet(false, true)) return
            dismiss?.invoke()
            onAnswer(allowed)
        }
        dismiss = show(notice.copy(buttons = listOf(NoticeButton(DONT_ALLOW) { answer(false) }, NoticeButton(ALLOW) { answer(true) })))
        return dismiss
    }

    object None : Notifier {
        override fun show(notice: Notice): (() -> Unit)? = null
    }

    companion object {
        const val DONT_ALLOW = "Don't allow"
        const val ALLOW = "Allow"
    }
}

/**
 * Turns [ControlEvents] into system notifications, one per phone, skipping any that would only repeat what the user
 * just did: no "controlling" notice when they pressed Allow in that window and it is still in front ([windowInFront]),
 * and no "stopped" notice after their own Take back or closing the window. Under Allow mode no prompt shows, so its
 * "controlling" notice always does. Nothing shows while [enabled] (Settings › AI) is off.
 *
 * When control ends the "controlling" notice goes away, so its buttons never act on a later grant. When it ends
 * because the agent left or access turned off, [takeBack] also runs, so the window drops the agent as its chip's
 * Take back would (banner, watch list, the agent's recording).
 *
 * A background session ([inBackground]) has no window: its "controlling" notice says to take it back in Agents, and
 * clicking its body opens Agents on that phone ([showAgents]), as does the body of its "stopped" notice.
 */
class ControlNotices(
    private val enabled: () -> Boolean,
    private val notifier: Notifier,
    private val deviceName: (serial: String) -> String,
    private val windowInFront: (serial: String) -> Boolean,
    private val showWindow: (serial: String) -> Unit,
    private val takeBack: (serial: String, tool: String) -> Unit,
    /** True while [serial] runs as a background session (no mirror window). */
    private val inBackground: (serial: String) -> Boolean = { false },
    /** Opens Agents on [serial]'s phone: a background session's notice body does that, as it has no window. */
    private val showAgents: (serial: String) -> Unit = {},
) : ControlEvents {
    /** The "controlling" notices still shown, by serial and tool. */
    private val shown = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, () -> Unit>()

    override fun started(serial: String, tool: String, askedUser: Boolean) {
        if (!enabled()) return
        notifier.prepare()
        if (askedUser && windowInFront(serial)) return
        val agent = AgentLabels.label(tool)
        val background = inBackground(serial)
        val dismiss = notifier.show(
            Notice(
                title = controllingTitle(agent, deviceName(serial)),
                message = if (background) BACKGROUND_CONTROLLING_MESSAGE else CONTROLLING_MESSAGE,
                buttons = listOf(
                    NoticeButton(SHOW_WINDOW) { showWindow(serial) },
                    NoticeButton(TAKE_BACK) { takeBack(serial, tool) },
                ),
                // A background session has no window to bring forward: its body opens Agents on that phone.
                onClick = if (background) ({ showAgents(serial) }) else ({ showWindow(serial) }),
            ),
        )
        if (dismiss != null) shown.put(serial to tool, dismiss)?.invoke()
    }

    override fun ended(serial: String, tool: String, end: ControlEnd) {
        shown.remove(serial to tool)?.invoke()
        // Read before Take back, which ends a background session with its last agent.
        val background = inBackground(serial)
        if (end == ControlEnd.AgentLeft || end == ControlEnd.AccessOff) takeBack(serial, tool)
        if (!enabled()) return
        val agent = AgentLabels.label(tool)
        val message = when (end) {
            ControlEnd.TakenBack, ControlEnd.WindowClosed, ControlEnd.ModeChanged -> return
            ControlEnd.AgentLeft -> agentLeftMessage(agent)
            ControlEnd.AccessOff -> ACCESS_OFF_MESSAGE
        }
        // A phone that was in the background gets no window from the body either: it opens Agents on that phone.
        val onClick = if (background) ({ showAgents(serial) }) else ({ showWindow(serial) })
        notifier.show(Notice(stoppedTitle(agent, deviceName(serial)), message, onClick = onClick))
    }

    companion object {
        const val SHOW_WINDOW = "Show window"
        const val TAKE_BACK = "Take back"
        const val CONTROLLING_MESSAGE = "It can act on this phone until you take it back or close its window."
        const val BACKGROUND_CONTROLLING_MESSAGE = "It can act on this phone until you take it back in Agents."
        const val ACCESS_OFF_MESSAGE = "Agent access was turned off in Settings › AI."

        fun controllingTitle(agent: String, device: String) = "$agent is controlling $device"

        fun stoppedTitle(agent: String, device: String) = "$agent stopped controlling $device"

        fun agentLeftMessage(agent: String) = "$agent disconnected from Scrcpy Vwr."
    }
}

/** How long an agent may be gone (a reconnect, a key change) before its control ends. */
const val AGENT_GONE_GRACE_MS = 30_000L

/**
 * Ends an agent's control ([PermissionGate.toolLeft]) once no session of it has been connected for [graceMs], and every
 * agent's ([PermissionGate.accessOff]) when [enabled] turns off. [onAgents] runs each time the connected agents change
 * and some are connected (the notification permission is asked then, not at app start).
 */
fun CoroutineScope.followAgentPresence(
    sessions: Flow<List<AgentSession>>,
    enabled: Flow<Boolean>,
    gate: PermissionGate,
    onAgents: () -> Unit = {},
    graceMs: Long = AGENT_GONE_GRACE_MS,
): Job = launch {
    launch { enabled.distinctUntilChanged().collect { on -> if (!on) gate.accessOff() } }
    var present = emptySet<String>()
    // Written only by the collector below; a finished job left in it is harmless to cancel.
    val leaving = HashMap<String, Job>()
    sessions.map { list -> list.mapTo(HashSet()) { it.toolName } }.distinctUntilChanged().collect { now ->
        if (now.isNotEmpty()) onAgents()
        for (tool in now) leaving.remove(tool)?.cancel()
        for (tool in present - now) {
            leaving[tool] = launch {
                delay(graceMs)
                gate.toolLeft(tool)
            }
        }
        present = now
    }
}
