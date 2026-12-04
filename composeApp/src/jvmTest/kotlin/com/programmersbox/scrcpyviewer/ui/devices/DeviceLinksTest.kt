package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.optionsKey
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Grouping a phone's USB and Wi-Fi adb entries into one [LinkedDevice]. */
class DeviceLinksTest {
    private val usb = Device("R5CX12GDWPZ", DeviceState.Device, "device", "SM_A156U1", null, 1, false, DeviceInfo("SM-A156U1", "15", 35, "R5CX12GDWPZ"))
    private val wifi = Device("192.168.1.42:5555", DeviceState.Device, "device", "SM_A156U1", null, 2, true, DeviceInfo("SM-A156U1", "15", 35, "R5CX12GDWPZ"))
    private val other = Device("ZY22K", DeviceState.Device, "device", "moto", null, 3, false)
    private val mdns = Device(
        "adb-R5CX12GDWPZ-abc._adb-tls-connect._tcp", DeviceState.Device, "device", "SM_A156U1", null, 4, true,
        DeviceInfo("SM-A156U1", "15", 35, "R5CX12GDWPZ"),
    )

    @Test
    fun `usb and wifi with the same key make one phone`() {
        val links = linkDevices(listOf(usb, wifi))
        assertEquals(1, links.size)
        val phone = links.single()
        assertTrue(phone.both)
        assertEquals(usb, phone.primary)
        assertEquals("R5CX12GDWPZ", phone.key)
        assertEquals(listOf(usb.serial, wifi.serial), phone.serials)
        assertTrue(phone.has(wifi.serial))
    }

    @Test
    fun `wifi without info stays its own row`() {
        val links = linkDevices(listOf(usb, wifi.copy(info = null)))
        assertEquals(2, links.size)
        assertFalse(links.any { it.both })
    }

    @Test
    fun `emulators never merge`() {
        val emulator = Device("emulator-5554", DeviceState.Device, "device", "sdk", null, 5, false)
        val twin = Device("10.0.2.15:5555", DeviceState.Device, "device", "sdk", null, 6, true, DeviceInfo("sdk", "14", 34, "emulator-5554"))
        assertEquals(2, linkDevices(listOf(emulator, twin)).size)
    }

    @Test
    fun `order follows the first entry of each phone`() {
        val links = linkDevices(listOf(wifi, other, usb))
        assertEquals(listOf(listOf(usb.serial, wifi.serial), listOf(other.serial)), links.map { it.serials })
    }

    @Test
    fun `primary is wifi when usb is unauthorized`() {
        val pending = usb.copy(state = DeviceState.Unauthorized)
        assertEquals(wifi, linkDevices(listOf(pending, wifi)).single().primary)
    }

    @Test
    fun `only the first of two wifi entries merges`() {
        val links = linkDevices(listOf(usb, wifi, mdns))
        assertEquals(listOf(listOf(usb.serial, wifi.serial), listOf(mdns.serial)), links.map { it.serials })
    }

    @Test
    fun `wifiLabel shows the IP or Wi-Fi`() {
        assertEquals("192.168.1.42", wifiLabel(wifi))
        assertEquals("Wi-Fi", wifiLabel(mdns))
    }

    @Test
    fun `selecting the wifi serial selects the usb primary`() = runTest {
        val selection = DeviceSelection(MutableStateFlow(listOf(usb, wifi)), MutableStateFlow(true), backgroundScope)
        runCurrent()
        selection.select(wifi.serial)
        runCurrent()
        assertEquals(usb.serial, selection.state.value.serial)
    }

    @Test
    fun `pulling the cable keeps the phone selected, plugging back in returns to usb`() = runTest {
        val devices = MutableStateFlow(listOf(other, usb, wifi))
        val selection = DeviceSelection(devices, MutableStateFlow(true), backgroundScope)
        runCurrent()
        selection.select(usb.serial)
        runCurrent()
        devices.value = listOf(other, wifi)
        runCurrent()
        assertEquals(wifi.serial, selection.state.value.serial)
        devices.value = listOf(other, usb, wifi)
        runCurrent()
        assertEquals(usb.serial, selection.state.value.serial)
    }

    @Test
    fun `the detail leaves only when the whole phone is gone`() {
        assertFalse(phoneGone(usb.serial, usb.optionsKey(), listOf(other, wifi)))
        assertTrue(phoneGone(usb.serial, usb.optionsKey(), listOf(other)))
        assertFalse(phoneGone(usb.serial, usb.optionsKey(), listOf(usb)))
    }

    @Test
    fun `linkOf finds the phone of either serial`() {
        assertEquals(listOf(usb.serial, wifi.serial), linkOf(wifi.serial, listOf(other, usb, wifi))?.serials)
    }

    private fun remote(reachable: Boolean = true, hw: String = "R5CX12GDWPZ", port: Int = 41000) = Device(
        "127.0.0.1:$port", if (reachable) DeviceState.Device else DeviceState.Offline, if (reachable) "device" else "not reachable",
        "SM_A156U1", null, 9, true, DeviceInfo("SM-A156U1", "15", 35, hw).takeIf { reachable },
        remote = remoteInfo(hardwareSerial = hw, reachable = reachable),
    )

    @Test
    fun remoteJoinsUsbRow() {
        val phone = linkDevices(listOf(usb, remote())).single()
        assertEquals(listOf(usb.serial, "127.0.0.1:41000"), phone.serials)
        assertTrue(phone.multi)
        assertEquals(usb, phone.primary)
    }

    @Test
    fun remoteJoinsWifiOnlyRow() {
        val phone = linkDevices(listOf(wifi, remote())).single()
        assertEquals(listOf(wifi.serial, "127.0.0.1:41000"), phone.serials)
        assertEquals(wifi, phone.primary)
    }

    @Test
    fun remoteAloneIsOwnRow() {
        val links = linkDevices(listOf(other, remote()))
        assertEquals(listOf(listOf(other.serial), listOf("127.0.0.1:41000")), links.map { it.serials })
        assertEquals("R5CX12GDWPZ", links[1].hardwareSerial)
    }

    @Test
    fun primaryOrderUsbWifiRemote() {
        val phone = linkDevices(listOf(remote(), wifi, usb)).single()
        assertEquals(listOf(usb.serial, wifi.serial, "127.0.0.1:41000"), phone.serials)
        assertEquals(usb, phone.primary)
        assertEquals(wifi, linkDevices(listOf(remote(), wifi, usb.copy(state = DeviceState.Unauthorized))).single().primary)
        val r = remote()
        assertEquals(r, linkDevices(listOf(r, wifi.copy(state = DeviceState.Offline))).single().primary)
    }

    @Test
    fun unreachableSortsLast() {
        val down = remote(reachable = false, hw = "OTHERHW", port = 41001)
        val links = linkDevices(listOf(down, other))
        assertEquals(listOf(listOf(other.serial), listOf(down.serial)), links.map { it.serials })
        assertTrue(links[1].unreachable)
    }

    @Test
    fun downRemoteLeavesPhoneWithOtherLink() {
        val phone = linkDevices(listOf(usb, remote(reachable = false))).single()
        assertEquals(listOf(usb.serial), phone.serials)
        assertFalse(phone.multi)
    }
}
