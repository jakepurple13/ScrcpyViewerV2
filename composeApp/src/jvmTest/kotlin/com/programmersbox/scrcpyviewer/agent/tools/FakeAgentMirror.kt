package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.nio.file.Path

/** A mirror window the test controls: [open] serials, the [frame] it shows, and the recording calls it saw. */
class FakeAgentMirror(
    val open: MutableSet<String> = mutableSetOf(),
    var frame: ImageBitmap? = null,
    var modelName: String? = null,
) : AgentMirror {
    val started = mutableListOf<Pair<String, Path>>()
    val stopped = mutableListOf<String>()
    val recordings = mutableMapOf<String, RecordingInfo>()
    val resultFlow = MutableSharedFlow<RecordResult>(extraBufferCapacity = 8)

    override fun isOpen(serial: String): Boolean = serial in open

    override fun latestFrame(serial: String): ImageBitmap? = frame.takeIf { isOpen(serial) }

    override fun recording(serial: String): RecordingInfo? = recordings[serial]

    override fun startRecording(serial: String, file: Path) {
        started += serial to file
        recordings[serial] = RecordingInfo(file, 0L)
    }

    override fun stopRecording(serial: String) {
        stopped += serial
        recordings.remove(serial)
    }

    override fun results(serial: String): Flow<RecordResult> = resultFlow

    override fun model(serial: String): String? = modelName
}
