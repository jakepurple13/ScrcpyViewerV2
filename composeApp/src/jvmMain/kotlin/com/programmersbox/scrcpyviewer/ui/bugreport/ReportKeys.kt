package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import com.programmersbox.scrcpyviewer.Os

/**
 * [event] is the Open bug report shortcut (⌘⇧O on macOS, Ctrl+Shift+O elsewhere), down or up: a window that opens the
 * picker on the press also keeps the release from its content (a mirror window would send it to the phone).
 */
fun isOpenReportKey(event: KeyEvent, isMac: Boolean = Os.isMac): Boolean {
    if (event.key != Key.O || !event.isShiftPressed || event.isAltPressed) return false
    return if (isMac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
}
