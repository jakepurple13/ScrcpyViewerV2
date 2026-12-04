package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** What agents do on a background session, for the Agents screen (a mirror window shows it in its agent chip). */
data class SessionActivity(
    /** The agents the user allowed here, in order. */
    val agents: List<String> = emptyList(),
    /** Each agent's last action ("tap", "took a screenshot"). */
    val lastAction: Map<String, String> = emptyMap(),
    val recording: AgentRecordingNote? = null,
    /** A question waits for the user's answer on a notification. */
    val asking: Boolean = false,
)

/**
 * A scrcpy session with no mirror window, as the permission gate sees it: its question "Let <agent> control <phone>
 * in the background?" is a system notification ([Notifier.ask]) with Don't allow and Allow. Clicking the notification
 * itself opens Agents ([onShowAgents]) and leaves the question open. When the notification can't show, the question
 * ends unanswered.
 */
class BackgroundSession(
    override val serial: String,
    private val deviceName: () -> String,
    private val notifier: Notifier,
    private val onShowAgents: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeviceWindow {
    private val _activity = MutableStateFlow(SessionActivity())
    val activity: StateFlow<SessionActivity> = _activity.asStateFlow()

    /** The questions waiting for an answer; [ended] answers them Closed. */
    private val questions = ConcurrentHashMap.newKeySet<CompletableDeferred<AgentAnswer>>()

    @Volatile
    private var over = false

    /** Show window gave this session a mirror window. */
    @Volatile
    private var windowed = false

    override val handedOff: Boolean get() = windowed && !over

    /** Show window: the session goes on in a mirror window. */
    internal fun handOff() {
        windowed = true
    }

    /** When (by [clock]) the user last pressed Allow on this session's notification. */
    @Volatile
    private var allowedAt: Long? = null

    /** True when the user pressed Allow on this session's notification in the last [withinMs]. */
    fun allowedWithin(withinMs: Long): Boolean = allowedAt?.let { clock() - it <= withinMs } == true

    override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean): AgentAnswer {
        val answer = CompletableDeferred<AgentAnswer>()
        questions += answer
        if (over) answer.complete(AgentAnswer.Closed)
        _activity.update { it.copy(asking = true) }
        val notice = Notice(askTitle(tool, deviceName()), ASK_MESSAGE, onClick = { onShowAgents(serial) })
        // An answer takes its notice away itself.
        val userAnswered = AtomicBoolean()
        val dismiss = notifier.ask(notice) { allowed ->
            userAnswered.set(true)
            if (allowed) allowedAt = clock()
            answer.complete(if (allowed) AgentAnswer.Allowed else AgentAnswer.Denied)
        }
        // Nothing shown: nobody can answer.
        if (dismiss == null) answer.complete(AgentAnswer.Closed)
        try {
            return answer.await()
        } finally {
            questions -= answer
            if (!userAnswered.get()) dismiss?.invoke()
            _activity.update { it.copy(asking = questions.isNotEmpty()) }
        }
    }

    /** Capture needs a mirror window, and the capture tools check for one before they ask: never asked here. */
    override suspend fun askAgentWholePhone(tool: String): AgentAnswer = AgentAnswer.Closed

    override suspend fun noteAgentGranted(tool: String) {
        _activity.update { if (tool in it.agents) it else it.copy(agents = it.agents + tool) }
    }

    override suspend fun noteAgentCall(tool: String, action: String) {
        _activity.update { it.copy(lastAction = it.lastAction + (tool to action)) }
    }

    override suspend fun noteAgentRecording(tool: String, startedAtMillis: Long?) {
        _activity.update {
            when {
                startedAtMillis != null -> it.copy(recording = AgentRecordingNote(tool, startedAtMillis))
                it.recording?.tool == tool -> it.copy(recording = null)
                else -> it
            }
        }
    }

    /** The session ended: open questions end unanswered. */
    internal fun ended() {
        over = true
        questions.forEach { it.complete(AgentAnswer.Closed) }
    }

    companion object {
        const val ASK_MESSAGE = "No window opens. You can watch it and take it back in Agents."

        fun askTitle(agent: String, device: String) = "Let $agent control $device in the background?"
    }
}

