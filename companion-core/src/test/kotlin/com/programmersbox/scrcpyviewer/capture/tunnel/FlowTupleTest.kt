package com.programmersbox.scrcpyviewer.capture.tunnel

import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowTupleTest {
    private fun at(ip: String, port: Int) = InetSocketAddress(InetAddress.getByName(ip), port)

    @Test
    fun `IPv4 TCP`() {
        assertEquals(
            FlowTuple(FlowProto.Tcp, at("198.18.0.1", 43996), at("93.184.215.14", 443)),
            parseFlowUsername("tcp|198.18.0.1|43996|93.184.215.14|443"),
        )
    }

    @Test
    fun `IPv6 TCP as lwIP prints it, upper case without brackets`() {
        val t = parseFlowUsername("tcp|FD00:5C::1|42092|2606:4700::6810:84E5|443")
        assertEquals(FlowTuple(FlowProto.Tcp, at("fd00:5c::1", 42092), at("2606:4700::6810:84e5", 443)), t)
    }

    @Test
    fun `IPv6 in brackets is accepted too`() {
        assertEquals(
            FlowTuple(FlowProto.Tcp, at("fd00:5c::1", 1), at("::1", 2)),
            parseFlowUsername("tcp|[fd00:5c::1]|1|[::1]|2"),
        )
    }

    @Test
    fun `UDP has no destination`() {
        // hev's UDP session belongs to one app source endpoint; lwIP leaves its local end unbound.
        assertEquals(
            FlowTuple(FlowProto.Udp, at("198.18.0.1", 32841), null),
            parseFlowUsername("udp|198.18.0.1|32841|0.0.0.0|0"),
        )
        assertEquals(
            FlowTuple(FlowProto.Udp, at("fd00:5c::1", 5000), null),
            parseFlowUsername("udp|FD00:5C::1|5000|::|0"),
        )
    }

    @Test
    fun `UDP with a destination keeps it`() {
        assertEquals(at("8.8.8.8", 53), parseFlowUsername("udp|198.18.0.1|5000|8.8.8.8|53")?.dst)
    }

    @Test
    fun `the parsed addresses are literals, never looked up`() {
        val t = parseFlowUsername("tcp|10.0.2.16|35096|198.18.0.2|853")!!
        assertTrue(!t.src.isUnresolved && !t.dst!!.isUnresolved)
        assertEquals("10.0.2.16", t.src.address.hostAddress)
    }

    @Test
    fun `malformed is null`() {
        listOf(
            "",
            "tcp|198.18.0.1|43996|93.184.215.14",
            "tcp|198.18.0.1|43996|93.184.215.14|443|extra",
            "icmp|198.18.0.1|1|1.1.1.1|2",
            "tcp|example.com|1|1.1.1.1|2",
            "tcp|198.18.0.1|1|localhost|2",
            "tcp|198.18.0.1|-1|1.1.1.1|2",
            "tcp|198.18.0.1|65536|1.1.1.1|2",
            "tcp|198.18.0.1||1.1.1.1|2",
            "tcp|198.18.0.1|1|1.1.1.1|x",
            "tcp|256.1.1.1|1|1.1.1.1|2",
            "tcp|1.2.3|1|1.1.1.1|2",
            "tcp|fe80::1%wlan0|1|::1|2",
            "tcp|[fd00::1|1|::1|2",
            "tcp|198.18.0.1|1|0.0.0.0|0",
            "x", // the username hev sends when the patch is missing
        ).forEach { assertNull(parseFlowUsername(it), it) }
    }
}
