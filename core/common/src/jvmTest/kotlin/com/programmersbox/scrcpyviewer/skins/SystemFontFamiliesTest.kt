package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertTrue

class SystemFontFamiliesTest {
    // Skia, not AWT, lists the fonts: the first scan runs on the main thread before the Tao loop starts.
    @Test
    fun listsInstalledFamilies() {
        val families = systemFontFamilies()
        assertTrue(families.isNotEmpty(), "no font families")
        assertTrue(families.none { it.isBlank() }, "blank family name in $families")
    }
}
