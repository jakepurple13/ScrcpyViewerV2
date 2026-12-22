package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * The repro window's keys, on [timeline]: ← and → move the playhead 1 s (with Shift 5 s), Space plays or pauses
 * (from the start again once at the end). True when [event] was one of them. [inField]: a text field has focus (the
 * logcat filter), so its Space and arrows are its own; a field takes the typed character but lets KeyDown reach here.
 */
fun reproKey(event: KeyEvent, timeline: ReproTimeline, inField: Boolean = false): Boolean {
    if (inField || event.isMetaPressed || event.isCtrlPressed || event.isAltPressed) return false
    val step = if (event.isShiftPressed) 5_000L else 1_000L
    val delta = when (event.key) {
        Key.DirectionRight -> step
        Key.DirectionLeft -> -step
        Key.Spacebar -> 0L
        else -> return false
    }
    if (event.type != KeyEventType.KeyDown) return true
    if (event.key == Key.Spacebar) {
        timeline.togglePlay()
    } else {
        timeline.step(delta)
    }
    return true
}
