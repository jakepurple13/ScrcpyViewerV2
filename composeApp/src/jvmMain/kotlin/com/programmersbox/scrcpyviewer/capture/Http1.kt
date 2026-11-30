package com.programmersbox.scrcpyviewer.capture

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Largest request or response head (start line plus headers) accepted. */
const val MaxHeadBytes = 64 * 1024

data class HttpHead(val startLine: String, val headers: List<Pair<String, String>>) {
    /** First header value with this name, ignoring case. */
    fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

sealed interface BodyFraming {
    data object None : BodyFraming
    data class Length(val n: Long) : BodyFraming
    data object Chunked : BodyFraming
    data object UntilClose : BodyFraming
}

/** Reads one line, without its line ending, byte by byte. Returns null at EOF before any byte. */
private fun InputStream.readRawLine(budget: IntArray): String? {
    val sb = StringBuilder()
    var any = false
    while (true) {
        val b = read()
        if (b < 0) {
            if (!any) return null
            throw IOException("Unexpected end of stream inside HTTP head")
        }
        any = true
        if (--budget[0] < 0) throw IOException("HTTP head larger than $MaxHeadBytes bytes")
        if (b == '\n'.code) {
            if (sb.isNotEmpty() && sb.last() == '\r') sb.setLength(sb.length - 1)
            return sb.toString()
        }
        sb.append(b.toChar())
    }
}

/**
 * Reads a start line and headers, consuming exactly through the blank line.
 *
 * It reads one byte at a time so it never takes body bytes. Pass a [java.io.BufferedInputStream]
 * that the proxy owns and reuses for the body copy, so the per-byte reads are cheap and no
 * bytes get lost between head and body.
 *
 * Returns null at a clean EOF before the first byte. Throws [IOException] on a head over
 * [MaxHeadBytes], a malformed header line, or EOF inside the head.
 */
fun readHead(input: InputStream): HttpHead? {
    val budget = intArrayOf(MaxHeadBytes)
    val start = input.readRawLine(budget) ?: return null
    val headers = ArrayList<Pair<String, String>>()
    while (true) {
        val line = input.readRawLine(budget) ?: throw IOException("Unexpected end of stream inside HTTP head")
        if (line.isEmpty()) break
        val colon = line.indexOf(':')
        if (colon <= 0) throw IOException("Malformed header line")
        headers += line.substring(0, colon).trim() to line.substring(colon + 1).trim()
    }
    return HttpHead(start, headers)
}

fun framingFor(head: HttpHead, isResponse: Boolean, requestMethod: String?): BodyFraming {
    if (isResponse) {
        val status = head.startLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        if (requestMethod.equals("HEAD", ignoreCase = true) || status in 100..199 || status == 204 || status == 304) {
            return BodyFraming.None
        }
    }
    val te = head.headers.filter { it.first.equals("Transfer-Encoding", true) }
        .flatMap { it.second.split(',') }.map { it.trim() }.lastOrNull()
    if (te.equals("chunked", ignoreCase = true)) return BodyFraming.Chunked
    val cl = head.header("Content-Length")
    if (cl != null) {
        val n = cl.trim().toLongOrNull()?.takeIf { it >= 0 } ?: throw IOException("Bad Content-Length: $cl")
        return BodyFraming.Length(n)
    }
    return if (isResponse) BodyFraming.UntilClose else BodyFraming.None
}

/**
 * Copies a body from [input] to [out] unchanged, feeding payload bytes (not chunk framing) to [tap].
 * Streams in small pieces and flushes after each, so SSE and endless chunked bodies flow live.
 * Leaves [input] positioned right after the body. Throws [IOException] on a short body.
 */
fun copyBody(framing: BodyFraming, input: InputStream, out: OutputStream, tap: BodyTap) {
    when (framing) {
        BodyFraming.None -> Unit
        is BodyFraming.Length -> copyExactly(input, out, tap, framing.n)
        BodyFraming.UntilClose -> {
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                out.flush()
                tap.append(buf, 0, n)
            }
        }
        BodyFraming.Chunked -> copyChunked(input, out, tap)
    }
}

private fun copyExactly(input: InputStream, out: OutputStream, tap: BodyTap?, count: Long) {
    val buf = ByteArray(8192)
    var left = count
    while (left > 0) {
        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
        if (n < 0) throw IOException("Body ended $left bytes early")
        out.write(buf, 0, n)
        out.flush()
        tap?.append(buf, 0, n)
        left -= n
    }
}

/** Reads a line including its terminator bytes, so it can be forwarded verbatim. */
private fun readLineRaw(input: InputStream): ByteArray {
    val bytes = java.io.ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) throw IOException("Unexpected end of chunked body")
        bytes.write(b)
        if (b == '\n'.code) return bytes.toByteArray()
        if (bytes.size() > MaxHeadBytes) throw IOException("Chunk line too long")
    }
}

private fun copyChunked(input: InputStream, out: OutputStream, tap: BodyTap) {
    while (true) {
        val line = readLineRaw(input)
        out.write(line)
        val sizeText = String(line, Charsets.ISO_8859_1).substringBefore(';').trim()
        val size = sizeText.toLongOrNull(16)?.takeIf { it >= 0 } ?: throw IOException("Bad chunk size: $sizeText")
        if (size == 0L) {
            // Trailers (possibly none) end at a blank line.
            while (true) {
                val trailer = readLineRaw(input)
                out.write(trailer)
                if (trailer.size <= 2 && String(trailer, Charsets.ISO_8859_1).isBlank()) break
            }
            out.flush()
            return
        }
        out.flush()
        copyExactly(input, out, tap, size)
        val crlf = readLineRaw(input)
        out.write(crlf)
        out.flush()
    }
}
