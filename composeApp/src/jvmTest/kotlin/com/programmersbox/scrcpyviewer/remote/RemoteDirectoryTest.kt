package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class RemoteDirectoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 10_000L
    private val store = RemoteDeviceStore(Files.createTempDirectory("dir").resolve("r.json"), clock = { now }, portFree = { true })
    private val peer = PeerId("b".repeat(64))
    private val record = store.add(peer, RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Tablet, Edition.Phone, "Tab S9"), "R52W")
    private val status = MutableStateFlow<Map<PeerId, BridgeStatus>>(emptyMap())

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun device(state: DeviceState, raw: String = "device") =
        Device(record.adbSerial, state, raw, "Tab", null, 1, isTcp = true)

    @Test
    fun infoFollowsBridgeStatus(): Unit = runBlocking {
        val dir = RemoteDirectory(store, status, scope, clock = { now })
        val down = dir.infos.value.getValue("127.0.0.1:41000")
        assertEquals(false, down.reachable)
        assertEquals("Tab S9", down.name)
        assertEquals("R52W", down.hardwareSerial)
        assertEquals(DeviceKind.Tablet, down.kind)
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Relay, now))
        val up = withTimeout(5.seconds) { dir.infos.first { it.getValue(record.adbSerial).reachable } }.getValue(record.adbSerial)
        assertEquals(LinkPath.Relay, up.path)
        status.value = mapOf(peer to BridgeStatus.Busy("Studio"))
        val busy = withTimeout(5.seconds) { dir.infos.first { it.getValue(record.adbSerial).busyWith != null } }
        assertEquals("Studio", busy.getValue(record.adbSerial).busyWith)
        store.setEnabled(peer, false)
        withTimeout(5.seconds) { dir.infos.first { !it.getValue(record.adbSerial).enabled } }
    }

    @Test
    fun adbOffIsReachableButNotAdbReady(): Unit = runBlocking {
        val dir = RemoteDirectory(store, status, scope, clock = { now })
        assertEquals(true, dir.infos.value.getValue(record.adbSerial).adbReady, "nothing said yet: assume on")
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now, adbReady = false))
        val info = withTimeout(5.seconds) { dir.infos.first { it.getValue(record.adbSerial).reachable } }.getValue(record.adbSerial)
        assertEquals(false, info.adbReady)
    }

    @Test
    fun touchesLastSeenOnUpAndDown(): Unit = runBlocking {
        RemoteDirectory(store, status, scope, clock = { now })
        now = 20_000
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        withTimeout(5.seconds) { store.devices.first { it.single().lastSeen == 20_000L } }
        now = 30_000
        status.value = mapOf(peer to BridgeStatus.Down("gone", now))
        withTimeout(5.seconds) { store.devices.first { it.single().lastSeen == 30_000L } }
    }

    @Test
    fun connectsWhenLinkComesUp(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow<List<Device>>(emptyList())
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 300.milliseconds)
        delay(200)
        assertTrue(adb.calls.isEmpty(), "nothing while the link is down")
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        withTimeout(5.seconds) { while ("connect 127.0.0.1:41000" !in adb.calls) delay(20) }
    }

    @Test
    fun reconnectsWhenAdbShowsOffline(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Offline, "offline")))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 300.milliseconds)
        withTimeout(5.seconds) { while (adb.calls.count { it == "connect 127.0.0.1:41000" } < 2) delay(20) }
        devices.value = listOf(device(DeviceState.Device))
        delay(200)
        val settled = adb.calls.size
        delay(800)
        assertEquals(settled, adb.calls.size, "no more connects once adb lists it")
    }

    @Test
    fun offlineEntryIsDroppedBeforeConnect(): Unit = runBlocking {
        // Real adb answers "already connected" to a connect while it lists the serial offline: drop it first.
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Offline, "offline")))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 300.milliseconds)
        withTimeout(5.seconds) { while ("connect 127.0.0.1:41000" !in adb.calls) delay(20) }
        val first = adb.calls.indexOf("connect 127.0.0.1:41000")
        assertEquals("disconnect 127.0.0.1:41000", adb.calls.getOrNull(first - 1), "${adb.calls}")
    }

    @Test
    fun placeholderIsOnlyConnected(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Offline, "not reachable")))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 300.milliseconds)
        withTimeout(5.seconds) { while ("connect 127.0.0.1:41000" !in adb.calls) delay(20) }
        assertTrue(adb.calls.none { it.startsWith("disconnect") }, "${adb.calls}")
    }

    @Test
    fun skipsConnectWhenAlreadyListed(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Unauthorized, "unauthorized")))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 200.milliseconds)
        delay(700)
        assertTrue(adb.calls.isEmpty(), "waiting for Allow debugging is not offline: ${adb.calls}")
    }

    @Test
    fun disconnectsRemovedDevice(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Device)))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 200.milliseconds)
        delay(300)
        store.remove(peer)
        withTimeout(5.seconds) { while ("disconnect 127.0.0.1:41000" !in adb.calls) delay(20) }
    }

    @Test
    fun parkedDeviceIsAdbDisconnected(): Unit = runBlocking {
        val adb = FakeWirelessAdb()
        val devices = MutableStateFlow(listOf(device(DeviceState.Device)))
        status.value = mapOf(peer to BridgeStatus.Up(LinkPath.Direct, now))
        RemoteConnector(adb, status, store.devices, devices, scope, retryDelay = 200.milliseconds)
        delay(300)
        store.setParked(peer, Parked(ParkReason.Disconnected, now))
        withTimeout(5.seconds) { while ("disconnect 127.0.0.1:41000" !in adb.calls) delay(20) }
        devices.value = emptyList()
        adb.calls.clear()
        delay(600)
        assertTrue(adb.calls.none { it.startsWith("connect") }, "a parked device is not dialed by adb: ${adb.calls}")
    }

    @Test
    fun infoCarriesPark(): Unit = runBlocking {
        val dir = RemoteDirectory(store, status, scope, clock = { now })
        assertEquals(null, dir.infos.value.getValue(record.adbSerial).parked)
        store.setParked(peer, Parked(ParkReason.EndedOnPhone, now))
        val info = withTimeout(5.seconds) { dir.infos.first { it.getValue(record.adbSerial).parked != null } }
        assertEquals(ParkReason.EndedOnPhone, info.getValue(record.adbSerial).parked?.reason)
    }
}
