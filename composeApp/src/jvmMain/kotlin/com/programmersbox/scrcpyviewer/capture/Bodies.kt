package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

/**
 * Keeps the first [cap] bytes of a body for display. Safe to read from another thread while
 * [append] runs: all access is synchronized and [bytes] returns a copy.
 */
class BodyTap(private val cap: Int = 2 * 1024 * 1024) {
    private val lock = Any()
    private var buf = ByteArray(minOf(cap, 8192))
    private var size = 0
    private var seen = 0L

    /** Snapshot copy of the captured bytes. */
    val bytes: ByteArray get() = synchronized(lock) { buf.copyOf(size) }

    /** Every body byte seen, including those past the cap. */
    val total: Long get() = synchronized(lock) { seen }

    val truncated: Boolean get() = synchronized(lock) { seen > size }

    /** Memory this tap holds now: its buffer, which grows ahead of the bytes in it. */
    val heldBytes: Long get() = synchronized(lock) { buf.size.toLong() }

    /** How many bytes are kept (at most the cap). */
    val captured: Int get() = synchronized(lock) { size }

    /** A copy of the first [n] kept bytes (fewer when fewer are kept): a preview without copying the whole body. */
    fun head(n: Int): ByteArray = synchronized(lock) { buf.copyOf(minOf(n, size)) }

    fun append(src: ByteArray, off: Int, len: Int) {
        synchronized(lock) {
            seen += len
            val take = minOf(len, cap - size)
            if (take <= 0) return
            if (size + take > buf.size) buf = buf.copyOf(minOf(cap, maxOf(buf.size * 2, size + take)))
            System.arraycopy(src, off, buf, size, take)
            size += take
        }
    }
}

/** Result of [decodeForDisplay]. [note] explains anything the UI should say about the body. */
class Decoded(val bytes: ByteArray, val truncated: Boolean, val note: String?)

/** Largest decoded size kept for display; stops decompression bombs. */
const val MaxDecodedBytes = 2 * 1024 * 1024

/**
 * Decodes gzip and deflate bodies for display, keeping at most [cap] decoded bytes
 * (the output is cut and [Decoded.truncated] is set, so a small bomb cannot exhaust memory).
 * No Brotli decoder is on the classpath, so "br" returns raw bytes with a note. Unknown
 * encodings return raw bytes. A corrupt or truncated body (a capped tap often is) returns
 * whatever decoded cleanly, else raw.
 */
fun decodeForDisplay(raw: ByteArray, contentEncoding: String?, cap: Int = MaxDecodedBytes): Decoded {
    val enc = contentEncoding?.trim()?.lowercase()
    if (enc == "br") return Decoded(raw, false, "br-encoded body (not decoded)")
    val stream = try {
        when (enc) {
            "gzip", "x-gzip" -> GZIPInputStream(ByteArrayInputStream(raw))
            "deflate" -> InflaterInputStream(ByteArrayInputStream(raw))
            else -> return Decoded(raw, false, null)
        }
    } catch (_: Exception) {
        return Decoded(raw, false, null)
    }
    val out = java.io.ByteArrayOutputStream()
    var truncated = false
    try {
        stream.use {
            val buf = ByteArray(8192)
            while (true) {
                val room = cap - out.size()
                if (room <= 0) {
                    truncated = it.read() >= 0
                    break
                }
                val n = it.read(buf, 0, minOf(buf.size, room))
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
    } catch (_: Exception) {
        if (out.size() == 0) return Decoded(raw, false, null)
    }
    return Decoded(out.toByteArray(), truncated, if (truncated) "decoded body truncated at $cap bytes" else null)
}
