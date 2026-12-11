package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.AdbOutcome
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.SwitchResult
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import com.programmersbox.scrcpyviewer.adb.WirelessParsers
import com.programmersbox.scrcpyviewer.adb.optionsKey
import com.programmersbox.scrcpyviewer.options.CommandLine
import com.programmersbox.scrcpyviewer.options.OptionCatalog
import com.programmersbox.scrcpyviewer.options.OptionGroup
import com.programmersbox.scrcpyviewer.options.OptionSpec
import com.programmersbox.scrcpyviewer.options.OptionType
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.presets.Preset
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.mirror.OpenMirrors
import org.koin.core.annotation.KoinViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import java.nio.file.Path
import kotlinx.coroutines.flow.stateIn

data class DevicesUiState(
    val devices: List<Device> = emptyList(),
    val selectedSerial: String? = null,
    val query: String = "",
    val groupFilter: OptionGroup? = null,
    val visibleOptions: List<OptionSpec> = emptyList(),
    val values: OptionValues = OptionValues(emptyMap()),
    val errors: Map<String, String> = emptyMap(),
    /** "QA default", "QA default (modified)" or "No preset". */
    val presetLabel: String = "No preset",
    val command: String = "scrcpy",
    val canMirror: Boolean = false,
    val adbConnected: Boolean = false,
    /** True when the selected device's options started from a preset that still exists (Save is possible). */
    val hasBasePreset: Boolean = false,
    /** True when the working options differ from the base preset (or from nothing, with no base preset). */
    val isModified: Boolean = false,
    /** Every preset, for the footer's preset menu. */
    val presets: List<Preset> = emptyList(),
    /** The selected device's base preset (still existing), or null for "No preset". */
    val basePresetId: String? = null,
    /** Why the device options (`devices.json`) cannot be saved, or null. */
    val persistenceError: String? = null,
    /** Serials currently being switched from USB to Wi-Fi. */
    val switching: Set<String> = emptySet(),
    /** True while the header's restart button is restarting the adb server. */
    val restartingAdb: Boolean = false,
    /** Whether the last adb restart worked; null before the first one finishes and while one runs. */
    val restartSucceeded: Boolean? = null,
    /** What a restart would close, while its confirmation dialog is showing; null otherwise. */
    val restartConfirm: RestartAdbImpact? = null,
    /** True when the detail pane shows every option; false for the simple pane (preset, Mirror, Wi-Fi). Saved. */
    val advanced: Boolean = false,
    /**
     * The phones ticked for Run on many, by [LinkedDevice.key] (connected and ready ones only); null when the list
     * is not in select mode.
     */
    val selection: Set<String>? = null,
)

/** The Devices list's select mode, which picks phones for Run on many. */
sealed interface DevicesEvent {
    /** The header's Select: rows get checkboxes, and a click ticks a row instead of opening it. */
    data object StartSelect : DevicesEvent

    /** Ticks or unticks the phone [key] ([LinkedDevice.key]); a phone that is not ready can't be ticked. */
    data class ToggleSelect(val key: String) : DevicesEvent

    /** Ticks every ready phone, or unticks them all when every one is ticked. */
    data object SelectAll : DevicesEvent

    /** ✕ or Esc: leaves select mode and clears the ticks. */
    data object EndSelect : DevicesEvent

    /**
     * The selection bar (or a file dropped on the selected phones): opens Run on many with the ticked phones, on [mode]
     * when not null and with [file] filled in, and ends select mode.
     */
    data class RunOn(val mode: RunMode? = null, val file: Path? = null) : DevicesEvent
}

/** What restarting the adb server would end: open mirror windows and Wi-Fi connections, by device name. */
data class RestartAdbImpact(val mirrors: List<String>, val wifiDevices: List<String>) {
    /** Nothing would be lost, so the restart needs no confirmation. */
    val isEmpty: Boolean get() = mirrors.isEmpty() && wifiDevices.isEmpty()
}

/**
 * A snackbar message from a Wi-Fi action; [mirrorSerial] adds a Mirror action for that device. [mdnsName] is the
 * phone's connect service, for when adb lists it as `<mdnsName>._adb-tls-connect._tcp` instead of [mirrorSerial].
 */
