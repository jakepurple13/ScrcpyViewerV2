package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** A TLS ClientHello as read off the wire: [raw] holds every byte consumed, so it can be replayed. */
class ClientHello(val raw: ByteArray, val sni: String?)

/** Largest ClientHello (all records) read before giving up on finding its end. */
private const val MaxHelloBytes = 64 * 1024

/** First byte of a TLS handshake record. */
const val TlsHandshakeRecord = 0x16

/**
 * Reads the TLS records holding the ClientHello from [input] and parses the SNI host name out of it.
 *
 * Reads whole records only, stopping as soon as the ClientHello message is complete, so the caller can replay
 * [ClientHello.raw] to a TLS engine or an origin. A malformed hello still returns its bytes, with a null SNI.
 * Returns null at EOF before the first byte; throws [IOException] on EOF inside a record.
 */
fun readClientHello(input: InputStream): ClientHello? {
    val raw = ByteArrayOutputStream()
    val handshake = ByteArrayOutputStream()
    while (raw.size() < MaxHelloBytes) {
        val header = input.readNBytes(5)
        if (header.isEmpty() && raw.size() == 0) return null
        if (header.size < 5) throw IOException("TLS record header cut short")
        val length = ((header[3].toInt() and 0xff) shl 8) or (header[4].toInt() and 0xff)
        val fragment = input.readNBytes(length)
        if (fragment.size < length) throw IOException("TLS record cut short")
        raw.write(header)
        raw.write(fragment)
        if (header[0].toInt() != TlsHandshakeRecord) break
        handshake.write(fragment)
        val hs = handshake.toByteArray()
        if (hs.size >= 4) {
            if (hs[0].toInt() != 1) break
            val msgLength = ((hs[1].toInt() and 0xff) shl 16) or ((hs[2].toInt() and 0xff) shl 8) or (hs[3].toInt() and 0xff)
            if (hs.size >= 4 + msgLength) break
        }
    }
    val sni = try {
        parseSni(handshake.toByteArray())
    } catch (_: IndexOutOfBoundsException) {
        null
    }
    return ClientHello(raw.toByteArray(), sni)
}

/** SNI host from a handshake message buffer starting at a ClientHello; null when absent or malformed. */
private fun parseSni(hs: ByteArray): String? {
    fun u8(i: Int) = hs[i].toInt() and 0xff
    fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    if (hs.size < 4 || u8(0) != 1) return null
    var p = 4 + 2 + 32 // type + length, client_version, random
    p += 1 + u8(p) // session_id
    p += 2 + u16(p) // cipher_suites
    p += 1 + u8(p) // compression_methods
    if (p + 2 > hs.size) return null
    val extEnd = minOf(hs.size, p + 2 + u16(p))
    p += 2
    while (p + 4 <= extEnd) {
        val type = u16(p)
        val len = u16(p + 2)
        p += 4
        if (type == 0) {
            var q = p + 2 // server_name_list length
            val end = minOf(p + len, extEnd)
            while (q + 3 <= end) {
                val nameType = u8(q)
                val nameLen = u16(q + 1)
                q += 3
                if (q + nameLen > end) return null
                if (nameType == 0) return String(hs, q, nameLen, Charsets.US_ASCII).takeIf { it.isNotEmpty() }
                q += nameLen
            }
            return null
        }
        p += len
    }
    return null
}

/** What a full-tunnel TCP flow's first bytes say it carries (design 5.2, research 4). */
sealed interface Sniffed {
    /** A TLS ClientHello: intercepted like a proxied `CONNECT`, then the plaintext is sniffed again. */
    data object Tls : Sniffed

    /** An HTTP/1.x request line (origin form): relayed as HTTP to the flow's fixed destination. */
    data object Http : Sniffed

    /** An MQTT 3.1, 3.1.1 or 5.0 CONNECT. */
    data object Mqtt : Sniffed

    /** Nothing in time: a protocol where the server speaks first (SMTP, FTP, POP3, SSH banners). */
    data object ServerFirst : Sniffed

