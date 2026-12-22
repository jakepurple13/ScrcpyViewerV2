package com.programmersbox.scrcpyviewer.state

import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.devices.info.DetailTab
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.CustomNeon
import com.programmersbox.scrcpyviewer.ui.theme.CustomPalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.DEFAULT_GLASS_OPACITY
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

@Serializable
data class Settings(
    val themeMode: ThemeMode = ThemeMode.System,
    val adbPathOverride: String? = null,
    /** Resolved when absent from the file: `~/Movies/ScrcpyViewer` on macOS, `~/Videos/ScrcpyViewer` elsewhere. */
    val captureDir: String = defaultCaptureDir(),
    /** Retired ("Use system title bar"): still parsed so older files load, but nothing reads it. */
    val useSystemTitleBar: Boolean? = null,
    /** False until the first-run guide is finished or skipped. True when absent, so upgrades from older files skip it. */
    val onboardingSeen: Boolean = true,
    /** False until the Actions intro is finished or closed. False when absent, so existing users see it once. */
    val actionsIntroSeen: Boolean = false,
    /** The mirror window's quick actions sheet width (dp) on the Actions tab; new mirror windows open at it. */
    val quickActionsWidth: Int = 280,
    /** The sheet's width (dp) on the Shell tab. */
    val shellWidth: Int = 400,
    /** The sheet's width (dp) on the Apps tab. */
    val appsWidth: Int = 480,
    /** The sheet's width (dp) on the Files tab. */
    val filesWidth: Int = 440,
    /** The sheet's width (dp) on the Logcat tab. */
    val logcatWidth: Int = 560,
    /** The sheet's width (dp) on the Links tab. */
    val linksWidth: Int = 400,
    /** The sheet's width (dp) on the Data tab. */
    val databaseWidth: Int = 620,
    /** The sheet's width (dp) on the Network tab. */
    val networkWidth: Int = 560,
    /** The mirror sheet's Inspect tab width, in dp. */
    val inspectWidth: Int = 440,
    val macrosWidth: Int = 400,
    /** The Network tab's "Start watching when I open this tab" switch. Off by default: nothing captures unasked. */
    val autoStartNetwork: Boolean = false,
    /** Network capture's "Block QUIC": apps fall back to HTTPS, which can be read. Applies from the next Start. */
    val blockQuic: Boolean = true,
    /** Live layout's "Turn off when this phone disconnects", sent to the companion with each connection. On by default. */
    val liveLayoutOffOnDisconnect: Boolean = true,
    /** Phones (adb serials) whose live layout hint in Inspect was dismissed, with either button; it never shows again. */
    val liveLayoutHintDismissed: Set<String> = emptySet(),
    /** "Let emulator apps reach this computer": 10.0.2.2 reaches loopback on emulators. Off by default. */
    val emulatorHostAccess: Boolean = false,
    /** How the Files tab sorts a folder: "name", "size" or "mtime". A string so an unknown value never corrupts the file. */
    val filesSort: String = "name",
    /** Whether the Files tab sorts descending. */
    val filesSortDescending: Boolean = false,
    /** Whether the Files tab lists hidden (dot) files. */
    val filesShowHidden: Boolean = false,
    /** Whether the Files tab's crumbs show the real path ("/ › sdcard › DCIM") instead of "Device › Internal storage". */
    val filesRealPaths: Boolean = false,
    /** Folders the user picked to install the AI skill into (absolute paths, no duplicates). */
    val aiSkillFolders: List<String> = emptyList(),
    /** Whether the Devices screen shows the full options pane instead of the simple one (preset, Mirror, Wi-Fi). */
    val advancedDeviceOptions: Boolean = false,
    /** The Devices screen's detail tab, a [DetailTab] name; unknown or missing names fall back to Options. */
    val deviceDetailTab: String = DetailTab.Options.name,
    /** A [ThemePalette] name; unknown or missing names fall back to Teal. A string so a removed palette never corrupts the file. */
    val themePalette: String = ThemePalette.Teal.name,
    /** Black backgrounds in dark mode. */
    val pureBlack: Boolean = false,
    /** The Custom palette's sliders, kept when another palette is chosen. */
    val customPalette: CustomPalette = CustomPalette(),
    /** The Neon switch: neon colors and glow for any palette. */
    val neon: Boolean = false,
    /** The Custom neon palette's sliders, kept when another palette is chosen. */
    val customNeon: CustomNeon = CustomNeon(),
    /** A [ThemeStyle] name; unknown or missing names fall back to Material. */
    val themeStyle: String = ThemeStyle.Material.name,
    /** The skin Custom draws, a skin id (`builtin:equalizer` or a file name in the skins folder); null until picked. */
    val customSkin: String? = null,
    /** Retro 95 follows the palette instead of the classic gray and navy. */
    val retroPalette: Boolean = false,
    /** Glass shows the blurred desktop behind windows (macOS). */
    val desktopBlur: Boolean = true,
    /** Glass panes' opacity, 0..1. */
    val glassOpacity: Float = DEFAULT_GLASS_OPACITY,
    /** Mirror windows grow out of the Mirror button and the device screen switches on with the first frame. */
    val animateMirrorWindows: Boolean = true,
    /** A [LaunchQuitAnimation] name; unknown or missing names fall back to IconUnfold. */
    val launchQuitAnimation: String = LaunchQuitAnimation.IconUnfold.name,
    /** An [AfterScreenshot] name; unknown or missing names fall back to Thumbnail. */
    val afterScreenshot: String = AfterScreenshot.Thumbnail.name,
    /** A newer release downloads in the background as soon as it is found, then waits for a restart. */
    val autoDownloadUpdates: Boolean = false,
    /** The menu bar (macOS) / system tray (Windows, Linux) icon listing the devices. */
    val showTrayIcon: Boolean = true,
    /** The Android SDK folder chosen in the Emulators section; null looks in ANDROID_HOME, ANDROID_SDK_ROOT, the default. */
    val androidSdkPath: String? = null,
    /** Whether the Devices screen's Emulators section is unfolded. */
    val emulatorsExpanded: Boolean = true,
    /** Per-AVD launcher options, keyed by AVD id. */
    val emulatorPrefs: Map<String, EmulatorPrefs> = emptyMap(),
    /** Share anonymous usage statistics. Off until the user turns it on. */
    val usageStats: Boolean = false,
    /** Send anonymous crash reports. On by default. */
    val crashReports: Boolean = true,
    /** False until the privacy page (onboarding or the standalone dialog) has been shown. */
    val privacyPromptSeen: Boolean = false,
    /** Bug report files opened last (absolute paths), newest first, at most 10. */
    val recentBugReports: List<String> = emptyList(),
    /** Trace files the user opened from elsewhere (absolute paths), newest first. */
    val openedTraces: List<String> = emptyList(),
    /** Display names the user gave traces, keyed by the trace's settings key. */
    val traceNames: Map<String, String> = emptyMap(),
    /**
     * The phone-side `perfetto` pid of each trace recording the app started, by serial, until its phone is cleaned. A
     * pid left here (the app quit or the phone went away mid-trace) is stopped when that phone is next cleaned.
     */
    val tracePids: Map<String, Int> = emptyMap(),
    /** The record dialog's choices when Record was last pressed: preset, sources, app, length, buffer. */
    val lastTraceRecord: TraceRecordOptions? = null,
    /** The AI agent (MCP server) settings; defaults when absent from older files. */
    val agent: AgentSettings = AgentSettings(),
    /** Settings › Repro. */
    val repro: ReproSettings = ReproSettings(),
    /** Soft wrap for log lines: shared by the live Logcat tab, a bug report's Logcat and its Kernel log. */
    val logcatWrap: Boolean = false,
    /** Run on many runs on one phone after another instead of all at once. */
    val runManyOneByOne: Boolean = false,
)

