package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Linked devices as the device list sees them: one [RemoteInfo] per device, keyed by its adb serial
 * (`127.0.0.1:<port>`), from the store and the bridge's [status]. It also records when each link came up or went
 * down ([RemoteDeviceStore.touch]), which the list shows as "seen N min ago".
 */
class RemoteDirectory(
    private val store: RemoteDeviceStore,
    status: StateFlow<Map<PeerId, BridgeStatus>>,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val infos: StateFlow<Map<String, RemoteInfo>> = combine(store.devices, status, ::infosOf)
        .stateIn(scope, SharingStarted.Eagerly, infosOf(store.devices.value, status.value))

    init {
        scope.launch {
            var wasUp = emptySet<PeerId>()
            status.collect { m ->
                val up = m.filterValues { it is BridgeStatus.Up }.keys
                (up - wasUp).forEach { store.touch(it, clock()) }
                (wasUp - up).forEach { store.touch(it, clock()) }
                wasUp = up
            }
        }
    }

    private fun infosOf(records: List<RemoteDeviceRecord>, status: Map<PeerId, BridgeStatus>): Map<String, RemoteInfo> =
        records.associate { r -> r.adbSerial to remoteInfoOf(r, status[r.id]) }
}

/** How the device list and Settings see the linked device [r], whose link is in [status]. */
fun remoteInfoOf(r: RemoteDeviceRecord, status: BridgeStatus?): RemoteInfo = RemoteInfo(
    peer = r.id,
    name = r.name,
    hardwareSerial = r.hardwareSerial,
    kind = r.kind,
    enabled = r.enabled,
    reachable = status is BridgeStatus.Up,
    lastSeen = r.lastSeen,
    path = (status as? BridgeStatus.Up)?.path,
    busyWith = (status as? BridgeStatus.Busy)?.computer,
    adbReady = (status as? BridgeStatus.Up)?.adbReady ?: true,
    parked = r.parked,
)

/**
 * Keeps adb connected to linked devices (spec 5.1): `adb connect 127.0.0.1:<port>` when a device's link is up and adb
 * doesn't list it, or lists it offline, at most once per [retryDelay]; `adb disconnect` when a device is removed,
 * remote access is turned off for it, or it is parked (disconnected until the user connects again). A device waiting
 * for "Allow debugging?" (unauthorized) is listed, so it is left alone.
 */
/** The raw state of the tracker's placeholder for a linked device adb doesn't list. */
internal const val NOT_REACHABLE = "not reachable"

class RemoteConnector(
    private val wireless: WirelessAdb,
    private val status: StateFlow<Map<PeerId, BridgeStatus>>,
    private val records: StateFlow<List<RemoteDeviceRecord>>,
    private val devices: StateFlow<List<Device>>,
    scope: CoroutineScope,
    private val retryDelay: Duration = 2.seconds,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutex = Mutex()
    private val lastTry = HashMap<PeerId, Long>()
    private var known = emptySet<String>()

    init {
        scope.launch { combine(status, records, devices) { _, _, _ -> }.collect { reconcile() } }
        scope.launch {
            while (isActive) {
                delay(retryDelay)
                reconcile()
            }
        }
    }

    private suspend fun reconcile() = mutex.withLock {
        val enabled = records.value.filter { it.enabled && it.parked == null }
        val serials = enabled.mapTo(HashSet()) { it.adbSerial }
        (known - serials).forEach { runCatching { wireless.disconnect(it) } }
        known = serials
        val now = clock()
        for (r in enabled) {
            if (status.value[r.id] !is BridgeStatus.Up) continue
            val listed = devices.value.firstOrNull { it.serial == r.adbSerial }
            if (listed != null && listed.state != DeviceState.Offline) continue
            val last = lastTry[r.id]
            if (last != null && now - last < retryDelay.inWholeMilliseconds) continue
            lastTry[r.id] = now
            // adb answers "already connected" while it lists the serial offline: drop the stuck entry first. The
            // tracker's placeholder for a device adb doesn't list ("not reachable") needs no disconnect.
            if (listed != null && listed.rawState != NOT_REACHABLE) runCatching { wireless.disconnect(r.adbSerial) }
            runCatching { wireless.connect(r.adbSerial) }
        }
    }
}
