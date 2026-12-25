package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/** The permission gate's answer: go ahead, or refused with words for the agent. */
sealed interface Gate {
    data object Allowed : Gate

    data class Refused(val message: String) : Gate
}

/**
 * Whether an agent may change things on a device, per Ask me / Allow in Settings › AI. It never checks switches:
 * each tool checks its own.
 *
 * Allow lets every call through while the device's window is open. Ask me shows "Let <tool> <phrase> <device>?" ("Let
 * <tool> control capture?" for capture) in that window ([DeviceWindow.askAgentChange]) on a tool's first change: Allow
 * grants that tool every change the user switched on, in that window until it closes (or the user takes it back,
 * [takeBack]); Don't allow refuses this call and the tool's further
 * calls on that device for [DENY_MS] without asking again; no answer in [answerTimeoutMs] refuses with "No answer from
 * the user". A tool's calls on one device ask one at a time, so parallel calls never stack prompts. [askEveryTime]
 * asks even under Allow or a grant (a quick action marked confirm).
 *
 * For All apps, under Ask me the user's "Watch every app?" question shows too (under Allow it
 * doesn't), with the same no-answer and Don't allow rules. A tool without a grant asking for All apps sees one prompt
 * naming the whole phone ([allowAllAppsControl]); its Allow answers both.
 *
 * Changes with no phone (emulators) go through [allowAppChange], which does check its switch: its grants and refusals are
 * per tool and switch, apart from the phones'.
 *
 * Calls that only let go (stop_capture, set_mode picked, set_apps dropping apps) never come here: releasing is always
 * allowed, even in a Don't allow minute.
 */