    /** Anything else, including h2c prior knowledge (`PRI * HTTP/2.0`). */
    data object Raw : Sniffed
}

/** Most bytes read before deciding what a flow carries. */
const val SniffBytes = 16

/** How long to wait for a flow's first bytes before deciding with what came (none: [Sniffed.ServerFirst]). */
const val SniffMs = 300

private val HttpMethods = listOf("GET", "POST", "PUT", "HEAD", "DELETE", "OPTIONS", "PATCH", "CONNECT", "TRACE")
    .map { "$it ".toByteArray(Charsets.US_ASCII) }

private val H2Preface = "PRI * HTTP/2.0".toByteArray(Charsets.US_ASCII)

/**
 * Classifies a flow by the first [n] bytes of [peek]. [timedOut] means no more bytes came within [SniffMs]; with
 * nothing read that is [Sniffed.ServerFirst]. A signature not complete in [n] bytes is [Sniffed.Raw].
 */
fun sniff(peek: ByteArray, n: Int, timedOut: Boolean): Sniffed {
    if (n <= 0) return if (timedOut) Sniffed.ServerFirst else Sniffed.Raw
    return match(peek, n) ?: Sniffed.Raw
}

/** True once [n] bytes of [peek] are enough for [sniff]: a signature matched, none can, or [SniffBytes] were read. */
fun sniffDecided(peek: ByteArray, n: Int): Boolean =
    n >= SniffBytes || (n > 0 && (match(peek, n) != null || !couldMatch(peek, n)))

private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff

private fun startsWith(b: ByteArray, n: Int, sig: ByteArray) = n >= sig.size && sig.indices.all { b[it] == sig[it] }

/** The positive matches; null when nothing matched (yet). */
private fun match(b: ByteArray, n: Int): Sniffed? = when {
    n >= 6 && u8(b, 0) == TlsHandshakeRecord && u8(b, 1) == 3 && u8(b, 2) <= 4 && u8(b, 5) == 1 -> Sniffed.Tls
    HttpMethods.any { startsWith(b, n, it) } -> Sniffed.Http
    startsWith(b, n, H2Preface) -> Sniffed.Raw
    mqttConnect(b, n) == true -> Sniffed.Mqtt
    else -> null
}

/** True when [n] (at least 1) bytes of [b] are a prefix of a signature, so more bytes could still match it. */
private fun couldMatch(b: ByteArray, n: Int): Boolean {
    fun prefixOf(sig: ByteArray) = n < sig.size && (0 until n).all { b[it] == sig[it] }
    if (u8(b, 0) == TlsHandshakeRecord && n < 6 && (n < 2 || u8(b, 1) == 3) && (n < 3 || u8(b, 2) <= 4)) return true
    if (HttpMethods.any(::prefixOf) || prefixOf(H2Preface)) return true
    return mqttConnect(b, n) == null
}

/**
 * Whether [b] starts an MQTT CONNECT: `0x10`, a remaining-length varint (1-4 bytes), then protocol name and level,
 * `00 04 "MQTT"` with 4 (3.1.1) or 5 (5.0), or `00 06 "MQIsdp"` with 3 (3.1). Null when [n] bytes are a prefix of
 * one, so more could still decide.
 */
private fun mqttConnect(b: ByteArray, n: Int): Boolean? {
    if (u8(b, 0) != 0x10) return false
    var i = 1
    var lengthBytes = 0
    while (true) {
        if (i >= n) return null
        val more = u8(b, i++) and 0x80 != 0
        lengthBytes++
        if (!more) break
        if (lengthBytes == 4) return false
    }
    if (i >= n) return null
    if (u8(b, i) != 0) return false
    if (i + 1 >= n) return null
    val (name, levels) = when (u8(b, i + 1)) {
        4 -> "MQTT" to setOf(4, 5)
        6 -> "MQIsdp" to setOf(3)
        else -> return false
    }
    val start = i + 2
    for (k in name.indices) {
        if (start + k >= n) return null
        if (u8(b, start + k) != name[k].code) return false
    }
    val level = start + name.length
    if (level >= n) return null
    return u8(b, level) in levels
}
