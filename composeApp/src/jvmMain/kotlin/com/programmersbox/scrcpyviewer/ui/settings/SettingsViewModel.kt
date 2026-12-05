package com.programmersbox.scrcpyviewer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.actions.AiTool
import com.programmersbox.scrcpyviewer.agent.AccessKey
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolBuild
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.agent.ActivityEvent
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentGroup
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.SessionMode
import com.programmersbox.scrcpyviewer.agent.withGroup
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.BODY_LIMITS_KB
import com.programmersbox.scrcpyviewer.agent.SecretMask
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.agent.agentServerUrl
import com.programmersbox.scrcpyviewer.agent.validPort
import com.programmersbox.scrcpyviewer.actions.SkillStatus
import com.programmersbox.scrcpyviewer.actions.SkillTarget
import com.programmersbox.scrcpyviewer.adb.DeviceTracker
import com.programmersbox.scrcpyviewer.di.AdbClientFactory
import com.programmersbox.scrcpyviewer.presets.Preset
import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.remote.RelayCheck
import com.programmersbox.scrcpyviewer.remote.RelayCheckResult
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.RemoteDevices
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.telemetry.RecentEvent
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.tools.BundledTools
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import com.programmersbox.scrcpyviewer.ui.theme.CustomNeon
import com.programmersbox.scrcpyviewer.ui.theme.CustomPalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import com.programmersbox.scrcpyviewer.capture.ApkSaveState
import com.programmersbox.scrcpyviewer.capture.CompanionApkSaver
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Singleton

const val UNKNOWN_VERSION = "Unknown"

/** One place the AI skill can go, whether the tool looks installed, and how current its copy of the skill is. */
data class AiSkillRow(val target: SkillTarget, val found: Boolean, val status: SkillStatus)

data class SettingsUiState(
    val settings: Settings = Settings(),
    val presets: List<Preset> = emptyList(),
    val defaultPresetId: String? = null,
    /** Version of the bundled adb; null while it is being read. */
    val bundledAdbVersion: String? = null,
    /** Version of the custom adb ([Settings.adbPathOverride]); null while being read or when there is none. */
    val customAdbVersion: String? = null,
    /** Why the last chosen custom adb path was rejected; the path is not saved. */
    val adbPathError: String? = null,
    val persistenceError: String? = null,
    val aiSkill: List<AiSkillRow> = emptyList(),
    /** Label to error (null = installed) per target of the last install; non-null shows the Done dialog. */
    val aiInstallResult: List<Pair<String, String?>>? = null,
    /** False in a build without an analytics key: the Privacy switches are disabled under a banner. */
    val telemetryEnabled: Boolean = true,
    /** What telemetry recorded or blocked lately, newest first. */
    val recent: List<RecentEvent> = emptyList(),
    /** The anonymous install ID; empty while it is being read, and in a build without a key. */
    val installId: String = "",
    /** The agent server: its state, who is connected, what agents did, and the Connect a tool rows. */
    val agent: AgentUiState = AgentUiState(),
    /** The downloaded tools Settings › Tools manages. */
    val tools: ToolsUiState = ToolsUiState(),
    /** The companion APK download cards of Settings › Tools. */
    val companion: CompanionUiState = CompanionUiState(),
    /** Settings › Remote access. */
    val remote: RemoteSettingsUiState = RemoteSettingsUiState(),
)

/** Each companion edition's save, and whether this build includes its APK. */
data class CompanionUiState(
    val phone: ApkSaveState = ApkSaveState.Idle,
    val wear: ApkSaveState = ApkSaveState.Idle,
    val phoneAvailable: Boolean = true,
    val wearAvailable: Boolean = true,
) {
    fun save(edition: CompanionEdition): ApkSaveState = if (edition == CompanionEdition.PhoneTablet) phone else wear

    fun available(edition: CompanionEdition): Boolean = if (edition == CompanionEdition.PhoneTablet) phoneAvailable else wearAvailable

    fun with(edition: CompanionEdition, state: ApkSaveState): CompanionUiState =
        if (edition == CompanionEdition.PhoneTablet) copy(phone = state) else copy(wear = state)
}

