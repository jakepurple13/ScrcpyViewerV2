package com.programmersbox.scrcpyviewer.adb

import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.LinkPath
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.telemetry.connectionOf
import com.programmersbox.scrcpyviewer.ui.devices.isOnWifi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal fun remoteInfo(
    hardwareSerial: String = "3A28",
    reachable: Boolean = true,
    enabled: Boolean = true,
    lastSeen: Long? = null,
    adbReady: Boolean = true,
) = RemoteInfo(
    peer = PeerId("a".repeat(64)), name = "Pixel 8", hardwareSerial = hardwareSerial, kind = DeviceKind.Phone,
    enabled = enabled, reachable = reachable, lastSeen = lastSeen, path = if (reachable) LinkPath.Direct else null,
    adbReady = adbReady,
)

class RemoteLinkModelTest {
    private fun tcp(serial: String, remote: RemoteInfo? = null, serialNo: String? = "3A28") = Device(
        serial, DeviceState.Device, "device", "Pixel_8", "shiba", 7, isTcp = true,
        info = DeviceInfo("Pixel 8", "16", 36, serialNo), remote = remote,
    )

    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", "shiba", 3, isTcp = false,
        info = DeviceInfo("Pixel 8", "16", 36, "3A28"))

    @Test
    fun remoteOptionsKeyIsPrefixed() {
        val remote = tcp("127.0.0.1:41000", remoteInfo("3A28"))
        assertEquals("remote:3A28", remote.optionsKey())
        assertEquals("3A28", remote.phoneKey())
        assertEquals("3A28", tcp("192.168.1.42:5555").optionsKey())
        assertEquals("3A28", tcp("192.168.1.42:5555").phoneKey())
    }

    @Test
    fun remoteIsNotWifi() {
        val remote = tcp("127.0.0.1:41000", remoteInfo("3A28"))
        assertFalse(remote.isWifi)
        assertTrue(tcp("192.168.1.42:5555").isWifi)
        assertFalse(isOnWifi(usb, listOf(usb, remote)))
        assertTrue(isOnWifi(usb, listOf(usb, tcp("192.168.1.42:5555"))))
    }

    @Test
    fun telemetrySaysRemote() {
        assertEquals("remote", connectionOf("127.0.0.1:41000", isTcp = true, remote = true))
        assertEquals("wifi", connectionOf("127.0.0.1:41000", isTcp = true))
    }
}
