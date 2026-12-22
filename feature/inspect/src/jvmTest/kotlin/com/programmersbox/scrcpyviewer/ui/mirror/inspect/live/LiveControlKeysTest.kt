package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveControlKeysTest {
    private fun device(serial: String, hw: String?, tcp: Boolean, state: DeviceState = DeviceState.Device) =
        Device(serial, state, state.name.lowercase(), null, null, 1, isTcp = tcp, info = hw?.let { DeviceInfo("Pixel", "16", 36, it) })

    @Test
    fun theHintIsKeyedByTheHardwareSerialSoWifiKeepsIt() {
        val usb = listOf(device("S1", hw = "HW1", tcp = false))
        assertEquals("HW1", hintKey("S1", usb))
        val wifi = listOf(device("192.168.1.5:5555", hw = "HW1", tcp = true))
        assertTrue(hintDismissedFor("192.168.1.5:5555", wifi, setOf("HW1")))
    }

    @Test
    fun anOlderEntryUnderTheAdbSerialStillCounts() {
        val usb = listOf(device("S1", hw = "HW1", tcp = false))
        assertTrue(hintDismissedFor("S1", usb, setOf("S1")))
        assertFalse(hintDismissedFor("S1", usb, setOf("OTHER")))
    }

    @Test
    fun withoutAHardwareSerialTheAdbSerialIsTheKey() {
        assertEquals("S1", hintKey("S1", listOf(device("S1", hw = null, tcp = false))))
        assertEquals("S1", hintKey("S1", emptyList()))
    }

    @Test
    fun presentOnlyWhileAdbListsItOnline() {
        assertTrue(isPresent("S1", listOf(device("S1", hw = null, tcp = false))))
        assertFalse(isPresent("S1", listOf(device("S1", hw = null, tcp = false, state = DeviceState.Offline))))
        assertFalse(isPresent("S1", emptyList()))
    }

    @Test
    fun aHardwareSerialArrivingLaterStillFindsTheDismissal() = kotlinx.coroutines.runBlocking {
        val dismissed = kotlinx.coroutines.flow.MutableStateFlow(setOf("HW1"))
        val devices = kotlinx.coroutines.flow.MutableStateFlow(listOf(device("192.168.1.5:5555", hw = null, tcp = true)))
        val shown = hintDismissedState("192.168.1.5:5555", dismissed, devices)
        // Collected, as hintShown's combine collects it: the change must be emitted, not only readable.
        val seen = async(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeoutOrNull(2_000) { shown.first { it } }
        }
        kotlinx.coroutines.delay(200)
        // DeviceTracker merges getprop info a moment after the device appears.
        devices.value = listOf(device("192.168.1.5:5555", hw = "HW1", tcp = true))
        assertEquals(true, seen.await(), "the dismissal is emitted once the hardware serial arrives")
    }
}
