package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.media.RecordResult

/** The snackbar text for [result]. */
fun recordResultMessage(result: RecordResult): String = when (result) {
    is RecordResult.Saved -> "Recording saved to ${result.file}"
    is RecordResult.Failed -> "Recording failed: ${result.message}"
}
