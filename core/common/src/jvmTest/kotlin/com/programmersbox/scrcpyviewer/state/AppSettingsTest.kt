package com.programmersbox.scrcpyviewer.state

import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.CustomNeon
import com.programmersbox.scrcpyviewer.ui.theme.CustomPalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppSettingsTest {
    private val dir = Files.createTempDirectory("settings")
    private val file = dir.resolve("settings.json")

    @Test
    fun `settings persist and default when file missing or corrupt`() {
        val missing = AppSettings(file).settings.value
        assertEquals(ThemeMode.System, missing.themeMode)
        assertNull(missing.adbPathOverride)
        assertTrue(missing.captureDir.endsWith("ScrcpyViewer"))
        assertEquals(defaultCaptureDir(), missing.captureDir)

        AppSettings(file).update { it.copy(themeMode = ThemeMode.Dark, adbPathOverride = "/opt/adb", captureDir = "/tmp/cap") }
        // Saved on a first launch, before the guide was closed.
        assertEquals(Settings(ThemeMode.Dark, "/opt/adb", "/tmp/cap", onboardingSeen = false), AppSettings(file).settings.value)

        Files.writeString(file, "{garbage")
        assertEquals(Settings(), AppSettings(file).settings.value)
        assertTrue(Files.exists(dir.resolve("settings.json.bak")))
    }

    @Test
    fun `firstLaunch is true only when the file is missing, and privacy defaults apply`() {
        val first = AppSettings(file)
        assertTrue(first.firstLaunch)
        val s = first.settings.value
        assertFalse(s.usageStats)
        assertTrue(s.crashReports)
        assertFalse(s.privacyPromptSeen)
        first.update { it.copy(themeMode = ThemeMode.Dark) }
        assertFalse(AppSettings(file).firstLaunch)
    }

    @Test
    fun `captureDir resolved when absent from file`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        val s = AppSettings(file).settings.value
        assertEquals(ThemeMode.Light, s.themeMode)
        assertEquals(defaultCaptureDir(), s.captureDir)
    }

    @Test
    fun `useSystemTitleBar absent from older file loads as null`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertNull(AppSettings(file).settings.value.useSystemTitleBar)
    }

    @Test
    fun `useSystemTitleBar persists`() {
        AppSettings(file).update { it.copy(useSystemTitleBar = true) }
        assertEquals(true, AppSettings(file).settings.value.useSystemTitleBar)
    }

    @Test
    fun `onboarding shows on first launch and stays seen once closed`() {
        assertFalse(AppSettings(file).settings.value.onboardingSeen)
        AppSettings(file).update { it.copy(onboardingSeen = true) }
        assertTrue(AppSettings(file).settings.value.onboardingSeen)
    }

    @Test
    fun `onboarding absent from older file counts as seen`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertTrue(AppSettings(file).settings.value.onboardingSeen)
    }

    @Test
    fun `actions intro is unseen by default, also for an older file, and persists once seen`() {
        assertFalse(AppSettings(file).settings.value.actionsIntroSeen)
        Files.writeString(file, """{"themeMode":"Light","onboardingSeen":true}""")
        assertFalse(AppSettings(file).settings.value.actionsIntroSeen)
        AppSettings(file).update { it.copy(actionsIntroSeen = true) }
        assertTrue(AppSettings(file).settings.value.actionsIntroSeen)
    }

    @Test
    fun `sheet widths default to 280 and 400, also for an older file, and persist`() {
        assertEquals(280, AppSettings(file).settings.value.quickActionsWidth)
        assertEquals(400, AppSettings(file).settings.value.shellWidth)
        Files.writeString(file, """{"themeMode":"Light","onboardingSeen":true}""")
        val older = AppSettings(file).settings.value
        assertEquals(280, older.quickActionsWidth)
        assertEquals(400, older.shellWidth)
        AppSettings(file).update { it.copy(quickActionsWidth = 520, shellWidth = 640) }
        val saved = AppSettings(file).settings.value
        assertEquals(520, saved.quickActionsWidth)
        assertEquals(640, saved.shellWidth)
    }

    @Test
    fun `files settings default for older files and persist`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        val older = AppSettings(file).settings.value
        assertEquals(440, older.filesWidth)
        assertEquals(560, older.logcatWidth)
        assertEquals(400, older.linksWidth)
        assertEquals("name", older.filesSort)
        assertFalse(older.filesSortDescending)
        assertFalse(older.filesShowHidden)
        AppSettings(file).update { it.copy(filesWidth = 600, filesSort = "size", filesSortDescending = true, filesShowHidden = true) }
        val saved = AppSettings(file).settings.value
        assertEquals(600, saved.filesWidth)
        assertEquals("size", saved.filesSort)
        assertTrue(saved.filesSortDescending)
        assertTrue(saved.filesShowHidden)
    }

    @Test
    fun `aiSkillFolders round trips and dedupes`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertEquals(emptyList(), AppSettings(file).settings.value.aiSkillFolders)
        val settings = AppSettings(file)
        settings.addAiSkillFolder("/a")
        settings.addAiSkillFolder("/b")
        settings.addAiSkillFolder("/a")
        assertEquals(listOf("/a", "/b"), AppSettings(file).settings.value.aiSkillFolders)
    }

    @Test
    fun `theme palette fields default for older files and persist`() {
        Files.writeString(file, """{"themeMode":"Dark"}""")
        val old = AppSettings(file).settings.value
        assertEquals(ThemePalette.Teal, old.appTheme.palette)
        assertFalse(old.pureBlack)
        assertEquals(CustomPalette(), old.customPalette)

        AppSettings(file).update { it.copy(themePalette = "Ember", pureBlack = true, customPalette = CustomPalette(200f, 0.1f, 90f)) }
        val theme = AppSettings(file).settings.value.appTheme
        assertEquals(AppTheme(ThemeMode.Dark, ThemePalette.Ember, true, CustomPalette(200f, 0.1f, 90f)), theme)
    }

    @Test
    fun `neon fields default for older files and persist`() {
        Files.writeString(file, """{"themePalette":"Rose"}""")
        assertEquals(AppTheme(palette = ThemePalette.Rose), AppSettings(file).settings.value.appTheme)
        AppSettings(file).update { it.copy(themePalette = "CustomNeon", neon = true, customNeon = CustomNeon(20f, 200f, 0.4f)) }
        val theme = AppSettings(file).settings.value.appTheme
        assertEquals(ThemePalette.CustomNeon, theme.palette)
        assertTrue(theme.neon)
        assertEquals(CustomNeon(20f, 200f, 0.4f), theme.customNeon)
    }

    @Test
    fun `removed palette name loads as teal without corrupting the file`() {
        Files.writeString(file, """{"themePalette":"Gone"}""")
        assertEquals(ThemePalette.Teal, AppSettings(file).settings.value.appTheme.palette)
        assertFalse(Files.exists(dir.resolve("settings.json.bak")))
    }

    @Test
    fun `style fields default for older files and persist`() {
        Files.writeString(file, """{"themePalette":"Rose"}""")
        val old = AppSettings(file).settings.value.appTheme
        assertEquals(ThemeStyle.Material, old.style)
        assertFalse(old.retroPalette)
        assertTrue(old.desktopBlur)
        assertEquals(0.3f, old.glassOpacity)
        AppSettings(file).update { it.copy(themeStyle = "Retro", retroPalette = true, desktopBlur = false, glassOpacity = 0.7f) }
        val theme = AppSettings(file).settings.value.appTheme
        assertEquals(ThemeStyle.Retro, theme.style)
        assertTrue(theme.retroPalette)
        assertFalse(theme.desktopBlur)
        assertEquals(0.7f, theme.glassOpacity)
    }

    @Test
    fun `unknown style name loads as material`() {
        Files.writeString(file, """{"themeStyle":"Aero"}""")
        assertEquals(ThemeStyle.Material, AppSettings(file).settings.value.appTheme.style)
    }

    @Test
    fun `launch quit animation defaults to icon unfold and falls back on unknown names`() {
        assertEquals(LaunchQuitAnimation.IconUnfold, Settings().launchQuit)
        assertEquals(LaunchQuitAnimation.IconUnfold, LaunchQuitAnimation.fromName("Sparkles"))
        assertEquals(LaunchQuitAnimation.IconUnfold, LaunchQuitAnimation.fromName(null))
        assertEquals(LaunchQuitAnimation.ScreenOn, LaunchQuitAnimation.fromName("ScreenOn"))
        assertEquals(LaunchQuitAnimation.Off, LaunchQuitAnimation.fromName("Off"))
    }

    @Test
    fun `launch quit animation persists`() {
        AppSettings(file).update { it.copy(launchQuitAnimation = LaunchQuitAnimation.ScreenOn.name) }
        assertEquals(LaunchQuitAnimation.ScreenOn, AppSettings(file).settings.value.launchQuit)
    }

    @Test
    fun `launch quit animation absent from older file loads as icon unfold`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertEquals(LaunchQuitAnimation.IconUnfold, AppSettings(file).settings.value.launchQuit)
    }

    @Test
    fun `after screenshot defaults to thumbnail, falls back on unknown names and round trips`() {
        assertEquals(AfterScreenshot.Thumbnail, Settings().afterShot)
        assertEquals(AfterScreenshot.Thumbnail, AfterScreenshot.fromName("Sparkles"))
        assertEquals(AfterScreenshot.Thumbnail, AfterScreenshot.fromName(null))
        assertEquals(AfterScreenshot.Copy, AfterScreenshot.fromName("Copy"))
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertEquals(AfterScreenshot.Thumbnail, AppSettings(file).settings.value.afterShot)
        AppSettings(file).update { it.copy(afterScreenshot = AfterScreenshot.Copy.name) }
        assertEquals(AfterScreenshot.Copy, AppSettings(file).settings.value.afterShot)
        AppSettings(file).update { it.copy(afterScreenshot = AfterScreenshot.OpenEditor.name) }
        assertEquals(AfterScreenshot.OpenEditor, AppSettings(file).settings.value.afterShot)
        assertEquals(AfterScreenshot.OpenEditor, AfterScreenshot.fromName("OpenEditor"))
    }

    @Test
    fun `deviceDetailTab defaults to Options and round-trips`() {
        assertEquals("Options", Settings().deviceDetailTab)
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertEquals("Options", AppSettings(file).settings.value.deviceDetailTab)
        AppSettings(file).update { it.copy(deviceDetailTab = "Info") }
        assertEquals("Info", AppSettings(file).settings.value.deviceDetailTab)
    }

    @Test
    fun `network capture switches default Block QUIC on and emulator host access off, and round-trip`() {
        assertTrue(Settings().blockQuic)
        assertFalse(Settings().emulatorHostAccess)
        Files.writeString(file, """{"themeMode":"Light"}""")
        val old = AppSettings(file).settings.value
        assertTrue(old.blockQuic)
        assertFalse(old.emulatorHostAccess)
        AppSettings(file).update { it.copy(blockQuic = false, emulatorHostAccess = true) }
        val back = AppSettings(file).settings.value
        assertFalse(back.blockQuic)
        assertTrue(back.emulatorHostAccess)
    }

    @Test
    fun `showTrayIcon defaults on, loads on from an older file and round-trips`() {
        assertTrue(Settings().showTrayIcon)
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertTrue(AppSettings(file).settings.value.showTrayIcon)
        AppSettings(file).update { it.copy(showTrayIcon = false) }
        assertFalse(AppSettings(file).settings.value.showTrayIcon)
    }

    @Test
    fun `emulator fields default for older files and round-trip`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        val old = AppSettings(file).settings.value
        assertNull(old.androidSdkPath)
        assertTrue(old.emulatorsExpanded)
        assertEquals(emptyMap(), old.emulatorPrefs)
        assertEquals(EmulatorPrefs(mirrorWhenReady = false, showWindow = false, lastBootMillis = null), EmulatorPrefs())

        val prefs = mapOf(
            "Pixel_9_API_36" to EmulatorPrefs(mirrorWhenReady = true, lastBootMillis = 21_500),
            "Tablet" to EmulatorPrefs(showWindow = true),
        )
        AppSettings(file).update { it.copy(androidSdkPath = "/sdk", emulatorsExpanded = false, emulatorPrefs = prefs) }
        val loaded = AppSettings(file).settings.value
        assertEquals("/sdk", loaded.androidSdkPath)
        assertFalse(loaded.emulatorsExpanded)
        assertEquals(prefs, loaded.emulatorPrefs)
    }

    @Test
    fun `unknown emulator prefs keys are ignored`() {
        Files.writeString(
            file,
            """{"emulatorPrefs":{"Pixel":{"mirrorWhenReady":true,"wipeAsked":true}},"emulatorFuture":1}""",
        )
        val s = AppSettings(file).settings.value
        assertEquals(mapOf("Pixel" to EmulatorPrefs(mirrorWhenReady = true)), s.emulatorPrefs)
        assertFalse(Files.exists(dir.resolve("settings.json.bak")))
    }

    @Test
    fun `oldSettingsFileLoadsPublic`() {
        Files.writeString(file, """{"themeMode":"Light"}""")
        assertEquals(RelayConfig.Public, AppSettings(file).settings.value.remoteRelay)
    }

    @Test
    fun `custom relay persists`() {
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        AppSettings(file).update { it.copy(remoteRelay = custom) }
        assertEquals(custom, AppSettings(file).settings.value.remoteRelay)
    }

    @Test
    fun `debugBuildIgnoresCustomRelay`() {
        val custom = Settings(remoteRelay = RelayConfig.Custom(listOf("https://relay.example.com")))
        assertEquals(RelayConfig.Public, desktopRelay(custom, debugBuild = true))
        assertEquals(custom.remoteRelay, desktopRelay(custom, debugBuild = false))
        assertEquals(RelayConfig.Public, desktopRelay(Settings(), debugBuild = false))
    }
}
