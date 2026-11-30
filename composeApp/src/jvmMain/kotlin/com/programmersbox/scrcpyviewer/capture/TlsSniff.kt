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
