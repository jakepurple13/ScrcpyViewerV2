package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

/** How long Remove waits for a reachable device to take the Forget. */
private val FORGET_TIMEOUT = 2.seconds

/** What the Devices screen asks of remote access: which phones are linked, setting one up, turning it off. */
interface RemoteDevices {
    /** Linked devices by hardware serial: true while remote access is on for them. */
    val linked: StateFlow<Map<String, Boolean>>

    /** Each setup started this run, by the device's hardware serial: kept after it ends, so the card can show it. */
    val progress: StateFlow<Map<String, SetupProgress>>

    /** Sets up remote access on [device] (on its cable or Wireless Debugging); nothing while it is already running. */
    fun start(device: Device)

    /**
     * Turns remote access off for the phone with [hardwareSerial]: over its cable when [usb] is given, else over its
     * remote link. The snackbar text.
     */
    suspend fun turnOff(hardwareSerial: String, usb: Device?): String

    /**
     * Stops dialing the phone with [hardwareSerial] until the user presses Connect: parks it as disconnected, which
     * drops its adb entry and closes its mirror. The snackbar text.
     */
    suspend fun disconnect(hardwareSerial: String): String

    /**
     * Dials the phone with [hardwareSerial] once and turns remote access back on for it, clearing its park. False when
     * it isn't linked, so nothing dials.
     */
    fun connect(hardwareSerial: String): Boolean

    /** Removes the phone with [hardwareSerial] from this computer's linked devices. */
    fun forget(hardwareSerial: String)

    /** Every linked device, in the order it was linked, with its link's live status (Settings › Remote access). */
    val linkedDevices: StateFlow<List<RemoteInfo>>

    /** Names the device with [hardwareSerial] [name], trimmed; a blank name keeps the old one. */
    fun rename(hardwareSerial: String, name: String)

    /**
     * Removes the device with [hardwareSerial] from Settings: when its link is up it is first told to forget this
     * computer (for at most 2 s), then this computer forgets it and closes its mirror, whether or not the device
     * heard. The snackbar text says when the device may still list this computer.
     */
    suspend fun remove(hardwareSerial: String): String

    /** Snackbar text for disconnects the phone caused: remote access turned off on it, or the session ended there. */
    val events: Flow<String>

    /** No remote access (tests). */
    object None : RemoteDevices {
        override val linked: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override val progress: StateFlow<Map<String, SetupProgress>> = MutableStateFlow(emptyMap())
        override fun start(device: Device) = Unit
        override suspend fun turnOff(hardwareSerial: String, usb: Device?): String = "Remote access isn't available."
        override suspend fun disconnect(hardwareSerial: String): String = "Remote access isn't available."
        override fun connect(hardwareSerial: String): Boolean = false
        override fun forget(hardwareSerial: String) = Unit
        override val linkedDevices: StateFlow<List<RemoteInfo>> = MutableStateFlow(emptyList())
        override fun rename(hardwareSerial: String, name: String) = Unit
        override suspend fun remove(hardwareSerial: String): String = "Remote access isn't available."
        override val events: Flow<String> = emptyFlow()
    }
}

/** The key [RemoteDevices.progress] keeps a device's setup under: its hardware serial, as remote access stores it. */
fun Device.setupKey(): String = info?.serialNo ?: serial

/**
 * [RemoteDevices] for the app: setup runs [RemoteSetupFlow] in [scope], so it outlives the screen that started it.
 * [closeMirror] closes the mirror window of an adb serial when its device is parked or turned off; [dialOnce] is
 * [RemoteBridge.dialOnce], the one dial Connect makes. [linkUp] says whether a device's link is up now, and
 * [sendForget] asks it to forget this computer over that link.
 */
