package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import com.programmersbox.scrcpyviewer.remote.ParkReason
import com.programmersbox.scrcpyviewer.remote.Parked
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A phone reached through remote access: its row's chip when it is down, off or busy, and its menu items. */
@OptIn(ExperimentalComposeUiApi::class)
class RemoteRowTest {
    private val info = DeviceInfo("SM-A156U1", "15", 35, "R5CX12GDWPZ")
    private val usb = Device("R5CX12GDWPZ", DeviceState.Device, "device", "SM_A156U1", null, 1, false, info)
    private val now = 1_000_000_000L

    private fun remote(r: RemoteInfo) = Device(
        "127.0.0.1:41000",
        if (r.reachable) DeviceState.Device else DeviceState.Offline,
        if (r.reachable) "device" else "not reachable",
        null, null, null, true, info.takeIf { r.reachable }, remote = r,
    )

    @Test
    fun notReachableRowDisablesMirror() {
        val down = remote(remoteInfo(hardwareSerial = "R5CX12GDWPZ", reachable = false, lastSeen = now - 5 * 60_000))
        val link = linkDevices(listOf(down)).single()
        assertTrue(link.unreachable)
        assertEquals("Not reachable · seen 5 min ago", chipStatus(link.primary, switching = false, now = now).label)
        assertEquals("Not reachable · seen never", chipStatus(remote(remoteInfo(reachable = false)), false, now).label)
        val state = DevicesUiState(devices = listOf(down), adbConnected = true, selectedSerial = down.serial)
        assertFalse(state.devices.single().state == DeviceState.Device, "an Offline entry: Mirror is disabled")
        assertNull(wifiButtonState(down, state))
    }

    @Test
    fun disabledRowSaysRemoteAccessOff() {
        val off = remote(remoteInfo(reachable = false, enabled = false))
        assertEquals("Remote access off", chipStatus(off, false, now).label)
    }

    @Test
    fun busyRowSaysInUse() {
        val busy = remote(remoteInfo(reachable = false).copy(busyWith = "Studio Mac"))
        assertEquals("In use by Studio Mac", chipStatus(busy, false, now).label)
    }

    @Test
    fun noWifiButtonWithoutCable() = onEdt {
        val up = remote(remoteInfo(hardwareSerial = "R5CX12GDWPZ"))
        val state = DevicesUiState(devices = listOf(up), adbConnected = true, selectedSerial = up.serial)
        assertNull(wifiButtonState(up, state))
        val texts = menuTexts(linkDevices(listOf(up)).single(), mapOf("R5CX12GDWPZ" to true))
        assertEquals(listOf("Mirror", "double-click", "Disconnect", "Turn off remote access"), texts)
    }

    @Test
    fun disconnectItemLabel() = onEdt {
        val up = remote(remoteInfo(hardwareSerial = "R5CX12GDWPZ"))
        // A remote-only row: "Disconnect".
        assertEquals(
            listOf("Mirror", "double-click", "Disconnect", "Turn off remote access"),
            menuTexts(linkDevices(listOf(up)).single(), mapOf("R5CX12GDWPZ" to true)),
        )
        // The same phone on Wi-Fi too: "Disconnect remote", next to Wi-Fi's own disconnect.
        val wifi = Device("192.168.1.42:5555", DeviceState.Device, "device", "SM_A156U1", null, 2, true, info)
        val both = menuTexts(LinkedDevice(null, wifi, up), mapOf("R5CX12GDWPZ" to true))
        assertEquals(
            listOf("Disconnect Wi-Fi", "Disconnect remote", "Turn off remote access"),
            both.filter { it.startsWith("Disconnect") || it.startsWith("Turn") },
        )
        // Parked: no Disconnect (it already is).
        val parked = remote(
            remoteInfo(hardwareSerial = "R5CX12GDWPZ", reachable = false).copy(parked = Parked(ParkReason.Disconnected, now)),
        )
        assertFalse("Disconnect" in menuTexts(LinkedDevice(null, null, parked), mapOf("R5CX12GDWPZ" to true)))
        // Clicking it disconnects the phone by its hardware serial.
        val disconnected = mutableListOf<String>()
        menuTexts(linkDevices(listOf(up)).single(), mapOf("R5CX12GDWPZ" to true), click = "Disconnect", onDisconnectRemote = { disconnected += it })
        assertEquals(listOf("R5CX12GDWPZ"), disconnected)
    }

