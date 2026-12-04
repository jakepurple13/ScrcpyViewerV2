package com.programmersbox.scrcpyviewer.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.adb.AdbOutcome
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.MdnsService
import com.programmersbox.scrcpyviewer.adb.MdnsType
import com.programmersbox.scrcpyviewer.adb.NetworkScanner
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import com.programmersbox.scrcpyviewer.adb.WirelessParsers
import com.programmersbox.scrcpyviewer.remote.CodeLinkOutcome
import com.programmersbox.scrcpyviewer.remote.CodeLinking
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.KoinViewModel
import kotlin.random.Random

enum class PairingTab { Qr, Code, Ip, Remote }

/** Where linking a device by its code is, on the Remote tab (spec 5.4). */
sealed interface RemoteLinkUi {
    data class Entering(val digits: String = "") : RemoteLinkUi
    data object Looking : RemoteLinkUi
    data class Match(val code: String) : RemoteLinkUi

    /**
     * Linked to [peer]; waiting for adb to list it ready. [adbOff] when the device said remote debugging is off, so
     * adb can't reach it until it has been set up over a cable once.
     */
    data class Authorizing(val name: String, val adbOff: Boolean, val peer: PeerId) : RemoteLinkUi
    data class Failed(val message: String) : RemoteLinkUi
}

/** The Remote tab's line for [ui]. */
fun remoteLinkText(ui: RemoteLinkUi): String = when (ui) {
    is RemoteLinkUi.Entering ->
        "On the device, open Scrcpy Vwr Companion and tap Link a computer. Type the 6-digit code it shows."
    RemoteLinkUi.Looking -> "Looking for the device…"
    is RemoteLinkUi.Match -> "Check that the device shows ${ui.code}, then tap Allow on it."
    is RemoteLinkUi.Authorizing ->
        if (ui.adbOff) "Linked to ${ui.name}. Remote debugging is off on it: plug it into a computer once and set up remote access."
        else "Linked to ${ui.name}. Tap Allow on its \"Allow debugging?\" prompt."
    is RemoteLinkUi.Failed -> ui.message
}

data class WifiPairingState(
    val tab: PairingTab = PairingTab.Qr,
    val qrName: String = "",
    val qrPassword: String = "",
    val qrPayload: String = "",
    /** Phones advertising a pairing port (the Pairing code tab's list). */
    val pairingServices: List<MdnsService> = emptyList(),
    /** Address of the phone picked on the Pairing code tab. */
    val chosen: String? = null,
    val code: String = "",
    val ip: String = "",
    val port: String = "5555",
    val pairPort: String = "",
    val pairCode: String = "",
    val ipError: String? = null,
    val portError: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    /** Shows a "Restart adb" button: macOS blocks the adb server another app started (see [WifiPairingViewModel.restartAdb]). */
    val canRestartAdb: Boolean = false,
    /** True while the IP address tab's network scan runs; [scanDone] of [scanTotal] hosts probed so far. */
    val scanning: Boolean = false,
    val scanDone: Int = 0,
    val scanTotal: Int = 0,
    /** Addresses that answered on the port, or null before the first scan. */
    val scanResults: List<String>? = null,
    /** The Remote tab's link. */
    val remote: RemoteLinkUi = RemoteLinkUi.Entering(),
) {
    val primaryLabel: String
        get() = when (tab) {
            PairingTab.Ip -> "Connect"
            PairingTab.Remote -> if (remote is RemoteLinkUi.Failed) "Try again" else "Link"
            else -> "Pair"
        }

    val primaryEnabled: Boolean
        get() = !busy && when (tab) {
            PairingTab.Qr -> false
            PairingTab.Code -> chosen != null && code.length == 6
            PairingTab.Ip -> ip.isNotBlank() && port.isNotBlank()
            PairingTab.Remote -> remote is RemoteLinkUi.Failed || (remote is RemoteLinkUi.Entering && remote.digits.length == 6)
        }
}

/**
 * The "Pair device over Wi-Fi" dialog: polls `adb mdns services` while open, pairs automatically when the phone
 * scans the QR code, and pairs or connects on submit for the other tabs. [results] gets the snackbar text after a
 * successful pair or connect. Scope it to the dialog: clearing it stops polling and any pair or connect.
 */