class RemoteAccess(
    private val store: RemoteDeviceStore,
    private val setup: RemoteSetupClient,
    private val bridge: RemoteBridge,
    private val flow: RemoteSetupFlow,
    private val scope: CoroutineScope,
    private val closeMirror: (adbSerial: String) -> Unit,
    private val dialOnce: (PeerId, Parked) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sendDisable: suspend (PeerId) -> Boolean = bridge::sendDisable,
    private val sendForget: suspend (PeerId) -> Boolean = bridge::sendForget,
    private val linkUp: (PeerId) -> Boolean = { bridge.status.value[it] is BridgeStatus.Up },
) : RemoteDevices {
    override val linked: StateFlow<Map<String, Boolean>> = store.devices
        .map { list -> list.associate { it.hardwareSerial to it.enabled } }
        .stateIn(scope, SharingStarted.Eagerly, store.devices.value.associate { it.hardwareSerial to it.enabled })

    override val linkedDevices: StateFlow<List<RemoteInfo>> = combine(store.devices, bridge.status) { list, status ->
        list.map { remoteInfoOf(it, status[it.id]) }
    }.stateIn(scope, SharingStarted.Eagerly, store.devices.value.map { remoteInfoOf(it, bridge.status.value[it.id]) })

    private val _progress = MutableStateFlow<Map<String, SetupProgress>>(emptyMap())
    override val progress: StateFlow<Map<String, SetupProgress>> = _progress.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val events: Flow<String> = _events.asSharedFlow()

    /**
     * Devices [turnOff] is turning off, or [remove] is removing: the phone answers the Disable by ending the session, which the bridge parks as
     * turned off on the phone. That park is the desktop's own doing, so it says nothing.
     */
    private val turningOff: MutableSet<PeerId> = Collections.synchronizedSet(HashSet())

    init {
        // A new park or remote access turned off closes the device's mirror; a park the phone caused, on a device
        // still turned on here, also says so in the snackbar.
        var before = store.devices.value.associateBy { it.id }
        scope.launch {
            store.devices.collect { list ->
                val now = list.associateBy { it.id }
                for ((id, r) in now) {
                    val old = before[id] ?: continue
                    val newPark = old.parked == null && r.parked != null
                    if (newPark || (old.enabled && !r.enabled)) closeMirror(r.adbSerial)
                    if (!newPark || id in turningOff) continue
                    // The latest record, not this emission's: a turnOff that has finished leaves it disabled.
                    val latest = store.devices.value.firstOrNull { it.id == id } ?: continue
                    if (!r.enabled || !latest.enabled) continue
                    // A Connect that didn't reach the phone parks it again with the reason it had: the Not connected
                    // section's failure line says so, and the phone said nothing new.
                    if (r.parked?.failed == true) continue
                    when (r.parked?.reason) {
                        ParkReason.TurnedOffOnPhone -> _events.emit("${r.name} turned remote access off. Disconnected.")
                        ParkReason.EndedOnPhone -> _events.emit("${r.name} ended the session.")
                        ParkReason.Disconnected, null -> Unit
                    }
                }
                before = now
            }
        }
    }

    private fun record(hardwareSerial: String): RemoteDeviceRecord? =
        store.devices.value.firstOrNull { it.hardwareSerial == hardwareSerial }

    override fun start(device: Device) {
        val key = device.setupKey()
        var started = false
        _progress.update {
            if (it[key] is SetupProgress.Running) it
            else {
                started = true
                it + (key to SetupProgress.Running(SetupStep.RemoteDebugging, device.isTcp))
            }
        }
        if (!started) return
        scope.launch { flow.run(device).collect { p -> _progress.update { it + (key to p) } } }
    }

    override suspend fun turnOff(hardwareSerial: String, usb: Device?): String {
        val record = store.devices.value.firstOrNull { it.hardwareSerial == hardwareSerial }
            ?: return "This phone isn't linked for remote access."
        turningOff += record.id
        val told = try {
            val told = if (usb != null) setup.disable(usb) else sendDisable(record.id)
            store.setEnabled(record.id, false)
            // The phone's EndSession may have parked it as turned off there: only "off here" remains.
            store.setParked(record.id, null)
            told
        } finally {
            turningOff -= record.id
        }
        return if (told) "Remote access is off for ${record.name}."
        else "Remote access is off here. ${record.name} couldn't be told; it turns off when you plug it in or turn it off on the phone."
    }

    override suspend fun disconnect(hardwareSerial: String): String {
        val record = record(hardwareSerial) ?: return "This phone isn't linked for remote access."
        store.setParked(record.id, Parked(ParkReason.Disconnected, clock()))
        return "Disconnected from ${record.name}. It won't reconnect until you press Connect."
    }

    override fun connect(hardwareSerial: String): Boolean {
        val record = record(hardwareSerial) ?: return false
        // Before connectAgain: the bridge must know this dial is a one-off when it sees the device enabled.
        dialOnce(record.id, record.parked ?: Parked(ParkReason.Disconnected, clock()))
        store.connectAgain(record.id)
        return true
    }

    override fun forget(hardwareSerial: String) {
        val record = record(hardwareSerial) ?: return
        store.remove(record.id)
    }

    override fun rename(hardwareSerial: String, name: String) {
        val record = record(hardwareSerial) ?: return
        store.rename(record.id, name)
    }

    override suspend fun remove(hardwareSerial: String): String {
        val record = record(hardwareSerial) ?: return "This device isn't linked for remote access."
        // The phone answers Forget by ending the session: a park this computer caused, so it says nothing.
        turningOff += record.id
        val told = try {
            // A half-dead link mustn't hold Remove up; cancellation still ends it (withTimeoutOrNull rethrows it).
            val told = linkUp(record.id) && withTimeoutOrNull(FORGET_TIMEOUT) { sendForget(record.id) } == true
            store.remove(record.id)
            told
        } finally {
            turningOff -= record.id
        }
        closeMirror(record.adbSerial)
        return if (told) "${record.name} removed." else "${record.name} removed. It may still list this computer."
    }
}
