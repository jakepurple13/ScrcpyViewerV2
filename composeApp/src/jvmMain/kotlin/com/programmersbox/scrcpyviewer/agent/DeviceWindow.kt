package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer

/** A window that shows one device to the user: where agent prompts and the agent chip live. */
interface DeviceWindow {
    val serial: String

    /** Asks the user: may [tool] [action] (on [app]) here? Allow covers every change until the window closes. */
    suspend fun askAgentChange(tool: String, action: String, app: String?): AgentAnswer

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
}
