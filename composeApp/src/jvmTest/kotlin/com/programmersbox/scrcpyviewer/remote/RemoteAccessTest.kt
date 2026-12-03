package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Setting up remote access from the Devices screen: `adb tcpip`, then linking once adbd is back on the cable. */
class RemoteAccessTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val companion = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    private val store = RemoteDeviceStore(Files.createTempDirectory("access").resolve("r.json"), portFree = { true })
    private val info = DeviceInfo("Pixel 8", "16", 36, "3A28HW")
    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", "shiba", 3, isTcp = false, info = info)
    private val hello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 8")

    @AfterTest
    fun tearDown() {
        companion.close()
        scope.cancel()
    }

    private val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val adb = object : AdbClient({ Path.of("adb") }) {
        override suspend fun exec(vararg args: String): ProcessResult {
            val line = args.joinToString(" ")
            calls += line
            return if ("forward tcp:0" in line) ProcessResult(0, "${companion.localPort}\n", "") else ProcessResult(0, "", "")
        }
    }

    init {
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { companion.accept() }.getOrNull() ?: return@thread
                s.use {
                    readLocalSetup(it.getInputStream()) ?: return@use
                    writeLocalSetup(it.getOutputStream(), LocalSetup.UsbLinked(hello, PeerId("e".repeat(64)), nonce = "N1"))
                }
            }
        }
    }

    @Test
    fun setUpWaitsForAdbdToComeBack(): Unit = runBlocking {
        val devices = MutableStateFlow(listOf(usb))
        val setup = RemoteSetupClient(adb, store, PeerId("d".repeat(64)), { "Studio" }, nonce = { "N1" }, retryFor = 3.seconds)
        val bridge = RemoteBridge(InMemoryTransport(), SecretIdentity.generate(), scope)
        val access = RemoteAccess(adb, store, setup, bridge, devices, scope)
        val result = async { access.setUp(usb) }
        // adbd hasn't dropped yet, or the tracker hasn't published the drop: the old cable entry is still listed.
        delay(1_800)
        assertTrue(calls.none { "am start-foreground-service" in it }, "linked against the restarting adbd: $calls")
        devices.value = listOf(usb.copy(transportId = 4L))
        assertEquals("Remote access is on for Pixel 8.", withTimeout(10.seconds) { result.await() })
        bridge.close()
    }
}
