package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.nio.file.Path

/** The open mirror windows as the phone tools use them: what a window shows and its screen recording. */
interface AgentMirror {
    fun isOpen(serial: String): Boolean

    /** A copy of the frame the window shows now; null when no window is open or no frame has arrived. */
    fun latestFrame(serial: String): ImageBitmap?

    fun recording(serial: String): RecordingInfo?

    /** Starts recording to [file]. Does file I/O: call it off the UI thread. Throws when one is running or the window is closed. */
    fun startRecording(serial: String, file: Path)

    fun stopRecording(serial: String)

    /** How each recording of [serial]'s window ends. */
    fun results(serial: String): Flow<RecordResult>

    /** The name the window shows for the phone. */
    fun model(serial: String): String?
}

/** [AgentMirror] over [MirrorController.open]. */
class MirrorControllerAgentMirror(controller: Lazy<MirrorController>) : AgentMirror {
    private val mirrors by controller

    private fun session(serial: String) = mirrors.open.value[serial]

    override fun isOpen(serial: String): Boolean = session(serial) != null

    override fun latestFrame(serial: String): ImageBitmap? {
        val session = session(serial) ?: return null
        return Screenshot.copyLatest { session.frames.value }
    }

    override fun recording(serial: String): RecordingInfo? = session(serial)?.recording?.value

    override fun startRecording(serial: String, file: Path) {
        val session = checkNotNull(session(serial)) { "No mirror window is open for $serial" }
        session.startRecording(file, file.fileName.toString().substringAfterLast('.'))
    }

    override fun stopRecording(serial: String) {
        session(serial)?.stopRecording()
    }

    override fun results(serial: String): Flow<RecordResult> = session(serial)?.recordingResults ?: emptyFlow()

    override fun model(serial: String): String? = mirrors.devices.value.firstOrNull { it.serial == serial }?.let(::deviceTitle)
}