/**
 * The Perfetto trace processor as Settings › Tools shows it. [scanned] is false until the first look at the disk is
 * done; [build] is null on a computer Perfetto ships no build for.
 */
data class ToolsUiState(
    val trace: ToolState = ToolState.NotDownloaded,
    val scanned: Boolean = true,
    val build: ToolBuild? = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64),
)

/** One AI tool of Connect a tool and whether its settings point at this app. */
/** [found]: the tool's folder is on this computer (Add starts checked). */
data class AgentToolRow(val tool: AiTool, val status: AgentConfigStatus, val found: Boolean = false)

/** One tool's line after Add or Update: [error] when it failed, else an optional [note]. */
data class AgentAddLine(val label: String, val error: String? = null, val note: String? = null)

/** What Settings › AI shows of the agent server; its settings are in [Settings.agent]. */
data class AgentUiState(
    val server: ServerState = ServerState.Off,
    val sessions: List<AgentSession> = emptyList(),
    /** Newest last, as [AgentActivity] keeps them. */
    val activity: List<ActivityEvent> = emptyList(),
    val tools: List<AgentToolRow> = AiTool.entries.map { AgentToolRow(it, AgentConfigStatus.NotAdded) },
    /** What Copy settings copies; holds the key. Empty while there is no key. */
    val snippet: String = "",
    /** One line per tool of the last Add or Update; non-null shows the result dialog. */
    val addResult: List<AgentAddLine>? = null,
) {
    /** Never includes [snippet], which holds the access key. */
    override fun toString(): String =
        "AgentUiState(server=$server, sessions=$sessions, activity=${activity.size} lines, tools=$tools, " +
            "snippet=${if (snippet.isEmpty()) "\"\"" else "***"}, addResult=$addResult)"
}

/** Activity (and session stamps) reach Settings at most this often: a client looping on a wrong key can't redraw it per call. */
internal const val ACTIVITY_UPDATE_MS = 250L

/** [this] with its first value at once, then the latest at most every [ms]. */
internal fun <T> Flow<T>.throttleLatest(ms: Long): Flow<T> = conflate().transform {
    emit(it)
    delay(ms)
}

/** The text field's error for a typed port, or null when [text] is a port agents may use. */
fun agentPortError(text: String): String? =
    if (text.trim().toIntOrNull()?.let(::validPort) == true) null else "Use a port from 1024 to 65535"

/** A secret name the user typed, cleaned (`?token` → `token`), or null when it can't be one. */
fun cleanSecretName(raw: String): String? =
    raw.trim().removePrefix("?").trim().takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) && it.length <= 64 }

/** Error text when [path] cannot be used as the adb executable, else null. */
fun validateAdbPath(path: Path): String? = when {
    !Files.exists(path) -> "File not found: $path"
    !Files.isRegularFile(path) -> "Not a file: $path"
    !Files.isExecutable(path) -> "Not executable: $path"
    else -> null
}

/** "1.0.41 (35.0.2)" from `adb version` output; null when it has no recognizable version line. */
fun parseAdbVersion(output: String): String? {
    val lines = output.lines()
    val protocol = lines.firstNotNullOfOrNull { Regex("""Android Debug Bridge version (\S+)""").find(it)?.groupValues?.get(1) } ?: return null
    val build = lines.firstNotNullOfOrNull { Regex("""^Version (\d+(?:\.\d+)*)""").find(it.trim())?.groupValues?.get(1) }
    return if (build != null) "$protocol ($build)" else protocol
}

/** The adb side of the Settings screen. */
interface SettingsAdb {
    /** The bundled adb executable; may throw. */
    fun bundledAdb(): Path

    /** The parsed version of the adb at [path]; null on failure. */
    suspend fun version(path: Path): String?

    /** Called when the effective adb path changes. */
    fun restartTracker()
}

