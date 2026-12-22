package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.ClashChoice
import com.programmersbox.scrcpyviewer.skins.ImportResult
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.SkinError
import com.programmersbox.scrcpyviewer.skins.ResolvedSkinSpec
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows
import com.programmersbox.scrcpyviewer.skins.skinSwatches
import com.programmersbox.scrcpyviewer.skins.winamp.WinampRow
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
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.withAllChanges
import com.programmersbox.scrcpyviewer.agent.withLevel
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
import com.programmersbox.scrcpyviewer.ui.theme.skinFromLook
import com.programmersbox.scrcpyviewer.state.appTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.nameWithoutExtension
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
    /** Samples first, then the user's skins, for Settings › Appearance. */
    val skins: List<SkinRow> = emptyList(),
    /** The skin dialog being shown, if any. */
    val skinDialog: SkinDialog? = null,
    /** Mirror windows open now: Settings › Repro's memory line counts them. */
    val openMirrorCount: Int = 0,
)

/**
 * One row of the skin list. [swatches] (light look) and [darkSwatches] are empty for a skin with an error; [extends] is
 * its parent's name. [hasLastGood] is false when the app has no earlier good look of an errored skin to keep showing
 * (it was broken or missing at launch), so Material shows instead.
 */
data class SkinRow(
    val entry: SkinEntry,
    val swatches: List<Long>,
    val extends: String?,
    val darkSwatches: List<Long> = swatches,
    val hasLastGood: Boolean = true,
)

/**
 * The skin list for Settings: [entries] as rows, plus a Missing row for the [picked] file when it is gone, so Settings
 * says so and restoring the file brings it back. [resolve] is `SkinRepository.resolve`.
 */
internal fun skinRows(entries: List<SkinEntry>, picked: String?, resolve: (SkinId, Boolean) -> ResolvedSkinSpec?): List<SkinRow> {
    val rows = entries.map { e ->
        val ok = e.error == null
        SkinRow(
            e,
            swatches = if (ok) resolve(e.id, false)?.let(::skinSwatches).orEmpty() else emptyList(),
            extends = e.file?.extends,
            darkSwatches = if (ok) resolve(e.id, true)?.let(::skinSwatches).orEmpty() else emptyList(),
            hasLastGood = ok || resolve(e.id, false) != null,
        )
    }
    if (picked == null || picked.startsWith(SkinId.BUILTIN_PREFIX) || entries.any { it.id.value == picked }) return rows
    val id = SkinId(picked)
    return rows + SkinRow(
        SkinEntry(id, picked.removeSuffix("/").removeSuffix(".json"), picked, "", null, SkinError.Missing, emptyList()),
        emptyList(), null, emptyList(), hasLastGood = resolve(id, false) != null,
    )
}

/** A finished Winamp import: the installed skin's [id] and [name], what became of each part, and a PNG [preview]. */
data class WinampDone(val id: SkinId, val name: String, val rows: List<WinampRow>, val preview: ByteArray?)

sealed interface SkinDialog {
    /** Importing [source] would replace the user skin named [name]. */
    data class Clash(val source: Path, val name: String) : SkinDialog

    /** A Winamp skin is converting ([progress] 0..1), then [result] says what came of it. */
    data class Winamp(val fileName: String, val progress: Float, val result: WinampDone?, val token: Long = 0) : SkinDialog

    /** The import was refused: [error] says why, or [message] when it was only a failed copy. */
    data class Refused(val fileName: String, val error: SkinError?, val message: String?) : SkinDialog

    data class ConfirmDelete(val id: SkinId, val name: String, val fileName: String) : SkinDialog

