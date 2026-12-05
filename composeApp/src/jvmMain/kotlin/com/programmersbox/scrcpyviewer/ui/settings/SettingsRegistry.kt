package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.actions.SkillTarget
import com.programmersbox.scrcpyviewer.ui.theme.CustomNeon
import com.programmersbox.scrcpyviewer.ui.theme.CustomPalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import com.programmersbox.scrcpyviewer.ui.update.AutoDownloadSwitch
import com.programmersbox.scrcpyviewer.ui.update.UpdatesContent
import com.programmersbox.scrcpyviewer.ui.update.autoDownloadToggle

enum class SettingsCategoryId { Appearance, Mirroring, Adb, RemoteAccess, Network, Ai, Tools, Updates, Privacy, Help }

/** [Inline] puts the control right of the text; [Block] puts it full-width below. */
enum class EntryLayout { Inline, Block }

/** Everything an entry's control can read or call. */
class SettingsBindings(
    val state: SettingsUiState,
    val updates: UpdateUiState,
    val actions: SettingsActions,
)

/** All Settings callbacks; every one defaults to a no-op so tests and previews pass only what they need. */
class SettingsActions(
    val onTheme: (ThemeMode) -> Unit = {},
    val onPalette: (ThemePalette) -> Unit = {},
    val onPureBlack: (Boolean) -> Unit = {},
    val onCustomPalette: (CustomPalette) -> Unit = {},
    val onNeon: (Boolean) -> Unit = {},
    val onCustomNeon: (CustomNeon) -> Unit = {},
    val onStyle: (ThemeStyle) -> Unit = {},
    val onRetroPalette: (Boolean) -> Unit = {},
    val onDesktopBlur: (Boolean) -> Unit = {},
    val onGlassOpacity: (Float) -> Unit = {},
    val onDefaultPreset: (String?) -> Unit = {},
    val onAnimateMirrorWindows: (Boolean) -> Unit = {},
    val onShowTrayIcon: (Boolean) -> Unit = {},
    val onLaunchQuitAnimation: (com.programmersbox.scrcpyviewer.state.LaunchQuitAnimation) -> Unit = {},
    val onUseBundledAdb: () -> Unit = {},
    val onUseCustomAdb: (String) -> Unit = {},
    val onBrowseAdb: () -> Unit = {},
    val onBrowseCaptureDir: () -> Unit = {},
    val onAfterScreenshot: (com.programmersbox.scrcpyviewer.state.AfterScreenshot) -> Unit = {},
    val onShowOnboarding: () -> Unit = {},
    val onShowAbout: () -> Unit = {},
    val onShowLicenses: () -> Unit = {},
    val onCheckUpdates: () -> Unit = {},
    val onUpdate: () -> Unit = {},
    val onCancelUpdate: () -> Unit = {},
    val onRestartToUpdate: () -> Unit = {},
    val onAutoDownloadUpdates: (Boolean) -> Unit = {},
    val onOpenAiSkill: () -> Unit = {},
    val onInstallAiSkill: (List<SkillTarget>) -> Unit = {},
    val onChooseAiSkillFolder: () -> Unit = {},
    val onDismissAiInstall: () -> Unit = {},
    val onBlockQuic: (Boolean) -> Unit = {},
    val onEmulatorHostAccess: (Boolean) -> Unit = {},
    val onUsageStats: (Boolean) -> Unit = {},
    val onCrashReports: (Boolean) -> Unit = {},
    val onResetInstallId: () -> Unit = {},
    val onAgentEnabled: (Boolean) -> Unit = {},
    val onAgentChangeMode: (com.programmersbox.scrcpyviewer.agent.ChangeMode) -> Unit = {},
    val onAgentSessionMode: (com.programmersbox.scrcpyviewer.agent.SessionMode) -> Unit = {},
    val onAgentSwitch: (com.programmersbox.scrcpyviewer.agent.AgentSwitch, Boolean) -> Unit = { _, _ -> },
    val onAgentGroup: (com.programmersbox.scrcpyviewer.agent.AgentGroup, Boolean) -> Unit = { _, _ -> },
    val onAgentNotifyControl: (Boolean) -> Unit = {},
    val onAgentHideSecrets: (Boolean) -> Unit = {},
    val onAgentAddSecretName: (String) -> Unit = {},
    val onAgentRemoveSecretName: (String) -> Unit = {},
    val onAgentBodyLimit: (Int) -> Unit = {},
    val onAgentPort: (Int) -> Unit = {},
    val onAgentPortFallback: (Boolean) -> Unit = {},
    val onAgentNewKey: () -> Unit = {},
    val onAgentDisconnectAll: () -> Unit = {},
    /** Opens the Add to an AI tool picker. */
    val onAgentOpenAddTools: () -> Unit = {},
    val onAgentAddToTools: (List<AiTool>) -> Unit = {},
    val onAgentUpdateTool: (AiTool) -> Unit = {},
    val onAgentRemoveFromTool: (AiTool) -> Unit = {},
    val onAgentDismissAdd: () -> Unit = {},
    val onToolsDownload: () -> Unit = {},
    val onToolsCancel: () -> Unit = {},
    val onToolsRemove: () -> Unit = {},
    /** Saves the relay; the bridge rebinds and linked devices get it. Called only after a custom relay's check passed. */
    val onRemoteRelay: (com.programmersbox.scrcpyviewer.remote.RelayConfig) -> Unit = {},
    /** Probes a custom relay before it is saved. */
    val onCheckRelay: suspend (String) -> com.programmersbox.scrcpyviewer.remote.RelayCheckResult = {
        com.programmersbox.scrcpyviewer.remote.RelayCheckResult.Unreachable("No relay check")
    },
    /** Dials a parked or turned-off linked device once (by hardware serial); false when nothing dialed. */
    val onRemoteConnect: (String) -> Boolean = { false },
    /** Parks a linked device until Connect; the snackbar text. */
    val onRemoteDisconnect: suspend (String) -> String = { "" },
    /** Renames a linked device; the name is trimmed and never blank. */
    val onRemoteRename: (String, String) -> Unit = { _, _ -> },
    /** Removes a linked device, telling it to forget this computer when it is reachable; the snackbar text. */
    val onRemoteRemove: suspend (String) -> String = { "" },
    val onCompanionDownload: (com.programmersbox.scrcpyviewer.capture.CompanionEdition) -> Unit = {},
    /** Shows the installed trace processor in the file manager. */
    val onToolsReveal: (java.nio.file.Path) -> Unit = {},
    val onSelectCategory: (SettingsCategoryId) -> Unit = {},
    val onQuery: (String) -> Unit = {},
)