/** One AVD's launcher options. [lastBootMillis] is how long its last successful boot took (the progress estimate). */
@Serializable
data class EmulatorPrefs(
    val mirrorWhenReady: Boolean = false,
    val showWindow: Boolean = false,
    val lastBootMillis: Long? = null,
)

/** Everything the theme reads from [Settings]. */
val Settings.appTheme: AppTheme
    get() = AppTheme(
        themeMode, ThemePalette.fromName(themePalette), pureBlack, customPalette, neon, customNeon,
        ThemeStyle.fromName(themeStyle), retroPalette, desktopBlur, glassOpacity,
    )

internal fun defaultCaptureDir(): String {
    val home = Paths.get(System.getProperty("user.home"))
    return home.resolve(if (Os.isMac) "Movies" else "Videos").resolve("ScrcpyViewer").toString()
}

/** App settings persisted to [file] (`settings.json`); defaults when the file is missing or corrupt. */
class AppSettings(file: Path) {
    // Owner-only: it holds the AI access key.
    private val store = JsonFile(file, Settings.serializer(), ownerOnly = true) { Settings() }
    private val lock = Any()

    /** True when `settings.json` did not exist when this was created: the app's first launch on this machine. */
    val firstLaunch: Boolean = !Files.exists(file)

    // No file yet means a first launch: show the guide. Not persisted until the guide closes.
    private val _settings = MutableStateFlow(
        store.load().let { l -> l.copy(agent = l.agent.normalized()) }.let { if (!firstLaunch) it else it.copy(onboardingSeen = false) },
    )

    val settings: StateFlow<Settings> get() = _settings

    /** Non-null when the file on disk could not be read or backed up; saving is then disabled. */
    val persistenceError: StateFlow<String?> get() = store.error

    fun update(transform: (Settings) -> Settings) = synchronized(lock) {
        _settings.value = transform(_settings.value)
        store.save(_settings.value)
    }

    fun addAiSkillFolder(path: String) = update { s ->
        if (path in s.aiSkillFolders) s else s.copy(aiSkillFolders = s.aiSkillFolders + path)
    }
}
