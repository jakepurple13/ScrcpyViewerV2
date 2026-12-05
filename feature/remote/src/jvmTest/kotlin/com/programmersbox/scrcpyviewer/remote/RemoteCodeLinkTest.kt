package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The desktop side of linking with a code (spec 5.4): link over the bridge's endpoint, store, learn the serial. */
class RemoteCodeLinkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transport = InMemoryTransport()
    private val store = RemoteDeviceStore(Files.createTempDirectory("codelink").resolve("r.json"), portFree = { true })
    private val bridge = RemoteBridge(transport, SecretIdentity.generate(), scope)
    private val deviceId = transport.peerIdOf(SecretIdentity.generate())
    private val pixel = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 8")
    private val code = PairingCode.parse("482913")!!

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun link(approvalTimeout: kotlin.time.Duration = 30.seconds) =
        RemoteCodeLink(transport, bridge, store, computerName = { "Studio" }, approvalTimeout = approvalTimeout)

    /** The device offers [code]; [approve] is the owner. */
    private fun device(approve: suspend (RemoteControl.Hello, String) -> Boolean) = scope.async {
        offerCode(transport, RelayConfig.Public, code.deriveKeys(), pixel, deviceId, approve)
    }

    @Test
    fun linkStoresWithPlaceholderSerial(): Unit = runBlocking {
        device { _, _ -> true }
        delay(1_000) // the device derives its keys and binds
        val out = assertIs<CodeLinkOutcome.Linked>(withTimeout(30.seconds) { link().link(code) {} })
        val stored = store.devices.value.single()
        assertEquals(deviceId, stored.id)
        assertEquals(codeSerial(deviceId), stored.hardwareSerial)
        assertTrue(stored.enabled)
        assertEquals(stored, out.record)
    }

    @Test
    fun matchCodeReachesCaller(): Unit = runBlocking {
        val onDevice = AtomicReference<String>()
        device { _, match -> onDevice.set(match); true }
        delay(1_000)
        val onDesktop = AtomicReference<String>()
        withTimeout(30.seconds) { link().link(code) { onDesktop.set(it) } }
        assertEquals(onDevice.get(), onDesktop.get())
    }

    @Test
    fun wrongCodeSaysSo(): Unit = runBlocking {
        device { _, _ -> true }
        delay(1_000)
        val out = withTimeout(60.seconds) { link().link(PairingCode.parse("000000")!!) {} }
        assertEquals(
            CodeLinkOutcome.Failed("No device is showing that code. Check the digits, or get a new code on the device."),
            out,
        )
        assertTrue(store.devices.value.isEmpty())
    }

    @Test
    fun declinedSaysSo(): Unit = runBlocking {
        device { _, _ -> false }
        delay(1_000)
        assertEquals(CodeLinkOutcome.Failed("The device didn't allow this computer."), withTimeout(30.seconds) { link().link(code) {} })
        assertTrue(store.devices.value.isEmpty())
    }

    @Test
    fun noAnswerFailsWithReason(): Unit = runBlocking {
        device { _, _ -> delay(10.seconds); true }
        delay(1_000)
        assertEquals(
            CodeLinkOutcome.Failed("No answer from the device. Try again with a new code."),
            withTimeout(30.seconds) { link(approvalTimeout = 500.milliseconds).link(code) {} },
        )
        assertTrue(store.devices.value.isEmpty())
    }

    @Test
    fun remoteEntryInfoTeachesSerial(): Unit = runBlocking {
        val r = store.add(deviceId, pixel, codeSerial(deviceId))
        val devices = MutableStateFlow<List<Device>>(emptyList())
        RemoteSerials(store, devices, scope)
        val info = RemoteInfo(deviceId, "Pixel 8", r.hardwareSerial, DeviceKind.Phone, true, true, null, LinkPath.Direct)
        devices.value = listOf(
            Device(r.adbSerial, DeviceState.Device, "device", "Pixel_8", null, 9, true, DeviceInfo("Pixel 8", "16", 36, "3A28HW"), remote = info),
        )
        withTimeout(5.seconds) { store.devices.first { it.single().hardwareSerial == "3A28HW" } }
    }
}
