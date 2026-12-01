package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.ui.graphics.Color
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashTypeColors
import com.programmersbox.scrcpyviewer.ui.theme.DarkColors
import com.programmersbox.scrcpyviewer.ui.theme.LightColors
import com.programmersbox.scrcpyviewer.ui.theme.goodColor
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashColorsTest {
    @Test
    fun crashUsesErrorRoles() {
        for (scheme in listOf(LightColors, DarkColors)) {
            val c = crashTypeColors(CrashType.Crash, scheme)
            assertEquals(scheme.error, c.accent)
            assertEquals(scheme.errorContainer, c.container)
            assertEquals(scheme.onErrorContainer, c.onContainer)
        }
    }

    @Test
    fun anrUsesAmber() {
        assertEquals(Color(0xFF8A5100), crashTypeColors(CrashType.Anr, LightColors).accent)
        assertEquals(Color(0xFF5A3B00), crashTypeColors(CrashType.Anr, DarkColors).container)
    }

    @Test
    fun nativeUsesPurple() {
        assertEquals(Color(0xFFF2DAFF), crashTypeColors(CrashType.Native, LightColors).container)
        assertEquals(Color(0xFFDDB4FF), crashTypeColors(CrashType.Native, DarkColors).accent)
    }

    @Test
    fun sharedThemeColors() {
        assertFalse(isDarkScheme(LightColors))
        assertTrue(isDarkScheme(DarkColors))
        assertEquals(Color(0xFF8A5100), warnColor(LightColors))
        assertEquals(Color(0xFFFFB870), warnColor(DarkColors))
        assertEquals(Color(0xFF2F6B2B), goodColor(LightColors))
        assertEquals(Color(0xFF9DD893), goodColor(DarkColors))
        // ANR's accent is the shared warn color, with its own containers.
        for (scheme in listOf(LightColors, DarkColors)) {
            assertEquals(warnColor(scheme), crashTypeColors(CrashType.Anr, scheme).accent)
        }
        assertEquals(Color(0xFFFFDDB8), crashTypeColors(CrashType.Anr, LightColors).container)
        assertEquals(Color(0xFF2C1600), crashTypeColors(CrashType.Anr, LightColors).onContainer)
        assertEquals(Color(0xFFFFDDB8), crashTypeColors(CrashType.Anr, DarkColors).onContainer)
    }
}