class PermissionGate(
    private val settings: () -> AgentSettings,
    private val windows: DeviceWindows,
    private val clock: () -> Long = System::currentTimeMillis,
    private val answerTimeoutMs: Long = ANSWER_TIMEOUT_MS,
    private val events: ControlEvents = ControlEvents.None,
    /** "Always allow" on a tool's question: set [AgentSwitch] to Allow in the settings. */
    private val alwaysAllow: (AgentSwitch) -> Unit = {},
    /** Where [allowAppChange] asks: the main window. */
    questions: AppQuestions = AppQuestions(answerTimeoutMs),
) : AgentGrants {
    private val appChanges = AppChangeGate(settings, clock, questions)

    private data class Key(val serial: String, val tool: String)

    /** A tool's Allow: for this window (a reopened window asks again) until it closes or the user takes it back. */
    private class Grant(val window: WeakReference<DeviceWindow>) {
        fun holds(w: DeviceWindow) = window.get() === w
    }

    /** Tools allowed to control a mirror window. */
    private val grants = ConcurrentHashMap<Key, Grant>()

    /** Until when (by [clock]) a tool is refused control, or All apps, on a device without asking. */
    private val denied = ConcurrentHashMap<Key, Long>()
    private val deniedAll = ConcurrentHashMap<Key, Long>()

    /** Don't allow minutes [keepDenial] kept past their window closing; [onWindowClosed] leaves them. */
    private val keptDenied = ConcurrentHashMap<Key, Long>()

    private val locks = ConcurrentHashMap<Key, Mutex>()

    /** Tools controlling a phone, from their first allowed change ([ControlEvents.started]) to its end. */
    private val controlling = ConcurrentHashMap.newKeySet<Key>()

    private fun start(key: Key, askedUser: Boolean) {
        if (controlling.add(key)) events.started(key.serial, key.tool, askedUser)
    }

    private fun end(key: Key, why: ControlEnd) {
        if (controlling.remove(key)) events.ended(key.serial, key.tool, why)
    }

    /**
     * Bumped when control ends behind a tool's back ([toolLeft], [accessOff]); an Allow answered across a bump grants
     * nothing, so a prompt open while access turned off can't leave a silent grant.
     */
    private val releases = java.util.concurrent.atomic.AtomicLong()

    /** True while [tool] holds an Ask me grant on [serial]'s open mirror window. */
    fun granted(serial: String, tool: String): Boolean {
        val w = windows.window(serial) ?: return false
        return holds(Key(serial, tool), w)
    }

    /**
     * True when [key]'s grant is for [w], or for the place [w] took over with the same session (Show window on a
     * background session): the grant moves to [w].
     */
    private fun holds(key: Key, w: DeviceWindow): Boolean {
        val held = grants[key]?.window?.get() ?: return false
        if (held === w) return true
        if (!held.handedOff) return false
        grants[key] = Grant(WeakReference(w))
        return true
    }

    /** [c], or the mirror window its session moved to when that is open. */
    private fun current(c: DeviceWindow): DeviceWindow = if (c.handedOff) windows.window(c.serial) ?: c else c

    /**
     * May [tool] [action] (on [app]) on [serial]? When [switch] is at Ask this waits for the user's answer; [phrase]
     * names the change in the prompt's title ("tap and type"). The window must be open, even at Allow.
     */
    suspend fun allowChange(
        tool: String, serial: String, action: String, app: String?,
        switch: AgentSwitch = AgentSwitch.CaptureControl, phrase: String = switch.promptPhrase ?: CAPTURE_PHRASE,
    ): Gate {
        val allow = settings().level(switch) == ChangeLevel.Allow
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = windows.window(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            if (allow) return@withLock Gate.Allowed.also { start(key, askedUser = false) }
            if (holds(key, c)) return@withLock Gate.Allowed
            denied[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(deniedCopy(tool, serial, phrase)) }
            // Control taken at Allow holds no grant. Once no change tool is at Allow it is over; while one is, that
            // tool still drives the phone, so its control stays.
            if (AgentSwitch.entries.none { it.kind == SwitchKind.Changes && it.group != AgentGroup.Emulators && settings().level(it) == ChangeLevel.Allow }) {
                end(key, ControlEnd.ModeChanged)
            }
            askControl(key, c, tool, serial, action, app, phrase, switch = switch)
        }
    }

    /**
     * May [tool] [action] on [serial], asked for this change alone (a quick action marked confirm)? Always asks, even
     * under Allow or with a grant, and its Allow grants nothing more. Still needs the window; the no-answer timeout
     * and Don't allow's minute work as in [allowChange].
     */
    suspend fun askEveryTime(tool: String, serial: String, action: String, phrase: String): Gate {
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = windows.window(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            denied[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(deniedCopy(tool, serial, phrase)) }
            askControl(key, c, tool, serial, action, null, phrase, everyTime = true)
        }
    }

    /**
     * May [tool] make a change that has no phone, governed by [switch]? Off refuses, Allow lets it through, and Ask shows
     * [question] in the main window ([AppQuestions]); it waits [ANSWER_TIMEOUT_MS] once it shows, not while other
     * questions are before it. The switch is read again after the answer. A tool asks one question at a time.
     *
     * [remember]: an Allow holds for this tool and switch until the tool leaves, access or the switch goes off. [always]:
     * asks at Allow and with a grant too, and its Allow is for this change alone. Don't allow refuses this tool's
     * calls for this switch for [DENY_MS], the waiting ones included.
     */
    suspend fun allowAppChange(tool: String, switch: AgentSwitch, question: AppQuestion, remember: Boolean, always: Boolean): Gate =
        appChanges.allow(tool, switch, question, remember, always)

    /** The user changed Settings › AI ([followAgentSettings]): what [allowAppChange] granted for a switch now Off ends. */
    fun settingsChanged(now: AgentSettings) = appChanges.settingsChanged(now)

    /**
     * "Let <tool> <phrase> …?" in [c]'s window; Allow grants (unless [everyTime]), Don't allow refuses for [DENY_MS].
     * Under the lock.
     */
    private suspend fun askControl(
        key: Key, c: DeviceWindow, tool: String, serial: String, action: String, app: String?,
        phrase: String = CAPTURE_PHRASE, everyTime: Boolean = false, switch: AgentSwitch = AgentSwitch.CaptureControl,
    ): Gate {
        val before = releases.get()
        val answer = withTimeoutOrNull(answerTimeoutMs) { c.askAgentChange(AgentLabels.label(tool), action, app, phrase, everyTime) }
        if ((answer == AgentAnswer.Allowed || answer == AgentAnswer.AlwaysAllowed) && releases.get() != before) return Gate.Refused(RELEASED)
        return when (answer) {
            null, AgentAnswer.Closed -> unanswered(c, serial)
            AgentAnswer.Dismissed -> Gate.Refused(DISMISSED)
            AgentAnswer.Denied -> {
                denied[key] = clock() + DENY_MS
                Gate.Refused(deniedCopy(tool, serial, phrase))
            }
            AgentAnswer.Allowed, AgentAnswer.AlwaysAllowed -> {
                denied.remove(key)
                if (answer == AgentAnswer.AlwaysAllowed && !everyTime) alwaysAllow(switch)
                if (!everyTime) {
                    // Show window while the question was open: the grant is the new window's.
                    val w = current(c)
                    grants[key] = Grant(WeakReference(w))
                    w.noteAgentGranted(tool)
                    start(key, askedUser = true)
                }
                Gate.Allowed
            }
        }
    }

    /**
     * May [tool] take control of [serial] and switch it to All apps (start_capture or set_mode with mode all)?
     * Allow lets it through. Under Ask me a tool holding a
     * grant confirms
     * "Watch every app?" ([allowAllApps]); one without asks once, "Let <tool> control capture?" naming the whole phone
     * ("wants to watch every app on <device>"), and that Allow grants control and All apps for this call.
     */
    suspend fun allowAllAppsControl(tool: String, serial: String): Gate {
        val control = settings().level(AgentSwitch.CaptureControl) == ChangeLevel.Allow
        val all = settings().level(AgentSwitch.AllApps) == ChangeLevel.Allow
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = windows.window(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            if (control && all) return@withLock Gate.Allowed.also { start(key, askedUser = false) }
            // Control needs no question: only the whole phone is asked.
            if (control) return@withLock askWholePhone(key, c, serial).also { if (it == Gate.Allowed) start(key, askedUser = false) }
            if (holds(key, c)) return@withLock askWholePhone(key, c, serial)
            end(key, ControlEnd.ModeChanged)
            denied[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(deniedCopy(tool, serial)) }
            deniedAll[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(ALL_DENIED) }
            askControl(key, c, tool, serial, WHOLE_PHONE_VERB, null)
        }
    }

    /**
     * May [tool] switch [serial] to All apps? Under Ask me the user confirms "Watch every
     * app?" each time (control itself is [allowChange]'s question).
     */
    suspend fun allowAllApps(tool: String, serial: String): Gate {
        val allow = settings().level(AgentSwitch.AllApps) == ChangeLevel.Allow
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = windows.window(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            if (allow) return@withLock Gate.Allowed
            askWholePhone(key, c, serial)
        }
    }

    /** "Watch every app?" in [c]'s window, unless refused in the last [DENY_MS]. Under the lock. */
    private suspend fun askWholePhone(key: Key, c: DeviceWindow, serial: String): Gate {
        deniedAll[key]?.let { until -> if (clock() < until) return Gate.Refused(ALL_DENIED) }
        return when (withTimeoutOrNull(answerTimeoutMs) { c.askAgentWholePhone(AgentLabels.label(key.tool)) }) {
            null, AgentAnswer.Closed -> unanswered(c, serial)
            AgentAnswer.Dismissed -> Gate.Refused(DISMISSED)
            AgentAnswer.Denied -> {
                deniedAll[key] = clock() + DENY_MS
                Gate.Refused(ALL_DENIED)
            }
            AgentAnswer.Allowed, AgentAnswer.AlwaysAllowed -> Gate.Allowed
        }
    }

    /**
     * No answer came: the question timed out, or its window closed. While the phone's session still runs (in a window
     * it moved to, or back in the background) that is no answer, not a session ending.
     */
    private fun unanswered(c: DeviceWindow, serial: String): Gate.Refused =
        if (windows.window(serial) != null || c.handedOff) Gate.Refused(NO_ANSWER) else Gate.Refused(closed(serial))

    /**
     * The refusal while [tool] is in its Don't allow minute on [serial], else null. Never asks: clear and save follow
     * "Clear and save captures" only, but a tool the user just refused stays refused.
     */
    fun blocked(tool: String, serial: String): Gate.Refused? {
        val until = denied[Key(serial, tool)] ?: return null
        return if (clock() < until) Gate.Refused(deniedCopy(tool, serial)) else null
    }

    /**
     * [allowChange]'s refusal while [tool] is in its Don't allow minute on [serial] (or one [keepDenial] kept), else
     * null; null while [switch] is at Allow, which never refuses for a denial. Never asks: a check before work that the
     * answer would undo (opening a session only to close it).
     */
    fun deniedChange(tool: String, serial: String, switch: AgentSwitch, phrase: String = switch.promptPhrase ?: CAPTURE_PHRASE): Gate.Refused? {
        if (settings().level(switch) == ChangeLevel.Allow) return null
        val key = Key(serial, tool)
        val until = maxOf(denied[key] ?: 0L, keptDenied[key] ?: 0L)
        if (clock() < until) return Gate.Refused(deniedCopy(tool, serial, phrase))
        keptDenied.remove(key)
        return null
    }

    /**
     * Keeps [tool]'s Don't allow minute on [serial] past its window or session closing (which clears [denied]): a
     * background session the answer ended. The next [deniedChange] in the minute refuses before a new one opens.
     */
    fun keepDenial(tool: String, serial: String) {
        val key = Key(serial, tool)
        denied[key]?.let { keptDenied[key] = it }
    }

    /** The banner's Take back: [tool] loses its grant on [serial] (its next control call asks again). */
    override fun takeBack(serial: String, tool: String) {
        grants.remove(Key(serial, tool))
        end(Key(serial, tool), ControlEnd.TakenBack)
    }

    /** The tools controlling [serial] now (from their first allowed change until their control ends). */
    fun controllers(serial: String): List<String> = controlling.filter { it.serial == serial }.map { it.tool }

    /** No session of [tool] is connected any more: its grants on every phone end (a new session asks again). */
    fun toolLeft(tool: String) {
        releases.incrementAndGet()
        grants.keys.removeIf { it.tool == tool }
        controlling.filter { it.tool == tool }.forEach { end(it, ControlEnd.AgentLeft) }
        appChanges.toolLeft(tool)
    }

    /** Agent access was turned off: every grant and every agent's control ends. */
    fun accessOff() {
        releases.incrementAndGet()
        grants.clear()
        controlling.toList().forEach { end(it, ControlEnd.AccessOff) }
        appChanges.accessOff()
    }

    init {
        windows.onClosed(::onWindowClosed)
        windows.onOpened(::onWindowOpened)
    }

    /**
     * A window opened: what agents did in the session it continues (Show window) shows in its chip, the grants carried
     * to it with their last actions and recording.
     */
    private suspend fun onWindowOpened(w: DeviceWindow) {
        grants.keys.filter { it.serial == w.serial && holds(it, w) }.forEach { w.noteAgentGranted(it.tool) }
        windows.handOver(w)
    }

    /**
     * [serial]'s mirror window (or background session) closed: every grant and refusal on it ends, and its idle locks
     * go. A window shown from a background session that went back there hands its grants back instead.
     */
    fun onWindowClosed(serial: String) {
        // Its session went back to the background (the window was shown from there): control goes on there.
        windows.window(serial)?.let { back ->
            val granted = grants.keys.filter { it.serial == serial }
            granted.forEach { grants[it] = Grant(WeakReference(back)) }
            windows.handBack(serial, granted.map { it.tool })
            return
        }
        grants.keys.removeIf { it.serial == serial }
        controlling.filter { it.serial == serial }.forEach { end(it, ControlEnd.WindowClosed) }
        denied.keys.removeIf { it.serial == serial }
        deniedAll.keys.removeIf { it.serial == serial }
        locks.entries.removeIf { (key, lock) -> key.serial == serial && !lock.isLocked }
    }

    private fun lock(key: Key): Mutex = locks.computeIfAbsent(key) { Mutex() }

    companion object {
        /** How long a question waits for the user. */
        const val ANSWER_TIMEOUT_MS = 60_000L

        /** How long Don't allow refuses a tool without asking again. */
        const val DENY_MS = 60_000L

        const val NO_ANSWER = "No answer from the user"

        /** Agent access turned off, or an agent's session ended, while the prompt was open. */
        const val RELEASED = "Agent access changed while the user was being asked. Ask again."

        /** Esc or a click outside the prompt: this call only is refused. */
        const val DISMISSED = "The user dismissed the prompt"

        /** A call in flight when the user pressed Take back: its change is dropped. */
        fun takenBack(serial: String) = "The user took back control of capture on $serial."

        /** A change under way (typing, a swipe) when the user pressed Take back: the rest is dropped. */
        fun takenBackChange(serial: String) = "The user took back control of $serial, so the rest wasn't sent."

        /** A call in flight when the user pressed Stop: its change is dropped. */
        fun stopped(serial: String) = "The user stopped capture on $serial while this call was waiting."

        /** The control prompt's action when a tool asks for All apps: "<tool> wants to watch every app on <device>". */
        const val WHOLE_PHONE_VERB = NetConfirm.AgentControl.WHOLE_PHONE_VERB

        /** Capture's title phrase: "Let <tool> control capture?". */
        const val CAPTURE_PHRASE = NetConfirm.AgentControl.CAPTURE_PHRASE
        const val ALL_DENIED =
            "The user didn't allow watching every app. Don't ask again for a minute; watch named apps instead."

        /** The refusal after Don't allow, naming the change by its title [phrase] ("tap and type"). */
        fun deniedCopy(tool: String, serial: String, phrase: String = CAPTURE_PHRASE): String =
            if (phrase == CAPTURE_PHRASE) {
                "The user didn't allow ${AgentLabels.label(tool)} to control capture on $serial. Don't ask again for a " +
                    "minute; reading the capture still works."
            } else {
                "The user didn't allow ${AgentLabels.label(tool)} to ${NetConfirm.AgentControl.phraseOn(phrase, serial)}. " +
                    "Don't ask again for a minute."
            }

        /** [deniedCopy] for a change with no phone ([allowAppChange]), named by [switch]'s phrase ("create emulators"). */
        fun appDeniedCopy(tool: String, switch: AgentSwitch): String =
            "The user didn't allow ${AgentLabels.label(tool)} to ${switch.promptPhrase}. Don't ask again for a minute."

        fun noWindow(serial: String) = "No mirror window is open for $serial. Ask the user to open it."

        /** A change that needs a session (a mirror window or a background session) on a phone with neither. */
        fun noSession(serial: String) =
            "No session on $serial. Ask the user whether to run it in the background or open a window, then call start_session."

        /** The phone's session (its mirror window or its background session) ended under a call. */
        fun closed(serial: String) =
            "The session on $serial ended (its mirror window closed or its background session ended)."
    }
}
