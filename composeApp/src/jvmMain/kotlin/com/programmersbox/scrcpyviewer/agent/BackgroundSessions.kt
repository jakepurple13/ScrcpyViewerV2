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
    /** The agents whose question waits, oldest first, as a person reads them ("Claude Code"). */
    val askingAgents: List<String> = emptyList(),
)

/**
 * A scrcpy session with no mirror window, as the permission gate sees it: its question "Let <agent> control <phone>
 * in the background?" is a system notification ([Notifier.ask]) with Don't allow and Allow. Clicking the notification
 * itself opens Agents ([onShowAgents]) and leaves the question open; Agents answers it too ([answer]). When the
 * notification can't show, Agents opens at once, and only it can answer.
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

    /** A question waiting for the user, on a notification and in Agents. The first answer wins. */
    private inner class Question(val agent: String) {
        val answer = CompletableDeferred<AgentAnswer>()
        private val done = AtomicBoolean()

        /** Takes the notification away; null until it shows. */
        @Volatile
        var dismiss: (() -> Unit)? = null

        /** No notification could show it: only Agents can answer. */
        @Volatile
        var unshown = false

        /** The user answered (on the notification, or in Agents with [inApp]); false when it had an answer already. */
        fun answered(allowed: Boolean, inApp: Boolean): Boolean {
            if (!done.compareAndSet(false, true)) return false
            if (allowed) allowedAt = clock()
            // The notification takes itself away when it is answered; an answer in Agents takes it away here.
            if (inApp) dismiss?.invoke()
            answer.complete(if (allowed) AgentAnswer.Allowed else AgentAnswer.Denied)
            return true
        }

        /** No answer came (timeout, cancel, session ended): the notification goes. */
        fun withdraw() {
            if (done.compareAndSet(false, true)) dismiss?.invoke()
        }
    }

    /** The questions waiting for an answer, oldest first; [ended] answers them Closed. */
    private val questions = CopyOnWriteArrayList<Question>()

    private fun noteQuestions() {
        val open = questions.toList()
        _activity.update { it.copy(asking = open.isNotEmpty(), askingAgents = open.map(Question::agent)) }
    }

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

    /** The mirror window this session moved to ([replayInto]); what agents did there comes back from it ([resume]). */
    @Volatile
    private var handedTo: DeviceWindow? = null

    /**
     * Its window closed: the session runs in the background again. A question no notification shows opens Agents
     * again, since the window that showed it is gone.
     */
    internal fun handBack() {
        windowed = false
        if (questions.any { it.unshown && !it.answer.isCompleted }) onShowAgents(serial)
    }

    /**
     * Back from its window: [granted] (the tools holding a grant there) are this session's agents, and the window's
     * last actions and recording replace what was here, so an agent taken back in the window stays gone.
     */
    internal fun resume(granted: List<String>) {
        val there = handedTo?.agentActivity?.value
        handedTo = null
        _activity.update { act ->
            if (there == null) {
                act.copy(agents = granted)
            } else {
                act.copy(agents = granted, lastAction = there.lastAction, recording = there.recording)
            }
        }
    }

    /** When (by [clock]) the user last pressed Allow on this session's notification. */
    @Volatile
    private var allowedAt: Long? = null

    /** True when the user pressed Allow on this session's notification in the last [withinMs]. */
    fun allowedWithin(withinMs: Long): Boolean = allowedAt?.let { clock() - it <= withinMs } == true

    override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean): AgentAnswer {
        // Over already: no notice flashes up only to go again.
        if (over) return AgentAnswer.Closed
        val question = Question(tool)
        questions += question
        // Ended between the check and joining: [ended] may have missed it.
        if (over) question.answer.complete(AgentAnswer.Closed)
        noteQuestions()
        try {
            val notice = Notice(askTitle(tool, deviceName()), ASK_MESSAGE, onClick = { onShowAgents(serial) })
            val dismiss = notifier.ask(notice) { allowed -> question.answered(allowed, inApp = false) }
            question.dismiss = dismiss
            // Answered in Agents before the notice was up: it goes now. Not shown at all: only Agents can answer, so
            // it opens (on the waiting row).
            if (dismiss != null && question.answer.isCompleted) dismiss()
            if (dismiss == null) {
                question.unshown = true
                onShowAgents(serial)
            }
            return question.answer.await()
        } finally {
            questions -= question
            question.withdraw()
            noteQuestions()
        }
    }

    /**
     * The user's answer in Agents to [agent]'s question (the oldest one, without [agent]): it completes as the
     * notification's buttons would, and the notification goes. False when no question was waiting.
     */
    fun answer(allowed: Boolean, agent: String? = null): Boolean {
        val question = questions.firstOrNull { agent == null || it.agent == agent } ?: return false
        return question.answered(allowed, inApp = true)
    }

    /** What agents did here goes on in [w], the mirror window this session moved to (Show window). */
    internal suspend fun replayInto(w: DeviceWindow) {
        handedTo = w
        val act = _activity.value
        act.lastAction.forEach { (tool, action) -> w.noteAgentCall(tool, action) }
        act.recording?.let { w.noteAgentRecording(it.tool, it.startedAtMillis) }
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
        questions.forEach { it.answer.complete(AgentAnswer.Closed) }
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
    /** Stops [serial]'s screen recording (the file is kept). */
    private val stopRecording: (serial: String) -> Unit = { serial -> mirrors.open.value[serial]?.stopRecording() },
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

    /** Under [lock]: [serial]'s shown session, back in the background now that its window closed. */
    private fun backFromWindow(serial: String): BackgroundSession? = shown.remove(serial)?.also { it.handBack() }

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
            _sessions.value = background.associateWith { serial -> before[serial] ?: backFromWindow(serial) ?: newSession(serial) }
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
                (backFromWindow(serial) ?: newSession(serial)).also { _sessions.value += (serial to it) }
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

    /** The user's answer in Agents to a question [serial]'s session asked ([BackgroundSession.answer]). */
    fun answer(serial: String, allowed: Boolean, agent: String? = null): Boolean =
        (_sessions.value[serial] ?: shown[serial])?.answer(allowed, agent) == true

    /** Stops [serial]'s background recording when [tool] runs it (an agent taken back while the session goes on). */
    fun stopRecordingOf(serial: String, tool: String) {
        if (_sessions.value[serial]?.activity?.value?.recording?.tool == tool) stopRecording(serial)
    }

    override fun handBack(serial: String, granted: List<String>) {
        _sessions.value[serial]?.resume(granted)
    }

    /** [w] is the mirror window a shown session moved to: it gets what agents did there. */
    override suspend fun handOver(w: DeviceWindow) {
        if (w is BackgroundSession) return
        shown[w.serial]?.replayInto(w)
    }

    companion object {
        const val ALLOWED_IN_FRONT_MS = 5_000L
    }
}

/**
 * Take back from Agents or from a "controlling" notification: [tool] loses control of [serial]. On a background
 * session its recording stops, and the session ends once no other agent controls the phone (End session ends it for
 * all). A mirror window runs its chip's Take back through [inWindow] (false: no window took it, so the gate does).
 */
fun takeBackControl(
    serial: String,
    tool: String,
    gate: PermissionGate,
    background: BackgroundSessions,
    inWindow: (serial: String, tool: String) -> Boolean,
) {
    if (background.window(serial) != null) {
        gate.takeBack(serial, tool)
        background.stopRecordingOf(serial, tool)
        if (gate.controllers(serial).isEmpty()) background.end(serial)
    } else if (!inWindow(serial, tool)) {
        gate.takeBack(serial, tool)
    }
}