/**
 * One setting. [keywords] are searched but never shown; [notes] are conditional hints shown under the description;
 * [rowModifier] makes the whole row act as the control (e.g. a switch row toggled by clicking its label). [content] gets
 * the [ControlSize] its Inline row has room for (segmented controls follow it; others ignore it); an Inline row also
 * composes it in hidden probes, so it must have no side effects. [below] shows full width under the row (outside
 * [rowModifier]), for settings that unfold more settings; it pads itself.
 */
class SettingEntry(
    val id: String,
    val title: String,
    val description: String? = null,
    val keywords: List<String> = emptyList(),
    val layout: EntryLayout = EntryLayout.Inline,
    val notes: @Composable (SettingsBindings) -> Unit = {},
    val rowModifier: @Composable (SettingsBindings) -> Modifier = { Modifier },
    val content: @Composable (SettingsBindings, ControlSize) -> Unit = { _, _ -> },
    val below: @Composable (SettingsBindings) -> Unit = {},
)

/** A category of the list: its [icon] leads its row. [header] shows between the page title and the rows. */
class SettingsCategory(
    val id: SettingsCategoryId,
    val title: String,
    val icon: ImageVector,
    val entries: List<SettingEntry>,
    val header: @Composable (SettingsBindings) -> Unit = {},
)

/** macOS calls it the menu bar; Windows and Linux the system tray. */
internal fun trayIconSettingTitle(isMac: Boolean = Os.isMac): String =
    if (isMac) "Show icon in menu bar" else "Show icon in system tray"