@KoinViewModel
class WifiPairingViewModel(
    private val wireless: WirelessAdb,
    /** Gets a `wifi_pairing` event for each pair or connect that ends, and for each finished network scan. */
    private val telemetry: Telemetry,
    /** Links a device by the code it shows (the Remote tab). */
    private val linking: CodeLinking,
    random: Random = Random.Default,
    private val pollMs: Long = 1000,
    private val connectWaitMs: Long = 10_000,
    private val scanner: NetworkScanner = NetworkScanner(),
    scope: CoroutineScope = defaultViewModelScope(),
) : ViewModel(scope) {
    private val _results = Channel<WifiNotice>(Channel.BUFFERED)

    /** A successful pair or connect, for the snackbar. */
    val results: Flow<WifiNotice> = _results.receiveAsFlow()

    private val _remoteReady = Channel<String>(Channel.CONFLATED)

    /** The serial of a device linked on the Remote tab, once adb lists it ready: the screen selects it and closes. */
    val remoteReady: Flow<String> = _remoteReady.receiveAsFlow()

    private var linkJob: Job? = null

    private val _state = MutableStateFlow(
        run {
            val name = "scrcpy-viewer-" + WirelessParsers.randomAlnum(6, random)
            val password = WirelessParsers.randomAlnum(10, random)
            WifiPairingState(qrName = name, qrPassword = password, qrPayload = WirelessParsers.qrPayload(name, password))
        },
    )
    val state: StateFlow<WifiPairingState> = _state.asStateFlow()

    /** QR pairing addresses already tried; the phone advertises a new port when the code is scanned again. */
    private val triedQr = HashSet<String>()

    init {
        viewModelScope.launch {
            while (isActive) {
                val services = wireless.mdnsServices()
                val pairing = services.filter { it.type == MdnsType.Pairing }
                _state.update { it.copy(pairingServices = pairing) }
                val s = _state.value
                if (s.tab == PairingTab.Qr && !s.busy) {
                    pairing.firstOrNull { it.name == s.qrName && triedQr.add(it.address) }
                        ?.let { pairAndConnect(it, s.qrPassword, PairingTab.Qr) }
                }
                delay(pollMs)
            }
        }
    }

    fun selectTab(tab: PairingTab) = _state.update { it.copy(tab = tab, error = null) }

    /** Starts the dialog on [tab], before it first shows (Connect with a code opens it on the Remote tab). */
    fun openOn(tab: PairingTab) = selectTab(tab)

    /** Typed or pasted text in the code boxes: digits only, up to 6; the sixth starts the link. */
    fun typeCode(text: String) {
        val now = _state.value.remote as? RemoteLinkUi.Entering ?: return
        val digits = text.filter(Char::isDigit).take(6)
        if (digits == now.digits) return
        _state.update { it.copy(remote = RemoteLinkUi.Entering(digits)) }
        if (digits.length == 6) linkCode()
    }

    /** Links the device showing the 6 digits typed. */
    fun linkCode() {
        val entering = _state.value.remote as? RemoteLinkUi.Entering ?: return
        val code = PairingCode.parse(entering.digits) ?: return
        if (linkJob?.isActive == true) return
        _state.update { it.copy(remote = RemoteLinkUi.Looking) }
        linkJob = viewModelScope.launch {
            val outcome = try {
                linking.link(code) { match ->
                    _state.update { s -> if (s.remote == RemoteLinkUi.Looking || s.remote is RemoteLinkUi.Match) s.copy(remote = RemoteLinkUi.Match(match)) else s }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CodeLinkOutcome.Failed("Couldn't link: ${e.message ?: e::class.simpleName}")
            }
            val next = when (outcome) {
                is CodeLinkOutcome.Linked -> RemoteLinkUi.Authorizing(outcome.record.name, adbOff = false, peer = outcome.record.id)
                is CodeLinkOutcome.Failed -> RemoteLinkUi.Failed(outcome.message)
            }
            _state.update { it.copy(remote = next) }
        }
    }

    /** After a failed link: empty boxes for a new code. */
    fun retryCode() {
        if (_state.value.remote !is RemoteLinkUi.Failed) return
        _state.update { it.copy(remote = RemoteLinkUi.Entering()) }
    }

    /**
     * The devices adb lists now. Once the linked device is ready it goes to [remoteReady]; until then a device that
     * says remote debugging is off turns the waiting line into how to fix that.
     */
    fun devicesChanged(devices: List<Device>) {
        val waiting = _state.value.remote as? RemoteLinkUi.Authorizing ?: return
        val mine = devices.filter { it.remote?.peer == waiting.peer }
        val ready = mine.firstOrNull { it.state == DeviceState.Device }
        if (ready != null) {
            _remoteReady.trySend(ready.serial)
            return
        }
        val adbOff = mine.any { d -> d.remote?.let { it.reachable && !it.adbReady } == true }
        if (adbOff != waiting.adbOff) _state.update { it.copy(remote = waiting.copy(adbOff = adbOff)) }
    }

    fun choose(address: String) = _state.update { it.copy(chosen = address, error = null) }

    fun setCode(s: String) = _state.update { it.copy(code = s.filter(Char::isDigit).take(6), error = null) }

    fun setIp(s: String) = _state.update { it.copy(ip = s.trim(), ipError = null, error = null) }

    fun setPort(s: String) = _state.update { it.copy(port = s.filter(Char::isDigit), portError = null, error = null) }

    fun setPairPort(s: String) = _state.update { it.copy(pairPort = s.filter(Char::isDigit), error = null) }

    fun setPairCode(s: String) = _state.update { it.copy(pairCode = s.filter(Char::isDigit).take(6), error = null) }

    /** The primary button: Pair on the Pairing code tab, Connect on the IP address tab. */
    fun submit() {
        val s = _state.value
        if (s.busy) return
        when (s.tab) {
            PairingTab.Qr -> Unit
            PairingTab.Code -> {
                val service = s.pairingServices.firstOrNull { it.address == s.chosen }
                    ?: s.chosen?.let { MdnsService(it, MdnsType.Pairing, it) }
                    ?: return
                if (s.code.length != 6) return
                viewModelScope.launch { pairAndConnect(service, s.code, PairingTab.Code) }
            }
            PairingTab.Ip -> submitIp(s)
            PairingTab.Remote -> if (s.remote is RemoteLinkUi.Failed) retryCode() else linkCode()
        }
    }

    /**
     * The IP address tab's "Scan network" link: looks for devices accepting connections on the entered port across
     * this computer's networks. Fills in the address when exactly one answers.
     */
    fun startScan() {
        if (_state.value.scanning) return
        val port = _state.value.port.takeIf(::isPort)?.toInt()
        if (port == null) {
            _state.update { it.copy(portError = "Enter a port from 1 to 65535") }
            return
        }
        _state.update { it.copy(scanning = true, scanDone = 0, scanTotal = 0, scanResults = emptyList(), error = null) }
        viewModelScope.launch {
            try {
                val found = scanner.scan(
                    port,
                    onProgress = { done, total -> _state.update { it.copy(scanDone = done, scanTotal = total) } },
                    onFound = { host -> _state.update { it.copy(scanResults = it.scanResults.orEmpty() + host) } },
                )
                telemetry.track(TelemetryEvent.WifiPairing(method = "scan", success = found.isNotEmpty()))
                _state.update {
                    it.copy(
                        scanning = false,
                        scanResults = found,
                        ip = if (found.size == 1) found.single() else it.ip,
                        port = if (found.size == 1) port.toString() else it.port,
                        ipError = if (found.size == 1) null else it.ipError,
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(scanning = false) }
                throw e
            }
        }
    }

    /** The dialog's "Restart adb" button: restarts the adb server so this app owns it; the user then tries again. */
    fun restartAdb() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, canRestartAdb = false) }
            val error = try {
                wireless.restartServer()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't restart adb: ${e.message}"
            }
            _state.update { it.copy(busy = false, error = error) }
        }
    }

    private fun submitIp(s: WifiPairingState) {
        val ipError = if (isIpv4(s.ip)) null else "Enter an IP address"
        val portError = if (isPort(s.port)) null else "Enter a port from 1 to 65535"
        val pairPortError = s.pairPort.isNotEmpty() && !isPort(s.pairPort)
        if (ipError != null || portError != null || pairPortError) {
            _state.update {
                it.copy(ipError = ipError, portError = portError, error = if (pairPortError) "Enter a pairing port from 1 to 65535" else null)
            }
            return
        }
        val address = "${s.ip}:${s.port}"
        viewModelScope.launch {
            busy(true)
            if (s.pairPort.isNotEmpty() && s.pairCode.isNotEmpty()) {
                val paired = wireless.pair("${s.ip}:${s.pairPort}", s.pairCode)
                if (paired != AdbOutcome.Ok) return@launch fail(PairingTab.Ip, pairError(paired), paired)
            }
            when (val connected = wireless.connect(address)) {
                AdbOutcome.Ok -> succeed(PairingTab.Ip, WifiNotice("$address connected over Wi-Fi", address))
                else -> fail(PairingTab.Ip, "Couldn't connect: ${message(connected)}", connected)
            }
        }
    }

    /** [tab] is the one the pairing started on: the user may switch tabs while it runs. */
    private suspend fun pairAndConnect(service: MdnsService, code: String, tab: PairingTab) {
        busy(true)
        val paired = wireless.pair(service.address, code)
        if (paired != AdbOutcome.Ok) return fail(tab, pairError(paired), paired)
        // adb usually connects by itself once the phone advertises its connect service; connecting again is harmless.
        val connectService = withTimeoutOrNull(connectWaitMs) {
            var found: MdnsService? = null
            while (found == null) {
                found = wireless.mdnsServices().firstOrNull { it.type == MdnsType.Connect && it.host == service.host }
                if (found == null) delay(pollMs)
            }
            found
        }
        if (connectService == null) return succeed(tab, WifiNotice("Paired with ${label(service.name, service.address)}"))
        when (val connected = wireless.connect(connectService.address)) {
            AdbOutcome.Ok -> {
                val name = label(connectService.name, connectService.address)
                succeed(tab, WifiNotice("$name connected over Wi-Fi", connectService.address, mdnsName = connectService.name))
            }
            else -> fail(tab, "Couldn't connect: ${message(connected)}", connected)
        }
    }

    private fun busy(value: Boolean) =
        _state.update { it.copy(busy = value, error = if (value) null else it.error, canRestartAdb = if (value) false else it.canRestartAdb) }

    private fun fail(tab: PairingTab, error: String, outcome: AdbOutcome) {
        telemetry.track(TelemetryEvent.WifiPairing(method = tab.method, success = false))
        val restart = (outcome as? AdbOutcome.Failed)?.restartCanFix == true
        _state.update { it.copy(busy = false, error = error, canRestartAdb = restart) }
    }

    private fun succeed(tab: PairingTab, notice: WifiNotice) {
        telemetry.track(TelemetryEvent.WifiPairing(method = tab.method, success = true))
        _state.update { it.copy(busy = false) }
        _results.trySend(notice)
    }

    /** The `wifi_pairing` method for a pair or connect started on this tab. */
    private val PairingTab.method: String
        get() = when (this) {
            PairingTab.Qr -> "qr"
            PairingTab.Code -> "code"
            PairingTab.Ip -> "ip"
            PairingTab.Remote -> "remote"
        }

    private fun pairError(outcome: AdbOutcome): String = when (outcome) {
        AdbOutcome.WrongCode -> "Wrong pairing code. Check the code on the phone and try again."
        else -> "Couldn't pair: ${message(outcome)}"
    }

    private fun message(outcome: AdbOutcome): String {
        val failed = outcome as? AdbOutcome.Failed ?: return outcome.toString()
        return if (failed.restartCanFix) "${failed.message}. $RESTART_ADB_HINT" else WirelessParsers.withLocalNetworkHint(failed.message)
    }

    /** The serial in an `adb-<serial>-<suffix>` service name, else [fallback]. */
    private fun label(serviceName: String, fallback: String): String =
        WirelessParsers.serialFromServiceName(serviceName).takeIf { it != serviceName } ?: fallback

    private fun isIpv4(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255 }
    }

    private fun isPort(s: String): Boolean = s.toIntOrNull()?.let { it in 1..65535 } ?: false
}
