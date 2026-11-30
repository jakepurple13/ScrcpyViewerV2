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

/**
 * Decodes gzip and deflate bodies for display. No Brotli decoder is on the classpath, so "br"
 * (and anything unknown) returns the raw bytes; the caller shows "br-encoded body (not decoded)".
 * A corrupt or truncated body (a capped tap often is) returns whatever decoded cleanly, else raw.
 */
fun decodeForDisplay(raw: ByteArray, contentEncoding: String?): ByteArray {
    val enc = contentEncoding?.trim()?.lowercase()
    val stream = try {
        when (enc) {
            "gzip", "x-gzip" -> GZIPInputStream(ByteArrayInputStream(raw))
            "deflate" -> InflaterInputStream(ByteArrayInputStream(raw))
            else -> return raw
        }
    } catch (_: Exception) {
        return raw
    }
    val out = java.io.ByteArrayOutputStream()
    try {
        stream.use { it.copyTo(out) }
    } catch (_: Exception) {
        return if (out.size() > 0) out.toByteArray() else raw
    }
    return out.toByteArray()
}
