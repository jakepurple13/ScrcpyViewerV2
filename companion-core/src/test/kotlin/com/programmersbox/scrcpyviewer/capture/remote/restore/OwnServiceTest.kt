package com.programmersbox.scrcpyviewer.capture.remote.restore

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnServiceTest {
    private val me = InetAddress.getByName("192.168.1.42")
    private val other = InetAddress.getByName("192.168.1.77")
    private val own = setOf(me, InetAddress.getByName("fe80::1"))

    @Test fun acceptsOnlyTheWantedTypeOnOwnAddresses() {
        assertTrue(isOwnService(CONNECT_SERVICE, "_adb-tls-connect._tcp", listOf(me), own))
        // NsdManager may report the type with a trailing or leading dot.
        assertTrue(isOwnService(CONNECT_SERVICE, "_adb-tls-connect._tcp.", listOf(me), own))
        assertTrue(isOwnService(PAIRING_SERVICE, "._adb-tls-pairing._tcp", listOf(other, me), own))
    }

    @Test fun rejectsAnotherDevicesService() {
        assertFalse(isOwnService(CONNECT_SERVICE, "_adb-tls-connect._tcp", listOf(other), own))
        assertFalse(isOwnService(CONNECT_SERVICE, "_adb-tls-connect._tcp", emptyList(), own))
    }

    @Test fun rejectsOtherServiceTypes() {
        assertFalse(isOwnService(CONNECT_SERVICE, "_adb-tls-pairing._tcp", listOf(me), own))
        assertFalse(isOwnService(CONNECT_SERVICE, "_adb._tcp", listOf(me), own))
        assertFalse(isOwnService(PAIRING_SERVICE, "_http._tcp", listOf(me), own))
    }
}
