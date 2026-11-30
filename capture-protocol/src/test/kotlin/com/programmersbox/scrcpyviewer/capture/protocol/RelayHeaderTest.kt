package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RelayHeaderTest {
    private fun bytes(h: RelayHeader) = ByteArrayOutputStream().also { h.write(it) }.toByteArray()

    @Test
    fun roundTrip() {
        val h = RelayHeader(uid = 10234, connId = 7L, localPort = 51234)
        assertEquals(h, readRelayHeader(ByteArrayInputStream(bytes(h))))
    }

    @Test
    fun unknownUidRoundTrips() {
        val h = RelayHeader(uid = -1, connId = Long.MAX_VALUE, localPort = 65535)
        assertEquals(h, readRelayHeader(ByteArrayInputStream(bytes(h))))
    }

    @Test
    fun layoutIsMagicVersionThenBigEndian() {
        val b = bytes(RelayHeader(uid = 1, connId = 2L, localPort = 3))
        assertEquals("SVR1", String(b, 0, 4, Charsets.US_ASCII))
        assertEquals(1, b[4].toInt())
        assertEquals(4 + 1 + 4 + 8 + 4, b.size)
        assertEquals(1, b[8].toInt())
    }

    @Test
    fun badMagicThrows() {
        val b = bytes(RelayHeader(1, 2L, 3)).also { it[0] = 'X'.code.toByte() }
        val e = assertFailsWith<IOException> { readRelayHeader(ByteArrayInputStream(b)) }
        assertEquals("bad relay magic", e.message)
    }
}
