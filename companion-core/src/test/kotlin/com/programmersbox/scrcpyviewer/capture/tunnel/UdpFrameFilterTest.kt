package com.programmersbox.scrcpyviewer.capture.tunnel

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class UdpFrameFilterTest {
    /** hev's UDP-in-TCP frame: DATLEN(u16) HDRLEN(u8 = 3 + addr) ATYP ADDR PORT DATA. */
    private fun frame(atyp: Int, addr: ByteArray, port: Int, data: ByteArray): ByteArray {
        val b = ByteArrayOutputStream()
        val d = DataOutputStream(b)
        val addrLen = 1 + (if (atyp == 3) 1 else 0) + addr.size + 2
        d.writeShort(data.size)
        d.writeByte(3 + addrLen)
        d.writeByte(atyp)
        if (atyp == 3) d.writeByte(addr.size)
        d.write(addr)
        d.writeShort(port)
        d.write(data)
        return b.toByteArray()
    }

    @Test
    fun `frames to port 443 are dropped and the rest pass byte for byte`() {
        val dns = frame(1, byteArrayOf(-58, 18, 0, 2), 53, "query".toByteArray())
        val quic = frame(1, byteArrayOf(1, 1, 1, 1), 443, ByteArray(1200) { 7 })
        val v6 = frame(4, ByteArray(16) { 1 }, 9999, "ping".toByteArray())
        val name = frame(3, "example.com".toByteArray(), 443, "x".toByteArray())
        val out = ByteArrayOutputStream()
        val dropped = mutableListOf<Int>()
        copyUdpFrames(ByteArrayInputStream(dns + quic + v6 + name), out, drop = { it == 443 }) { dropped += it }
        assertContentEquals(dns + v6, out.toByteArray())
        assertEquals(listOf(443, 443), dropped)
    }

    @Test
    fun `nothing is dropped when the rule says keep`() {
        val quic = frame(1, byteArrayOf(1, 1, 1, 1), 443, ByteArray(10))
        val out = ByteArrayOutputStream()
        copyUdpFrames(ByteArrayInputStream(quic), out, drop = { false }) {}
        assertContentEquals(quic, out.toByteArray())
    }
}
