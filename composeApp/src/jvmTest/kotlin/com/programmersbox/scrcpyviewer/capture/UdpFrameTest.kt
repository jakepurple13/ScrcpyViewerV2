package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class UdpFrameTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun roundTrip(frame: UdpFrame): UdpFrame {
        val out = ByteArrayOutputStream()
        writeUdpFrame(out, frame)
        val input = ByteArrayInputStream(out.toByteArray())
        val back = parseUdpFrame(input)!!
        assertNull(parseUdpFrame(input), "clean end after the frame")
        return back
    }

    @Test
    fun ipv4FrameIsHevsLayout() {
        // DATLEN 5, HDRLEN 10 (3 + ATYP + 4 + PORT), ATYP 1, 10.0.2.2, port 9999, "hello": as hev writes it.
        val wire = bytes(0x00, 0x05, 0x0a, 0x01, 10, 0, 2, 2, 0x27, 0x0f) + "hello".toByteArray()
        val frame = parseUdpFrame(ByteArrayInputStream(wire))!!
        assertEquals(Destination(InetAddress.getByName("10.0.2.2"), null, 9999), frame.dst)
        assertContentEquals("hello".toByteArray(), frame.data)
        val out = ByteArrayOutputStream()
        writeUdpFrame(out, frame)
        assertContentEquals(wire, out.toByteArray())
    }

    @Test
    fun ipv6FrameRoundTrips() {
        val frame = UdpFrame(Destination(InetAddress.getByName("2606:4700::6810:84e5"), null, 443), ByteArray(1200) { it.toByte() })
        val back = roundTrip(frame)
        assertEquals(frame.dst, back.dst)
        assertContentEquals(frame.data, back.data)
        val out = ByteArrayOutputStream()
        writeUdpFrame(out, frame)
        assertEquals(22, out.toByteArray()[2].toInt(), "HDRLEN = 3 + 1 + 16 + 2")
    }

    @Test
    fun nameFrameRoundTrips() {
        val frame = UdpFrame(Destination(null, "test.mosquitto.org", 53), bytes(1, 2, 3))
        val back = roundTrip(frame)
        assertEquals(frame.dst, back.dst)
        assertContentEquals(frame.data, back.data)
    }

    @Test
    fun emptyDatagramRoundTrips() {
        val frame = UdpFrame(Destination(InetAddress.getByName("192.0.2.1"), null, 7), ByteArray(0))
        assertEquals(0, roundTrip(frame).data.size)
    }

    @Test
    fun cleanEndIsNull() {
        assertNull(parseUdpFrame(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun malformedFramesAreRejected() {
        val bad = listOf(
            "truncated head" to bytes(0x00, 0x05),
            "HDRLEN too small" to bytes(0x00, 0x00, 0x05, 0x01, 1, 2),
            "HDRLEN does not fit IPv4" to bytes(0x00, 0x00, 0x0b, 0x01, 1, 2, 3, 4, 0, 53, 0),
            "HDRLEN does not fit IPv6" to bytes(0x00, 0x00, 0x0a, 0x04, 1, 2, 3, 4, 0, 53),
            "unknown ATYP" to bytes(0x00, 0x00, 0x0a, 0x02, 1, 2, 3, 4, 0, 53),
            "empty name" to bytes(0x00, 0x00, 0x07, 0x03, 0x00, 0, 53),
            "name length does not fit HDRLEN" to bytes(0x00, 0x00, 0x08, 0x03, 0x05, 'a'.code, 0, 53),
            "truncated address" to bytes(0x00, 0x00, 0x0a, 0x01, 1, 2),
            "truncated payload" to bytes(0x00, 0x09, 0x0a, 0x01, 1, 2, 3, 4, 0, 53, 1, 2),
        )
        for ((what, wire) in bad) {
            assertFailsWith<MalformedUdpFrameException>(what) { parseUdpFrame(ByteArrayInputStream(wire)) }
        }
    }

    @Test
    fun aDestinationNeedsExactlyOneOfAddressAndNameOnTheWire() {
        // Both set: the name is what the app asked for, so it is what is written.
        val both = UdpFrame(Destination(InetAddress.getByName("192.0.2.1"), "a.test", 53), bytes(9))
        assertEquals(Destination(null, "a.test", 53), roundTrip(both).dst)
    }
}
