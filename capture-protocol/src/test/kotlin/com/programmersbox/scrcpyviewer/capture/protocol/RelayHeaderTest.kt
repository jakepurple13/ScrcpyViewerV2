package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayHeaderTest {
    private val token = "0123456789abcdef0123456789abcdef"

    private fun bytes(h: RelayHeader) = ByteArrayOutputStream().also { h.write(it) }.toByteArray()

    @Test
    fun roundTrip() {
        val h = RelayHeader(uid = 10234, connId = 7L, localPort = 51234, token = token)
        assertEquals(h, readRelayHeader(ByteArrayInputStream(bytes(h))))
    }

    @Test
    fun unknownUidRoundTrips() {
        val h = RelayHeader(uid = -1, connId = Long.MAX_VALUE, localPort = 65535, token = token)
        assertEquals(h, readRelayHeader(ByteArrayInputStream(bytes(h))))
    }

    @Test
    fun layoutIsMagicVersionThenBigEndianThenToken() {
        val b = bytes(RelayHeader(uid = 1, connId = 2L, localPort = 3, token = token))
        assertEquals("SVR1", String(b, 0, 4, Charsets.US_ASCII))
        assertEquals(2, b[4].toInt())
        assertEquals(4 + 1 + 4 + 8 + 4 + 1 + token.length, b.size)
        assertEquals(1, b[8].toInt())
        assertEquals(token.length, b[21].toInt())
        assertEquals(token, String(b, 22, token.length, Charsets.US_ASCII))
    }

    @Test
    fun badMagicThrows() {
        val b = bytes(RelayHeader(1, 2L, 3, token)).also { it[0] = 'X'.code.toByte() }
        val e = assertFailsWith<IOException> { readRelayHeader(ByteArrayInputStream(b)) }
        assertEquals("bad relay magic", e.message)
    }

    @Test
    fun version1WithoutATokenIsRejected() {
        val v1 = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                write("SVR1".toByteArray(Charsets.US_ASCII))
                writeByte(1)
                writeInt(10234)
                writeLong(7)
                writeInt(51234)
            }
        }.toByteArray()
        // Its own type, so the desktop can tell an old companion (asks to update it) from a broken header.
        val e = assertFailsWith<UnsupportedRelayVersionException> { readRelayHeader(ByteArrayInputStream(v1)) }
        assertEquals("unsupported relay version 1", e.message)
        assertEquals(1, e.version)
    }

    @Test
    fun overlongTokenIsRejected() {
        val b = bytes(RelayHeader(1, 2L, 3, token)).also { it[21] = (MAX_RELAY_TOKEN + 1).toByte() }
        assertFailsWith<IOException> { readRelayHeader(ByteArrayInputStream(b)) }
    }

    @Test
    fun tokenCheckIsExact() {
        assertTrue(relayTokenMatches(token, token))
        assertFalse(relayTokenMatches(token, token.dropLast(1) + "0"))
        assertFalse(relayTokenMatches("", ""))
        assertFalse(relayTokenMatches(token, ""))
    }

    @Test
    fun newTokensAreLongAndDistinct() {
        val a = newRelayToken()
        assertEquals(32, a.length)
        assertTrue(a.all { it in "0123456789abcdef" }, a)
        assertTrue(a != newRelayToken())
    }
}
