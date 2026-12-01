package com.programmersbox.scrcpyviewer.capture

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureHostSettingsTest {
    private fun iface(vararg addr: String, up: Boolean = true, loopback: Boolean = false) =
        HostInterface(up, loopback, addr.map { InetAddress.getByName(it) })

    @Test
    fun aGlobalIpv6AddressOnAnUpInterfaceCounts() {
        assertTrue(hasGlobalIpv6(listOf(iface("192.168.1.5", "2001:db8::5"))))
        assertTrue(hasGlobalIpv6(listOf(iface("fe80::1"), iface("2606:4700::1111"))))
    }

    @Test
    fun linkLocalUlaLoopbackAndIpv4DoNot() {
        assertFalse(hasGlobalIpv6(listOf(iface("fe80::1234"))))
        assertFalse(hasGlobalIpv6(listOf(iface("fd12:3456::1"))), "ULA fc00::/7")
        assertFalse(hasGlobalIpv6(listOf(iface("fc00::1"))), "ULA fc00::/7")
        assertFalse(hasGlobalIpv6(listOf(iface("::1", loopback = true))))
        assertFalse(hasGlobalIpv6(listOf(iface("10.0.0.2"))))
        assertFalse(hasGlobalIpv6(emptyList()))
    }

    @Test
    fun aDownOrLoopbackInterfaceIsIgnoredEvenWithAGlobalAddress() {
        assertFalse(hasGlobalIpv6(listOf(iface("2001:db8::5", up = false))))
        assertFalse(hasGlobalIpv6(listOf(iface("2001:db8::5", loopback = true))))
    }

    @Test
    fun hostAccessIsOnlyForEmulatorSerialsWithTheSettingOn() {
        assertTrue(emulatorHostAccessFor("emulator-5554", true))
        assertFalse(emulatorHostAccessFor("emulator-5554", false))
        assertFalse(emulatorHostAccessFor("R5CX12GDWPZ", true))
        assertFalse(emulatorHostAccessFor("192.168.1.9:5555", true))
        assertFalse(emulatorHostAccessFor("", true))
    }
}
