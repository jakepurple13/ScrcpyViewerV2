package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class RelayHeaderV3Test {
    private val token = "0123456789abcdef0123456789abcdef"
    private val src4 = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2)), 51234)

    private fun bytes(h: RelayHeaderV3) = ByteArrayOutputStream().also { h.write(it) }.toByteArray()
    private fun back(h: RelayHeaderV3): RelayHeaderV3 =
        assertIs<RelayHandshake.V3>(readRelayHandshake(ByteArrayInputStream(bytes(h)))).header

    private fun h(dst: Destination?, proto: Proto = Proto.TCP, src: InetSocketAddress = src4, reason: UidReason = UidReason.Resolved) =
        RelayHeaderV3(uid = 10234, connId = 7L, token = token, proto = proto, src = src, dst = dst, reason = reason)

    @Test
    fun ipv4Destination() {
        val x = h(Destination(InetAddress.getByAddress(byteArrayOf(93, -80, 1, 2)), null, 443))
        assertEquals(x, back(x))
    }

    @Test
    fun ipv6DestinationAndSource() {
        val v6 = InetAddress.getByName("2001:db8::1")
        val x = h(Destination(v6, null, 8443), src = InetSocketAddress(InetAddress.getByName("fd00::2"), 4000))
        assertEquals(x, back(x))
    }

    @Test
    fun nameOnlyAndNameWithIp() {
        val a = h(Destination(null, "example.com", 80))
        assertEquals(a, back(a))
        val b = h(Destination(InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)), "example.com", 80))
        assertEquals(b, back(b))
    }

    @Test
    fun udpWithNullDestinationAndEveryReason() {
        for (r in UidReason.entries) {
            val x = h(null, proto = Proto.UDP, reason = r)
            assertEquals(x, back(x))
        }
    }

    @Test
    fun unknownUidAndPortLimits() {
        val x = RelayHeaderV3(-1, Long.MAX_VALUE, token, Proto.UDP, InetSocketAddress(src4.address, 65535),
            Destination(null, "a", 65535), UidReason.Unknown)
        assertEquals(x, back(x))
    }

    @Test
    fun layoutStartsWithMagicAndVersion3() {
        val b = bytes(h(null))
        assertEquals("SVR1", String(b, 0, 4, Charsets.US_ASCII))
        assertEquals(3, b[4].toInt())
    }

    @Test
    fun destinationWithNeitherIpNorNameIsRejected() {
        assertFailsWith<IllegalArgumentException> { Destination(null, null, 80) }
    }

    @Test
    fun overlongTokenOnWriteFails() {
        assertFailsWith<IllegalArgumentException> { bytes(h(null).copy(token = "a".repeat(MAX_RELAY_TOKEN + 1))) }
    }

    @Test
    fun version2StillReadable() {
        val v2 = RelayHeader(uid = 10234, connId = 7L, localPort = 51234, token = token)
        val out = ByteArrayOutputStream().also { v2.write(it) }.toByteArray()
        assertEquals(RelayHandshake.V2(v2), readRelayHandshake(ByteArrayInputStream(out)))
    }

    @Test
    fun version1Rejected() {
        val v1 = ByteArrayOutputStream().also { o ->
            DataOutputStream(o).apply { write("SVR1".toByteArray()); writeByte(1); writeInt(1); writeLong(2); writeInt(3) }
        }.toByteArray()
        val e = assertFailsWith<UnsupportedRelayVersionException> { readRelayHandshake(ByteArrayInputStream(v1)) }
        assertEquals(1, e.version)
    }

    @Test
    fun badEnumByteIsMalformed() {
        val b = bytes(h(null))
        // proto byte follows magic(4) version(1) uid(4) connId(8) tokenLen(1) token
        b[4 + 1 + 4 + 8 + 1 + token.length] = 9
        assertFailsWith<IOException> { readRelayHandshake(ByteArrayInputStream(b)) }
    }

    @Test
    fun truncatedHeaderThrows() {
        val b = bytes(h(Destination(null, "example.com", 80)))
        assertFailsWith<IOException> { readRelayHandshake(ByteArrayInputStream(b.copyOf(b.size - 3))) }
    }

    @Test
    fun ackRoundTripsEveryValue() {
        for (a in RelayAck.entries) {
            val o = ByteArrayOutputStream().also { writeRelayAck(it, a) }.toByteArray()
            assertEquals(1, o.size)
            assertEquals(a, readRelayAck(ByteArrayInputStream(o)))
        }
        assertEquals(0, RelayAck.Ok.code)
        assertEquals(listOf(0, 1, 2, 3, 4), RelayAck.entries.map { it.code })
    }

    @Test
    fun ackEofThrowsAndUnknownCodeIsOther() {
        assertFailsWith<EOFException> { readRelayAck(ByteArrayInputStream(ByteArray(0))) }
        assertEquals(RelayAck.Other, readRelayAck(ByteArrayInputStream(byteArrayOf(0x7f))))
    }
}