/** Every Settings category and setting. The list pane, the detail pane and search all read this. */
val settingsCategories: List<SettingsCategory> = listOf(
    SettingsCategory(
        SettingsCategoryId.Appearance, "Appearance", Icons.Outlined.Palette,
        listOf(
            SettingEntry(
                "theme", "Theme", "Light, dark, or follow the system.",
                keywords = listOf("dark mode", "light", "color", "colour"),
                content = { b, size -> ThemeControl(b, size) },
            ),
            SettingEntry(
                "style", "Style", "How panes, buttons and switches are drawn. Works with any palette.",
                keywords = listOf("style", "glass", "glassmorphism", "frosted", "blur", "soft", "neumorphism", "retro", "windows 95", "win95", "classic"),
                layout = EntryLayout.Block,
                content = { b, _ -> StyleControl(b) },
            ),
            SettingEntry(
                "pure-black", "Pure black", "Black backgrounds with the dark theme. Easier on OLED screens.",
                keywords = listOf("amoled", "oled", "black"),
                notes = { PureBlackNotes(it) },
                rowModifier = { pureBlackToggle(it) },
                content = { b, _ -> PureBlackSwitch(b) },
            ),
            SettingEntry(
                "neon", "Neon", "Vivid colors with a glow on buttons, switches and the mirror frame. Works with any palette.",
                keywords = listOf("neon", "glow", "vivid", "synthwave", "cyberpunk"),
                rowModifier = { neonToggle(it) },
                content = { b, _ -> NeonSwitch(b) },
            ),
            SettingEntry(
                "palette", "Color palette", "Colors used across the app. Custom lets you pick your own.",
                keywords = listOf("color", "colour", "accent", "palette", "custom", "hue"),
                layout = EntryLayout.Block,
                content = { b, _ -> PaletteControl(b) },
            ),
            // Shown on Linux too: ComposeNativeTray 2.1.7 has no way to ask whether the desktop has a tray.
            SettingEntry(
                "tray-icon", trayIconSettingTitle(),
                "Lists your devices. Mirror one, bring its window forward, open Settings or quit from there.",
                keywords = listOf("tray", "system tray", "menu bar", "menubar", "status bar", "notification area", "taskbar", "icon"),
                rowModifier = { trayIconToggle(it) },
                content = { b, _ -> TrayIconSwitch(b) },
            ),
            SettingEntry(
                "launch-quit-animation", "Launch & quit animation", "Plays when Scrcpy Vwr opens and quits.",
                keywords = listOf("animation", "motion", "launch", "startup", "quit", "shutdown", "splash", "open", "close"),
                layout = EntryLayout.Block,
                content = { b, _ -> LaunchQuitAnimationControl(b) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Mirroring, "Mirroring", Icons.Outlined.CastConnected,
        listOf(
            SettingEntry(
                "default-preset", "Default preset", "Applied to a device the first time it is selected.",
                keywords = listOf("preset", "profile", "defaults"),
                content = { b, _ -> DefaultPresetControl(b) },
            ),
            SettingEntry(
                "animate-mirror", "Animate mirror windows",
                "The window grows out of the Mirror button and the screen switches on with the first frame. Plays in reverse on close.",
                keywords = listOf("animation", "motion", "zoom", "transition", "open", "close", "window"),
                rowModifier = { animateMirrorToggle(it) },
                content = { b, _ -> AnimateMirrorSwitch(b) },
            ),
            SettingEntry(
                "capture-dir", "Screenshots and recordings folder", "Where screenshots and screen recordings are saved.",
                keywords = listOf("screenshot", "recording", "capture", "save", "directory", "path"),
                layout = EntryLayout.Block,
                content = { b, _ -> CaptureDirControl(b) },
            ),
            SettingEntry(
                "after-screenshot", "After a screenshot", "What happens once a screenshot is saved.",
                keywords = listOf("screenshot", "thumbnail", "copy", "clipboard", "image", "capture", "preview", "edit", "editor", "markup", "annotate", "draw"),
                content = { b, size -> AfterScreenshotControl(b, size) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Adb, "adb", Icons.Outlined.Terminal,
        listOf(
            SettingEntry(
                "adb-path", "adb executable", "Use the bundled adb or point to your own.",
                keywords = listOf("android debug bridge", "platform-tools", "binary", "path", "custom"),
                layout = EntryLayout.Block,
                content = { b, _ -> AdbPicker(b) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.RemoteAccess, "Remote access", Icons.Outlined.Public,
        listOf(
            SettingEntry(
                LINKED_ENTRY_ID, LINKED_TITLE,
                keywords = listOf("linked", "devices", "phone", "watch", "tablet", "rename", "remove", "forget", "unlink", "connect", "disconnect"),
                layout = EntryLayout.Block,
                content = { b, _ -> LinkedDevicesControl(b) },
            ),
            SettingEntry(
                RELAY_ENTRY_ID, RELAY_TITLE, RELAY_DESCRIPTION,
                keywords = listOf("relay", "iroh", "remote", "custom", "public", "server", "https", "reach", "anywhere"),
                layout = EntryLayout.Block,
                content = { b, _ -> RelayControl(b) },
            ),
        ),
        header = { RemoteAccessHeader() },
    ),
    SettingsCategory(
        SettingsCategoryId.Network, "Network capture", Icons.Outlined.NetworkCheck,
        listOf(
            SettingEntry(
                "block-quic", "Block QUIC", "Apps fall back to HTTPS, which Scrcpy Vwr can read.",
                keywords = listOf("quic", "http/3", "http3", "udp", "https", "fallback", "network", "capture", "proxy"),
                rowModifier = { blockQuicToggle(it) },
                content = { b, _ -> BlockQuicSwitch(b) },
            ),
            SettingEntry(
                "emulator-host-access", "Let emulator apps reach this computer",
                "Emulator apps can open 10.0.2.2 to reach servers on this computer. Turn on only for your own test servers.",
                keywords = listOf("emulator", "10.0.2.2", "localhost", "loopback", "host", "avd", "dev server", "network", "capture"),
                rowModifier = { emulatorHostAccessToggle(it) },
                content = { b, _ -> EmulatorHostAccessSwitch(b) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Ai, "AI", Icons.Outlined.AutoAwesome,
        listOf(
            SettingEntry(
                "ai-skill", "AI skill for custom actions",
                "Teach an AI tool on this computer to write quick actions. They show up here and in the mirror window as soon as the AI makes them.",
                keywords = listOf("claude", "gemini", "codex", "chatgpt", "grok", "skill", "agent", "llm"),
                layout = EntryLayout.Block,
                content = { b, _ -> AiSkillControl(b) },
            ),
            SettingEntry(
                "agent-access", AGENT_ACCESS_TITLE, AGENT_ACCESS_DESCRIPTION,
                keywords = listOf(
                    "mcp", "agent", "claude", "codex", "gemini", "grok", "port", "key", "server", "network", "capture",
                    "access key", "localhost", "127.0.0.1",
                ),
                notes = { AgentStatusLine(it) },
                rowModifier = { agentAccessToggle(it) },
                content = { b, _ -> AgentAccessSwitch(b) },
                below = { AgentAccessDetails(it) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Tools, "Tools", Icons.Outlined.Build,
        listOf(
            SettingEntry(
                TRACE_PROCESSOR_ENTRY_ID, TRACE_PROCESSOR_TITLE, TRACE_PROCESSOR_DESCRIPTION,
                keywords = listOf("perfetto", "trace", "tools", "download", "timeline", "bug report", "bugreport", "sha-256", "remove", "delete"),
                layout = EntryLayout.Block,
                content = { b, _ -> TraceProcessorControl(b) },
            ),
            SettingEntry(
                COMPANION_APK_ENTRY_ID, COMPANION_APK_TITLE, COMPANION_APK_DESCRIPTION,
                keywords = listOf("companion", "apk", "android", "wear", "watch", "phone", "tablet", "download", "install", "sideload", "capture"),
                layout = EntryLayout.Block,
                content = { b, _ -> CompanionDownloadSection(b) },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Updates, "Updates", Icons.Outlined.SystemUpdateAlt,
        listOf(
            SettingEntry(
                "auto-download-updates", "Download updates automatically",
                "New versions download in the background. You choose when to restart.",
                keywords = listOf("auto", "automatic", "background", "update", "download", "install"),
                rowModifier = {
                    autoDownloadToggle(it.updates.canInstall, it.state.settings.autoDownloadUpdates, it.actions.onAutoDownloadUpdates)
                },
                content = { b, _ -> AutoDownloadSwitch(b.updates.canInstall, b.state.settings.autoDownloadUpdates) },
            ),
            SettingEntry(
                "updates", "App updates", "Check for new versions and download them.",
                keywords = listOf("version", "upgrade", "release", "download", "github"),
                layout = EntryLayout.Block,
                content = { b, _ ->
                    UpdatesContent(
                        b.updates, b.actions.onCheckUpdates, b.actions.onUpdate, b.actions.onCancelUpdate,
                        onRestart = b.actions.onRestartToUpdate,
                    )
                },
            ),
        ),
    ),
    SettingsCategory(
        SettingsCategoryId.Privacy, "Privacy", Icons.Outlined.PrivacyTip,
        listOf(
            SettingEntry(
                "privacy-usage", "Share usage statistics", "Which features you use, with no device, file or app names.",
                keywords = listOf("analytics", "telemetry", "statistics", "usage", "privacy", "posthog", "tracking"),
                rowModifier = { privacyToggle(it, it.state.settings.usageStats, it.actions.onUsageStats) },
                content = { b, _ -> PrivacySwitch(b, b.state.settings.usageStats) },
            ),
            SettingEntry(
                "privacy-crash", "Send crash reports", "Error details when the app crashes, with paths and serials removed.",
                keywords = listOf("crash", "error", "exception", "bug", "report", "telemetry", "privacy", "posthog"),
                rowModifier = { privacyToggle(it, it.state.settings.crashReports, it.actions.onCrashReports) },
                content = { b, _ -> PrivacySwitch(b, b.state.settings.crashReports) },
            ),
            SettingEntry(
                "privacy-recent", "See what was sent recently",
                keywords = listOf("events", "history", "log", "analytics", "telemetry", "privacy"),
                layout = EntryLayout.Block,
                content = { b, _ -> RecentEventsControl(b) },
            ),
            SettingEntry(
                "privacy-id", "Anonymous ID",
                keywords = listOf("install id", "identifier", "reset", "anonymous", "analytics", "privacy"),
                notes = { InstallIdText(it) },
                content = { b, _ -> ResetIdButton(b) },
            ),
        ),
        header = { PrivacyBanner(it) },
    ),
    SettingsCategory(
        SettingsCategoryId.Help, "Help", Icons.AutoMirrored.Outlined.HelpOutline,
        listOf(
            SettingEntry(
                "welcome-guide", "Welcome guide", "Setup steps for USB debugging, Wi-Fi and mirroring.",
                keywords = listOf("onboarding", "tutorial", "setup", "usb", "wifi"),
                content = { b, _ -> OutlinedButton(onClick = b.actions.onShowOnboarding) { Text("Show welcome guide") } },
            ),
            SettingEntry(
                "about", "About Scrcpy Vwr", "Version $APP_VERSION · what's inside and where it came from.",
                keywords = listOf("about", "version", "ffmpeg", "scrcpy-server", "java"),
                content = { b, _ -> OutlinedButton(onClick = b.actions.onShowAbout) { Text("About") } },
            ),
            SettingEntry(
                "licenses", "Open-source licenses", "The libraries and tools Scrcpy Vwr is built on, with their licences.",
                keywords = listOf("license", "licence", "oss", "open source", "attribution", "ffmpeg", "third party", "credits"),
                content = { b, _ -> OutlinedButton(onClick = b.actions.onShowLicenses) { Text("View licenses") } },
            ),
        ),
    ),
)
