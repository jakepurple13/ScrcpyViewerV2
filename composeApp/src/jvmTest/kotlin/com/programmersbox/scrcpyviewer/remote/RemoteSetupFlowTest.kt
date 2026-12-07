package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import com.programmersbox.scrcpyviewer.adb.AdbOutcome
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The three setup steps of spec 5.3, over the cable and over Wireless Debugging. */
class RemoteSetupFlowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val companion = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    private val store = RemoteDeviceStore(Files.createTempDirectory("flow").resolve("r.json"), portFree = { true })
    private val info = DeviceInfo("Pixel 8", "16", 36, "3A28HW")
    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", "shiba", 3, isTcp = false, info = info)
    private val wifi = Device("192.168.1.42:41234", DeviceState.Device, "device", "Pixel_8", "shiba", 5, isTcp = true, info = info)
    private val deviceId = PeerId("e".repeat(64))
    private val hello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 8")
    private val devices = MutableStateFlow(listOf(usb))
    private val status = MutableStateFlow<Map<PeerId, BridgeStatus>>(emptyMap())
    private val wireless = FakeWirelessAdb()
    private val calls: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** `ip addr` output, or null for a device with no Wi-Fi address. */
    private var wlan: String? = "3: wlan0: <BROADCAST,MULTICAST,UP>\n    inet 192.168.1.42/24 brd 192.168.1.255 scope global wlan0\n"

    @AfterTest
    fun tearDown() {
        companion.close()
        scope.cancel()
    }

    /** Set to make `adb tcpip` fail to start (an IOException, as when the adb binary can't run). */
    @Volatile private var tcpipThrows = false

    private val adb = object : AdbClient({ Path.of("adb") }) {
        override suspend fun exec(vararg args: String): ProcessResult {
            val line = args.joinToString(" ")
            calls += line
            if (tcpipThrows && "tcpip" in line) throw java.io.IOException("Cannot run program \"adb\"")
            return when {
                "forward tcp:0" in line -> ProcessResult(0, "${companion.localPort}\n", "")
                "ip -f inet addr show wlan0" in line -> wlan?.let { ProcessResult(0, it, "") } ?: ProcessResult(1, "", "Device \"wlan0\" does not exist.")
                "echo ok" in line -> ProcessResult(0, "ok\n", "")
                else -> ProcessResult(0, "", "")
            }
        }
    }

    init {
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { companion.accept() }.getOrNull() ?: return@thread
                s.use {
                    readLocalSetup(it.getInputStream()) ?: return@use
                    writeLocalSetup(it.getOutputStream(), LocalSetup.UsbLinked(hello, deviceId, nonce = "N1"))
                }
            }
        }
    }

    private fun flow(backTimeout: kotlin.time.Duration = 5.seconds, testTimeout: kotlin.time.Duration = 5.seconds) = RemoteSetupFlow(
        adb, wireless, RemoteSetupClient(adb, store, PeerId("d".repeat(64)), { "Studio" }, nonce = { "N1" }, retryFor = 3.seconds),
        status, devices, backTimeout = backTimeout, testTimeout = testTimeout, settle = 50.milliseconds,
    )

    /** Plays the device side: [back] reappears after `tcpip`; once linked, the bridge comes up and adb lists the port. */
    private fun device(back: Device?) = scope.launch {
        while (calls.none { "tcpip 5555" in it }) delay(10)
        delay(200)
        if (back != null) devices.value = listOf(back)
        while (store.devices.value.isEmpty()) delay(10)
        val r = store.devices.value.single()
        status.value = mapOf(r.id to BridgeStatus.Up(LinkPath.Direct, 0))
        devices.value = devices.value + Device(r.adbSerial, DeviceState.Device, "device", null, null, 9, isTcp = true)
    }

    private fun steps(p: List<SetupProgress>) = p.map {
        when (it) {
            is SetupProgress.Running -> "run ${it.step}"
            is SetupProgress.Failed -> "fail ${it.step}"
            is SetupProgress.Done -> "done"
        }
    }

    @Test
    fun usbPathRunsThreeSteps(): Unit = runBlocking {
        device(usb.copy(transportId = 4L))
        val p = withTimeout(15.seconds) { flow().run(usb).toList() }
        assertEquals(listOf("run RemoteDebugging", "run Linking", "run Testing", "done"), steps(p))
        assertTrue(calls.any { it == "-s 3A28 tcpip 5555" }, "$calls")
        // The companion never gets WRITE_SECURE_SETTINGS: setup grants nothing a review hasn't seen.
        assertTrue(calls.none { "WRITE_SECURE_SETTINGS" in it }, "$calls")
        assertTrue(calls.any { it.startsWith("-s 127.0.0.1:41000 shell") && "echo ok" in it }, "$calls")
    }

    @Test
    fun noSecureSettingsGrantOnOldAndroidEither(): Unit = runBlocking {
        val old = usb.copy(info = info.copy(sdk = 29))
        devices.value = listOf(old)
        device(old.copy(transportId = 4L))
        withTimeout(15.seconds) { flow().run(old).toList() }
        assertTrue(calls.none { "WRITE_SECURE_SETTINGS" in it }, "$calls")
    }

    @Test
    fun waitsForNewTransport(): Unit = runBlocking {
        val result = async { flow().run(usb).toList() }
        // The old cable entry is still listed: linking must not start.
        delay(1_000)
        assertTrue(calls.none { "am start-foreground-service" in it }, "linked against the restarting adbd: $calls")
        device(usb.copy(transportId = 4L))
        assertEquals("done", steps(withTimeout(15.seconds) { result.await() }).last())
    }

    @Test
    fun wirelessPathReconnectsOnPort5555(): Unit = runBlocking {
        devices.value = listOf(wifi)
        val back = Device("192.168.1.42:5555", DeviceState.Device, "device", "Pixel_8", "shiba", 6, isTcp = true, info = info)
        device(null)
        scope.launch {
            while ("connect 192.168.1.42:5555" !in wireless.calls) delay(10)
            devices.value = listOf(back) + devices.value.filter { it.serial.startsWith("127.") }
        }
        val p = withTimeout(15.seconds) { flow().run(wifi).toList() }
        assertEquals("done", steps(p).last(), "$p")
        assertIs<SetupProgress.Running>(p.first()).also { assertTrue(it.wireless) }
        assertTrue(calls.any { it.startsWith("-s 192.168.1.42:5555 shell am start-foreground-service") }, "$calls")
    }

    @Test
    fun wirelessPathWithoutIpFails(): Unit = runBlocking {
        wlan = null
        devices.value = listOf(wifi)
        val last = withTimeout(10.seconds) { flow().run(wifi).toList() }.last()
        assertEquals(
            SetupProgress.Failed(SetupStep.RemoteDebugging, "Couldn't find this device's Wi-Fi address. Connect it to Wi-Fi, then try again.", wireless = true),
            last,
        )
        assertTrue(calls.none { "tcpip" in it }, "$calls")
    }

    @Test
    fun deviceGoneFailsStep(): Unit = runBlocking {
        devices.value = listOf(usb)
        scope.launch {
            while (calls.none { "tcpip 5555" in it }) delay(10)
            devices.value = emptyList()
        }
        val last = withTimeout(10.seconds) { flow(backTimeout = 1.seconds).run(usb).toList() }.last()
        assertEquals(
            SetupProgress.Failed(SetupStep.RemoteDebugging, "Pixel 8 didn't come back. Plug it in again, then try again."),
            last,
        )
    }

    @Test
    fun testingFailsWithBridgeReason(): Unit = runBlocking {
        scope.launch {
            while (calls.none { "tcpip 5555" in it }) delay(10)
            delay(100)
            devices.value = listOf(usb.copy(transportId = 4L))
            while (store.devices.value.isEmpty()) delay(10)
            status.value = mapOf(store.devices.value.single().id to BridgeStatus.Down("relay unreachable", 0))
        }
        val last = withTimeout(10.seconds) { flow(testTimeout = 1.seconds).run(usb).toList() }.last()
        assertEquals(SetupProgress.Failed(SetupStep.Testing, "relay unreachable"), last)
    }

    @Test
    fun wirelessPathKeysTheRecordByHardwareSerial(): Unit = runBlocking {
        // adb lists the new ip:5555 entry before its info (ro.serialno) has loaded.
        devices.value = listOf(wifi)
        val back = Device("192.168.1.42:5555", DeviceState.Device, "device", "Pixel_8", "shiba", 6, isTcp = true, info = null)
        device(null)
        scope.launch {
            while ("connect 192.168.1.42:5555" !in wireless.calls) delay(10)
            devices.value = listOf(back) + devices.value.filter { it.serial.startsWith("127.") }
        }
        val p = withTimeout(15.seconds) { flow().run(wifi).toList() }
        assertEquals("done", steps(p).last(), "$p")
        assertEquals("3A28HW", store.devices.value.single().hardwareSerial)
    }

    @Test
    fun turnOnAgainOnPort5555WaitsForTheNewTransport(): Unit = runBlocking {
        // Turned off, then on again: the device is already on ip:5555, and that entry stays listed while adbd restarts.
        val old = Device("192.168.1.42:5555", DeviceState.Device, "device", "Pixel_8", "shiba", 6, isTcp = true, info = info)
        devices.value = listOf(old)
        val result = async { flow().run(old).toList() }
        delay(1_000)
        assertTrue(calls.none { "am start-foreground-service" in it }, "linked against the restarting adbd: $calls")
        device(old.copy(transportId = 7L))
        assertEquals("done", steps(withTimeout(15.seconds) { result.await() }).last())
    }

    @Test
    fun anErrorFailsTheStepInsteadOfSpinning(): Unit = runBlocking {
        tcpipThrows = true
        val last = withTimeout(10.seconds) { flow().run(usb).toList() }.last()
        assertIs<SetupProgress.Failed>(last)
        assertEquals(SetupStep.RemoteDebugging, last.step)
        assertTrue("Cannot run program" in last.message, last.message)
    }
}
