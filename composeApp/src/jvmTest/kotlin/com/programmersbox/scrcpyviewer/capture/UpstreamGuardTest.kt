package com.programmersbox.scrcpyviewer.capture

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpstreamGuardTest {
    private fun ip(s: String): InetAddress = InetAddress.getByName(s)

    private val own = setOf(ip("192.168.1.5"), ip("fd00::5"))

    private fun blocked(s: String) = pointsAtThisComputer(ip(s), own)

    @Test
    fun loopbackInEveryFormIsBlocked() {
        for (a in listOf("127.0.0.1", "127.5.5.5", "::1", "::ffff:127.0.0.1", "::127.0.0.1", "64:ff9b::7f00:1")) {
            assertTrue(blocked(a), a)
        }
    }

    @Test
    fun anyLocalAndThisNetworkAreBlocked() {
        for (a in listOf("0.0.0.0", "0.1.2.3", "::")) assertTrue(blocked(a), a)
    }

    @Test
    fun linkLocalIsBlocked() {
        for (a in listOf("169.254.169.254", "fe80::1", "::ffff:169.254.1.1")) assertTrue(blocked(a), a)
    }

    @Test
    fun thisComputersOwnAddressesAreBlocked() {
        assertTrue(blocked("192.168.1.5"))
        assertTrue(blocked("fd00::5"))
        assertTrue(blocked("::ffff:192.168.1.5"))
    }

    @Test
    fun publicAndOtherLanAddressesAreAllowed() {
        // The phone reaches the LAN directly anyway; developers hit LAN dev servers through capture.
        for (a in listOf("93.184.216.34", "192.168.1.9", "10.0.2.2", "172.16.0.1", "2606:2800:220:1::1", "fd00::9")) {
            assertFalse(blocked(a), a)
        }
    }

    @Test
    fun theDefaultPolicyKnowsThisComputersInterfaces() {
        assertTrue(UpstreamPolicy.ThisComputer.blocks(ip("127.0.0.1")))
        assertFalse(UpstreamPolicy.ThisComputer.blocks(ip("93.184.216.34")))
    }
}
