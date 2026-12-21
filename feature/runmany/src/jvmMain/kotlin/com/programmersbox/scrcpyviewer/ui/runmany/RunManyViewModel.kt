package com.programmersbox.scrcpyviewer.ui.runmany

import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.Type
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.PendingRun
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.prepareRun
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.runmany.ActionTile
import com.programmersbox.scrcpyviewer.runmany.AdbCheck
import com.programmersbox.scrcpyviewer.runmany.InstallFlag
import com.programmersbox.scrcpyviewer.runmany.PhoneRun
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.runmany.RunManyEngine
import com.programmersbox.scrcpyviewer.runmany.RunManyStore
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.runmany.RunState
import com.programmersbox.scrcpyviewer.runmany.RunTask
import com.programmersbox.scrcpyviewer.runmany.TileFilter
import com.programmersbox.scrcpyviewer.runmany.actionTiles
import com.programmersbox.scrcpyviewer.runmany.alwaysConfirm
import com.programmersbox.scrcpyviewer.runmany.checkAdb
import com.programmersbox.scrcpyviewer.runmany.cutsWifi
import com.programmersbox.scrcpyviewer.runmany.isRisky
import com.programmersbox.scrcpyviewer.runmany.task
import com.programmersbox.scrcpyviewer.runmany.wifiOnly
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.devices.isEmulatorSerial
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyRequest
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** How a phone is connected, for the phone list's filter chips. */
enum class Connection { Usb, Wifi, Emulator }

/** The console's status filter chips. */
enum class StatusFilter { All, Running, Ok, Failed, ExitNonZero }

/** Run's prompt for a macro's text left out: the 1-based [steps] that need text, asked once for every phone. */
data class MacroTextPrompt(val tileId: String, val name: String, val steps: List<Int>)

/** A dialog Run shows before it starts; [Confirm.phones] are the names of the phones it names. */
sealed interface Confirm {
    /** A Shell or adb [command] the risky classifier flagged. */
    data class Risky(val command: String, val phones: List<String>) : Confirm

    /** A quick action that turns Wi-Fi off or Airplane mode on: [phones] are the Wi-Fi-only ones it disconnects. */
    data class CutsWifi(val phones: List<String>) : Confirm

    /** A quick action that always asks (marked confirm, or made by an agent). */
    data class Action(val name: String, val phones: List<String>) : Confirm
}

/**
 * Everything the Run on many screen shows. [phones] lists the connected phones, then picked phones that went away
 * ([gone] keys: shown dimmed). [focus] is the console tab: a phone's key, or null for All phones. [packages] is the
 * App variable's list, null while it loads.
 */