@Singleton
class AppSettingsAdb(
    private val tools: BundledTools,
    private val adbClientFactory: AdbClientFactory,
    private val tracker: DeviceTracker,
) : SettingsAdb {
    override fun bundledAdb(): Path = tools.adbExecutable()

    override suspend fun version(path: Path): String? {
        val result = adbClientFactory.create { path }.exec("version")
        return if (result.exitCode == 0) parseAdbVersion(result.stdout) else null
    }

    override fun restartTracker() = tracker.restart()
}

@KoinViewModel
class SettingsViewModel(
    private val appSettings: AppSettings,
    private val presets: PresetStore,
    private val adb: SettingsAdb,
    private val aiSkill: AiSkillInstaller,
    // Required (no default): the Koin compiler plugin does not inject a parameter that has one.
    private val telemetry: Telemetry,
    private val agent: AgentAccess,
    private val traceTool: TraceTool,
    private val companionSaver: CompanionApkSaver,
    private val remoteDevices: RemoteDevices,
    scope: CoroutineScope = defaultViewModelScope(),
    // Defaults, not injected (see above): the real check and this build's flag.
    private val relayCheck: RelayCheck = RelayCheck(),
    debugBuild: Boolean = BuildInfo.DEBUG_BUILD.toBoolean(),
) : ViewModel(scope) {
    private val remote = RemoteSettingsUiState(debugBuild = debugBuild)

    private val agentTools = MutableStateFlow(AiTool.entries.map { AgentToolRow(it, AgentConfigStatus.NotAdded) })
    private val agentSnippet = MutableStateFlow("")
    private val agentAddResult = MutableStateFlow<List<AgentAddLine>?>(null)

    /** One config edit at a time: an Add and a Remove on the same file mustn't overlap. */
    private val agentConfigLock = Mutex()

    private val agentState: Flow<AgentUiState> = combine(
        // Sessions too: every call stamps its session's last call.
        agent.state, agent.sessions.throttleLatest(ACTIVITY_UPDATE_MS), agent.activity.throttleLatest(ACTIVITY_UPDATE_MS),
        agentTools, agentSnippet,
    ) { server, sessions, activity, tools, snippet ->
        AgentUiState(server, sessions, activity, tools, snippet)
    }.combine(agentAddResult) { s, r -> s.copy(addResult = r) }
    private val bundledVersion = MutableStateFlow<String?>(null)
    private val customVersion = MutableStateFlow<String?>(null)
    private val adbError = MutableStateFlow<String?>(null)
    private val aiRows = MutableStateFlow<List<AiSkillRow>>(emptyList())
    private val aiResult = MutableStateFlow<List<Pair<String, String?>>?>(null)
    private val installId = MutableStateFlow("")
    private val companionSaves = MutableStateFlow(
        CompanionUiState(phoneAvailable = companionSaver.available(CompanionEdition.PhoneTablet), wearAvailable = companionSaver.available(CompanionEdition.Wear)),
    )

    val state: StateFlow<SettingsUiState> = combine(
        appSettings.settings, presets.presets, presets.defaultPresetId, bundledVersion, customVersion,
    ) { settings, list, defaultId, bundled, custom ->
        SettingsUiState(settings, list, defaultId, bundled, if (settings.adbPathOverride != null) custom else null, remote = remote)
    }.combine(adbError) { s, e -> s.copy(adbPathError = e) }
        .combine(appSettings.persistenceError) { s, e -> s.copy(persistenceError = e) }
        .combine(aiRows) { s, rows -> s.copy(aiSkill = rows) }
        .combine(aiResult) { s, r -> s.copy(aiInstallResult = r) }
        .combine(telemetry.recent) { s, r -> s.copy(telemetryEnabled = telemetry.enabled, recent = r) }
        .combine(installId) { s, id -> s.copy(installId = id) }
        .combine(agentState) { s, a -> s.copy(agent = a) }
        .combine(combine(traceTool.state, traceTool.scanned) { t, scanned -> ToolsUiState(t, scanned, traceTool.build) }) { s, t -> s.copy(tools = t) }
        .combine(companionSaves) { s, c -> s.copy(companion = c) }
        .combine(remoteDevices.linkedDevices) { s, l -> s.copy(remote = s.remote.copy(linked = l)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState(telemetryEnabled = telemetry.enabled, remote = remote))

    init {
        viewModelScope.launch { bundledVersion.value = versionOf { adb.bundledAdb() } }
        appSettings.settings.value.adbPathOverride?.let(::loadCustomVersion)
        viewModelScope.launch { refreshAiSkill() }
        // The ID is read from (or, the first time, written to) a file: not on the UI thread.
        viewModelScope.launch { installId.value = withContext(Dispatchers.IO) { telemetry.installId() } }
        // Connect a tool compares each tool's settings with the address agents reach now (the fallback port while
        // listening on one) and the key.
        viewModelScope.launch {
            combine(appSettings.settings.map { it.agent.port to it.agent.key }, agent.state) { (port, key), server ->
                ((server as? ServerState.Listening)?.port ?: port) to key
            }.distinctUntilChanged().collect { (port, key) -> refreshAgentTools(port, key) }
        }
    }

    /** The tools' statuses and the settings snippet for [port] and [key], read off the UI thread. */
    private suspend fun refreshAgentTools(port: Int, key: String?) {
        val url = agentServerUrl(port)
        val (rows, snippet) = withContext(Dispatchers.IO) {
            val rows = AiTool.entries.map { t ->
                val status = if (key == null) AgentConfigStatus.NotAdded else runCatching { agent.configs.status(t, url, key) }.getOrDefault(AgentConfigStatus.NotAdded)
                AgentToolRow(t, status, aiSkill.isFound(t))
            }
            rows to (key?.let { agent.configs.snippet(url, it) } ?: "")
        }
        agentTools.value = rows
        agentSnippet.value = snippet
    }

    /** Settings › Tools: the download runs in the app's scope, so leaving Settings doesn't stop it. */
    fun downloadTraceTool() {
        viewModelScope.launch { traceTool.download() }
    }

    fun cancelTraceTool() = traceTool.cancel()

    /** Settings › Tools: copies the bundled companion APK to Downloads; a second tap while saving does nothing. */
    fun saveCompanion(edition: CompanionEdition) {
        if (companionSaves.value.save(edition) == ApkSaveState.Saving) return
        companionSaves.update { it.with(edition, ApkSaveState.Saving) }
        viewModelScope.launch {
            val result = try {
                ApkSaveState.Saved(companionSaver.save(edition))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ApkSaveState.Failed(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't save the file")
            }
            companionSaves.update { it.with(edition, result) }
        }
    }

    /** Saves the relay; the bridge follows the setting, rebinds and passes it to linked devices. */
    fun setRemoteRelay(relay: RelayConfig) = appSettings.update { it.copy(remoteRelay = relay) }

    /** Dials a parked or turned-off linked device once; false when nothing dialed. */
    fun connectRemote(hardwareSerial: String): Boolean = remoteDevices.connect(hardwareSerial)

    /** Parks a linked device until Connect; the snackbar text. */
    suspend fun disconnectRemote(hardwareSerial: String): String = remoteDevices.disconnect(hardwareSerial)

    /** Renames a linked device; blank keeps the old name. */
    fun renameRemote(hardwareSerial: String, name: String) = remoteDevices.rename(hardwareSerial, name)

    /** Removes a linked device (telling it to forget this computer when reachable); the snackbar text. */
    suspend fun removeRemote(hardwareSerial: String): String = remoteDevices.remove(hardwareSerial)

    /** Probes a custom relay off the UI thread before Settings saves it. */
    suspend fun checkRelay(url: String): RelayCheckResult = withContext(Dispatchers.IO) { relayCheck.check(url) }

    fun removeTraceTool() {
        viewModelScope.launch { traceTool.remove() }
    }

    private fun agentChange(change: (AgentSettings) -> AgentSettings) = appSettings.update { it.copy(agent = change(it.agent)) }

    /** Turning agent access on makes the access key the first time. The server follows the settings. */
    fun setAgentEnabled(value: Boolean) = agentChange { a -> a.copy(enabled = value, key = a.key ?: if (value) AccessKey.generate() else null) }

    fun setAgentSwitch(s: AgentSwitch, on: Boolean) = agentChange { it.withSwitch(s, on) }

    fun setAgentGroup(g: AgentGroup, on: Boolean) = agentChange { it.withGroup(g, on) }

    fun setAgentChangeMode(m: ChangeMode) = agentChange { it.copy(changeMode = m) }

    fun setAgentSessionMode(m: SessionMode) = agentChange { it.copy(sessionMode = m) }

    fun setAgentNotifyControl(value: Boolean) = agentChange { it.copy(notifyControl = value) }

    fun setAgentHideSecrets(value: Boolean) = agentChange { it.copy(hideSecrets = value) }

    /** Adds [raw] (cleaned by [cleanSecretName]) unless it is already masked; anything else is ignored. */
    fun addAgentSecretName(raw: String) {
        val name = cleanSecretName(raw) ?: return
        val known = (SecretMask.DEFAULT_HEADERS + SecretMask.DEFAULT_QUERY).map { it.lowercase() }
        agentChange { a ->
            if (name.lowercase() in known || a.extraSecretNames.any { it.equals(name, ignoreCase = true) }) a
            else a.copy(extraSecretNames = a.extraSecretNames + name)
        }
    }

    fun removeAgentSecretName(name: String) = agentChange { it.copy(extraSecretNames = it.extraSecretNames - name) }

    fun setAgentBodyLimit(kb: Int) {
        if (kb in BODY_LIMITS_KB) agentChange { it.copy(bodyLimitKb = kb) }
    }

    /** Applies a valid port (the server restarts on it); anything outside 1024–65535 is ignored. */
    fun setAgentPort(port: Int) {
        if (validPort(port)) agentChange { it.copy(port = port) }
    }

    fun setAgentPortFallback(value: Boolean) = agentChange { it.copy(portFallback = value) }

    /** A new access key: the server restarts and every tool must be added again. */
    fun newAgentKey() = agentChange { it.copy(key = AccessKey.generate()) }

    fun disconnectAgents() = agent.disconnectAll()

    /** Adds the server to the [tools] the user checked (only those), then shows the per-tool results. */
    fun addAgentToTools(tools: List<AiTool>) {
        val s = appSettings.settings.value.agent
        val key = s.key ?: return
        if (tools.isEmpty()) return
        val port = (agent.state.value as? ServerState.Listening)?.port ?: s.port
        viewModelScope.launch {
            val url = agentServerUrl(port)
            val results = agentConfigLock.withLock {
                withContext(Dispatchers.IO) {
                    tools.distinct().map { tool ->
                        agent.configs.add(tool, url, key).fold(
                            onSuccess = { AgentAddLine(tool.label, note = it) },
                            onFailure = { AgentAddLine(tool.label, error = it.message ?: "Failed") },
                        )
                    }
                }
            }
            refreshAgentTools(port, key)
            agentAddResult.value = results
        }
    }

    /** Points [tool]'s existing entry at the current address and key; does nothing for a tool without one. */
    fun updateAgentTool(tool: AiTool) {
        val row = agentTools.value.firstOrNull { it.tool == tool } ?: return
        if (row.status == AgentConfigStatus.NotAdded) return
        addAgentToTools(listOf(tool))
    }

    /** Takes the server out of [tool]'s settings; a failure shows in the result dialog. */
    fun removeAgentFromTool(tool: AiTool) {
        val s = appSettings.settings.value.agent
        val port = (agent.state.value as? ServerState.Listening)?.port ?: s.port
        viewModelScope.launch {
            val error = agentConfigLock.withLock {
                withContext(Dispatchers.IO) { agent.configs.remove(tool).exceptionOrNull()?.let { it.message ?: "Failed" } }
            }
            refreshAgentTools(port, s.key)
            if (error != null) agentAddResult.value = listOf(AgentAddLine(tool.label, error = error))
        }
    }

    fun dismissAgentAddResult() {
        agentAddResult.value = null
    }

    private suspend fun refreshAiSkill() {
        aiRows.value = withContext(Dispatchers.IO) {
            aiSkill.targets(appSettings.settings.value.aiSkillFolders).map { t ->
                val found = (t as? SkillTarget.Tool)?.let { aiSkill.isFound(it.tool) } ?: true
                AiSkillRow(t, found, aiSkill.status(t))
            }
        }
    }

    /** Installs the skill into each of [targets], refreshes the rows, and shows the per-target results. */
    fun installAiSkill(targets: List<SkillTarget>) {
        viewModelScope.launch {
            val results = withContext(Dispatchers.IO) {
                targets.map { t -> t.label to aiSkill.install(t).exceptionOrNull()?.let { it.message ?: it::class.simpleName ?: "Failed" } }
            }
            refreshAiSkill()
            aiResult.value = results
        }
    }

    /** Remembers a folder the user picked as an install target. */
    fun addAiSkillFolder(path: Path) {
        appSettings.addAiSkillFolder(path.toString())
        viewModelScope.launch { refreshAiSkill() }
    }

    fun dismissAiInstallResult() {
        aiResult.value = null
    }

    private val navState = MutableStateFlow(SettingsNav())

    /** Held here, not in the screen, so the selected category survives rail tab switches. Not persisted. */
    val nav: StateFlow<SettingsNav> = navState

    /** Sends `settings_opened` when [id] is not the category already shown. */
    fun selectCategory(id: SettingsCategoryId) {
        if (navState.value.selected != id) telemetry.track(TelemetryEvent.SettingsOpened(id.name))
        navState.update { it.select(id) }
    }

    fun setQuery(query: String) = navState.update { it.withQuery(query) }

    fun setTheme(mode: ThemeMode) = themeChange { it.copy(themeMode = mode) }

    /** A neon palette also turns the Neon switch on, which the user can turn off again. */
    fun setPalette(palette: ThemePalette) =
        themeChange { it.copy(themePalette = palette.name, neon = it.neon || palette.neon) }

    /** Applies [change], then sends `theme_changed` with the theme it left. */
    private fun themeChange(change: (Settings) -> Settings) {
        appSettings.update(change)
        val s = appSettings.settings.value
        telemetry.track(
            TelemetryEvent.ThemeChanged(
                style = ThemeStyle.fromName(s.themeStyle).name,
                palette = ThemePalette.fromName(s.themePalette).name,
                mode = s.themeMode.name,
                neon = s.neon,
            ),
        )
    }

    fun setPureBlack(value: Boolean) = appSettings.update { it.copy(pureBlack = value) }

    /** Called when a Custom slider is released, not on every drag step (each call writes the settings file). */
    fun setCustomPalette(custom: CustomPalette) = appSettings.update { it.copy(customPalette = custom) }

    fun setNeon(value: Boolean) = themeChange { it.copy(neon = value) }

    /** Like [setCustomPalette], called on slider release. */
    fun setCustomNeon(custom: CustomNeon) = appSettings.update { it.copy(customNeon = custom) }

    fun setStyle(style: ThemeStyle) = themeChange { it.copy(themeStyle = style.name) }

    fun setRetroPalette(value: Boolean) = appSettings.update { it.copy(retroPalette = value) }

    fun setDesktopBlur(value: Boolean) = appSettings.update { it.copy(desktopBlur = value) }

    /** Called on slider release, like [setCustomPalette]. */
    fun setGlassOpacity(value: Float) = appSettings.update { it.copy(glassOpacity = value.coerceIn(0f, 1f)) }

    /** Read when a window opens, so it applies to windows opened after this. */

    fun setAnimateMirrorWindows(value: Boolean) = appSettings.update { it.copy(animateMirrorWindows = value) }

    /** Read at each Start of network capture. */
    fun setBlockQuic(value: Boolean) = appSettings.update { it.copy(blockQuic = value) }

    /** Read at each Start of network capture; applies only to emulators. */
    fun setEmulatorHostAccess(value: Boolean) = appSettings.update { it.copy(emulatorHostAccess = value) }

    fun setAutoDownloadUpdates(value: Boolean) = appSettings.update { it.copy(autoDownloadUpdates = value) }

    /** Applies at once: Main.kt shows the tray icon only while this is on. */
    fun setShowTrayIcon(value: Boolean) = appSettings.update { it.copy(showTrayIcon = value) }

    /** Read at launch and at quit: a change applies from the next quit. */
    fun setLaunchQuitAnimation(value: com.programmersbox.scrcpyviewer.state.LaunchQuitAnimation) =
        appSettings.update { it.copy(launchQuitAnimation = value.name) }

    fun setAfterScreenshot(value: com.programmersbox.scrcpyviewer.state.AfterScreenshot) =
        appSettings.update { it.copy(afterScreenshot = value.name) }

    /** Consent for usage events; read when each event is recorded. */
    fun setUsageStats(value: Boolean) = appSettings.update { it.copy(usageStats = value) }

    /** Consent for crash reports; read when each exception is recorded. */
    fun setCrashReports(value: Boolean) = appSettings.update { it.copy(crashReports = value) }

    /** Replaces the anonymous install ID with a new random one, then shows it. */
    fun resetInstallId() {
        viewModelScope.launch {
            installId.value = withContext(Dispatchers.IO) {
                telemetry.resetInstallId()
                telemetry.installId()
            }
        }
    }

    /** Reopens the first-run guide; it marks itself seen again when closed. */
    fun showOnboarding() = appSettings.update { it.copy(onboardingSeen = false) }

    /** False in a build without an analytics key: no consent page, no privacy prompt. */
    val telemetryEnabled: Boolean get() = telemetry.enabled

    /**
     * The first-run guide was closed. With an analytics key its last page is the consent page, so closing it (Done,
     * Skip or Esc) also marks the privacy prompt seen; a skip leaves the switches as they are. [lastStep] is the page
     * it was closed on, of [pageCount]: closed on the last page it was finished, earlier it was skipped.
     */
    fun finishOnboarding(lastStep: Int, pageCount: Int) {
        appSettings.update {
            it.copy(onboardingSeen = true, privacyPromptSeen = it.privacyPromptSeen || telemetry.enabled)
        }
        val outcome = if (lastStep == pageCount - 1) "finished" else "skipped"
        telemetry.track(TelemetryEvent.OnboardingFinished(outcome, lastStep))
    }

    /** The standalone privacy prompt was closed (Done or Esc); a build without an analytics key never marks it. */
    fun finishPrivacyPrompt() {
        if (telemetry.enabled) appSettings.update { it.copy(privacyPromptSeen = true) }
    }

    /** The Actions intro was finished or closed. */
    fun finishActionsIntro() = appSettings.update { it.copy(actionsIntroSeen = true) }

    /** `null` clears the default preset. */
    fun setDefaultPreset(id: String?) = presets.setDefault(id)

    fun setCaptureDir(path: String) = appSettings.update { it.copy(captureDir = path) }

    /** Switches back to the bundled adb. */
    fun useBundledAdb() {
        adbError.value = null
        if (appSettings.settings.value.adbPathOverride == null) return
        appSettings.update { it.copy(adbPathOverride = null) }
        customVersion.value = null
        adb.restartTracker()
    }

    /** Uses [path] as the adb executable if it is a runnable file; otherwise shows an error and keeps the current setting. */
    fun useCustomAdb(path: String) {
        val trimmed = path.trim()
        val error = if (trimmed.isEmpty()) "Enter the path to an adb executable" else validateAdbPath(Paths.get(trimmed))
        adbError.value = error
        if (error != null) return
        val changed = appSettings.settings.value.adbPathOverride != trimmed
        appSettings.update { it.copy(adbPathOverride = trimmed) }
        loadCustomVersion(trimmed)
        if (changed) adb.restartTracker()
    }

    private fun loadCustomVersion(path: String) {
        customVersion.value = null
        viewModelScope.launch {
            val version = versionOf { Paths.get(path) }
            if (appSettings.settings.value.adbPathOverride == path) customVersion.value = version
        }
    }

    /** [path] runs on IO: the bundled adb's first lookup copies and hashes the binary, too slow for the UI thread. */
    private suspend fun versionOf(path: () -> Path): String =
        runCatching { adb.version(withContext(Dispatchers.IO) { path() }) }.getOrNull() ?: UNKNOWN_VERSION
}
