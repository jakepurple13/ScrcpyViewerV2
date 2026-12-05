package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RemoteSetupClientTest {
    private val companion = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    private val store = RemoteDeviceStore(Files.createTempDirectory("setup").resolve("r.json"), portFree = { true })
    private val desktopId = PeerId("d".repeat(64))
    private val deviceId = PeerId("e".repeat(64))
    private val deviceHello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 8")
    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", "shiba", 3, isTcp = false,
        info = DeviceInfo("Pixel 8", "16", 36, "3A28HW"))

    @AfterTest
    fun tearDown() = companion.close()

    /** adb as a script: records each call; `forward tcp:0` answers with the fake companion's port. */
    private inner class ScriptedAdb(val forwardFails: Boolean = false) : AdbClient({ Path.of("adb") }) {
        val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
        override suspend fun exec(vararg args: String): ProcessResult {
            val line = args.joinToString(" ")
            calls += line
            return when {
                "forward tcp:0" in line && forwardFails -> ProcessResult(1, "", "error: device offline")
                "forward tcp:0" in line -> ProcessResult(0, "${companion.localPort}\n", "")
                else -> ProcessResult(0, "", "")
            }
        }
    }

    /** The companion: drops the first [dropFirst] connections unanswered, then answers each request with [answer]. */
    private fun serve(dropFirst: Int = 0, answer: (LocalSetup) -> LocalSetup?): AtomicInteger {
        val seen = AtomicInteger()
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { companion.accept() }.getOrNull() ?: return@thread
                s.use {
                    if (seen.incrementAndGet() <= dropFirst) return@use
                    val m = readLocalSetup(it.getInputStream()) ?: return@use
                    answer(m)?.let { a -> writeLocalSetup(it.getOutputStream(), a) }
                }
            }
        }
        return seen
    }

    private fun client(adb: AdbClient, retryFor: kotlin.time.Duration = 3.seconds, relay: RelayConfig = RelayConfig.Public) =
        RemoteSetupClient(adb, store, desktopId, computerName = { "Studio" }, nonce = { "N1" }, retryFor = retryFor, relay = { relay })

    @Test
    fun usbLinkCarriesRelay(): Unit = runBlocking {
        val requests = Collections.synchronizedList(ArrayList<LocalSetup>())
        serve { requests += it; LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") }
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        assertIs<SetupResult.Linked>(client(ScriptedAdb(), relay = custom).link(usb))
        assertEquals(custom.urls, assertIs<LocalSetup.UsbLink>(requests.single()).relayUrls)
    }

    @Test
    fun usbLinkWithPublicRelaySendsNoUrls(): Unit = runBlocking {
        var request: LocalSetup? = null
        serve { request = it; LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") }
        assertIs<SetupResult.Linked>(client(ScriptedAdb()).link(usb))
        assertEquals(emptyList(), assertIs<LocalSetup.UsbLink>(request).relayUrls)
    }

    @Test
    fun linkStoresDevice(): Unit = runBlocking {
        var request: LocalSetup? = null
        serve { request = it; LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") }
        val adb = ScriptedAdb()
        val result = assertIs<SetupResult.Linked>(client(adb).link(usb))
        assertEquals(deviceId, result.record.id)
        assertEquals("3A28HW", result.record.hardwareSerial)
        assertEquals(listOf(result.record), store.devices.value)
        val link = assertIs<LocalSetup.UsbLink>(request)
        assertEquals(desktopId, link.desktopId)
        assertEquals("Studio", link.desktop.name)
        assertEquals(DeviceKind.Computer, link.desktop.kind)
        assertTrue(adb.calls.any { "am start-foreground-service" in it && EXTRA_SETUP_NONCE in it && "N1" in it }, "${adb.calls}")
        assertTrue(adb.calls.any { it.startsWith("-s 3A28 forward --remove tcp:${companion.localPort}") }, "${adb.calls}")
    }

    @Test
    fun wrongNonceIsRefused(): Unit = runBlocking {
        serve { LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "someone-else") }
        val failed = assertIs<SetupResult.Failed>(client(ScriptedAdb()).link(usb))
        assertEquals("Another app answered for the companion. Remote access wasn't set up.", failed.message)
        assertTrue(store.devices.value.isEmpty())
    }

    @Test
    fun retriesUntilSocketAnswers(): Unit = runBlocking {
        val seen = serve(dropFirst = 2) { LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") }
        assertIs<SetupResult.Linked>(client(ScriptedAdb()).link(usb))
        assertEquals(3, seen.get())
    }

    @Test
    fun noAnswerFails(): Unit = runBlocking {
        serve(dropFirst = Int.MAX_VALUE) { null }
        val failed = assertIs<SetupResult.Failed>(client(ScriptedAdb(), retryFor = 1.seconds).link(usb))
        assertEquals("The companion app didn't answer. Open it once on the phone, then try again.", failed.message)
    }

    @Test
    fun companionRefusalIsShownAsItIs(): Unit = runBlocking {
        serve { LocalSetup.Done(false, "Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU.") }
        val failed = assertIs<SetupResult.Failed>(client(ScriptedAdb()).link(usb))
        assertEquals("Remote access isn't available on this device: it needs a 64-bit ARM or x86_64 CPU.", failed.message)
    }

    @Test
    fun forwardIsRemovedOnFailure(): Unit = runBlocking {
        serve { LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "bad") }
        val adb = ScriptedAdb()
        client(adb).link(usb)
        assertTrue(adb.calls.any { "forward --remove" in it }, "${adb.calls}")
    }

    @Test
    fun notificationsGrantedOnSdk33(): Unit = runBlocking {
        serve { LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") }
        val adb = ScriptedAdb()
        client(adb).link(usb)
        assertTrue(adb.calls.any { "pm grant com.programmersbox.scrcpyviewer.capture android.permission.POST_NOTIFICATIONS" in it })
        val old = ScriptedAdb()
        client(old).link(usb.copy(info = usb.info!!.copy(sdk = 30)))
        assertTrue(old.calls.none { "POST_NOTIFICATIONS" in it })
    }

    @Test
    fun disableAndForgetUpdateTheStore(): Unit = runBlocking {
        val requests = Collections.synchronizedList(ArrayList<LocalSetup>())
        serve { m ->
            requests += m
            if (m is LocalSetup.UsbLink) LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") else LocalSetup.Done(true, nonce = "N1")
        }
        val c = client(ScriptedAdb())
        c.link(usb)
        assertTrue(c.disable(usb))
        assertEquals(false, store.devices.value.single().enabled)
        assertTrue(c.forget(usb))
        assertTrue(store.devices.value.isEmpty())
        assertEquals(listOf(LocalSetup.Disable, LocalSetup.Forget(desktopId)), requests.drop(1))
    }

    @Test
    fun disableRefusesWrongNonce(): Unit = runBlocking {
        serve { m -> if (m is LocalSetup.UsbLink) LocalSetup.UsbLinked(deviceHello, deviceId, nonce = "N1") else LocalSetup.Done(true, nonce = "x") }
        val c = client(ScriptedAdb())
        c.link(usb)
        assertEquals(false, c.disable(usb))
        assertEquals(true, store.devices.value.single().enabled)
    }
}