/**
 * The background sessions of [mirrors] (those in [MirrorController.background]) as [DeviceWindows] for the permission
 * gate. A session leaves [sessions] when it gets a window (Show window), and then a question it asked still answers
 * from its notification; [onClosed] fires only when the session itself ends (unplugged, closed, [end]).
 */
class BackgroundSessions(
    private val mirrors: MirrorController,
    private val deviceName: (String) -> String,
    private val notifier: Notifier,
    private val onShowAgents: (String) -> Unit,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeviceWindows {
    private val _sessions = MutableStateFlow<Map<String, BackgroundSession>>(emptyMap())
    val sessions: StateFlow<Map<String, BackgroundSession>> = _sessions.asStateFlow()

    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    /** Guards [_sessions] and [shown] between [follow] and a [window] call that makes a session first. */
    private val lock = Any()

    /**
     * Sessions that got a window (Show window) and still run, kept until they end: the gate carries their grants to
     * the window, and a question they asked still answers.
     */
    private val shown = ConcurrentHashMap<String, BackgroundSession>()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            combine(mirrors.background, mirrors.open) { _, _ -> }.collect { follow() }
        }
    }

    private fun newSession(serial: String) = BackgroundSession(serial, { deviceName(serial) }, notifier, onShowAgents, clock)

    /**
     * Brings [sessions] in line with [mirrors]. Reads the controller's current sets, never the emitted ones: an older
     * emission must not drop a session [window] made for a serial that went to the background since.
     */
    private fun follow() {
        val ended = mutableListOf<String>()
        val endedSessions = mutableListOf<BackgroundSession>()
        synchronized(lock) {
            // Background first: a session starting joins it before it is open, and one closing leaves it last.
            val background = mirrors.background.value
            val open = mirrors.open.value.keys
            val before = _sessions.value
            _sessions.value = background.associateWith { serial -> before[serial] ?: newSession(serial) }
            for ((serial, session) in before) {
                if (serial in background) continue
                if (serial in open) {
                    // It got a window, and the session goes on there.
                    session.handOff()
                    shown[serial] = session
                    continue
                }
                endedSessions += session
                ended += serial
            }
            // A shown session's end is its window's to report.
            for ((serial, session) in shown) {
                if (serial in open) continue
                shown.remove(serial)
                endedSessions += session
            }
        }
        endedSessions.forEach { it.ended() }
        ended.forEach { serial -> listeners.forEach { it(serial) } }
    }

    /**
     * [serial]'s background session. Right after [MirrorController.open] runs one, before [sessions] catches up, it is
     * made here, so the gate asking at once finds it.
     */
    override fun window(serial: String): DeviceWindow? {
        _sessions.value[serial]?.let { return it }
        if (serial !in mirrors.background.value) return null
        return synchronized(lock) {
            _sessions.value[serial] ?: if (serial in mirrors.background.value) {
                newSession(serial).also { _sessions.value += (serial to it) }
            } else {
                null
            }
        }
    }

    override fun onClosed(listener: (serial: String) -> Unit) {
        listeners += listener
    }

    /** Ends [serial]'s background session; closing it finishes and saves its recording first. */
    fun end(serial: String) {
        if (serial in mirrors.background.value) mirrors.close(serial)
    }

    /**
     * True when the user pressed Allow on [serial]'s background notification in the last [ALLOWED_IN_FRONT_MS]: the
     * control that follows is their own doing, as an Allow in a window in front is.
     */
    fun allowedRecently(serial: String): Boolean =
        (_sessions.value[serial] ?: shown[serial])?.allowedWithin(ALLOWED_IN_FRONT_MS) == true

    companion object {
        const val ALLOWED_IN_FRONT_MS = 5_000L
    }
}
