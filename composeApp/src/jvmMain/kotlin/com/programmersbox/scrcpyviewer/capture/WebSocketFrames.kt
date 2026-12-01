package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * One reassembled websocket message or control frame.
 *
 * [text] is the UTF-8 payload for text messages, cut to [WsTap.MaxTextBytes] bytes. It is null for binary
 * messages, for ping and pong, and when inflating failed. A close frame reports its status code as text
 * (for example "1000"), followed by the reason when one was sent. [size] is the payload size on the wire in
 * bytes (compressed size for compressed messages), even when the payload was not kept.
 *
 * [compressed] is true when the message used permessage-deflate (RSV1 set on its first frame). The tap inflates
 * it (RFC 7692) so [text] holds the inflated text, capped at [WsTap.MaxTextBytes] bytes. If the deflate stream
 * is corrupt or out of sync, [text] is null from then on for compressed messages of that tap.
 */
data class WsMessage(
    val outgoing: Boolean,
    val opcode: Int,
    val text: String?,
    val size: Long,
    val at: Long,
    val compressed: Boolean = false,
)

/**
 * Observes one direction of a websocket after the 101 upgrade. Never throws from [feed]; on a protocol
 * violation it goes inert and ignores all later bytes. Memory is bounded: at most [MaxTextBytes] payload
 * bytes per message are kept, the rest are counted and dropped. Compressed messages are inflated incrementally;
 * every compressed byte is fed to the inflater (to keep its dictionary in sync) but inflated output past the cap
 * is discarded.
 *
 * Set [noContextTakeover] when the handshake negotiated `*_no_context_takeover` for this direction; the inflater
 * is then reset after each message. Otherwise the inflater is kept across messages.
 *
 * [onBinary], when set, gets every binary message's payload bytes (unmasked, and inflated when compressed) as they
 * arrive, in order, as one stream across frames and messages: MQTT over websocket is decoded from it. The array it
 * is passed is reused; read it before returning. [onBinaryBroken] is told once, with a reason, when that stream
 * loses bytes (inflating failed or the framing broke), so a decoder fed from it can stop.
 */
