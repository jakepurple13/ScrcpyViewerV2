package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import kotlinx.coroutines.flow.StateFlow

/** A window that shows one device to the user: where agent prompts and the agent chip live. */
interface DeviceWindow {
    val serial: String

    /**
     * True when this phone's session moved on to a mirror window and still runs (Show window on a background
     * session): what the user granted here holds in that window.
     */
    val handedOff: Boolean get() = false

    /** What agents did here (last actions, recording) as the agent chip shows it; null where nothing keeps it. */
    val agentActivity: StateFlow<SessionActivity>? get() = null

    /**
     * Asks the user: may [tool] [action] (on [app]) here? [phrase] names the change in the title ("tap and type").
     * Allow covers every change until the window closes; with [everyTime] it covers this change only.
     */
    suspend fun askAgentChange(
        tool: String,
        action: String,
        app: String?,
        phrase: String = NetConfirm.AgentControl.CAPTURE_PHRASE,
        everyTime: Boolean = false,
    ): AgentAnswer

    /** Asks the user: may [tool] watch every app on this phone? */
    suspend fun askAgentWholePhone(tool: String): AgentAnswer

    /** The user allowed [tool] to change things through this window. */
    suspend fun noteAgentGranted(tool: String)

    /** [action]: a few words for the chip's "last action" ("started watching", "read requests"). */
    suspend fun noteAgentCall(tool: String, action: String)

    /** [tool] started a screen recording here at [startedAtMillis]; null: it ended. For the agent chip's recording row. */
    suspend fun noteAgentRecording(tool: String, startedAtMillis: Long?) = Unit
}

/** A screen recording an agent runs in a window: who started it and when (epoch milliseconds). */
data class AgentRecordingNote(val tool: String, val startedAtMillis: Long)

/** The open [DeviceWindow]s, by device serial. */
interface DeviceWindows {
    fun window(serial: String): DeviceWindow?

    /** Calls [listener] with the serial each time a device's window closes. */
    fun onClosed(listener: (serial: String) -> Unit)

    /** Calls [listener] with each window that opens from now on. */
    fun onOpened(listener: suspend (DeviceWindow) -> Unit) = Unit

    /**
     * [w] opened for a phone whose session ran here before (Show window on a background session): it gets what agents
     * did there (their recording and last actions), so its agent chip goes on where the session left off.
     */
    suspend fun handOver(w: DeviceWindow) = Unit

    /**
     * [serial]'s mirror window, shown from its background session, closed and the session went back to the
     * background: [granted] (the tools holding a grant) and what agents did in the window go on there.
     */
    fun handBack(serial: String, granted: List<String>) = Unit
}

/** These windows and [other]'s: a serial's window is this one's when it has one, else [other]'s. */
operator fun DeviceWindows.plus(other: DeviceWindows): DeviceWindows {
    val first = this
    return object : DeviceWindows {
        override fun window(serial: String): DeviceWindow? = first.window(serial) ?: other.window(serial)

        override fun onClosed(listener: (serial: String) -> Unit) {
            first.onClosed(listener)
            other.onClosed(listener)
        }

        override fun onOpened(listener: suspend (DeviceWindow) -> Unit) {
            first.onOpened(listener)
            other.onOpened(listener)
        }

        override suspend fun handOver(w: DeviceWindow) {
            first.handOver(w)
            other.handOver(w)
        }

        override fun handBack(serial: String, granted: List<String>) {
            first.handBack(serial, granted)
            other.handBack(serial, granted)
        }
    }
}
