package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.ui.graphics.Color
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashTypeColors
import com.programmersbox.scrcpyviewer.ui.theme.DarkColors
import com.programmersbox.scrcpyviewer.ui.theme.LightColors
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
