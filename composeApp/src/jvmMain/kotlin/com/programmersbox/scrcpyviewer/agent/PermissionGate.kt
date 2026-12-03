package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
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

/** Friendly names for the MCP client names agents send (`clientInfo.name`); anything else shows as sent. */
object AgentLabels {
    private val known = mapOf(
        "claude-code" to "Claude Code",
        "gemini-cli" to "Gemini CLI",
        "gemini-cli-mcp-client" to "Gemini CLI",
        "codex" to "Codex",
        "codex-mcp-client" to "Codex",
        "grok" to "Grok CLI",
        "grok-cli" to "Grok CLI",
    )

    /** Longest label or tool id shown or logged. */
    const val MAX_CHARS = 40

    /** The friendly name for [tool], or [tool] made safe to show: no control or format characters, at most [MAX_CHARS]. */
    fun label(tool: String): String = known[tool.trim().lowercase()] ?: clean(tool)

    /**
     * [raw] (an agent-supplied name) without control, format (bidi) or line characters, runs of spaces made one, cut
     * at [MAX_CHARS]; blank gives "Unknown tool".
     */
    fun clean(raw: String): String {
        val kept = raw.map { ch ->
            when {
                Character.isISOControl(ch) || ch == '\u2028' || ch == '\u2029' -> ' '
                Character.getType(ch) == Character.FORMAT.toInt() -> null
                else -> ch
            }
        }.filterNotNull().joinToString("").replace(Regex("\\s+"), " ").trim()
        return kept.take(MAX_CHARS).trim().ifEmpty { "Unknown tool" }
    }
}

/**
 * Whether an agent may control capture ("Start, stop and pick apps" in Settings › AI) and watch every app.
 *
 * With "Start, stop and pick apps" off every call is refused. Allow lets every call through. Ask me shows
 * "Let <tool> control capture?" in the device's mirror
 * window ([NetworkController.askAgentControl]) on a tool's first control call: Allow grants that tool control of that
 * window until it closes (or the user takes it back, [takeBack]); Don't allow refuses this call and the tool's further
 * calls on that device for [DENY_MS] without asking again; no answer in [answerTimeoutMs] refuses with "No answer from
 * the user". A tool's calls on one device ask one at a time, so parallel calls never stack prompts.
 *
 * All apps also needs "Watch every app"; under Ask me the user's "Watch every app?" question shows too (under Allow it
 * doesn't), with the same no-answer and Don't allow rules. A tool without a grant asking for All apps sees one prompt
 * naming the whole phone ([allowAllAppsControl]); its Allow answers both.
 *
 * Calls that only let go (stop_capture, set_mode picked, set_apps dropping apps) never come here: releasing is always
 * allowed, even with the switch off or in a Don't allow minute.
 */
