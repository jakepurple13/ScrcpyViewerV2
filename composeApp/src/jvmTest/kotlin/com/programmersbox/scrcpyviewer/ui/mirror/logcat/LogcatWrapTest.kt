package com.programmersbox.scrcpyviewer.ui.mirror.logcat

import androidx.compose.runtime.snapshots.Snapshot
import com.programmersbox.scrcpyviewer.state.AppSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogcatWrapTest {
    private val file = Files.createTempDirectory("wrap").resolve("settings.json")

    @Test
    fun toggleWritesSetting() {
        val settings = AppSettings(file)
        val wrap = SettingsLogcatWrap(settings)
        assertFalse(wrap.wrap)
        wrap.toggle()
        assertTrue(settings.settings.value.logcatWrap)
        assertTrue(wrap.wrap)
        wrap.close()
    }

    @Test
    fun settingSurvivesReload() {
        SettingsLogcatWrap(AppSettings(file)).also { it.toggle() }.close()
        val again = AppSettings(file)
        assertTrue(again.settings.value.logcatWrap)
        assertTrue(SettingsLogcatWrap(again).wrap)
    }

    @Test
    fun twoReadersSeeOneChange() {
        val settings = AppSettings(file)
        val a = SettingsLogcatWrap(settings)
        val b = SettingsLogcatWrap(settings)
        a.toggle()
        Snapshot.sendApplyNotifications()
        assertTrue(b.wrap)
        b.toggle()
        Snapshot.sendApplyNotifications()
        assertFalse(a.wrap)
        a.close()
        b.close()
    }

    @Test
    fun oldSettingsFileDefaultsOff() {
        Files.writeString(file, """{"themeMode":"Dark"}""")
        val settings = AppSettings(file)
        assertFalse(settings.settings.value.logcatWrap)
        assertFalse(SettingsLogcatWrap(settings).wrap)
    }

    @Test
    fun memoryWrapToggles() {
        val w = MemoryLogcatWrap(true)
        w.toggle()
        assertEquals(false, w.wrap)
    }
}