    @Test
    fun parkedRemoteOnUsbOffersConnect() = onEdt {
        // On its cable, a phone whose remote link is parked stays in the list: its menu brings the link back.
        val parked = remote(
            remoteInfo(hardwareSerial = "R5CX12GDWPZ", reachable = false).copy(parked = Parked(ParkReason.Disconnected, now)),
        )
        val link = LinkedDevice(usb, null, parked)
        val texts = menuTexts(link, mapOf("R5CX12GDWPZ" to true))
        assertTrue("Connect remote" in texts, "$texts")
        assertFalse("Disconnect" in texts, "$texts")
        val connected = mutableListOf<String>()
        menuTexts(link, mapOf("R5CX12GDWPZ" to true), click = "Connect remote", onConnectRemote = { connected += it })
        assertEquals(listOf("R5CX12GDWPZ"), connected)
        // Not parked: no Connect remote.
        val up = remote(remoteInfo(hardwareSerial = "R5CX12GDWPZ"))
        assertFalse("Connect remote" in menuTexts(LinkedDevice(usb, null, up), mapOf("R5CX12GDWPZ" to true)))
    }

    @Test
    fun setUpItemOnlyOnUsbRow() = onEdt {
        assertEquals(
            listOf("Mirror", "double-click", "Connect over Wi-Fi", "Set up remote access"),
            menuTexts(LinkedDevice(usb, null), emptyMap()),
        )
        // Linked but turned off: on its cable it can be turned back on (no new link).
        assertEquals(
            listOf("Mirror", "double-click", "Connect over Wi-Fi", "Turn on remote access"),
            menuTexts(LinkedDevice(usb, null), mapOf("R5CX12GDWPZ" to false)),
        )
        // No cable: no set-up item.
        val wifi = Device("192.168.1.42:5555", DeviceState.Device, "device", "SM_A156U1", null, 2, true, info)
        assertEquals(listOf("Mirror", "double-click", "Disconnect"), menuTexts(LinkedDevice(null, wifi), emptyMap()))
        // An emulator: none.
        val emulator = Device("emulator-5554", DeviceState.Device, "device", "sdk", null, 5, false)
        assertEquals(listOf("Mirror", "double-click"), menuTexts(LinkedDevice(emulator, null), emptyMap()))
    }

    @Test
    fun setUpAndTurnOffCallBack() = onEdt {
        val setUp = mutableListOf<String>()
        val turnedOff = mutableListOf<LinkedDevice>()
        val link = LinkedDevice(usb, null)
        menuTexts(link, emptyMap(), click = "Set up remote access", onSetUp = { setUp += it })
        assertEquals(listOf(usb.serial), setUp)
        menuTexts(link, mapOf("R5CX12GDWPZ" to true), click = "Turn off remote access", onTurnOff = { turnedOff += it })
        assertEquals(listOf(link), turnedOff)
    }

    private fun SceneDriver.all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun menuTexts(
        link: LinkedDevice,
        remoteLinks: Map<String, Boolean>,
        click: String? = null,
        onSetUp: (String) -> Unit = {},
        onTurnOff: (LinkedDevice) -> Unit = {},
        onDisconnectRemote: (String) -> Unit = {},
        onConnectRemote: (String) -> Unit = {},
    ): List<String> {
        val state = DevicesUiState(devices = link.links, adbConnected = true)
        val actions = RowActions(
            onOpen = {}, onConnectWifi = {}, onDisconnect = {}, canMirror = { true },
            remoteLinks = remoteLinks, onSetUpRemote = onSetUp, onTurnOffRemote = onTurnOff,
            onDisconnectRemote = onDisconnectRemote, onConnectRemote = onConnectRemote,
        )
        val d = SceneDriver(ImageComposeScene(400, 300, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Column { DeviceMenu(link, state, actions, onDismiss = {}) }
                }
            }
        })
        return try {
            d.frames(3)
            val texts = d.all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            if (click != null) {
                val item = d.all().first { n ->
                    SemanticsActions.OnClick in n.config &&
                        (n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == click } ||
                            n.children.any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == click } })
                }
                item.config[SemanticsActions.OnClick].action?.invoke()
                d.frames(3)
            }
            texts
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun adbOffShowsOnTheRow() {
        // The link is up, but adbd isn't in network mode, so adb can't list the device.
        val off = Device(
            "127.0.0.1:41000", DeviceState.Offline, "not reachable", null, null, null, true, null,
            remote = remoteInfo(hardwareSerial = "R5CX12GDWPZ", adbReady = false),
        )
        assertEquals("Remote debugging is off on this device", chipStatus(off, false, now).label)
        assertFalse(linkDevices(listOf(off)).single().unreachable, "not greyed as not reachable")
    }

    @Test
    fun adbOffClearsOnceAdbListsTheDeviceReady() {
        // The hello said adbd was off when the link came up; the owner has since turned network mode on.
        val ready = Device(
            "127.0.0.1:41000", DeviceState.Device, "device", null, null, 9, true, null,
            remote = remoteInfo(hardwareSerial = "R5CX12GDWPZ", adbReady = false),
        )
        assertEquals("Remote", chipStatus(ready, false, now).label)
    }
}
