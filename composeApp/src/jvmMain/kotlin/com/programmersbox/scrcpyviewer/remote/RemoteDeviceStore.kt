package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.state.JsonFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.util.Base64

/** Local ports linked devices are served on, one fixed port each, so a device's adb serial never changes. */
val REMOTE_PORTS = 41000..41999

/** Why a linked device is parked: the app stops dialing it until the user connects again. */
@Serializable
enum class ParkReason { TurnedOffOnPhone, EndedOnPhone, Disconnected }

/** A device the app does not dial. [since] is when it was parked; [failed] is set when the last Connect did not reach it. */
@Serializable
data class Parked(val reason: ParkReason, val since: Long, val failed: Boolean = false)

/**
 * A device linked to this computer for remote access (spec 5.1): its iroh [id], the [hardwareSerial] its USB and
 * Wi-Fi links share, and the local [port] adb reaches it on. [enabled] is whether remote access is on for it.
 */
@Serializable
data class RemoteDeviceRecord(
    val id: PeerId,
    val name: String,
    val hardwareSerial: String,
    val kind: DeviceKind,
    val edition: Edition,
    val port: Int,
    val enabled: Boolean = true,
    val linkedAt: Long,
    val lastSeen: Long? = null,
    val parked: Parked? = null,
) {
    /** The serial adb lists this device under once connected. */
    val adbSerial: String get() = "127.0.0.1:$port"
}

/** True when nothing listens on loopback [port]. */
fun localPortFree(port: Int): Boolean =
    runCatching { ServerSocket(port, 1, InetAddress.getLoopbackAddress()).close() }.isSuccess

/** The linked devices, in `remote-devices.json`. */
class RemoteDeviceStore(
    file: Path,
    private val clock: () -> Long = System::currentTimeMillis,
    private val portFree: (Int) -> Boolean = ::localPortFree,
) {
    private val store = JsonFile(file, ListSerializer(RemoteDeviceRecord.serializer())) { emptyList() }
    private val lock = Any()
    private val _devices = MutableStateFlow(store.load())
    val devices: StateFlow<List<RemoteDeviceRecord>> = _devices.asStateFlow()

    /**
     * Stores the device [id] answered with [hello]. A known [id] is renamed. A known [hardwareSerial] (the phone was
     * linked again and has a new id) takes the new id, name and kind, and keeps its port, so its adb serial and
     * options stay; linking turns remote access back on and clears its park. A
     * placeholder serial keeps the real one already stored. Otherwise a new record gets the lowest free port in [REMOTE_PORTS].
     */
    fun add(id: PeerId, hello: RemoteControl.Hello, hardwareSerial: String): RemoteDeviceRecord = synchronized(lock) {
        val list = _devices.value
        val known = list.firstOrNull { it.id == id } ?: list.firstOrNull { it.hardwareSerial == hardwareSerial }
        // A placeholder ([codeSerial]) never replaces a serial adb already reported for this device.
        val serial = if (known != null && hardwareSerial == codeSerial(id)) known.hardwareSerial else hardwareSerial
        val record = known?.copy(id = id, name = hello.name, hardwareSerial = serial, kind = hello.kind, edition = hello.edition, enabled = true, parked = null)
            ?: RemoteDeviceRecord(id, hello.name, hardwareSerial, hello.kind, hello.edition, freePort(list), linkedAt = clock())
        save(if (known == null) list + record else list.map { if (it === known) record else it })
        record
    }

    /**
     * Gives [id]'s record the hardware serial adb reported, in place of a placeholder ([codeSerial]). Another record
     * with that serial is the same phone linked earlier: it is dropped, and [id]'s record (its link is live) keeps its
     * own port. Options follow the serial, so they carry over.
     */
    fun learnSerial(id: PeerId, serial: String) = synchronized(lock) {
        val list = _devices.value
        val mine = list.firstOrNull { it.id == id } ?: return@synchronized
        if (mine.hardwareSerial == serial) return@synchronized
        save(list.filterNot { it.id != id && it.hardwareSerial == serial }.map { if (it.id == id) it.copy(hardwareSerial = serial) else it })
    }

    fun remove(id: PeerId) = synchronized(lock) { save(_devices.value.filterNot { it.id == id }) }

    /** Names [id] [name], trimmed; a blank name keeps the old one. Linking it again takes the name the device sends. */
    fun rename(id: PeerId, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        update(id) { it.copy(name = trimmed) }
    }

    fun setEnabled(id: PeerId, on: Boolean) = update(id) { it.copy(enabled = on) }

    fun setParked(id: PeerId, parked: Parked?) = update(id) { it.copy(parked = parked) }

    /** Turns remote access on and clears the park in one save. */
    fun connectAgain(id: PeerId) = update(id) { it.copy(enabled = true, parked = null) }

    fun touch(id: PeerId, at: Long) = update(id) { it.copy(lastSeen = at) }

    fun byAdbSerial(serial: String): RemoteDeviceRecord? = _devices.value.firstOrNull { it.adbSerial == serial }

    private fun update(id: PeerId, transform: (RemoteDeviceRecord) -> RemoteDeviceRecord) = synchronized(lock) {
        val list = _devices.value
        if (list.none { it.id == id }) return@synchronized
        save(list.map { if (it.id == id) transform(it) else it })
    }

    private fun freePort(list: List<RemoteDeviceRecord>): Int {
        val used = list.mapTo(HashSet()) { it.port }
        return REMOTE_PORTS.firstOrNull { it !in used && portFree(it) }
            ?: error("No free local port for another linked device")
    }

    private fun save(list: List<RemoteDeviceRecord>) {
        store.save(list)
        _devices.value = list
    }
}

/** This computer's lasting iroh identity, in an owner-only `remote-identity.json`: linked devices trust its id. */
class DesktopIdentityStore(file: Path) {
    @Serializable
    private data class Stored(val secret: String? = null)

    private val store = JsonFile(file, Stored.serializer(), ownerOnly = true) { Stored() }

    private var cached: SecretIdentity? = null

    /** The identity, the same for every caller while the app runs, even when the file can't be written. */
    @Synchronized
    fun loadOrCreate(): SecretIdentity {
        cached?.let { return it }
        store.load().secret?.let { b64 ->
            runCatching { Base64.getDecoder().decode(b64) }.getOrNull()?.takeIf { it.size == 32 }
                ?.let { return SecretIdentity(it).also { id -> cached = id } }
        }
        val fresh = SecretIdentity.generate()
        cached = fresh
        store.save(Stored(Base64.getEncoder().encodeToString(fresh.bytes)))
        return fresh
    }
}