    /** A skin action ([what], e.g. "Export") failed after the user asked for it; [message] says why. */
    data class Failed(val what: String, val message: String) : SkinDialog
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

/** `Imported Oak; skipped: a, b, c and 2 more`: the files a package import left out, three named at most. */
internal fun skippedMessage(name: String, notes: List<String>): String {
    val names = notes.map { it.removePrefix("Skipped ") }
    val shown = names.take(3).joinToString(", ")
    val more = names.size - 3
    return "Imported $name; skipped: $shown" + if (more > 0) " and $more more" else ""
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
    private val skins: SkinRepository,
    private val files: SettingsFileDialogs,
    private val editors: SkinEditorWindows,
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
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
    private val skinDialog = MutableStateFlow<SkinDialog?>(null)
    private val messageFlow = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** One-line notices for the app's snackbar, such as what a skin import left out. */
    val messages: SharedFlow<String> = messageFlow
    private val skinRows: Flow<List<SkinRow>> =
        skins.entries.combine(appSettings.settings.map { it.customSkin }.distinctUntilChanged()) { list, picked ->
            skinRows(list, picked, skins::resolve)
        }

    val state: StateFlow<SettingsUiState> = combine(
        appSettings.settings, presets.presets, presets.defaultPresetId, bundledVersion, customVersion,
    ) { settings, list, defaultId, bundled, custom ->
        SettingsUiState(settings, list, defaultId, bundled, if (settings.adbPathOverride != null) custom else null)
    }.combine(adbError) { s, e -> s.copy(adbPathError = e) }
        .combine(appSettings.persistenceError) { s, e -> s.copy(persistenceError = e) }
        .combine(aiRows) { s, rows -> s.copy(aiSkill = rows) }
        .combine(aiResult) { s, r -> s.copy(aiInstallResult = r) }
        .combine(telemetry.recent) { s, r -> s.copy(telemetryEnabled = telemetry.enabled, recent = r) }
        .combine(installId) { s, id -> s.copy(installId = id) }
        .combine(agentState) { s, a -> s.copy(agent = a) }
        .combine(skinRows) { s, rows -> s.copy(skins = rows) }
        .combine(skinDialog) { s, d -> s.copy(skinDialog = d) }
        .combine(combine(traceTool.state, traceTool.scanned) { t, scanned -> ToolsUiState(t, scanned, traceTool.build) }) { s, t -> s.copy(tools = t) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState(telemetryEnabled = telemetry.enabled))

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

    fun removeTraceTool() {
        viewModelScope.launch { traceTool.remove() }
    }

    private fun agentChange(change: (AgentSettings) -> AgentSettings) = appSettings.update { it.copy(agent = change(it.agent)) }

    /** Turning agent access on makes the access key the first time. The server follows the settings. */
    fun setAgentEnabled(value: Boolean) = agentChange { a -> a.copy(enabled = value, key = a.key ?: if (value) AccessKey.generate() else null) }

    fun setAgentSwitch(s: AgentSwitch, on: Boolean) = agentChange { it.withSwitch(s, on) }

    fun setAgentGroup(g: AgentGroup, on: Boolean) = agentChange { it.withGroup(g, on) }

    fun setAgentLevel(s: AgentSwitch, l: ChangeLevel) = agentChange { it.withLevel(s, l) }

    /** Every change tool that isn't Off to [l]; answers the levels before, for Undo ([restoreAgentLevels]). */
    fun setAllAgentChanges(l: ChangeLevel): Map<String, ChangeLevel> {
        var previous = emptyMap<String, ChangeLevel>()
        agentChange { a -> previous = a.changeLevels; a.withAllChanges(l) }
        return previous
    }

    fun restoreAgentLevels(levels: Map<String, ChangeLevel>) = agentChange { it.copy(changeLevels = levels) }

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

    /** Picking Custom for the first time (no skin chosen yet) also picks the first sample skin. */
    fun setStyle(style: ThemeStyle) = themeChange {
        val skin = if (style == ThemeStyle.Custom && it.customSkin == null) BuiltinSkins.first.value else it.customSkin
        it.copy(themeStyle = style.name, customSkin = skin)
    }

    /** The user's skins folder, for Edit, Show in folder and Open skins folder. */
    val skinsDir: Path get() = skins.skinsDir

    /** Picks skin [id] for the Custom style. */
    fun pickSkin(id: SkinId) = themeChange { it.copy(customSkin = id.value) }

    /** Writes a new skin that extends [startFrom] and picks it. */
    fun newSkin(name: String, startFrom: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { skins.create(name, startFrom) }
                .onSuccess { pickSkin(it); editors.open(it) }
                .onFailure { skinDialog.value = SkinDialog.Failed("Create", it.message ?: "Could not write the skin") }
        }
    }

