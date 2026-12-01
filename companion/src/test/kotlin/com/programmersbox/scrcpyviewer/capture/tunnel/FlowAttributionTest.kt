package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlowAttributionTest {
    private fun at(ip: String, port: Int) = InetSocketAddress(InetAddress.getByName(ip), port)

    private val tcp = FlowTuple(FlowProto.Tcp, at("198.18.0.1", 40000), at("93.184.215.14", 443))
    private val udp = FlowTuple(FlowProto.Udp, at("198.18.0.1", 41000), null)

    private class Lookups(vararg answers: Int) {
        val queue = ArrayDeque(answers.toList())
        val calls = mutableListOf<Triple<Int, InetSocketAddress, InetSocketAddress>>()
        val sleeps = mutableListOf<Long>()
        fun lookup(proto: Int, local: InetSocketAddress, remote: InetSocketAddress): Int {
            calls += Triple(proto, local, remote)
            return queue.removeFirstOrNull() ?: -1
        }
    }

    @Test
    fun `TCP resolves with src and dst on the first try`() {
        val l = Lookups(10149)
        assertEquals(10149 to UidReason.Resolved, attribute(tcp, l::lookup, l.sleeps::add) { false })
        assertEquals(listOf(Triple(IPPROTO_TCP, tcp.src, tcp.dst!!)), l.calls)
        assertEquals(emptyList(), l.sleeps)
    }

    @Test
    fun `one 50 ms retry`() {
        val l = Lookups(-1, 10149)
        assertEquals(10149 to UidReason.Resolved, attribute(tcp, l::lookup, l.sleeps::add) { false })
        assertEquals(listOf(50L), l.sleeps)
        assertEquals(2, l.calls.size)
    }

    @Test
    fun `still unknown after the retry is kept and tagged Unknown`() {
        val l = Lookups(-1, -1)
        assertEquals(-1 to UidReason.Unknown, attribute(tcp, l::lookup, l.sleeps::add) { false })
        assertEquals(2, l.calls.size)
    }

    @Test
    fun `unknown with the app's socket already gone is ShortLived`() {
        val l = Lookups(-1, -1)
        assertEquals(-1 to UidReason.ShortLived, attribute(tcp, l::lookup, l.sleeps::add) { true })
    }

    @Test
    fun `UDP goes straight to src and the wildcard`() {
        val l = Lookups(10149)
        assertEquals(10149 to UidReason.Resolved, attribute(udp, l::lookup, l.sleeps::add) { false })
        assertEquals(listOf(Triple(IPPROTO_UDP, udp.src, at("0.0.0.0", 0))), l.calls)
    }

    @Test
    fun `IPv6 UDP uses the IPv6 wildcard`() {
        val v6 = FlowTuple(FlowProto.Udp, at("fd00:5c::1", 5), null)
        val l = Lookups(7)
        attribute(v6, l::lookup, l.sleeps::add) { false }
        assertEquals(at("::", 0), l.calls.single().third)
    }

    @Test
    fun `unresolved TCP to port 53 is the system resolver`() {
        val dns = FlowTuple(FlowProto.Tcp, at("198.18.0.1", 40001), at(TUN_DNS_IPV4, 53))
        val l = Lookups(-1, -1)
        assertEquals(-1 to UidReason.SystemDns, attribute(dns, l::lookup, l.sleeps::add) { false })
    }

    @Test
    fun `a lookup that throws counts as unknown`() {
        val (uid, reason) = attribute(tcp, { _, _, _ -> throw SecurityException("no") }, {}) { false }
        assertEquals(-1 to UidReason.Unknown, uid to reason)
    }

    @Test
    fun `TCP 853 to the tunnel DNS is always refused`() {
        assertTrue(refusesPrivateDnsProbe(FlowTuple(FlowProto.Tcp, at("10.0.2.16", 35096), at(TUN_DNS_IPV4, 853))))
        assertFalse(refusesPrivateDnsProbe(FlowTuple(FlowProto.Tcp, at("198.18.0.1", 1), at("1.1.1.1", 853))))
        assertFalse(refusesPrivateDnsProbe(FlowTuple(FlowProto.Tcp, at("198.18.0.1", 1), at(TUN_DNS_IPV4, 53))))
        assertFalse(refusesPrivateDnsProbe(udp))
    }

    @Test
    fun `QUIC is dropped only when blocked`() {
        assertTrue(dropsDatagram(blockQuic = true, dstPort = 443))
        assertFalse(dropsDatagram(blockQuic = false, dstPort = 443))
        assertFalse(dropsDatagram(blockQuic = true, dstPort = 53))
    }

    @Test
    fun `relay acks map to SOCKS replies`() {
        assertEquals(SOCKS_SUCCEEDED, socksReplyFor(RelayAck.Ok))
        assertEquals(SOCKS_CONNECTION_REFUSED, socksReplyFor(RelayAck.Refused))
        assertEquals(SOCKS_HOST_UNREACHABLE, socksReplyFor(RelayAck.Unreachable))
        assertEquals(SOCKS_TTL_EXPIRED, socksReplyFor(RelayAck.Timeout))
        assertEquals(SOCKS_GENERAL_FAILURE, socksReplyFor(RelayAck.Other))
    }
}
