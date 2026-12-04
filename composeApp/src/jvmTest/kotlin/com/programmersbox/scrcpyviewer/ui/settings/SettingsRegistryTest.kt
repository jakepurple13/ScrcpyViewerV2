package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Adb
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Ai
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Appearance
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Help
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Mirroring
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Network
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Privacy
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.RemoteAccess
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Tools
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId.Updates
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsRegistryTest {
    @Test
    fun `categories in spec order`() =
        assertEquals(listOf(Appearance, Mirroring, Adb, RemoteAccess, Network, Ai, Tools, Updates, Privacy, Help), settingsCategories.map { it.id })

    @Test
    fun `entry ids are unique`() {
        val ids = settingsCategories.flatMap { c -> c.entries.map { it.id } }
        assertEquals(ids.distinct(), ids)
    }

    @Test
    fun `common searches find the right setting`() {
        fun hit(q: String) = searchSettings(settingsCategories, q).first().entries.map { it.id }
        assertEquals(listOf("theme"), hit("dark mode"))
        assertEquals(listOf("capture-dir"), hit("folder"))
        assertEquals(listOf("adb-path"), hit("platform-tools"))
        assertEquals(listOf("updates"), hit("github"))
        assertEquals(listOf("welcome-guide"), hit("wifi"))
        assertEquals(listOf("ai-skill", "agent-access"), hit("gemini"))
        assertEquals(listOf("agent-access"), hit("mcp"))
        assertEquals(listOf("launch-quit-animation"), hit("animation"))
        assertEquals(listOf("launch-quit-animation"), hit("startup"))
        assertEquals(listOf("animate-mirror"), hit("zoom"))
        assertEquals(listOf("tray-icon"), hit("menu bar"))
        assertEquals(listOf("tray-icon"), hit("system tray"))
    }

    @Test
    fun `network capture rows are searchable`() {
        val entries = settingsCategories.single { it.id == Network }.entries
        assertEquals(listOf("block-quic", "emulator-host-access"), entries.map { it.id })
        assertEquals("Block QUIC", entries[0].title)
        assertEquals("Apps fall back to HTTPS, which Scrcpy Vwr can read.", entries[0].description)
        assertEquals("Let emulator apps reach this computer", entries[1].title)
        fun hit(q: String) = searchSettings(settingsCategories, q).first().entries.map { it.id }
        assertEquals(listOf("block-quic"), hit("http/3"))
        assertEquals(listOf("emulator-host-access"), hit("10.0.2.2"))
        assertEquals(listOf("emulator-host-access"), hit("localhost"))
    }

    @Test
    fun `about and licences are found from Help`() {
        fun help(q: String) = searchSettings(settingsCategories, q).single { it.category.id == Help }.entries.map { it.id }
        assertEquals(listOf("welcome-guide", "about", "licenses"), settingsCategories.single { it.id == Help }.entries.map { it.id })
        assertEquals(listOf("about"), help("about"))
        assertEquals(listOf("about"), help("version"))
        for (q in listOf("license", "licence", "oss", "attribution", "open source")) assertEquals(listOf("licenses"), help(q), q)
        assertEquals(listOf("about", "licenses"), help("ffmpeg"))
    }

    @Test
    fun `after a screenshot row follows the capture folder row as a segmented choice`() {
        val entries = settingsCategories.flatMap { it.entries }
        val i = entries.indexOfFirst { it.id == "capture-dir" }
        val entry = entries[i + 1]
        assertEquals("after-screenshot", entry.id)
        assertEquals("After a screenshot", entry.title)
        assertEquals(listOf("Show thumbnail", "Copy", "Open editor"), com.programmersbox.scrcpyviewer.state.AfterScreenshot.entries.map { it.label })
        assertEquals(listOf("after-screenshot"), searchSettings(settingsCategories, "thumbnail").first().entries.map { it.id })
        assertEquals(listOf("after-screenshot"), searchSettings(settingsCategories, "markup").first().entries.map { it.id })
    }

    @Test
    fun `launch quit animation is the last appearance entry`() {
        val entry = settingsCategories.first { it.id == Appearance }.entries.last()
        assertEquals("launch-quit-animation", entry.id)
        assertEquals("Launch & quit animation", entry.title)
        assertEquals("Plays when Scrcpy Vwr opens and quits.", entry.description)
        // Preview tiles below the title, like the Style picker.
        assertEquals(EntryLayout.Block, entry.layout)
    }

    @Test
    fun `tray icon row is named for the platform`() {
        assertEquals("Show icon in menu bar", trayIconSettingTitle(isMac = true))
        assertEquals("Show icon in system tray", trayIconSettingTitle(isMac = false))
        val entry = settingsCategories.first { it.id == Appearance }.entries.single { it.id == "tray-icon" }
        assertEquals(trayIconSettingTitle(), entry.title)
    }
}