data class RunManyUiState(
    val phones: List<LinkedDevice> = emptyList(),
    val gone: Set<String> = emptySet(),
    val picks: Set<String> = emptySet(),
    val find: String = "",
    val linkFilter: Set<Connection> = emptySet(),
    val mode: RunMode = RunMode.Shell,
    val shellText: String = "",
    val adbText: String = "",
    val adbProblem: String? = null,
    val apks: List<Path> = emptyList(),
    val split: Boolean = false,
    val flags: Set<InstallFlag> = setOf(InstallFlag.Replace),
    val pushSource: Path? = null,
    val pushTarget: String = "",
    val tiles: List<ActionTile> = emptyList(),
    val tileQuery: String = "",
    val tileFilter: TileFilter = TileFilter.All,
    val tileId: String? = null,
    val toggleOn: Boolean = true,
    val favorites: List<String> = emptyList(),
    val recentActions: List<String> = emptyList(),
    val shellHistory: List<String> = emptyList(),
    val adbHistory: List<String> = emptyList(),
    val order: RunOrder = RunOrder.AllAtOnce,
    val run: RunState? = null,
    val focus: String? = null,
    val statusFilter: StatusFilter = StatusFilter.All,
    val grouped: Boolean = false,
    val confirm: Confirm? = null,
    val variables: PendingRun? = null,
    val packages: List<String>? = null,
    val message: String? = null,
    val macroTexts: MacroTextPrompt? = null,
) {
    /** True while a phone of the latest run is waiting or running: the Run button is Stop. */
    val running: Boolean = run?.finished == false

    /** The picked phone count Run names: only phones that are ready and still connected can run. */
    val pickedCount: Int = phones.count { it.ready && it.key in picks && it.key !in gone }

    /** The tile Quick action mode runs, when one is picked and still exists. */
    val tile: ActionTile? = tiles.firstOrNull { it.id == tileId }

    /** True when the current mode has something to run. */
    val hasCommand: Boolean = when (mode) {
        RunMode.Shell -> shellText.isNotBlank()
        RunMode.Adb -> adbText.isNotBlank() && adbProblem == null
        RunMode.Install -> apks.isNotEmpty()
        RunMode.Push -> pushSource != null && pushTarget.isNotBlank()
        RunMode.Action -> tile != null
    }

    val canRun: Boolean = !running && pickedCount > 0 && hasCommand

    /** Shell or adb text that changes or erases data: Run turns red and asks first. */
    val risky: Boolean = when (mode) {
        RunMode.Shell -> isRisky(shellText)
        RunMode.Adb -> isRisky(adbText)
        else -> false
    }

    val runLabel: String = when {
        pickedCount == 0 -> "Pick phones"
        mode == RunMode.Install -> "Install on $pickedCount"
        mode == RunMode.Push -> "Push to $pickedCount"
        else -> "Run on $pickedCount"
    }

    /** The phones the find text and connection chips keep. */
    val shown: List<LinkedDevice> = phones.filter { it.matches(find) && (linkFilter.isEmpty() || it.connection in linkFilter) }
}

/** How [this] phone is connected: an emulator, over USB (a USB + Wi-Fi phone too), or over Wi-Fi only. */
val LinkedDevice.connection: Connection
    get() {
        val usb = usb ?: return Connection.Wifi
        return if (isEmulatorSerial(usb.serial)) Connection.Emulator else Connection.Usb
    }

/** True when adb lists this phone as ready to run commands. */
val LinkedDevice.ready: Boolean get() = primary.state == DeviceState.Device

private fun LinkedDevice.matches(find: String): Boolean {
    val q = find.trim()
    if (q.isEmpty()) return true
    val words = listOfNotNull(deviceTitle(primary), primary.model, primary.info?.model) + serials
    return words.any { it.contains(q, ignoreCase = true) }
}

/** What the user does on the Run on many screen. */
sealed interface RunManyEvent {
    /** The screen showed: picks every ready phone the first time (or when none is picked). */
    data object ScreenShown : RunManyEvent

    /** The screen left: picked phones that went away are forgotten. */
    data object ScreenLeft : RunManyEvent

    // Phone list
    data class Find(val text: String) : RunManyEvent
    data class ToggleLink(val connection: Connection) : RunManyEvent

    /** All / None (or All shown / None shown) for the phones the find text and chips keep. */
    data object ToggleAllShown : RunManyEvent
    data class TogglePhone(val key: String) : RunManyEvent

    /** Shows [key]'s console tab; null for All phones. */
    data class Focus(val key: String?) : RunManyEvent

    // Command card
    data class SetMode(val mode: RunMode) : RunManyEvent
    data class SetShell(val text: String) : RunManyEvent
    data class SetAdb(val text: String) : RunManyEvent

    /** An APK file, or a folder of split APKs. */
    data class PickApk(val path: Path) : RunManyEvent
    data class PickPush(val path: Path) : RunManyEvent

