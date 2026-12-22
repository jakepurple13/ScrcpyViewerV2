package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import com.programmersbox.scrcpyviewer.Os

/**
 * [event] is the Save a repro shortcut (⌘⇧R on macOS, Ctrl+Shift+R elsewhere), down or up: the mirror window takes
 * the press and keeps the release from the phone too. ⌘R alone stays the Files tab's Refresh.
 */
fun isSaveReproKey(event: KeyEvent, isMac: Boolean = Os.isMac): Boolean {
    if (event.key != Key.R || !event.isShiftPressed || event.isAltPressed) return false
    return if (isMac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
}
