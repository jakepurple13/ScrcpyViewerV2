package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.optionsKey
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
}
