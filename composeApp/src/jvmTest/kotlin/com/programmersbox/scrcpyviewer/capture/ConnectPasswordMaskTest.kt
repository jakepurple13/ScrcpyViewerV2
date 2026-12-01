package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectPasswordMaskTest {
    private fun str(s: String) = byteArrayOf(0, s.length.toByte()) + s.toByteArray()

    /** A CONNECT with [name] as protocol name (any: the sniffer missed it), user "alice", password "s3cret". */
    private fun connect(name: String = "MQTT", level: Int = 4, will: Boolean = false): ByteArray {
        var flags = 0x80 or 0x40 or 0x02
        if (will) flags = flags or 0x04
        var body = str(name) + byteArrayOf(level.toByte(), flags.toByte(), 0, 60)
        if (level == 5) body += byteArrayOf(0) // no properties
        body += str("phone-1")
        if (will) {
            if (level == 5) body += byteArrayOf(0)
            body += str("last/will") + str("bye")
        }
        body += str("alice") + str("s3cret")
        return byteArrayOf(0x10, body.size.toByte()) + body
    }

    private fun captured(chunks: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val mask = ConnectPasswordMask { b, off, n -> out.write(b, off, n) }
        chunks.forEach { mask(it, 0, it.size) }
        return out.toByteArray()
    }

    private fun ByteArray.has(s: String) = String(this, Charsets.ISO_8859_1).contains(s)

    @Test
    fun aConnectsPasswordIsMaskedInTheCaptureAtAnyChunking() {
        for (packet in listOf(connect(), connect(name = "MQTTx"), connect(level = 5, will = true), connect(will = true))) {
            val after = "À\u0000".toByteArray(Charsets.ISO_8859_1) // a PINGREQ after it
            val whole = packet + after
            for (split in listOf(whole.size, 1, 3, 7)) {
                val got = captured(whole.toList().chunked(split) { it.toByteArray() })
                assertEquals(whole.size, got.size, "every byte kept (split $split)")
                assertFalse(got.has("s3cret"), "no password in the capture (split $split)")
                assertTrue(got.has("******"), "masked in place")
                assertTrue(got.has("alice"), "the rest stays readable")
                assertContentEquals(after, got.copyOfRange(packet.size, got.size))
            }
        }
    }

    @Test
    fun otherFlowsPassUnchanged() {
        val data = "SSH-2.0-OpenSSH_9.6\r\n".toByteArray()
        assertContentEquals(data, captured(listOf(data.copyOf(3), data.copyOfRange(3, data.size))))
        val noPassword = byteArrayOf(0x10, 12) + str("MQTT") + byteArrayOf(4, 0x02, 0, 60) + str("")
        assertContentEquals(noPassword, captured(listOf(noPassword)))
    }

    @Test
    fun aConnectThatDoesNotParseKeepsNothingOfItsBody() {
        // Claims a 20-byte password in a 12-byte body: the password can't be found, so the whole body is masked.
        val bad = byteArrayOf(0x10, 12) + str("MQTT") + byteArrayOf(4, 0x40.toByte(), 0, 60) + byteArrayOf(0, 20)
        val got = captured(listOf(bad + "s3".toByteArray()))
        assertContentEquals(byteArrayOf(0x10, 12), got.copyOf(2))
        assertTrue(got.copyOfRange(2, 14).all { it == '*'.code.toByte() })
        assertEquals(bad.size + 2, got.size)
    }
}
