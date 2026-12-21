package com.programmersbox.scrcpyviewer.state

import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReproSettingsTest {
    private val dir = Files.createTempDirectory("repro-settings")
    private val file = dir.resolve("settings.json")

    @Test
    fun defaults() {
        val r = ReproSettings()
        assertEquals(KeepWindow.S60, r.window)
        assertTrue(r.video && r.steps && r.hideTypedText && r.logcat && r.network && r.screenshot)
        assertFalse(r.layout || r.bugReport || r.autoSaveOnCrash)
        assertEquals(listOf(0, 30, 60, 120), KeepWindow.entries.map { it.seconds })
        assertEquals(listOf("Off", "30 s", "60 s", "2 min"), KeepWindow.entries.map { it.label })
    }

    @Test
    fun oldFileWithoutReproLoadsDefaults() {
        Files.writeString(file, """{"themeMode":"Dark"}""")
        val s = AppSettings(file).settings.value
        assertEquals(ThemeMode.Dark, s.themeMode)
        assertEquals(ReproSettings(), s.repro)
    }

    @Test
    fun roundTrip() {
        val changed = ReproSettings(window = KeepWindow.M2, video = false, hideTypedText = false, bugReport = true, autoSaveOnCrash = true)
        AppSettings(file).update { it.copy(repro = changed) }
        assertEquals(changed, AppSettings(file).settings.value.repro)
    }

    @Test
    fun memoryPerPhone() {
        assertEquals(61_024_000L, ReproSettings().memoryBytesPerPhone())
        assertEquals(0L, ReproSettings(window = KeepWindow.Off).memoryBytesPerPhone())
        assertEquals(64_000L, ReproSettings(video = false).memoryBytesPerPhone())
        assertTrue(ReproSettings().keepsVideo() && ReproSettings().keepsSteps())
        assertFalse(ReproSettings(window = KeepWindow.Off).keepsVideo() || ReproSettings(window = KeepWindow.Off).keepsSteps())
    }
}
