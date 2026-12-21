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
 * [event] is the Record macro shortcut (⌘⇧M on macOS, Ctrl+Shift+M elsewhere), down or up: the mirror window takes
 * the press and keeps the release from the phone too.
 */
fun isRecordMacroKey(event: KeyEvent, isMac: Boolean = Os.isMac): Boolean {
    if (event.key != Key.M || !event.isShiftPressed || event.isAltPressed) return false
    return if (isMac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
}
