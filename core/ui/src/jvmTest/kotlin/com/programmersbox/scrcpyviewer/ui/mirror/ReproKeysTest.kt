package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class ReproKeysTest {
    private fun key(meta: Boolean = false, ctrl: Boolean = false, shift: Boolean = true, alt: Boolean = false, k: Key = Key.R) =
        KeyEvent(k, KeyEventType.KeyDown, isMetaPressed = meta, isCtrlPressed = ctrl, isShiftPressed = shift, isAltPressed = alt)

    @Test
    fun commandShiftROnMacCtrlShiftRElsewhere() {
        assertTrue(isSaveReproKey(key(meta = true), isMac = true))
        assertFalse(isSaveReproKey(key(ctrl = true), isMac = true))
        assertTrue(isSaveReproKey(key(ctrl = true), isMac = false))
        assertFalse(isSaveReproKey(key(meta = true), isMac = false))
    }

    @Test
    fun refreshAndAltAreNotIt() {
        assertFalse(isSaveReproKey(key(meta = true, shift = false), isMac = true), "⌘R is the Files tab's Refresh")
        assertFalse(isSaveReproKey(key(meta = true, alt = true), isMac = true))
        assertFalse(isSaveReproKey(key(meta = true, k = Key.T), isMac = true))
    }
}
