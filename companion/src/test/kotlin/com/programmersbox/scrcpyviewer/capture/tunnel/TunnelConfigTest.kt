package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TunnelConfigTest {
    private val self = "com.programmersbox.scrcpyviewer.capture"

    @Test
    fun `picked apps allow exactly the packages and disallow none`() {
        val plan = vpnPlan(CaptureMode.Picked, listOf("a.b", "c.d"), self, ipv6Upstream = false)
        assertEquals(listOf("a.b", "c.d"), plan.allowed)
        assertEquals(emptyList(), plan.disallowed)
    }

    @Test
    fun `picked apps never allow the companion itself`() {
        val plan = vpnPlan(CaptureMode.Picked, listOf("a.b", self), self, ipv6Upstream = false)
        assertEquals(listOf("a.b"), plan.allowed)
    }

    @Test
    fun `picked apps with no package is refused, since an empty allowed list routes every app`() {
        assertFailsWith<IllegalArgumentException> { vpnPlan(CaptureMode.Picked, emptyList(), self, false) }
        assertFailsWith<IllegalArgumentException> { vpnPlan(CaptureMode.Picked, listOf(self), self, false) }
    }

    @Test
    fun `all apps disallow only the companion`() {
        val plan = vpnPlan(CaptureMode.All, listOf("a.b"), self, ipv6Upstream = false)
        assertEquals(emptyList(), plan.allowed)
        assertEquals(listOf(self), plan.disallowed)
    }

    @Test
    fun `IPv4 is always routed and DNS sits inside the tun subnet`() {
        val plan = vpnPlan(CaptureMode.Picked, listOf("a.b"), self, ipv6Upstream = false)
        assertEquals(listOf(VpnRoute(HevTunnel.TUN_IPV4, 32)), plan.addresses)
        assertEquals(listOf(VpnRoute("0.0.0.0", 0)), plan.routes)
        assertEquals(listOf(TUN_DNS_IPV4), plan.dnsServers)
        assertEquals(1500, plan.mtu)
    }

    @Test
    fun `IPv6 is routed only with an IPv6 upstream`() {
        val plan = vpnPlan(CaptureMode.All, emptyList(), self, ipv6Upstream = true)
        assertTrue(VpnRoute("::", 0) in plan.routes)
        assertTrue(VpnRoute(HevTunnel.TUN_IPV6, 128) in plan.addresses)
        val v4 = vpnPlan(CaptureMode.All, emptyList(), self, ipv6Upstream = false)
        assertTrue(v4.routes.none { ':' in it.address } && v4.addresses.none { ':' in it.address })
    }

    @Test
    fun `private dns label`() {
        assertEquals("off", privateDnsLabel(active = false, serverName = null))
        assertEquals("off", privateDnsLabel(active = false, serverName = "dns.example"))
        assertEquals("automatic", privateDnsLabel(active = true, serverName = null))
        assertEquals("strict:dns.example", privateDnsLabel(active = true, serverName = "dns.example"))
    }
}
