package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebSocketFramesTest {
    private val mask = byteArrayOf(1, 2, 3, 4)

    private fun frame(
        opcode: Int,
        payload: ByteArray,
        fin: Boolean = true,
        masked: Boolean = false,
        rsv1: Boolean = false,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write((if (fin) 0x80 else 0) or (if (rsv1) 0x40 else 0) or opcode)
        val m = if (masked) 0x80 else 0
        when {
            payload.size < 126 -> out.write(m or payload.size)
            payload.size < 65536 -> {
                out.write(m or 126); out.write(payload.size shr 8); out.write(payload.size and 0xff)
            }
            else -> {
                out.write(m or 127)
                for (i in 7 downTo 0) out.write((payload.size.toLong() shr (8 * i)).toInt() and 0xff)
            }
        }
        if (masked) {
            out.write(mask)
            payload.forEachIndexed { i, b -> out.write(b.toInt() xor mask[i % 4].toInt()) }
        } else out.write(payload)
        return out.toByteArray()
    }

    private fun tap(outgoing: Boolean, got: MutableList<WsMessage>) = WsTap(outgoing, { 42L }) { got += it }

    private fun WsTap.feed(b: ByteArray) = feed(b, 0, b.size)

    @Test
    fun maskedClientText() {
        val got = mutableListOf<WsMessage>()
        tap(true, got).feed(frame(1, "hello".toByteArray(), masked = true))
        assertEquals(listOf(WsMessage(true, 1, "hello", 5, 42)), got)
    }

    @Test
    fun serverUnmaskedText() {
        val got = mutableListOf<WsMessage>()
        tap(false, got).feed(frame(1, "hi".toByteArray()))
        assertEquals(WsMessage(false, 1, "hi", 2, 42), got.single())
    }

    @Test
    fun fragmentedOneByteAtATime() {
        val got = mutableListOf<WsMessage>()
        val t = tap(true, got)
        val bytes = frame(1, "ab".toByteArray(), fin = false, masked = true) +
            frame(0, "cd".toByteArray(), fin = false, masked = true) +
            frame(0, "ef".toByteArray(), masked = true)
        bytes.forEach { t.feed(byteArrayOf(it)) }
        assertEquals(WsMessage(true, 1, "abcdef", 6, 42), got.single())
    }

    @Test
    fun sixteenAndSixtyFourBitLengths() {
        val got = mutableListOf<WsMessage>()
        val t = tap(false, got)
        t.feed(frame(1, ByteArray(300) { 'a'.code.toByte() }))
        t.feed(frame(1, ByteArray(70000) { 'b'.code.toByte() }))
        assertEquals(300, got[0].size)
        assertEquals(300, got[0].text!!.length)
        assertEquals(70000, got[1].size)
        assertEquals(64 * 1024, got[1].text!!.length)
    }

    @Test
    fun closeFrameCode1000() {
        val got = mutableListOf<WsMessage>()
        tap(false, got).feed(frame(8, byteArrayOf(0x03, 0xE8.toByte())))
        assertEquals(8, got.single().opcode)
        assertEquals("1000", got.single().text)
    }

    @Test
    fun binaryHasNoText() {
        val got = mutableListOf<WsMessage>()
        tap(false, got).feed(frame(2, byteArrayOf(1, 2, 3)))
        assertEquals(WsMessage(false, 2, null, 3, 42), got.single())
    }

    @Test
    fun controlFrameBetweenFragments() {
        val got = mutableListOf<WsMessage>()
        val t = tap(true, got)
        t.feed(frame(1, "ab".toByteArray(), fin = false))
        t.feed(frame(9, "p".toByteArray()))
        t.feed(frame(0, "cd".toByteArray()))
        assertEquals(listOf(9, 1), got.map { it.opcode })
        assertEquals("abcd", got[1].text)
        assertEquals(4, got[1].size)
    }

    @Test
    fun hugeFrameIsNotBuffered() {
        val got = mutableListOf<WsMessage>()
        val t = tap(false, got)
        val len = 100L * 1024 * 1024
        val header = ByteArray(10)
        header[0] = 0x81.toByte()
        header[1] = 127
        for (i in 0 until 8) header[2 + i] = (len shr (8 * (7 - i))).toByte()
        t.feed(header)
        val chunk = ByteArray(1024 * 1024) { 'x'.code.toByte() }
        repeat(3) { t.feed(chunk) }
        assertTrue(got.isEmpty())
        var sent = 3L * chunk.size
        while (sent < len) {
            val n = minOf(chunk.size.toLong(), len - sent).toInt()
            t.feed(chunk, 0, n); sent += n
        }
        assertEquals(len, got.single().size)
        assertEquals(64 * 1024, got.single().text!!.length)
    }

    @Test
    fun malformedFrameGoesInertWithoutThrowing() {
        val got = mutableListOf<WsMessage>()
        val t = tap(false, got)
        t.feed(byteArrayOf(0x83.toByte(), 0)) // reserved opcode 3
        t.feed(frame(1, "late".toByteArray()))
        assertTrue(got.none { it.text == "late" })
    }

    @Test
    fun rsv1IsCompressedAndHasNoText() {
        val got = mutableListOf<WsMessage>()
        tap(false, got).feed(frame(1, byteArrayOf(1, 2, 3), rsv1 = true))
        assertNull(got.single().text)
        assertTrue(got.single().compressed)
        assertEquals(3, got.single().size)
    }
}
