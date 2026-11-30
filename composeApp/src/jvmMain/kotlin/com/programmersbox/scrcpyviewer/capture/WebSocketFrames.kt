package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream

/**
 * One reassembled websocket message or control frame.
 *
 * [text] is the UTF-8 payload for text messages, cut to [WsTap.MaxTextBytes] bytes. It is null for binary
 * messages, for ping and pong, and when [compressed] is true. A close frame reports its status code as text
 * (for example "1000"), followed by the reason when one was sent. [size] is the full payload size in bytes,
 * even when the payload was not kept.
 *
 * [compressed] is true when the message used permessage-deflate (RSV1 set on its first frame). The tap does not
 * inflate, because the deflate context carries across messages and the tap only sees one direction.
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
 * bytes per message are kept, the rest are counted and dropped.
 */
class WsTap(
    private val outgoing: Boolean,
    private val clock: () -> Long,
    private val onMessage: (WsMessage) -> Unit,
) {
    companion object {
        const val MaxTextBytes = 64 * 1024
    }

    private var inert = false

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
        if (msgCompressed || msgOpcode == 2) return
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
        val text = if (msgOpcode == 1 && !msgCompressed) String(msgBytes.toByteArray(), Charsets.UTF_8) else null
        emit(WsMessage(outgoing, msgOpcode, text, msgSize, clock(), msgCompressed))
        msgOpcode = -1
        msgBytes.reset()
    }

    private fun emit(m: WsMessage) {
        try {
            onMessage(m)
        } catch (_: Throwable) {
        }
    }

    private fun violation() {
        inert = true
        msgBytes.reset()
        ctrlBytes.reset()
    }
}
