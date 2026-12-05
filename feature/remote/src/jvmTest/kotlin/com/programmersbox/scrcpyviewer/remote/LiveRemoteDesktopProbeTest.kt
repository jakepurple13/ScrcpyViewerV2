package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.DeviceTracker
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import com.programmersbox.scrcpyviewer.adb.optionsKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/**
 * The desktop side end to end on a real device: skipped unless `REMOTE_PROBE_SERIAL` names a USB device with the
 * companion installed (`ADB` may name the adb binary). Puts adbd in network mode, links over the setup socket, lets
 * the bridge and connector bring up `127.0.0.1:<port>` through iroh's public relays, runs a shell command over it,
 * then forgets the link and puts adbd back on USB.
 */
class LiveRemoteDesktopProbeTest {
    private val serial: String? = System.getenv("REMOTE_PROBE_SERIAL")

    @Test
    fun linksBridgesAndRunsShell(): Unit = runBlocking {
        assumeTrue("set REMOTE_PROBE_SERIAL to run", serial != null)
        val s = serial!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val adb = AdbClient({ Path.of(System.getenv("ADB") ?: "adb") })
        val dir = Files.createTempDirectory("remote-probe")
        val store = RemoteDeviceStore(dir.resolve("remote-devices.json"))
        val transport = IrohTransport()
        val identity = DesktopIdentityStore(dir.resolve("remote-identity.json")).loadOrCreate()
        val bridge = RemoteBridge(transport, identity, scope)
        val directory = RemoteDirectory(store, bridge.status, scope)
        val tracker = DeviceTracker(adb, scope, remotes = directory.infos)
        val wireless = WirelessAdb(adb)
        RemoteConnector(wireless, bridge.status, store.devices, tracker.devices, scope)
        bridge.follow(store.devices)
        val setup = RemoteSetupClient(adb, store, transport.peerIdOf(identity), computerName = { "Probe" })
        try {
            assertEquals(0, adb.exec("-s", s, "tcpip", "5555").exitCode)
            delay(3_000)
            adb.exec("-s", s, "wait-for-device")
            val usb = withTimeout(30.seconds) {
                tracker.devices.first { list -> list.any { it.serial == s && it.state == DeviceState.Device && it.info != null } }
            }.first { it.serial == s }
            val linked = assertIs<SetupResult.Linked>(setup.link(usb), "link over the setup socket")
            val record = linked.record
            println("probe: linked ${record.id.short()} on ${record.adbSerial}")
            val started = System.currentTimeMillis()
            val remote = withTimeout(90.seconds) {
                tracker.devices.first { list -> list.any { it.serial == record.adbSerial && it.state == DeviceState.Device } }
            }.first { it.serial == record.adbSerial }
            println("probe: adb sees ${remote.serial} after ${System.currentTimeMillis() - started} ms, path=${remote.remote?.path}")
            assertEquals("remote:${record.hardwareSerial}", remote.optionsKey())
            val echo = adb.exec("-s", record.adbSerial, "shell", "echo ok")
            assertEquals("ok", echo.stdout.trim())
            val forgot = setup.forget(usb)
            println("probe: forget=$forgot")
        } finally {
            store.devices.value.forEach { runCatching { wireless.disconnect(it.adbSerial) } }
            runCatching { adb.exec("-s", s, "usb") }
            bridge.close()
            scope.cancel()
        }
    }
}