    /**
     * A file dropped on the screen: switches to [mode] (Install or Push) and fills in [file]. The picks stay as they
     * are and nothing runs. During a run the drop is refused with a message.
     */
    data class UseFile(val mode: RunMode, val file: Path) : RunManyEvent
    data class SetTarget(val target: String) : RunManyEvent
    data class ToggleFlag(val flag: InstallFlag) : RunManyEvent
    data class TileQuery(val text: String) : RunManyEvent
    data class SetTileFilter(val filter: TileFilter) : RunManyEvent
    data class PickTile(val id: String) : RunManyEvent
    data class ToggleFavorite(val id: String) : RunManyEvent
    data class SetToggleOn(val on: Boolean) : RunManyEvent
    data class SetOrder(val order: RunOrder) : RunManyEvent
    data object Run : RunManyEvent
    data object ConfirmRun : RunManyEvent

    /** Closes the confirm dialog or the variables prompt without running. */
    data object DismissConfirm : RunManyEvent

    /** The variables prompt's values. */
    data class Values(val values: Map<String, String>) : RunManyEvent

    /** The macro text prompt's texts, by 1-based step number. */
    data class MacroTexts(val texts: Map<Int, String>) : RunManyEvent

    /** Closes the macro text prompt without running. */
    data object DismissMacroTexts : RunManyEvent

    /** The variables prompt asks for the first picked phone's apps. */
    data class LoadPackages(val includeSystem: Boolean) : RunManyEvent

    // Console
    data object Stop : RunManyEvent
    data object RetryFailed : RunManyEvent
    data class RetryDowngrade(val key: String) : RunManyEvent
    data class FilterStatus(val filter: StatusFilter) : RunManyEvent
    data object ToggleGroup : RunManyEvent

    /** Copies every phone's output ([key] null) or one phone's; the text arrives on [RunManyViewModel.copies]. */
    data class Copy(val key: String?) : RunManyEvent

    /** The snackbar showed [RunManyUiState.message]. */
    data object MessageShown : RunManyEvent
}

/** Lists a phone's installed packages, for an App variable. */
interface PhonePackages {
    suspend fun list(serial: String, includeSystem: Boolean): List<String>
}

/**
 * The Run on many screen's state. Picks and the run live in the app-wide [engine]; the command card's text, files and
 * choices live here. Requests from the Devices screen ([navigation]) apply now, or once the current run ends.
 */
