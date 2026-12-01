package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Http1Test {
    private fun head(text: String) = readHead(ByteArrayInputStream(text.toByteArray(Charsets.ISO_8859_1)))!!

    @Test
    fun readsHeadAndStopsAtBody() {
        val input = ByteArrayInputStream("GET /a HTTP/1.1\r\nHost: x\r\nX-A:  v \r\n\r\nBODY".toByteArray())
        val h = readHead(input)!!
        assertEquals("GET /a HTTP/1.1", h.startLine)
        assertEquals(listOf("Host" to "x", "X-A" to "v"), h.headers)
        assertEquals("BODY", String(input.readBytes()))
    }

    @Test
    fun cleanEofIsNull() {
        assertNull(readHead(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun headerLookupIsCaseInsensitive() {
        val h = head("HTTP/1.1 200 OK\r\ncontent-LENGTH: 5\r\n\r\n")
        assertEquals("5", h.header("Content-Length"))
        assertNull(h.header("Nope"))
    }

    @Test
    fun oversizedHeadThrows() {
        val big = "GET / HTTP/1.1\r\nX: " + "a".repeat(70 * 1024) + "\r\n\r\n"
        assertFailsWith<IOException> { readHead(ByteArrayInputStream(big.toByteArray())) }
    }

    @Test
    fun truncatedHeadThrows() {
        assertFailsWith<IOException> { readHead(ByteArrayInputStream("GET / HT".toByteArray())) }
    }

    @Test
    fun framingRules() {
        val len = head("HTTP/1.1 200 OK\r\nContent-Length: 12\r\n\r\n")
        assertEquals(BodyFraming.Length(12), framingFor(len, true, "GET"))
        val chunked = head("HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip, Chunked\r\n\r\n")
        assertEquals(BodyFraming.Chunked, framingFor(chunked, true, "GET"))
        assertEquals(BodyFraming.None, framingFor(len, true, "HEAD"))
        assertEquals(BodyFraming.None, framingFor(head("HTTP/1.1 204 No Content\r\n\r\n"), true, "GET"))
        assertEquals(BodyFraming.None, framingFor(head("HTTP/1.1 304 Not Modified\r\nContent-Length: 9\r\n\r\n"), true, "GET"))
        assertEquals(BodyFraming.None, framingFor(head("HTTP/1.1 101 Switching\r\n\r\n"), true, "GET"))
        assertEquals(BodyFraming.UntilClose, framingFor(head("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n"), true, "GET"))
        assertEquals(BodyFraming.None, framingFor(head("GET / HTTP/1.1\r\nHost: x\r\n\r\n"), false, null))
        assertEquals(BodyFraming.Length(0), framingFor(head("POST / HTTP/1.1\r\nContent-Length: 0\r\n\r\n"), false, null))
    }

    @Test
    fun copiesLengthBodyAndLeavesRest() {
        val input = ByteArrayInputStream("hello world!EXTRA".toByteArray())
        val out = ByteArrayOutputStream()
        val tap = BodyTap()
        copyBody(BodyFraming.Length(12), input, out, tap)
        assertEquals("hello world!", out.toString())
        assertEquals("hello world!", String(tap.bytes))
        assertEquals("EXTRA", String(input.readBytes()))
    }

    @Test
    fun chunkedCopiedByteIdenticalWithExtensionsAndTrailers() {
        val wire = "5;ext=1\r\nhello\r\n6\r\n world\r\n0\r\nX-Trailer: t\r\n\r\n"
        val input = ByteArrayInputStream((wire + "NEXT").toByteArray())
        val out = ByteArrayOutputStream()
        val tap = BodyTap()
        copyBody(BodyFraming.Chunked, input, out, tap)
        assertEquals(wire, out.toString())
        assertEquals("hello world", String(tap.bytes))
        assertEquals(11L, tap.total)
        assertEquals("NEXT", String(input.readBytes()))
    }

    @Test
    fun untilCloseCopiesAll() {
        val out = ByteArrayOutputStream()
        val tap = BodyTap()
        copyBody(BodyFraming.UntilClose, ByteArrayInputStream("abc".toByteArray()), out, tap)
        assertEquals("abc", out.toString())
        assertEquals("abc", String(tap.bytes))
    }

    @Test
    fun shortLengthBodyThrows() {
        assertFailsWith<IOException> {
            copyBody(BodyFraming.Length(10), ByteArrayInputStream("abc".toByteArray()), ByteArrayOutputStream(), BodyTap())
        }
    }

    @Test
    fun largeBodyTapCapsButOutputComplete() {
        val size = 3 * 1024 * 1024
        val data = ByteArray(size) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val tap = BodyTap()
        copyBody(BodyFraming.Length(size.toLong()), ByteArrayInputStream(data), out, tap)
        assertEquals(2 * 1024 * 1024, tap.bytes.size)
        assertTrue(tap.truncated)
        assertEquals(size.toLong(), tap.total)
        assertContentEquals(data, out.toByteArray())
    }
}