class PermissionGate(
    private val settings: () -> AgentSettings,
    private val registry: CaptureRegistry,
    private val clock: () -> Long = System::currentTimeMillis,
    private val answerTimeoutMs: Long = ANSWER_TIMEOUT_MS,
) {
    private data class Key(val serial: String, val tool: String)

    /**
     * A tool's Allow: for this window's controller (a reopened window asks again) until the user presses Stop
     * ([NetworkController.userStops] moves on).
     */
    private class Grant(val controller: WeakReference<NetworkController>, val userStops: Int) {
        fun holds(c: NetworkController) = controller.get() === c && c.userStops == userStops
    }

    /** Tools allowed to control a mirror window. */
    private val grants = ConcurrentHashMap<Key, Grant>()

    /** Until when (by [clock]) a tool is refused control, or All apps, on a device without asking. */
    private val denied = ConcurrentHashMap<Key, Long>()
    private val deniedAll = ConcurrentHashMap<Key, Long>()

    private val locks = ConcurrentHashMap<Key, Mutex>()

    /** True while [tool] holds an Ask me grant on [serial]'s open mirror window. */
    fun granted(serial: String, tool: String): Boolean {
        val c = registry.controller(serial) ?: return false
        return grants[Key(serial, tool)]?.holds(c) == true
    }

    /** May [tool] [action] (on [app]) on [serial]? Under Ask me this waits for the user's answer. */
    suspend fun allowControl(tool: String, serial: String, action: String, app: String?): Gate {
        val s = settings()
        if (!s.isOn(AgentSwitch.CaptureControl)) return Gate.Refused(OFF)
        if (s.changeMode == ChangeMode.Allow) return Gate.Allowed
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = registry.controller(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            if (grants[key]?.holds(c) == true) return@withLock Gate.Allowed
            denied[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(deniedCopy(tool, serial)) }
            askControl(key, c, tool, serial, action, app)
        }
    }

    /** "Let <tool> control capture?" in [c]'s window; Allow grants, Don't allow refuses for [DENY_MS]. Under the lock. */
    private suspend fun askControl(key: Key, c: NetworkController, tool: String, serial: String, action: String, app: String?): Gate {
        val answer = withTimeoutOrNull(answerTimeoutMs) { c.askAgentControl(AgentLabels.label(tool), action, app) }
        return when (answer) {
            null, AgentAnswer.Closed -> unanswered(c, serial)
            AgentAnswer.Dismissed -> Gate.Refused(DISMISSED)
            AgentAnswer.Denied -> {
                denied[key] = clock() + DENY_MS
                Gate.Refused(deniedCopy(tool, serial))
            }
            AgentAnswer.Allowed -> {
                denied.remove(key)
                grants[key] = Grant(WeakReference(c), c.userStops)
                c.noteAgentGranted(tool)
                Gate.Allowed
            }
        }
    }

    /**
     * May [tool] take control of [serial] and switch it to All apps (start_capture or set_mode with mode all)? "Start,
     * stop and pick apps" must be on, then "Watch every app"; Allow lets it through. Under Ask me a tool holding a
     * grant confirms
     * "Watch every app?" ([allowAllApps]); one without asks once, "Let <tool> control capture?" naming the whole phone
     * ("wants to watch every app on <device>"), and that Allow grants control and All apps for this call.
     */
    suspend fun allowAllAppsControl(tool: String, serial: String): Gate {
        val s = settings()
        if (!s.isOn(AgentSwitch.CaptureControl)) return Gate.Refused(OFF)
        if (!s.isOn(AgentSwitch.AllApps)) return Gate.Refused(ALL_APPS_OFF)
        if (s.changeMode == ChangeMode.Allow) return Gate.Allowed
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = registry.controller(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            if (grants[key]?.holds(c) == true) return@withLock askWholePhone(key, c, serial)
            denied[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(deniedCopy(tool, serial)) }
            deniedAll[key]?.let { until -> if (clock() < until) return@withLock Gate.Refused(ALL_DENIED) }
            askControl(key, c, tool, serial, WHOLE_PHONE_VERB, null)
        }
    }

    /**
     * May [tool] switch [serial] to All apps? Needs "Watch every app"; under Ask me the user confirms "Watch every
     * app?" each time (control itself is [allowControl]'s question).
     */
    suspend fun allowAllApps(tool: String, serial: String): Gate {
        val s = settings()
        if (!s.isOn(AgentSwitch.CaptureControl)) return Gate.Refused(OFF)
        if (!s.isOn(AgentSwitch.AllApps)) return Gate.Refused(ALL_APPS_OFF)
        if (s.changeMode == ChangeMode.Allow) return Gate.Allowed
        val key = Key(serial, tool)
        return lock(key).withLock {
            val c = registry.controller(serial) ?: return@withLock Gate.Refused(noWindow(serial))
            askWholePhone(key, c, serial)
        }
    }

    /** "Watch every app?" in [c]'s window, unless refused in the last [DENY_MS]. Under the lock. */
    private suspend fun askWholePhone(key: Key, c: NetworkController, serial: String): Gate {
        deniedAll[key]?.let { until -> if (clock() < until) return Gate.Refused(ALL_DENIED) }
        return when (withTimeoutOrNull(answerTimeoutMs) { c.askAgentWholePhone(AgentLabels.label(key.tool)) }) {
            null, AgentAnswer.Closed -> unanswered(c, serial)
            AgentAnswer.Dismissed -> Gate.Refused(DISMISSED)
            AgentAnswer.Denied -> {
                deniedAll[key] = clock() + DENY_MS
                Gate.Refused(ALL_DENIED)
            }
            AgentAnswer.Allowed -> Gate.Allowed
        }
    }

    /** No answer came: the question timed out, or its window closed. */
    private fun unanswered(c: NetworkController, serial: String): Gate.Refused =
        if (registry.controller(serial) === c) Gate.Refused(NO_ANSWER) else Gate.Refused(closed(serial))

    /**
     * The refusal while [tool] is in its Don't allow minute on [serial], else null. Never asks: clear and save follow
     * "Clear and save captures" only, but a tool the user just refused stays refused.
     */
    fun blocked(tool: String, serial: String): Gate.Refused? {
        val until = denied[Key(serial, tool)] ?: return null
        return if (clock() < until) Gate.Refused(deniedCopy(tool, serial)) else null
    }

    /** The banner's Take back: [tool] loses its grant on [serial] (its next control call asks again). */
    fun takeBack(serial: String, tool: String) {
        grants.remove(Key(serial, tool))
    }

    init {
        registry.onClosed(::onWindowClosed)
    }

    /** [serial]'s mirror window closed: every grant and refusal on it ends, and its idle locks go. */
    fun onWindowClosed(serial: String) {
        grants.keys.removeIf { it.serial == serial }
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

        const val OFF = "The user turned off agent control in Scrcpy Vwr Settings › AI"
        const val NO_ANSWER = "No answer from the user"

        /** Esc or a click outside the prompt: this call only is refused. */
        const val DISMISSED = "The user dismissed the prompt"

        /** A call in flight when the user pressed Take back (or Stop): its change is dropped. */
        fun takenBack(serial: String) = "The user took back control of capture on $serial."

        /** The control prompt's action when a tool asks for All apps: "<tool> wants to watch every app on <device>". */
        const val WHOLE_PHONE_VERB = NetConfirm.AgentControl.WHOLE_PHONE_VERB
        const val ALL_APPS_OFF =
            "Watching every app is off. The user can turn on \"Watch every app\" in Scrcpy Vwr Settings › AI; " +
                "until then, watch named apps (mode \"picked\" with apps)."
        const val ALL_DENIED =
            "The user didn't allow watching every app. Don't ask again for a minute; watch named apps instead."

        fun deniedCopy(tool: String, serial: String) =
            "The user didn't allow ${AgentLabels.label(tool)} to control capture on $serial. Don't ask again for a " +
                "minute; reading the capture still works."

        fun noWindow(serial: String) = "No mirror window is open for $serial. Ask the user to open it."

        fun closed(serial: String) = "The mirror window for $serial closed."
    }
}