class WsTap(
    private val outgoing: Boolean,
    private val clock: () -> Long,
    private val noContextTakeover: Boolean = false,
    private val onBinary: ((ByteArray, Int, Int) -> Unit)? = null,
    private val onBinaryBroken: ((String) -> Unit)? = null,
    private val onMessage: (WsMessage) -> Unit,
) {
    companion object {
        const val MaxTextBytes = 64 * 1024
    }

    private var inert = false
    private var binaryStreamBroken = false

    private val header = ByteArray(14)
    private var headerLen = 0

    // current frame
    private var inPayload = false
    private var fin = false
    private var opcode = 0
    private var masked = false
    private var maskKey = ByteArray(4)
    private var remaining = 0L
    private var framePos = 0L
    private var frameCompressed = false

    // data message in progress
    private var msgOpcode = -1
    private var msgSize = 0L
    private var msgCompressed = false
    private val msgBytes = ByteArrayOutputStream()

    // control frame payload (max 125 bytes)
    private val ctrlBytes = ByteArrayOutputStream()

    // permessage-deflate
    private val inflater = Inflater(true)
    private var inflateBroken = false
    private val scratch = ByteArray(8192)
    private val inflated = ByteArray(8192)

    fun feed(bytes: ByteArray, off: Int, len: Int) {
        if (inert) return
        try {
            var i = off
            val end = off + len
            while (i < end && !inert) {
                if (!inPayload) {
                    header[headerLen++] = bytes[i++]
                    if (headerComplete()) startFrame()
                } else {
                    val n = minOf(remaining, (end - i).toLong()).toInt()
                    consume(bytes, i, n)
                    i += n
                    remaining -= n
                    framePos += n
                    if (remaining == 0L) endFrame()
                }
            }
        } catch (_: Throwable) {
            inert = true
            binaryBroken("Websocket framing broke")
        }
    }

    private fun headerComplete(): Boolean {
        if (headerLen < 2) return false
        val maskLen = if (header[1].toInt() and 0x80 != 0) 4 else 0
        val ext = when (header[1].toInt() and 0x7f) {
            126 -> 2
            127 -> 8
            else -> 0
        }
        return headerLen == 2 + ext + maskLen
    }

    private fun startFrame() {
        val b0 = header[0].toInt()
        val b1 = header[1].toInt()
        fin = b0 and 0x80 != 0
        frameCompressed = b0 and 0x40 != 0
        opcode = b0 and 0x0f
        masked = b1 and 0x80 != 0
        var p = 2
        var len = (b1 and 0x7f).toLong()
        if (len == 126L) {
            len = ((header[2].toInt() and 0xff) shl 8 or (header[3].toInt() and 0xff)).toLong()
            p = 4
        } else if (len == 127L) {
            len = 0
            for (k in 0 until 8) len = (len shl 8) or (header[2 + k].toLong() and 0xff)
            p = 10
            if (len < 0) return violation()
        }
        if (masked) header.copyInto(maskKey, 0, p, p + 4)
        headerLen = 0

        val control = opcode and 0x8 != 0
        when {
            b0 and 0x30 != 0 -> return violation() // RSV2/RSV3 are never negotiated
            opcode in 3..7 || opcode in 0xB..0xF -> return violation()
            control && (!fin || len > 125 || frameCompressed) -> return violation()
            opcode == 0 && msgOpcode < 0 -> return violation()
            (opcode == 1 || opcode == 2) && msgOpcode >= 0 -> return violation()
        }
        if (opcode == 1 || opcode == 2) {
            msgOpcode = opcode
            msgSize = 0
            msgCompressed = frameCompressed
            msgBytes.reset()
        }
        if (control) ctrlBytes.reset()
        remaining = len
        framePos = 0
        inPayload = true
        if (len == 0L) endFrame()
    }

    private fun consume(bytes: ByteArray, off: Int, n: Int) {
        if (n == 0) return
        val control = opcode and 0x8 != 0
        if (control) {
            for (k in 0 until n) ctrlBytes.write(unmask(bytes[off + k], framePos + k))
            return
        }
        msgSize += n
        if (msgCompressed) {
            var k = 0
            while (k < n) {
                val c = minOf(scratch.size, n - k)
                for (j in 0 until c) scratch[j] = unmask(bytes[off + k + j], framePos + k + j).toByte()
                inflate(scratch, c)
                k += c
            }
            return
        }
        if (msgOpcode == 2) {
            val sink = onBinary ?: return
            var k = 0
            while (k < n) {
                val c = minOf(scratch.size, n - k)
                for (j in 0 until c) scratch[j] = unmask(bytes[off + k + j], framePos + k + j).toByte()
                binary(sink, scratch, c)
                k += c
            }
            return
        }
        val room = MaxTextBytes - msgBytes.size()
        for (k in 0 until minOf(room, n)) msgBytes.write(unmask(bytes[off + k], framePos + k))
    }

    private fun unmask(b: Byte, pos: Long): Int =
        if (masked) (b.toInt() xor maskKey[(pos and 3).toInt()].toInt()) and 0xff else b.toInt() and 0xff

    private fun endFrame() {
        inPayload = false
        if (opcode and 0x8 != 0) {
            val p = ctrlBytes.toByteArray()
            val text = if (opcode == 8 && p.size >= 2) {
                val code = ((p[0].toInt() and 0xff) shl 8) or (p[1].toInt() and 0xff)
                if (p.size > 2) "$code " + String(p, 2, p.size - 2, Charsets.UTF_8) else code.toString()
            } else null
            emit(WsMessage(outgoing, opcode, text, p.size.toLong(), clock()))
            return
        }
        if (!fin) return
        if (msgCompressed) {
            inflate(byteArrayOf(0, 0, -1, -1), 4)
            if (noContextTakeover) inflater.reset()
        }
        val text = if (msgOpcode == 1 && !(msgCompressed && inflateBroken)) {
            String(msgBytes.toByteArray(), Charsets.UTF_8)
        } else null
        emit(WsMessage(outgoing, msgOpcode, text, msgSize, clock(), msgCompressed))
        msgOpcode = -1
        msgBytes.reset()
    }

    /** Feeds [n] compressed bytes; keeps the first text bytes of output, discards the rest. */
    private fun inflate(buf: ByteArray, n: Int) {
        if (inflateBroken) return
        try {
            inflater.setInput(buf, 0, n)
            while (!inflater.needsInput()) {
                val got = inflater.inflate(inflated)
                if (got == 0) {
                    if (inflater.finished() || inflater.needsDictionary()) breakInflate()
                    break
                }
                if (msgOpcode == 1) {
                    val room = MaxTextBytes - msgBytes.size()
                    if (room > 0) msgBytes.write(inflated, 0, minOf(room, got))
                } else if (msgOpcode == 2) {
                    onBinary?.let { binary(it, inflated, got) }
                }
            }
        } catch (_: Exception) {
            breakInflate()
        }
    }

    private fun breakInflate() {
        inflateBroken = true
        binaryBroken("Websocket compression failed")
    }

    /** Tells [onBinaryBroken] (once) that the binary stream lost bytes and can't be decoded further. */
    private fun binaryBroken(why: String) {
        if (binaryStreamBroken) return
        binaryStreamBroken = true
        val sink = onBinaryBroken ?: return
        try {
            sink(why)
        } catch (_: Throwable) {
        }
    }

    /** Frees the inflater. Later [feed] calls are ignored. */
    fun close() {
        inert = true
        inflater.end()
    }

    private fun binary(sink: (ByteArray, Int, Int) -> Unit, b: ByteArray, n: Int) {
        try {
            sink(b, 0, n)
        } catch (_: Throwable) {
        }
    }

    private fun emit(m: WsMessage) {
        try {
            onMessage(m)
        } catch (_: Throwable) {
        }
    }

    private fun violation() {
        inert = true
        binaryBroken("Websocket framing broke")
        msgBytes.reset()
        ctrlBytes.reset()
    }
}
