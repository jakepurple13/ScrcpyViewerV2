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

    private fun deflate(d: java.util.zip.Deflater, data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        d.setInput(data)
        val buf = ByteArray(8192)
        do {
            val n = d.deflate(buf, 0, buf.size, java.util.zip.Deflater.SYNC_FLUSH)
            out.write(buf, 0, n)
        } while (n == buf.size)
        val all = out.toByteArray()
        return all.copyOf(all.size - 4) // strip 00 00 FF FF per RFC 7692
    }

    private fun newDeflater() = java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true)

    @Test
    fun compressedTextIsInflated() {
        val got = mutableListOf<WsMessage>()
        val payload = deflate(newDeflater(), "hello hello hello".toByteArray())
        tap(false, got).feed(frame(1, payload, rsv1 = true))
        assertEquals("hello hello hello", got.single().text)
        assertTrue(got.single().compressed)
        assertEquals(payload.size.toLong(), got.single().size)
    }

    @Test
    fun contextTakeoverAcrossMessages() {
        val got = mutableListOf<WsMessage>()
        val t = tap(false, got)
        val d = newDeflater()
        t.feed(frame(1, deflate(d, "abcabcabc-one".toByteArray()), rsv1 = true))
        t.feed(frame(1, deflate(d, "abcabcabc-two".toByteArray()), rsv1 = true))
        assertEquals(listOf("abcabcabc-one", "abcabcabc-two"), got.map { it.text })
    }

    @Test
    fun noContextTakeoverResetsPerMessage() {
        val got = mutableListOf<WsMessage>()
        val t = WsTap(false, { 42L }, noContextTakeover = true) { got += it }
        t.feed(frame(1, deflate(newDeflater(), "first first".toByteArray()), rsv1 = true))
        t.feed(frame(1, deflate(newDeflater(), "second second".toByteArray()), rsv1 = true))
        assertEquals(listOf("first first", "second second"), got.map { it.text })
    }

    @Test
    fun compressedFragmentsAndBinaryKeepDictionary() {
        val got = mutableListOf<WsMessage>()
        val t = tap(true, got)
        val d = newDeflater()
        val bin = deflate(d, ByteArray(50) { 7 })
        t.feed(frame(2, bin, rsv1 = true, masked = true))
        val text = deflate(d, "fragmented message".toByteArray())
        t.feed(frame(1, text.copyOfRange(0, 5), fin = false, rsv1 = true, masked = true))
        t.feed(frame(0, text.copyOfRange(5, text.size), masked = true))
        assertNull(got[0].text)
        assertEquals("fragmented message", got[1].text)
    }

    @Test
    fun inflateBombIsCapped() {
        val got = mutableListOf<WsMessage>()
        val d = newDeflater()
        val out = java.io.ByteArrayOutputStream()
        val zeros = ByteArray(1024 * 1024)
        repeat(200) {
            d.setInput(zeros)
            val buf = ByteArray(8192)
            while (!d.needsInput()) out.write(buf, 0, d.deflate(buf, 0, buf.size, java.util.zip.Deflater.NO_FLUSH))
        }
        val buf = ByteArray(8192)
        do {
            val n = d.deflate(buf, 0, buf.size, java.util.zip.Deflater.SYNC_FLUSH)
            out.write(buf, 0, n)
        } while (n == buf.size)
        val all = out.toByteArray()
        val payload = all.copyOf(all.size - 4)
        tap(false, got).feed(frame(1, payload, rsv1 = true))
        assertEquals(64 * 1024, got.single().text!!.length)
        assertEquals(payload.size.toLong(), got.single().size)
    }

    @Test
    fun corruptCompressedPayloadHasNoTextAndDoesNotThrow() {
        val got = mutableListOf<WsMessage>()
        val t = tap(false, got)
        t.feed(frame(1, byteArrayOf(0x07, 1, 2, 3), rsv1 = true))
        t.feed(frame(1, deflate(newDeflater(), "later".toByteArray()), rsv1 = true))
        t.feed(frame(1, "plain".toByteArray()))
        assertEquals(3, got.size)
        assertNull(got[0].text)
        assertTrue(got[0].compressed)
        assertNull(got[1].text)
        assertEquals("plain", got[2].text)
    }

    @Test
    fun binaryPayloadsStreamToOnBinaryAcrossFramesAndMessages() {
        val got = mutableListOf<WsMessage>()
        val stream = java.io.ByteArrayOutputStream()
        val t = WsTap(true, { 42L }, onBinary = { b, off, n -> stream.write(b, off, n) }) { got += it }
        val a = ByteArray(300) { it.toByte() }
        val b = "tail".toByteArray()
        val bytes = frame(2, a.copyOfRange(0, 100), fin = false, masked = true) +
            frame(9, "p".toByteArray(), masked = true) +
            frame(0, a.copyOfRange(100, 300), masked = true) +
            frame(1, "text is not binary".toByteArray(), masked = true) +
            frame(2, deflate(newDeflater(), b), masked = true, rsv1 = true)
        for (i in bytes.indices) t.feed(bytes, i, 1)
        kotlin.test.assertContentEquals(a + b, stream.toByteArray())
        assertEquals(listOf(9, 2, 1, 2), got.map { it.opcode })
    }

    @Test
    fun aFailedInflateTellsTheBinaryStreamOnce() {
        val broken = mutableListOf<String>()
        val stream = java.io.ByteArrayOutputStream()
        val t = WsTap(false, { 42L }, onBinary = { b, off, n -> stream.write(b, off, n) }, onBinaryBroken = { broken += it }) {}
        t.feed(frame(2, "ok".toByteArray()))
        t.feed(frame(2, byteArrayOf(0x07, 1, 2, 3), rsv1 = true))
        t.feed(frame(2, deflate(newDeflater(), "later".toByteArray()), rsv1 = true))
        assertEquals(1, broken.size)
        assertEquals("ok", String(stream.toByteArray()))
    }

    @Test
    fun brokenFramingTellsTheBinaryStream() {
        val broken = mutableListOf<String>()
        val t = WsTap(false, { 42L }, onBinary = { _, _, _ -> }, onBinaryBroken = { broken += it }) {}
        t.feed(frame(3, "x".toByteArray())) // reserved opcode
        assertEquals(1, broken.size)
    }
}
