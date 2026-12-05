package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Disconnect, Connect and Forget on a linked device, and the snackbar and mirror close a park brings (spec 5.11). */
class RemoteAccessDisconnectTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val now = 50_000L
    private val store = RemoteDeviceStore(Files.createTempDirectory("access").resolve("r.json"), clock = { now }, portFree = { true })
    private val peer = PeerId("c".repeat(64))
    private val record = store.add(peer, RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Galaxy A15"), "R5CX")
    private val transport = InMemoryTransport()
    private val bridge = RemoteBridge(transport, SecretIdentity.generate(), scope)
    private val adb = object : AdbClient({ Path.of("adb") }) {
        override suspend fun exec(vararg args: String): ProcessResult = ProcessResult(0, "", "")
    }
    private val setup = RemoteSetupClient(adb, store, PeerId("d".repeat(64)), { "Studio" })
    private val flow = RemoteSetupFlow(adb, FakeWirelessAdb(), setup, bridge.status, MutableStateFlow<List<Device>>(emptyList()))
    private val closed: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val dialed: MutableList<Pair<PeerId, Parked>> = Collections.synchronizedList(ArrayList())
    /** What sending Disable over the link does; the phone's answer can be played here. */
    @Volatile private var disable: suspend (PeerId) -> Boolean = { true }
    /** Whether the bridge has the phone's link up now. */
    @Volatile private var up = false
    private val forgets: MutableList<PeerId> = Collections.synchronizedList(ArrayList())
    /** What sending Forget over the link does. */
    @Volatile private var forget: suspend (PeerId) -> Boolean = { true }
    private val access = RemoteAccess(
        store, setup, bridge, flow, scope,
        closeMirror = { closed += it },
        dialOnce = { id, ifItFails -> dialed += id to ifItFails },
        clock = { now },
        sendDisable = { disable(it) },
        sendForget = { forgets += it; forget(it) },
        linkUp = { up },
    )
    private val events: MutableList<String> = Collections.synchronizedList(ArrayList())

    init {
        scope.launch { access.events.collect { events += it } }
    }

    @AfterTest
    fun tearDown() = scope.cancel()

    private suspend fun until(what: String, check: () -> Boolean) =
        withTimeout(5.seconds) { while (!check()) delay(20) }.also { assertTrue(check(), what) }

    private fun current() = store.devices.value.single()

    @Test
    fun phoneTurnOffClosesMirrorAndTellsUser(): Unit = runBlocking {
        delay(100)
        store.setParked(peer, Parked(ParkReason.TurnedOffOnPhone, now))
        until("mirror closed") { record.adbSerial in closed }
        until("snackbar") { events.isNotEmpty() }
        assertEquals(listOf("Galaxy A15 turned remote access off. Disconnected."), events.toList())
    }

    @Test
    fun phoneEndedSessionTellsUser(): Unit = runBlocking {
        delay(100)
        store.setParked(peer, Parked(ParkReason.EndedOnPhone, now))
        until("snackbar") { events.isNotEmpty() }
        assertEquals(listOf("Galaxy A15 ended the session."), events.toList())
        assertEquals(listOf(record.adbSerial), closed.toList())
    }

    @Test
    fun desktopDisconnectParksWithoutEvent(): Unit = runBlocking {
        delay(100)
        val text = access.disconnect(record.hardwareSerial)
        assertEquals("Disconnected from Galaxy A15. It won't reconnect until you press Connect.", text)
        assertEquals(Parked(ParkReason.Disconnected, now), current().parked)
        until("mirror closed") { record.adbSerial in closed }
        delay(300)
        assertTrue(events.isEmpty(), "$events")
    }

    @Test
    fun desktopTurnOffEmitsNoPhoneEvent(): Unit = runBlocking {
        delay(100)
        // The phone answers the Disable with EndSession, which the bridge parks while turnOff is still running.
        disable = { id -> store.setParked(id, Parked(ParkReason.TurnedOffOnPhone, now)); delay(200); true }
        assertEquals("Remote access is off for Galaxy A15.", access.turnOff(record.hardwareSerial, usb = null))
        assertEquals(false, current().enabled)
        assertNull(current().parked, "only enabled = false remains")
        until("mirror closed") { record.adbSerial in closed }
        delay(300)
        assertTrue(events.isEmpty(), "$events")
    }

    @Test
    fun parkOfDisabledRecordEmitsNothing(): Unit = runBlocking {
        store.setEnabled(peer, false)
        delay(100)
        store.setParked(peer, Parked(ParkReason.TurnedOffOnPhone, now))
        delay(300)
        assertTrue(events.isEmpty(), "$events")
    }

    @Test
    fun connectClearsParkAndDialsOnce(): Unit = runBlocking {
        val park = Parked(ParkReason.EndedOnPhone, 1_000)
        store.setParked(peer, park)
        store.setEnabled(peer, false)
        access.connect(record.hardwareSerial)
        assertEquals(listOf(peer to park), dialed.toList())
        assertEquals(true, current().enabled)
        assertNull(current().parked)
    }

    @Test
    fun connectWithoutParkDialsWithDisconnected(): Unit = runBlocking {
        store.setEnabled(peer, false)
        access.connect(record.hardwareSerial)
        assertEquals(listOf(peer to Parked(ParkReason.Disconnected, now)), dialed.toList())
        assertEquals(true, current().enabled)
    }

    @Test
    fun failedConnectEmitsNoEvent(): Unit = runBlocking {
        delay(100)
        store.setParked(peer, Parked(ParkReason.EndedOnPhone, 1_000))
        until("the phone's own park says so") { events.isNotEmpty() }
        events.clear()
        access.connect(record.hardwareSerial)
        delay(100)
        // The one dial didn't reach the phone: the bridge parks it again, with the same reason, as failed.
        store.setParked(peer, Parked(ParkReason.EndedOnPhone, 1_000, failed = true))
        delay(300)
        assertTrue(events.isEmpty(), "$events")
    }

    @Test
    fun forgetRemovesRecord(): Unit = runBlocking {
        access.forget(record.hardwareSerial)
        assertTrue(store.devices.value.isEmpty())
    }

    @Test
    fun removeReachableSendsForget(): Unit = runBlocking {
        up = true
        val said = access.remove(record.hardwareSerial)
        assertEquals(listOf(peer), forgets.toList(), "the phone is told to forget this computer")
        assertTrue(store.devices.value.isEmpty())
        assertEquals("Galaxy A15 removed.", said)
        assertTrue(record.adbSerial in closed, "its mirror closes")
        delay(200)
        assertTrue(events.isEmpty(), "no phone event: $events")
    }

    @Test
    fun removeUnreachableOnlyLocal(): Unit = runBlocking {
        up = false
        val said = access.remove(record.hardwareSerial)
        assertEquals(emptyList(), forgets.toList(), "nothing is sent to a phone that isn't reachable")
        assertTrue(store.devices.value.isEmpty())
        assertEquals("Galaxy A15 removed. It may still list this computer.", said)
    }

    @Test
    fun renameTrimsAndBlankKeepsName(): Unit = runBlocking {
        access.rename(record.hardwareSerial, "  Desk phone ")
        assertEquals("Desk phone", current().name)
        access.rename(record.hardwareSerial, "  ")
        assertEquals("Desk phone", current().name)
    }

    @Test
    fun linkedDevicesFollowTheStore(): Unit = runBlocking {
        until("one linked") { access.linkedDevices.value.size == 1 }
        val info = access.linkedDevices.value.single()
        assertEquals("Galaxy A15", info.name)
        assertEquals("R5CX", info.hardwareSerial)
        assertEquals(false, info.reachable)
        access.rename(record.hardwareSerial, "Desk phone")
        until("renamed") { access.linkedDevices.value.singleOrNull()?.name == "Desk phone" }
        access.forget(record.hardwareSerial)
        until("gone") { access.linkedDevices.value.isEmpty() }
    }

    @Test
    fun removeWhenForgetFailsSaysSo(): Unit = runBlocking {
        up = true
        forget = { false }
        val said = access.remove(record.hardwareSerial)
        assertEquals(listOf(peer), forgets.toList())
        assertTrue(store.devices.value.isEmpty(), "removed here anyway")
        assertEquals("Galaxy A15 removed. It may still list this computer.", said)
    }

    @Test
    fun removeWhenForgetTimesOutSaysSo(): Unit = runBlocking {
        up = true
        forget = { delay(60_000); true }
        val started = System.nanoTime()
        val said = access.remove(record.hardwareSerial)
        val took = (System.nanoTime() - started) / 1_000_000
        assertTrue(took in 1_500..5_000, "gives up after about 2 s: $took ms")
        assertTrue(store.devices.value.isEmpty(), "removed here anyway")
        assertEquals("Galaxy A15 removed. It may still list this computer.", said)
    }

    @Test
    fun connectSaysWhetherItDialed(): Unit = runBlocking {
        assertTrue(access.connect(record.hardwareSerial))
        assertEquals(false, access.connect("nope"))
    }
}
