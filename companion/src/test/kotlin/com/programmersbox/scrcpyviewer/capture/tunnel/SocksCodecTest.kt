package com.programmersbox.scrcpyviewer.capture.tunnel

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SocksCodecTest {
    private fun at(ip: String, port: Int) = InetSocketAddress(InetAddress.getByName(ip), port)

    /** What hev sends: greeting (user/pass only), auth, request. */
    private fun hevHello(user: String, pass: String, cmd: Int, atyp: Int, addr: ByteArray, port: Int): ByteArray {
        val b = ByteArrayOutputStream()
        val d = DataOutputStream(b)
        d.write(byteArrayOf(5, 1, 2))
        d.writeByte(1); d.writeByte(user.length); d.write(user.toByteArray()); d.writeByte(pass.length); d.write(pass.toByteArray())
        d.write(byteArrayOf(5, cmd.toByte(), 0, atyp.toByte()))
        if (atyp == 3) d.writeByte(addr.size)
        d.write(addr)
        d.writeShort(port)
        return b.toByteArray()
    }

    @Test
    fun `a TCP connect with the right password gives the tuple`() {
        val out = ByteArrayOutputStream()
        val bytes = hevHello("tcp|198.18.0.1|40000|93.184.215.14|443", "secret", 1, 1, byteArrayOf(93, -72, -41, 14), 443)
        val r = readSocksHandshake(ByteArrayInputStream(bytes), out, "secret")!!
        assertEquals(FlowTuple(FlowProto.Tcp, at("198.18.0.1", 40000), at("93.184.215.14", 443)), r.tuple)
        assertEquals(SOCKS_CMD_CONNECT, r.cmd)
        assertEquals(at("93.184.215.14", 443).address, r.address)
        assertNull(r.host)
        assertEquals(443, r.port)
        assertContentEquals(byteArrayOf(5, 2, 1, 0), out.toByteArray())
    }

    @Test
    fun `a domain request keeps the name`() {
        val bytes = hevHello("tcp|198.18.0.1|1|1.2.3.4|80", "p", 1, 3, "example.com".toByteArray(), 80)
        val r = readSocksHandshake(ByteArrayInputStream(bytes), ByteArrayOutputStream(), "p")!!
        assertEquals("example.com", r.host)
        assertNull(r.address)
    }

    @Test
    fun `UDP forward with an IPv6 request`() {
        val bytes = hevHello("udp|FD00:5C::1|5|0.0.0.0|0", "p", 5, 4, ByteArray(16), 0)
        val r = readSocksHandshake(ByteArrayInputStream(bytes), ByteArrayOutputStream(), "p")!!
        assertEquals(SOCKS_CMD_FWD_UDP, r.cmd)
        assertEquals(FlowTuple(FlowProto.Udp, at("fd00:5c::1", 5), null), r.tuple)
    }

    @Test
    fun `a wrong password is refused, so other apps cannot use the server`() {
        val out = ByteArrayOutputStream()
        val bytes = hevHello("tcp|198.18.0.1|1|1.2.3.4|80", "nope", 1, 1, byteArrayOf(1, 2, 3, 4), 80)
        assertNull(readSocksHandshake(ByteArrayInputStream(bytes), out, "secret"))
        assertContentEquals(byteArrayOf(5, 2, 1, 1), out.toByteArray())
    }

    @Test
    fun `no user-password method is refused`() {
        val out = ByteArrayOutputStream()
        assertNull(readSocksHandshake(ByteArrayInputStream(byteArrayOf(5, 1, 0)), out, "p"))
        assertContentEquals(byteArrayOf(5, 0xFF.toByte()), out.toByteArray())
    }

    @Test
    fun `an unparsable username has no tuple`() {
        val bytes = hevHello("x", "p", 1, 1, byteArrayOf(1, 2, 3, 4), 80)
        assertNull(readSocksHandshake(ByteArrayInputStream(bytes), ByteArrayOutputStream(), "p")!!.tuple)
    }

    @Test
    fun `a bad version throws`() {
        assertFailsWith<java.io.IOException> { readSocksHandshake(ByteArrayInputStream(byteArrayOf(4, 1, 2)), ByteArrayOutputStream(), "p") }
    }

    @Test
    fun `reply is ten bytes with an IPv4 zero bind address`() {
        val out = ByteArrayOutputStream()
        writeSocksReply(out, SOCKS_CONNECTION_REFUSED)
        assertContentEquals(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0), out.toByteArray())
    }
}