data class WifiNotice(
    val text: String,
    val mirrorSerial: String? = null,
    val mdnsName: String? = null,
    /** Adds a "Restart adb" action: the adb server was started by another app and macOS is blocking it. */
    val restartAdb: Boolean = false,
)

/** Why a restart can help, shown when the app may not restart adb by itself (mirror windows are open). */
const val RESTART_ADB_HINT = "adb was started by another app, so macOS blocks it. Restarting adb closes open mirror windows."

private data class Filters(
    val query: String,
    val selecting: Set<String>?,
    val group: OptionGroup?,
    val switching: Set<String>,
    val restart: RestartUi,
    val advanced: Boolean,
)

private data class RestartUi(val running: Boolean = false, val confirm: RestartAdbImpact? = null, val succeeded: Boolean? = null)

@KoinViewModel
class DevicesViewModel(
    private val selection: DeviceSelection,
    private val options: DeviceOptionsStore,
    private val presets: PresetStore,
    private val mirrorRequests: MirrorRequests,
    private val wireless: WirelessAdb,
    private val openMirrors: OpenMirrors,
    private val settings: AppSettings,
    /** Gets adb restarts as `adb_restarted` events, and their failures as handled exceptions. */
    private val telemetry: Telemetry,
    /** Where select mode sends its phones, and the rail badge's count. */
    private val runMany: RunManyNavigation,
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
    private val switching = MutableStateFlow<Set<String>>(emptySet())
    private val restart = MutableStateFlow(RestartUi())
    private val _notices = MutableSharedFlow<WifiNotice>(extraBufferCapacity = 8)

    /** Results of Wi-Fi actions, for the snackbar. */
    val notices: SharedFlow<WifiNotice> = _notices.asSharedFlow()

    private val _query = MutableStateFlow("")

    /**
     * The options search text, current as soon as it is typed. The search field reads it from here, not from [state]:
     * `combine` publishes each change in a later EDT event, and a field fed that lagging value loses quick keys.
     */
    val query: StateFlow<String> get() = _query
    private val group = MutableStateFlow<OptionGroup?>(null)

    /** The ticked phone keys while selecting for Run on many; null otherwise. */
    private val selecting = MutableStateFlow<Set<String>?>(null)

    /** The serial shown as selected: the user's choice while it is connected, else the first ready device. */
    val selectedSerial: StateFlow<String?> get() = selection.selectedSerial

    /** The key the selected device's options are stored under: shared by a phone's USB and Wi-Fi connections. */
    val selectedOptionsKey: StateFlow<String?> get() = selection.optionsKey

    /**
     * The selection paired with its device's working options. Both come from the same selection emission: combining
     * the selection with values keyed off the separate [selectedOptionsKey] flow briefly showed a newly selected
     * device with the previous device's options.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val selectionValues: Flow<Pair<DeviceSelectionState, OptionValues?>> = selection.state.flatMapLatest { sel ->
        val key = sel.key
        if (key == null) flowOf(sel to null) else options.workingSet(key).map { sel to it.values }
    }

    val state: StateFlow<DevicesUiState> = combine(
        selectionValues,
        combine(combine(_query, selecting, ::Pair), group, switching, restart, settings.settings) { (q, picked), g, busy, r, s ->
            Filters(q, picked, g, busy, r, s.advancedDeviceOptions)
        },
        presets.presets,
        options.persistenceError,
    ) { (sel, values), filters, allPresets, persistenceError ->
        uiState(sel, filters, values, allPresets, persistenceError)
    }.stateIn(
        viewModelScope, SharingStarted.Eagerly,
        // Built now, so the first frame after the screen creates this ViewModel already shows the options.
        selection.state.value.let { sel ->
            uiState(
                sel, Filters(_query.value, selecting.value, group.value, switching.value, restart.value, settings.settings.value.advancedDeviceOptions),
                sel.key?.let { options.workingSet(it).value.values }, presets.presets.value, options.persistenceError.value,
            )
        },
    )

    private fun uiState(
        sel: DeviceSelectionState,
        filters: Filters,
        values: OptionValues?,
        allPresets: List<Preset>,
        persistenceError: String?,
    ): DevicesUiState {
        val serial = sel.serial
        val key = sel.key
        val current = values ?: OptionValues(emptyMap())
        val errors = current.validate()
        return DevicesUiState(
            devices = sel.devices,
            selectedSerial = serial,
            query = filters.query,
            groupFilter = filters.group,
            visibleOptions = filterOptions(filters.query, filters.group),
            values = current,
            errors = errors,
            presetLabel = if (key == null) "No preset" else presetLabel(key),
            command = CommandLine.build(serial, current),
            canMirror = canMirror(sel.devices, serial, errors),
            adbConnected = sel.connected,
            hasBasePreset = key != null && options.effectiveBasePresetId(key) != null,
            isModified = key != null && options.isModified(key),
            presets = allPresets,
            basePresetId = key?.let { options.effectiveBasePresetId(it) },
            persistenceError = persistenceError,
            switching = filters.switching,
            restartingAdb = filters.restart.running,
            restartSucceeded = filters.restart.succeeded,
            restartConfirm = filters.restart.confirm,
            advanced = filters.advanced,
            selection = filters.selecting?.let { picked -> readyKeys(sel.devices).filterTo(LinkedHashSet()) { it in picked } },
        )
    }

    init {
        // The rail badge counts the ticked phones while the list selects.
        viewModelScope.launch {
            state.map { it.selection?.size ?: 0 }.distinctUntilChanged().collect(runMany::setSelectingCount)
        }
    }

    /** Select mode's events. */
    fun on(e: DevicesEvent) {
        when (e) {
            DevicesEvent.StartSelect -> selecting.update { it ?: emptySet() }
            is DevicesEvent.ToggleSelect -> selecting.update { picked ->
                when {
                    picked == null -> null
                    e.key in picked -> picked - e.key
                    e.key in readyKeys(selection.state.value.devices) -> picked + e.key
                    else -> picked
                }
            }
            DevicesEvent.SelectAll -> selecting.update { picked ->
                if (picked == null) return@update null
                val ready = readyKeys(selection.state.value.devices)
                if (ready.all { it in picked }) emptySet() else ready.toSet()
            }
            DevicesEvent.EndSelect -> selecting.value = null
            is DevicesEvent.RunOn -> {
                val picked = state.value.selection ?: return
                val serials = linkDevices(selection.state.value.devices).filter { it.key in picked }.map { it.primary.serial }
                selecting.value = null
                if (serials.isNotEmpty()) runMany.open(serials, e.mode, e.file)
            }
        }
    }

    fun select(serial: String) {
        selection.select(serial)
    }

    fun setQuery(q: String) {
        _query.value = q
    }

    fun setGroup(g: OptionGroup?) {
        group.value = g
    }

    /** Switches the detail pane between the simple view and every option; remembered across devices and launches. */
    fun setAdvanced(advanced: Boolean) {
        settings.update { it.copy(advancedDeviceOptions = advanced) }
    }

    /** Checking an option gives it a starting value; unchecking removes it. */
    fun toggle(flag: String, checked: Boolean) {
        val key = selectedOptionsKey.value ?: return
        val spec = OptionCatalog.byFlag(flag) ?: return
        val current = options.workingSet(key).value.values
        options.edit(key, if (checked) current.with(flag, initialValue(spec)) else current.without(flag))
    }

    fun setValue(flag: String, value: String) {
        val key = selectedOptionsKey.value ?: return
        val current = options.workingSet(key).value.values
        if (flag in current.entries) options.edit(key, current.with(flag, value))
    }

    /** Switches the selected device's options to [presetId]; `null` keeps the values and detaches from any preset. */
    fun applyPreset(presetId: String?) {
        val key = selectedOptionsKey.value ?: return
        if (presetId == null) options.clearPreset(key) else options.applyPreset(key, presetId)
    }

    fun save() {
        options.saveToBasePreset(selectedOptionsKey.value ?: return)
    }

    fun saveAsNew(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        options.saveAsNewPreset(selectedOptionsKey.value ?: return, trimmed)
    }

    /** Requests a mirror window for the selected device. Does nothing unless [DevicesUiState.canMirror]. */
    fun mirror() {
        if (state.value.canMirror) state.value.selectedSerial?.let(mirrorRequests::request)
    }

    /** Double-click on a device row: select it and mirror it when it is ready and its options are valid. */
    fun openDevice(serial: String) {
        select(serial)
        val device = selection.state.value.devices.firstOrNull { it.serial == serial } ?: return
        val errors = options.workingSet(device.optionsKey()).value.values.validate()
        if (device.state == DeviceState.Device && errors.isEmpty()) mirrorRequests.request(serial)
    }

    /** Whether [serial] can be mirrored now: it is ready and its options are valid (the right-click Mirror item). */
    fun canMirror(serial: String): Boolean {
        val device = state.value.devices.firstOrNull { it.serial == serial } ?: return false
        return options.canMirror(device)
    }

    /** Right-click "Connect over Wi-Fi": `tcpip` over USB, then `adb connect`. Ignored while [serial] is switching. */
    fun connectOverWifi(serial: String) {
        val device = state.value.devices.firstOrNull { it.serial == serial } ?: return
        var started = false
        switching.update { if (serial in it) it else { started = true; it + serial } }
        if (!started) return
        val name = deviceTitle(device)
        viewModelScope.launch {
            try {
                val notice = when (val result = wireless.switchToWifi(serial)) {
                    is SwitchResult.Connected -> WifiNotice("$name connected at ${result.address}", result.address)
                    SwitchResult.NotOnWifi -> WifiNotice("$name isn't on Wi-Fi. Connect it to the same network as this computer.")
                    is SwitchResult.TcpipFailed -> WifiNotice("Couldn't switch $name to Wi-Fi: ${result.message}")
                    is SwitchResult.ConnectFailed -> if (result.restartCanFix) {
                        WifiNotice("Couldn't connect to ${result.address}: ${result.message}. $RESTART_ADB_HINT", restartAdb = true)
                    } else {
                        WifiNotice("Couldn't connect to ${result.address}: ${WirelessParsers.withLocalNetworkHint(result.message)}")
                    }
                }
                _notices.emit(notice)
            } finally {
                switching.update { it - serial }
            }
        }
    }

    /** Right-click "Disconnect" on a Wi-Fi device. */
    fun disconnect(serial: String) {
        val name = state.value.devices.firstOrNull { it.serial == serial }?.let(::deviceTitle) ?: serial
        viewModelScope.launch {
            val result = wireless.disconnect(serial)
            if (result is AdbOutcome.Failed) _notices.emit(WifiNotice("Couldn't disconnect $name: ${result.message}"))
        }
    }

    /** Shows [notice] in the snackbar (the pairing dialog reports its result this way). */
    /** The snackbar's Mirror action: mirrors the notice's device under whichever serial adb lists it. */
    fun mirrorFromNotice(notice: WifiNotice) {
        val devices = state.value.devices
        val serial = notice.mirrorSerial?.takeIf { s -> devices.any { it.serial == s } }
            ?: notice.mdnsName?.let { name -> devices.firstOrNull { it.serial.startsWith("$name.") }?.serial }
            ?: notice.mirrorSerial
            ?: return
        openDevice(serial)
    }

    /** The "Restart adb" snackbar action after a failed Wi-Fi connect: restarts adb, then says to try again. */
    fun restartAdb() = runRestart("Restarted adb. Try connecting again.")

    /** What restarting adb now would close: open mirror windows and Wi-Fi devices, by name. */
    fun restartImpact(): RestartAdbImpact {
        val devices = selection.state.value.devices
        return RestartAdbImpact(
            mirrors = openMirrors.serials()
                .map { serial -> devices.firstOrNull { it.serial == serial }?.let(::deviceTitle) ?: serial }
                .sorted(),
            wifiDevices = devices.filter { it.isTcp }.map(::deviceTitle),
        )
    }

    /** The header's restart button: restarts at once when nothing would be lost, else asks first. */
    fun requestRestartAdb() {
        if (restart.value.running) return
        val impact = restartImpact()
        if (impact.isEmpty) runRestart("Restarted adb.") else restart.update { it.copy(confirm = impact) }
    }

    /** The confirmation dialog's restart button. */
    fun confirmRestartAdb() {
        restart.update { it.copy(confirm = null) }
        runRestart("Restarted adb.")
    }

    fun cancelRestartAdb() {
        restart.update { it.copy(confirm = null) }
    }

    /** Restarts the adb server so this app owns it, then reports [success] or the error. Ignored while one runs. */
    private fun runRestart(success: String) {
        var started = false
        restart.update { if (it.running) it else { started = true; it.copy(running = true, succeeded = null) } }
        if (!started) return
        // Before the restart, which can close them.
        val mirrorsOpen = openMirrors.serials().size
        viewModelScope.launch {
            var worked = false
            try {
                val text = try {
                    wireless.restartServer()
                    worked = true
                    telemetry.track(TelemetryEvent.AdbRestarted(mirrorsOpen))
                    success
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    telemetry.captureException(e, handled = true)
                    "Couldn't restart adb: ${e.message}"
                }
                _notices.emit(WifiNotice(text))
            } finally {
                restart.update { it.copy(running = false, succeeded = worked) }
            }
        }
    }

    fun notify(notice: WifiNotice) {
        _notices.tryEmit(notice)
    }

    private fun presetLabel(key: String): String {
        val id = options.effectiveBasePresetId(key) ?: return "No preset"
        val name = presets.presets.value.firstOrNull { it.id == id }?.name ?: return "No preset"
        return if (options.isModified(key)) "$name (modified)" else name
    }

    private fun canMirror(devices: List<Device>, serial: String?, errors: Map<String, String>): Boolean =
        serial != null && errors.isEmpty() && devices.firstOrNull { it.serial == serial }?.state == DeviceState.Device

    private fun filterOptions(query: String, group: OptionGroup?): List<OptionSpec> {
        val q = query.trim()
        return OptionCatalog.all.filter { spec ->
            (group == null || spec.group == group) &&
                (q.isEmpty() || spec.label.contains(q, ignoreCase = true) || spec.flag.contains(q, ignoreCase = true))
        }
    }
}