@KoinViewModel
class RunManyViewModel(
    private val engine: RunManyEngine,
    private val store: RunManyStore,
    private val actionStore: ActionStore,
    private val settings: AppSettings,
    private val navigation: RunManyNavigation,
    private val packages: PhonePackages,
    private val telemetry: Telemetry,
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
    /** What the screen holds that the engine and stores don't. */
    private data class Local(
        val find: String = "",
        val linkFilter: Set<Connection> = emptySet(),
        val mode: RunMode,
        val shellText: String = "",
        val adbText: String = "",
        val apks: List<Path> = emptyList(),
        val split: Boolean = false,
        val flags: Set<InstallFlag> = setOf(InstallFlag.Replace),
        val pushSource: Path? = null,
        val tileQuery: String = "",
        val tileFilter: TileFilter = TileFilter.All,
        val tileId: String? = null,
        val toggleOn: Boolean = true,
        val focus: String? = null,
        val statusFilter: StatusFilter = StatusFilter.All,
        val grouped: Boolean = false,
        val confirm: Confirm? = null,
        val variables: PendingRun? = null,
        val packages: List<String>? = null,
        val message: String? = null,
        val macroTexts: MacroTextPrompt? = null,
    )

    /**
     * A run waiting for its confirm dialog: what it runs, and what it remembers once started. [picks] are the phones
     * the dialog listed: the run starts only while they are still the picks.
     */
    private data class Planned(
        val task: RunTask,
        val label: String,
        val history: Pair<RunMode, String>? = null,
        val actionId: String? = null,
        val picks: Set<String> = emptySet(),
    )

    private val local = MutableStateFlow(Local(mode = store.data.value.lastMode))
    private val _state = MutableStateFlow(build())
    val state: StateFlow<RunManyUiState> = _state.asStateFlow()

    private val _copies = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Text Copy asks the screen to put on the clipboard. */
    val copies: SharedFlow<String> = _copies.asSharedFlow()

    private var planned: Planned? = null
    private var waitingRequest: RunManyRequest? = null

    /** The run the RunMany event was sent for; a run already over when the screen first opened counts as sent. */
    private var trackedRun: Long? = engine.run.value?.takeIf { it.finished }?.id
    private val rememberedValues = HashMap<String, Map<String, String>>()
    private var packagesJob: Job? = null

    init {
        viewModelScope.launch {
            merge(engine.phones, engine.picks, engine.gone, store.data, settings.settings, local).collect { refresh() }
        }
        viewModelScope.launch {
            actionStore.actions.collect { list ->
                store.dropMissing(list.mapTo(HashSet()) { it.id })
                refresh()
            }
        }
        viewModelScope.launch { engine.run.collect { onRun(it) } }
        viewModelScope.launch { navigation.requests.collect { handle(it) } }
    }

    fun on(e: RunManyEvent) {
        when (e) {
            RunManyEvent.ScreenShown -> engine.open()
            RunManyEvent.ScreenLeft -> engine.close()
            is RunManyEvent.Find -> local.update { it.copy(find = e.text) }
            is RunManyEvent.ToggleLink -> local.update {
                it.copy(linkFilter = if (e.connection in it.linkFilter) it.linkFilter - e.connection else it.linkFilter + e.connection)
            }
            RunManyEvent.ToggleAllShown -> toggleAllShown()
            is RunManyEvent.TogglePhone -> if (engine.running) say(PICKS_LOCKED) else engine.toggle(e.key)
            is RunManyEvent.Focus -> local.update { it.copy(focus = e.key) }
            is RunManyEvent.SetMode -> setMode(e.mode)
            is RunManyEvent.SetShell -> local.update { it.copy(shellText = e.text) }
            is RunManyEvent.SetAdb -> local.update { it.copy(adbText = e.text) }
            is RunManyEvent.PickApk -> pickApk(e.path)
            is RunManyEvent.PickPush -> local.update { it.copy(pushSource = e.path) }
            is RunManyEvent.UseFile -> if (engine.running) say(REQUEST_WAITS) else apply(RunManyRequest(emptyList(), e.mode, e.file))
            is RunManyEvent.SetTarget -> store.setPushTarget(e.target)
            is RunManyEvent.ToggleFlag -> local.update { it.copy(flags = if (e.flag in it.flags) it.flags - e.flag else it.flags + e.flag) }
            is RunManyEvent.TileQuery -> local.update { it.copy(tileQuery = e.text) }
            is RunManyEvent.SetTileFilter -> local.update { it.copy(tileFilter = e.filter) }
            is RunManyEvent.PickTile -> local.update { it.copy(tileId = e.id) }
            is RunManyEvent.ToggleFavorite -> store.toggleFavorite(e.id)
            is RunManyEvent.SetToggleOn -> local.update { it.copy(toggleOn = e.on) }
            is RunManyEvent.SetOrder -> settings.update { it.copy(runManyOneByOne = e.order == RunOrder.OneByOne) }
            RunManyEvent.Run -> run()
            RunManyEvent.ConfirmRun -> {
                val p = planned
                planned = null
                local.update { it.copy(confirm = null) }
                if (p != null) {
                    if (p.picks == engine.picks.value) start(p) else say(PICKS_CHANGED)
                }
            }
            RunManyEvent.DismissConfirm -> {
                planned = null
                packagesJob?.cancel()
                local.update { it.copy(confirm = null, variables = null, packages = null) }
            }
            is RunManyEvent.Values -> values(e.values)
            is RunManyEvent.MacroTexts -> macroTexts(e.texts)
            RunManyEvent.DismissMacroTexts -> local.update { it.copy(macroTexts = null) }
            is RunManyEvent.LoadPackages -> loadPackages(e.includeSystem)
            RunManyEvent.Stop -> engine.stop()
            RunManyEvent.RetryFailed -> engine.retryFailed()
            is RunManyEvent.RetryDowngrade -> engine.retryWithDowngrade(e.key)
            is RunManyEvent.FilterStatus -> local.update { it.copy(statusFilter = e.filter) }
            RunManyEvent.ToggleGroup -> local.update { it.copy(grouped = !it.grouped) }
            is RunManyEvent.Copy -> engine.run.value?.let { _copies.tryEmit(copyText(it, e.key)) }
            RunManyEvent.MessageShown -> local.update { it.copy(message = null) }
        }
        refresh()
    }

    private fun refresh() {
        _state.value = build()
    }

    private fun build(): RunManyUiState {
        val l = local.value
        val data = store.data.value
        val phones = engine.phones.value
        val keys = phones.mapTo(HashSet()) { it.key }
        val gone = engine.gone.value.filterKeys { it !in keys }
        val adbProblem = l.adbText.takeIf { it.isNotBlank() }?.let { (checkAdb(it) as? AdbCheck.Refused)?.message }
        return RunManyUiState(
            phones = phones + gone.values,
            gone = gone.keys,
            picks = engine.picks.value,
            find = l.find,
            linkFilter = l.linkFilter,
            mode = l.mode,
            shellText = l.shellText,
            adbText = l.adbText,
            adbProblem = adbProblem,
            apks = l.apks,
            split = l.split,
            flags = l.flags,
            pushSource = l.pushSource,
            pushTarget = data.pushTarget,
            tiles = actionTiles(actionStore.actions.value),
            tileQuery = l.tileQuery,
            tileFilter = l.tileFilter,
            tileId = l.tileId,
            toggleOn = l.toggleOn,
            favorites = data.favoriteActions,
            recentActions = data.recentActions,
            shellHistory = data.shellHistory,
            adbHistory = data.adbHistory,
            order = if (settings.settings.value.runManyOneByOne) RunOrder.OneByOne else RunOrder.AllAtOnce,
            run = engine.run.value,
            focus = l.focus,
            statusFilter = l.statusFilter,
            grouped = l.grouped,
            confirm = l.confirm,
            variables = l.variables,
            macroTexts = l.macroTexts,
            packages = l.packages,
            message = l.message,
        )
    }

    private fun say(text: String) = local.update { it.copy(message = text) }

    private fun setMode(mode: RunMode) {
        local.update { it.copy(mode = mode) }
        store.setLastMode(mode)
    }

    private fun toggleAllShown() {
        if (engine.running) return say(PICKS_LOCKED)
        val s = build()
        val shown = s.shown.filter { it.ready && it.key !in s.gone }.mapTo(HashSet()) { it.key }
        val picks = if (shown.isNotEmpty() && s.picks.containsAll(shown)) s.picks - shown else s.picks + shown
        if (!engine.setPicked(picks)) say(PICKS_LOCKED)
    }

    private fun pickApk(path: Path) {
        if (path.isDirectory()) {
            val apks = runCatching { path.listDirectoryEntries().filter { it.extension.equals("apk", ignoreCase = true) } }
                .getOrDefault(emptyList())
                .sortedWith(compareBy<Path>({ it.name != "base.apk" }, { it.name }))
            if (apks.isEmpty()) return say("That folder has no APK files.")
            local.update { it.copy(apks = apks, split = true) }
        } else {
            local.update { it.copy(apks = listOf(path), split = false) }
        }
    }

    /** The picked phones that are connected and ready, in list order. */
    private fun picked(): List<LinkedDevice> {
        val picks = engine.picks.value
        return engine.phones.value.filter { it.ready && it.key in picks }
    }

    private fun run() {
        val s = build()
        if (!s.canRun) return
        val names = picked().map { deviceTitle(it.primary) }
        when (s.mode) {
            RunMode.Shell -> {
                val cmd = s.shellText.trim()
                val label = "adb shell $cmd"
                ask(Planned(RunTask.Shell(cmd), label, history = RunMode.Shell to cmd), if (isRisky(cmd)) Confirm.Risky(label, names) else null)
            }
            RunMode.Adb -> when (val check = checkAdb(s.adbText)) {
                is AdbCheck.Refused -> Unit // shown under the field already
                is AdbCheck.MoveToShell -> {
                    local.update { it.copy(shellText = check.command, message = "Moved to the Shell tab.") }
                    setMode(RunMode.Shell)
                }
                is AdbCheck.Ok -> {
                    val text = s.adbText.trim()
                    val label = "adb $text"
                    ask(Planned(RunTask.Adb(check.args, text), label, history = RunMode.Adb to text), if (isRisky(text)) Confirm.Risky(label, names) else null)
                }
            }
            RunMode.Install -> {
                val flags = InstallFlag.entries.filter { it in s.flags }
                val verb = if (s.split) "install-multiple" else "install"
                val files = s.apks.joinToString(" ") { it.name }
                val label = (listOf("adb", verb) + flags.map { it.arg } + files).joinToString(" ")
                ask(Planned(RunTask.Install(s.apks, s.flags, s.split), label), null)
            }
            RunMode.Push -> {
                val source = s.pushSource ?: return
                ask(Planned(RunTask.Push(source, s.pushTarget), "adb push ${source.name} ${s.pushTarget}"), null)
            }
            RunMode.Action -> {
                val tile = s.tile ?: return
                val macro = (tile as? ActionTile.Custom)?.action as? StepsAction
                val leftOut = macro?.steps?.mapIndexedNotNull { i, step -> (i + 1).takeIf { step is Type && step.text == null } }.orEmpty()
                if (macro != null && leftOut.isNotEmpty()) {
                    // Asked once, for every phone.
                    local.update { it.copy(macroTexts = MacroTextPrompt(macro.id, macro.name, leftOut)) }
                    return
                }
                val action = (tile as? ActionTile.Custom)?.action as? RunOnceAction
                if (action != null) {
                    val pending = prepareRun(action) { name -> rememberedValues[action.id]?.get(name) }
                    if (pending.needsValues) {
                        packagesJob?.cancel()
                        local.update { it.copy(variables = pending, packages = null) }
                        return
                    }
                }
                runTile(tile, s.toggleOn, emptyMap())
            }
        }
    }

    private fun values(values: Map<String, String>) {
        val pending = local.value.variables ?: return
        local.update { it.copy(variables = null, packages = null) }
        rememberedValues[pending.action.id] = values
        val tile = build().tiles.firstOrNull { it.id == pending.action.id } ?: return
        runTile(tile, local.value.toggleOn, values)
    }

    private fun macroTexts(texts: Map<Int, String>) {
        val prompt = local.value.macroTexts ?: return
        local.update { it.copy(macroTexts = null) }
        val tile = build().tiles.firstOrNull { it.id == prompt.tileId } ?: return
        runTile(tile, local.value.toggleOn, emptyMap(), texts)
    }

    private fun runTile(tile: ActionTile, on: Boolean, values: Map<String, String>, texts: Map<Int, String> = emptyMap()) {
        val task = tile.task(on, values, texts) ?: return say(TOO_COMPLEX)
        val phones = picked()
        val wifiOnly = wifiOnly(phones)
        val confirm = when {
            tile.alwaysConfirm() -> Confirm.Action(tile.name, phones.map { deviceTitle(it.primary) })
            tile.cutsWifi(on) && wifiOnly.isNotEmpty() -> Confirm.CutsWifi(wifiOnly.map { deviceTitle(it.primary) })
            else -> null
        }
        ask(Planned(task, tile.name, actionId = tile.id), confirm)
    }

    private fun ask(p: Planned, confirm: Confirm?) {
        if (confirm == null) {
            start(p)
        } else {
            planned = p.copy(picks = engine.picks.value)
            local.update { it.copy(confirm = confirm) }
        }
    }

    private fun start(p: Planned) {
        val order = if (settings.settings.value.runManyOneByOne) RunOrder.OneByOne else RunOrder.AllAtOnce
        if (!engine.start(p.task, p.label, order)) return say("Pick phones first.")
        p.history?.let { (mode, text) -> store.remember(mode, text) }
        p.actionId?.let(store::ranAction)
        local.update { it.copy(focus = null, statusFilter = StatusFilter.All) }
    }

    private fun loadPackages(includeSystem: Boolean) {
        val serial = picked().firstOrNull()?.primary?.serial ?: return
        packagesJob?.cancel()
        local.update { it.copy(packages = null) }
        packagesJob = viewModelScope.launch {
            val list = try {
                packages.list(serial, includeSystem)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say("Could not list apps: ${e.message ?: e}")
                emptyList()
            }
            local.update { it.copy(packages = list) }
        }
    }

    /** A request from the Devices screen or a drop: picks now (or after the run), mode and file now or after it. */
    private fun handle(r: RunManyRequest) {
        engine.request(r)
        if (engine.running) {
            waitingRequest = r
            say(REQUEST_WAITS)
        } else {
            apply(r)
        }
        refresh()
    }

    private fun apply(r: RunManyRequest) {
        r.mode?.let(::setMode)
        r.actionId?.let { id -> local.update { it.copy(tileId = id) } }
        val file = r.file ?: return
        when (local.value.mode) {
            RunMode.Install -> pickApk(file)
            RunMode.Push -> local.update { it.copy(pushSource = file) }
            else -> Unit
        }
    }

    private fun onRun(run: RunState?) {
        if (run != null && run.finished) {
            if (trackedRun != run.id) {
                trackedRun = run.id
                telemetry.track(runEvent(run))
            }
            waitingRequest?.takeIf { !engine.running }?.let {
                waitingRequest = null
                apply(it)
            }
        }
        refresh()
    }

    private companion object {
        const val PICKS_LOCKED = "Phones can't change during a run. Stop it first."
        const val PICKS_CHANGED = "The picked phones changed. Press Run again."
        const val REQUEST_WAITS = "Finish or stop this run first"
        const val TOO_COMPLEX = "This action's command is too complex to fill in safely."
    }
}

