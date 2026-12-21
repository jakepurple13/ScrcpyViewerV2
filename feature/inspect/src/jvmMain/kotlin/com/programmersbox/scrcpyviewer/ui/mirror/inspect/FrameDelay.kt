package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.runtime.withFrameNanos

/**
 * Waits [millis] on the frame clock, not the wall clock: a stagger that keeps pace with the animations it delays (and
 * with a test scene's virtual clock).
 */
suspend fun frameDelay(millis: Long) {
    if (millis <= 0) return
    val start = withFrameNanos { it }
    while (withFrameNanos { it } - start < millis * 1_000_000) Unit
}
