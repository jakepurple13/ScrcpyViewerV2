package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TRACE_RECORD_MIN_SDK
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.ui.traces.record.TRACE_NEEDS_ANDROID_9
import com.programmersbox.scrcpyviewer.ui.traces.record.formatElapsed
import com.programmersbox.scrcpyviewer.ui.traces.record.recordProgress
import com.programmersbox.scrcpyviewer.ui.traces.record.shortRecordStep

/** The Actions tab's built-in Record trace tile. A tap always opens the record dialog (the running view while one runs). */
data class TraceTileState(
    val stateLine: String = "Record one",
    /** How far the fill covers the tile, 0 to 1; null shows no fill. */
    val progress: Float? = null,
    /** False on a phone older than Android 9 ([tooltip] says why). */
    val enabled: Boolean = true,
    val tooltip: String? = null,
)

/**
 * The tile for this device's running [job] (null when none runs), on a phone of [sdk]: its step and fill while one
 * runs ("Recording 0:07"; an Until I stop recording, or a copy of unknown size, has an empty fill); else "Record one". A phone older than
 * Android 9 gets the tile off with the reason.
 */
fun traceTile(job: TraceRecordJob?, sdk: Int?): TraceTileState = when {
    job != null -> TraceTileState(shortRecordStep(job.state), recordProgress(job.state, job.options) ?: 0f)
    sdk != null && sdk < TRACE_RECORD_MIN_SDK -> TraceTileState(enabled = false, tooltip = TRACE_NEEDS_ANDROID_9)
    else -> TraceTileState()
}

/** The mirror status line's red "Recording trace 0:12" while [job] records; null otherwise (and while it copies). */
fun traceRecordingLabel(job: TraceRecordJob?): String? =
    (job?.state as? RecordState.Recording)?.let { "Recording trace ${formatElapsed(it.elapsedMs)}" }