/** The RunMany telemetry event for a finished [run]: counts only, never the command, files or serials. */
private fun runEvent(run: RunState): TelemetryEvent.RunMany {
    val mode = when (run.task) {
        is RunTask.Shell -> RunMode.Shell
        is RunTask.Adb -> RunMode.Adb
        is RunTask.Install -> RunMode.Install
        is RunTask.Push -> RunMode.Push
        is RunTask.Action, is RunTask.Macro -> RunMode.Action
    }
    return TelemetryEvent.RunMany(
        mode = mode.name,
        phones = run.phones.size,
        order = run.order.name,
        ok = run.phones.count { it.status == PhoneStatus.Ok },
        failed = run.phones.count { it.status is PhoneStatus.Failed },
        nonZero = run.phones.count { it.status is PhoneStatus.ExitNonZero },
    )
}

private const val NO_OUTPUT = "(no output)"

/** [run]'s phones grouped by their last output line ("(no output)" when none), largest group first. */
fun groupByOutput(run: RunState): List<Pair<String, List<PhoneRun>>> =
    run.phones.groupBy { phone -> phone.lines.lastOrNull { it.isNotBlank() } ?: NO_OUTPUT }
        .toList()
        .sortedByDescending { it.second.size } // stable: equal groups keep the order of their first phone

/** Every phone's output headed by its name and serial ([key] null), or the output of phone [key]. */
fun copyText(run: RunState, key: String?): String {
    fun body(phone: PhoneRun) = buildString {
        if (phone.dropped) append("… earlier output dropped\n")
        phone.lines.forEach { append(it).append('\n') }
    }
    if (key != null) return run.phones.firstOrNull { it.key == key }?.let(::body).orEmpty()
    return run.phones.joinToString("") { "== ${it.name} · ${it.serial} ==\n${body(it)}" }
}
