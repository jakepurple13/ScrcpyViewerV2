package com.programmersbox.scrcpyviewer.capture.remote

import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether adbd listens on 5555 (legacy network mode), which a device linked by code needs. */
class AdbListeningTest {
    @Test
    fun adbListeningIsFalseWhenRefused() {
        assertFalse(adbListening { throw ConnectException("Connection refused") })
    }

    @Test
    fun adbListeningIsTrueAndClosesTheProbe() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            var probe: Socket? = null
            assertTrue(adbListening { Socket(InetAddress.getLoopbackAddress(), server.localPort).also { probe = it } })
            assertTrue(probe!!.isClosed, "the probe socket is closed")
        }
    }
}