    /** True while a Save this look write runs, so a second click can't write a second skin. */
    private var saving = false

    /**
     * Writes the current built-in look as a new skin, then switches to Custom on it (one settings change, so the
     * window restyles once) and opens its editor. A failed write opens the failure dialog and changes nothing else.
     * [beforeChange] runs just before the settings change, on success only. Calls while a save runs are ignored.
     */
    fun saveLookAsSkin(beforeChange: () -> Unit = {}) {
        val theme = appSettings.settings.value.appTheme
        if (theme.style == ThemeStyle.Custom || saving) return
        saving = true
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { skins.createFrom(skinFromLook(theme, "My ${theme.style.label} look")) }
            } finally {
                saving = false
            }
            result
                .onSuccess { id ->
                    // Only now does the theme reveal start, so a failed save leaves no stale origin behind.
                    beforeChange()
                    themeChange { it.copy(themeStyle = ThemeStyle.Custom.name, customSkin = id.value) }
                    editors.open(id)
                }
                .onFailure { skinDialog.value = SkinDialog.Failed("Save look", it.message ?: "Could not write the skin") }
        }
    }

    /** Copies [source] into the skins folder and picks the copy; a name clash or a refusal opens a dialog. */
    fun importSkin(source: Path) = importWith(source, null)

    /** The clash dialog's answer; null (Cancel) closes it and changes nothing. */
    fun resolveClash(choice: ClashChoice?) {
        val clash = skinDialog.value as? SkinDialog.Clash ?: return
        skinDialog.value = null
        if (choice != null) importWith(clash.source, choice)
    }

    private fun importWith(source: Path, onClash: ClashChoice?) {
        viewModelScope.launch {
            val fileName = source.fileName.toString()
            // A Winamp skin still converting owns the dialog: a second request is ignored, with a word about why.
            fun busy(): Boolean {
                val d = (skinDialog.value as? SkinDialog.Winamp)?.takeIf { it.result == null } ?: return false
                messageFlow.tryEmit("Finishing the import of ${d.fileName} first")
                return true
            }
            if (busy()) return@launch
            val winamp = withContext(Dispatchers.IO) { skins.isWinamp(source) }
            if (busy()) return@launch
            val token = importToken.incrementAndGet()
            if (winamp) skinDialog.value = SkinDialog.Winamp(fileName, 0f, null, token)
            // The progress callback runs on the IO thread; the flow takes it from there.
            val report: (Float) -> Unit = { p ->
                skinDialog.update { if (it is SkinDialog.Winamp && it.token == token) it.copy(progress = p) else it }
            }
            when (val result = withContext(Dispatchers.IO) { skins.import(source, onClash, report) }) {
                is ImportResult.Imported -> {
                    val name = skins.entries.value.firstOrNull { it.id == result.id }?.name
                    val summary = result.winamp
                    if (summary != null) {
                        // The skin is installed but not picked: the summary asks. A dialog the user closed meanwhile
                        // stays closed, and so does any other dialog that took its place.
                        val done = WinampDone(result.id, name ?: source.nameWithoutExtension, summary.rows, summary.preview)
                        skinDialog.update { cur ->
                            if (cur is SkinDialog.Winamp && cur.token == token && cur.result == null) cur.copy(progress = 1f, result = done) else cur
                        }
                        return@launch
                    }
                    skinDialog.value = null
                    pickSkin(result.id)
                    if (result.notes.isNotEmpty()) {
                        messageFlow.tryEmit(skippedMessage(name ?: fileName, result.notes))
                    }
                }
                is ImportResult.Clash -> skinDialog.value = SkinDialog.Clash(source, result.existing)
                is ImportResult.Invalid -> skinDialog.value = SkinDialog.Refused(fileName, result.error, null)
                is ImportResult.Failed -> skinDialog.value = SkinDialog.Refused(fileName, null, result.message)
            }
        }
    }

    private val importToken = java.util.concurrent.atomic.AtomicLong()

    /** The summary's Use it: picks the imported skin and closes the dialog. */
    fun useImportedSkin() {
        val done = (skinDialog.value as? SkinDialog.Winamp)?.result ?: return
        skinDialog.value = null
        pickSkin(done.id)
    }

    /** The summary's Open in editor: opens the imported skin's editor without picking it. */
    fun openImportedSkin() {
        val done = (skinDialog.value as? SkinDialog.Winamp)?.result ?: return
        skinDialog.value = null
        editSkin(done.id)
    }

    /** Closes the summary and keeps the skin, unpicked. */
    fun closeImport() {
        if (skinDialog.value is SkinDialog.Winamp) skinDialog.value = null
    }

    /** Asks for a skin file, then imports it. Cancelling changes nothing. */
    fun importSkinFromDialog(dialogs: SettingsFileDialogs = files) {
        viewModelScope.launch { dialogs.chooseSkinFile()?.let { importWith(it, null) } }
    }

    /** Asks where to save skin [id], then writes it. Cancelling changes nothing. */
    fun exportSkin(id: SkinId, dialogs: SettingsFileDialogs = files) {
        val entry = skins.entries.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val extension = skins.exportExtension(id)
            val target = dialogs.chooseSkinExport("${skins.slug(entry.name)}.$extension", extension) ?: return@launch
            withContext(Dispatchers.IO) { skins.export(id, target) }
                .onFailure { skinDialog.value = SkinDialog.Failed("Export", it.message ?: "Could not write the file") }
        }
    }

    /** Copies skin [id] and picks the copy, so Duplicate to edit lands on it; with [edit], opens the copy's editor. */
    fun duplicateSkin(id: SkinId, edit: Boolean = false) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { skins.duplicate(id) }
                .onSuccess { pickSkin(it); if (edit) editors.open(it) }
                .onFailure { skinDialog.value = SkinDialog.Failed("Duplicate", it.message ?: "Could not write the skin") }
        }
    }

    /** Opens skin [id]'s editor window (or brings it forward). */
    fun editSkin(id: SkinId) = editors.open(id)

    /** Opens the delete dialog for a user skin; samples can't be deleted. */
    fun askDeleteSkin(id: SkinId) {
        if (id.isBuiltin) return
        val entry = skins.entries.value.firstOrNull { it.id == id } ?: return
        skinDialog.value = SkinDialog.ConfirmDelete(id, entry.name, entry.fileName ?: id.value)
    }

    /** Deletes the skin the dialog names. If it was the picked one, the first sample takes its place. */
    fun confirmDeleteSkin() {
        val ask = skinDialog.value as? SkinDialog.ConfirmDelete ?: return
        skinDialog.value = null
        // The pick moves first: with the file gone and the old pick still set, the list would flash a Missing row.
        val wasPicked = appSettings.settings.value.customSkin == ask.id.value
        if (wasPicked) pickSkin(BuiltinSkins.first)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { skins.delete(ask.id) }
                .onFailure {
                    if (wasPicked) pickSkin(ask.id)
                    skinDialog.value = SkinDialog.Failed("Delete", it.message ?: "Could not delete the file")
                }
        }
    }

    fun dismissSkinDialog() {
        skinDialog.value = null
    }

    fun setRetroPalette(value: Boolean) = appSettings.update { it.copy(retroPalette = value) }

    fun setDesktopBlur(value: Boolean) = appSettings.update { it.copy(desktopBlur = value) }

    /** Called on slider release, like [setCustomPalette]. */
    fun setGlassOpacity(value: Float) = appSettings.update { it.copy(glassOpacity = value.coerceIn(0f, 1f)) }

    /** Read when a window opens, so it applies to windows opened after this. */

    fun setAnimateMirrorWindows(value: Boolean) = appSettings.update { it.copy(animateMirrorWindows = value) }

    /** Read at each Start of network capture. */
    fun setBlockQuic(value: Boolean) = appSettings.update { it.copy(blockQuic = value) }

    fun setRepro(change: (com.programmersbox.scrcpyviewer.state.ReproSettings) -> com.programmersbox.scrcpyviewer.state.ReproSettings) = appSettings.update { it.copy(repro = change(it.repro)) }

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
