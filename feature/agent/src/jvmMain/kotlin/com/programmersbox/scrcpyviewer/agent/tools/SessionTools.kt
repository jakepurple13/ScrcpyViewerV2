package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.bool
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BackgroundSessions
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.SessionMode
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** How a phone's scrcpy session runs: in a mirror window or in the background. [wire] is what list_devices says. */
enum class SessionKind(val wire: String) {
    Window("window"),
    Background("background"),
}

/** The phones' scrcpy sessions, as `start_session` and `stop_session` use them. */
interface AgentSessions {
    /** How [serial]'s session runs, or null when it has none. */
    fun kind(serial: String): SessionKind?

    /**
     * Starts a session on [serial]: with [window] a mirror window that comes to the front (a background session gets
     * its window and goes on there), else a background session.
     */
    fun open(serial: String, window: Boolean)

    /** Ends [serial]'s background session (its recording is saved first). */
    fun end(serial: String)

    /** The name the user knows the phone by. */
    fun name(serial: String): String

    /** No sessions: nothing runs, nothing opens. */
    object None : AgentSessions {
        override fun kind(serial: String): SessionKind? = null

        override fun open(serial: String, window: Boolean) = throw IllegalStateException("Sessions aren't available")

        override fun end(serial: String) = Unit

        override fun name(serial: String): String = serial
    }
}

/** How [serial]'s session runs here, or null when it has none. */
fun MirrorController.sessionKind(serial: String): SessionKind? = when (serial) {
    in background.value -> SessionKind.Background
    in open.value -> SessionKind.Window
    else -> null
}

/** [AgentSessions] over [MirrorController]'s sessions and their [background] side. */
class MirrorAgentSessions(
    controller: Lazy<MirrorController>,
    private val background: BackgroundSessions,
    private val deviceName: (String) -> String,
) : AgentSessions {
    private val mirrors by controller

    override fun kind(serial: String): SessionKind? = mirrors.sessionKind(serial)

    override fun open(serial: String, window: Boolean) = mirrors.open(serial, window, front = window)

    override fun end(serial: String) = background.end(serial)

    override fun name(serial: String): String = deviceName(serial)
}

/**
 * `start_session` and `stop_session`: a phone runs in a mirror window or in the background, as the user picked when
 * the agent asked. A background session waits for the user's answer (a notification under Ask me) and ends again
 * when the answer is no. Only the agent that started a background session may end it; mirror windows are the user's.
 */
internal fun AgentToolsImpl.sessionTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "start_session",
        "Starts a scrcpy session on a phone, which tap, swipe, type_text, press_key, recording_start and the other " +
            "changes need. list_devices gives the user's sessionMode. Under ask, ask the user first, in the chat: " +
            "\"background or a window?\", and pass window. Under window or background, don't ask and leave window out: " +
            "the user's setting decides. A background session has no window (when the tool is at Ask the user answers a system " +
            "notification first); a window session opens the phone's mirror window. A phone with a mirror window open " +
            "already has a session: nothing changes.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "window" to bool(
                "Under sessionMode ask: true opens the phone's mirror window, false runs it in the background. " +
                    "Ignored under window or background.",
            ),
        ),
        readOnly = false, switch = AgentSwitch.Sessions,
    ) {
        val mode = settings().sessionMode
        val window = when (mode) {
            SessionMode.Window -> true
            SessionMode.Background -> false
            SessionMode.Ask -> bool("window") ?: throw BadArgs("Pass window: true for a mirror window, false for the background.")
        }
        // When the user's setting picked, the reply says so: the agent may have asked for the other.
        val why = when (mode) {
            SessionMode.Ask -> ""
            SessionMode.Window -> " (your Settings › AI picks Mirror window)"
            SessionMode.Background -> " (your Settings › AI picks Background)"
        }
        val serial = phoneSerial()
        val name = sessions.name(serial)
        val kind = sessions.kind(serial)
        if (kind == SessionKind.Window) return@tool Reply.Ok("$name already has a mirror window; use it.", "$serial · has a window")
        if (window) {
            sessions.open(serial, window = true)
            sessionOwners.remove(serial)
            return@tool Reply.Ok("Opened a mirror window on $name$why.", "$serial · window")
        }
        // In the Don't allow minute the gate would refuse: say so before starting scrcpy only to stop it again.
        denied(AgentSwitch.Sessions, serial)?.let { return@tool it }
        val opened = kind == null
        if (opened) sessions.open(serial, window = false)
        var started = false
        try {
            change(AgentSwitch.Sessions, "run in the background", serial).serialOr { return@tool it }
            if (opened) sessionOwners[serial] = tool
            started = true
        } finally {
            // A refusal, no answer or a call cancelled while asking: the session it opened ends. A Don't allow
            // outlives it, so a retry in the minute is refused before it opens another.
            if (opened && !started) {
                withContext(NonCancellable) {
                    keepDenial(serial)
                    sessions.end(serial)
                }
            }
        }
        // The user pressed Show window while the question was open: the session goes on in its window.
        if (sessions.kind(serial) == SessionKind.Window) {
            sessionOwners.remove(serial)
            return@tool Reply.Ok("Opened a mirror window on $name.", "$serial · window")
        }
        Reply.Ok("Running in the background on $name$why.", "$serial · background")
    }

    reg.tool(
        "stop_session",
        "Ends a background session you started with start_session. It never ends a mirror window: the user closes those.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = false, switch = null, describesSwitch = AgentSwitch.Sessions,
    ) {
        // Ending only lets go: it never asks, as other releases.
        val serial = phoneSerial()
        val name = sessions.name(serial)
        when (sessions.kind(serial)) {
            null -> Reply.Ok("No session runs on $name.", "$serial · no session")
            SessionKind.Window -> Reply.Refused(CLOSE_FROM_APP)
            SessionKind.Background -> {
                if (sessionOwners[serial] != tool) {
                    return@tool Reply.Refused("Another agent runs the background session on $name. Ask the user to end it in Agents.")
                }
                sessionOwners.remove(serial)
                sessions.end(serial)
                Reply.Ok("Ended the background session on $name.", "$serial · ended")
            }
        }
    }
}

private const val CLOSE_FROM_APP = "Close the mirror window from the app."