/** The keys of the phones in [devices] that are connected and ready, in list order. */
private fun readyKeys(devices: List<Device>): List<String> =
    linkDevices(devices).filter { it.primary.state == DeviceState.Device }.map { it.key }

/** True when [device] is a USB device that also has a Wi-Fi connection in [devices]. */
fun isOnWifi(device: Device, devices: List<Device>): Boolean =
    !device.isTcp && linkOf(device.serial, devices)?.both == true

/**
 * "2 ready · 1 needs attention", with the second part left out when every device is ready. A phone on USB and Wi-Fi
 * counts once, by its primary link.
 */
fun deviceSummary(all: List<Device>): String {
    val devices = linkDevices(all).map { it.primary }
    if (devices.isEmpty()) return "No devices"
    val ready = devices.count { it.state == DeviceState.Device }
    val attention = devices.size - ready
    val parts = buildList {
        if (ready > 0 || attention == 0) add("$ready ready")
        if (attention > 0) add(if (attention == 1) "1 needs attention" else "$attention need attention")
    }
    return parts.joinToString(" · ")
}

/** Whether [device] can be mirrored now: it is ready and its working options are valid (Mirror buttons, tray menu). */
fun DeviceOptionsStore.canMirror(device: Device): Boolean =
    device.state == DeviceState.Device && workingSet(device.optionsKey()).value.values.validate().isEmpty()

/** The value a freshly checked option starts with: null for flags and optional values, the first choice, else empty text. */
fun initialValue(spec: OptionSpec): String? = when (val type = spec.type) {
    OptionType.Flag -> null
    is OptionType.Choice -> type.values.first()
    is OptionType.OptionalValue -> null
    else -> ""
}
