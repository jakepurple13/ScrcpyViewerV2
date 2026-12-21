package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * A mirror window the test controls: [open] serials, the [frame] it shows, and the recording calls it saw. A stop
 * reports [stopResult] for the file in [resultFlow], as the real window does when the recorder finishes.
 */
class FakeAgentMirror(
    val open: MutableSet<String> = mutableSetOf(),
    var frame: ImageBitmap? = null,
    var modelName: String? = null,
) : AgentMirror {
    val started: MutableList<Pair<String, Path>> = Collections.synchronizedList(mutableListOf())
    val stopped: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val recordings: MutableMap<String, RecordingInfo> = ConcurrentHashMap()
    val resultFlow = MutableSharedFlow<RecordResult>(extraBufferCapacity = 8)

    /** What a stop of [file] reports; null reports nothing. */
    @Volatile
    var stopResult: (file: Path) -> RecordResult? = { RecordResult.Saved(it) }

    override fun isOpen(serial: String): Boolean = serial in open

    override fun latestFrame(serial: String): ImageBitmap? = frame.takeIf { isOpen(serial) }

    override fun recording(serial: String): RecordingInfo? = recordings[serial]

    override fun startRecording(serial: String, file: Path) {
        check(serial in open) { "No mirror window is open for $serial" }
        check(serial !in recordings) { "Already recording" }
        started += serial to file
        recordings[serial] = RecordingInfo(file, 0L)
    }

    override fun stopRecording(serial: String) {
        stopped += serial
        val rec = recordings.remove(serial) ?: return
        stopResult(rec.file)?.let { resultFlow.tryEmit(it) }
    }

    /** The user presses Stop in the window. */
    fun userStop(serial: String) {
        val rec = recordings.remove(serial) ?: return
        resultFlow.tryEmit(RecordResult.Saved(rec.file))
    }

    override fun results(serial: String): Flow<RecordResult> = resultFlow

    override fun model(serial: String): String? = modelName

    /** Messages [send] took, by serial. */
    val sent: MutableList<Pair<String, ControlMessage>> = Collections.synchronizedList(mutableListOf())

    /** False: the session has no control (`no-control`), so [send] takes nothing. */
    @Volatile
    var control: Boolean = true

    /** The frame size each open window reports. */
    val frameSizes: MutableMap<String, IntSize> = ConcurrentHashMap()

    /** Where [showTap] drew the click ring, by serial. */
    val taps: MutableList<Pair<String, Offset>> = Collections.synchronizedList(mutableListOf())

    /** False for a message: [send] refuses it (the session stopped taking input then). */
    @Volatile
    var accept: (ControlMessage) -> Boolean = { true }

    override fun send(serial: String, msg: ControlMessage, by: com.programmersbox.scrcpyviewer.scrcpy.InputSender): Boolean {
        if (!isOpen(serial) || !control || !accept(msg)) return false
        sent += serial to msg
        return true
    }

    override fun frameSize(serial: String): IntSize? = frameSizes[serial]?.takeIf { isOpen(serial) }

    override fun showTap(serial: String, devicePoint: Offset) {
        if (isOpen(serial)) taps += serial to devicePoint
    }
}
