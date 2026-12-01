package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** One question of a DNS message: the [name] asked for (no trailing dot) and the record [type] (1 = A, 28 = AAAA). */
data class DnsQuestion(val name: String, val type: Int)

/**
 * One answer record. A and AAAA carry [address], CNAME carries [target]; any other type keeps its record data in
 * [raw]. [ttl] is in seconds.
 */
data class DnsRecord(val name: String, val type: Int, val ttl: Long, val address: InetAddress?, val target: String?, val raw: ByteArray?) {
    /** What the record says, for display: the address, the CNAME target, or the raw data as hex bytes. */
    val data: String
        get() = address?.let(::addressText) ?: target ?: (raw ?: ByteArray(0)).joinToString(" ") { "%02x".format(it) }

    override fun equals(other: Any?): Boolean = other is DnsRecord && name == other.name && type == other.type &&
        ttl == other.ttl && address == other.address && target == other.target && raw.contentEquals(other.raw)

    override fun hashCode(): Int = listOf(name, type, ttl, address, target, raw?.contentHashCode()).hashCode()
}

/**
 * A decoded DNS message (RFC 1035): its [id], whether it is a [response], the [rcode] (0 NOERROR, 3 NXDOMAIN, ...),
 * the TC bit ([truncated]), the [questions] and the answer section's records ([answers]). Authority and additional
 * records are not decoded.
 */
data class DnsMessage(
    val id: Int,
    val response: Boolean,
    val rcode: Int,
    val truncated: Boolean,
    val questions: List<DnsQuestion>,
    val answers: List<DnsRecord>,
)

/** [address] as text, IPv6 in its short form (RFC 5952: the longest run of two or more zero groups as `::`). */
internal fun addressText(address: InetAddress): String {
    if (address !is Inet6Address) return address.hostAddress
    val g = IntArray(8) { ((address.address[it * 2].toInt() and 0xFF) shl 8) or (address.address[it * 2 + 1].toInt() and 0xFF) }
    var bestStart = -1
    var bestLen = 1
    var i = 0
    while (i < 8) {
        if (g[i] != 0) {
            i++
            continue
        }
        var j = i
        while (j < 8 && g[j] == 0) j++
        if (j - i > bestLen) {
            bestStart = i
            bestLen = j - i
        }
        i = j
    }
    fun hex(from: Int, to: Int) = (from until to).joinToString(":") { Integer.toHexString(g[it]) }
    return if (bestStart < 0) hex(0, 8) else hex(0, bestStart) + "::" + hex(bestStart + bestLen, 8)
}

private const val DnsHeaderBytes = 12
private const val MaxNameBytes = 255

/** Most compression pointers one name may follow; each must also point before everything read so far. */
private const val MaxPointerJumps = 32

private class DnsFormatException : Exception() {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * Decodes the first [length] bytes of [bytes] as a DNS message; null when they are not one. Bounded against hostile
 * input: names are at most 255 bytes, labels at most 63, and a compression pointer must point before every byte the
 * name has used so far (so pointer loops and forward pointers are rejected); counts that claim more records than the
 * message holds are rejected.
 */
fun decodeDns(bytes: ByteArray, length: Int = bytes.size): DnsMessage? = try {
    DnsReader(bytes, length).message()
} catch (_: DnsFormatException) {
    null
}

private class DnsReader(private val b: ByteArray, private val end: Int) {
    private var pos = 0

    fun message(): DnsMessage {
        need(DnsHeaderBytes)
        val id = u16()
        val flags = u16()
        val qd = u16()
        val an = u16()
        u16() // authority
        u16() // additional
        val questions = List(qd) {
            val name = name()
            val type = u16()
            u16() // class
            DnsQuestion(name, type)
        }
        val answers = List(an) { record() }
        return DnsMessage(
            id = id,
            response = flags and 0x8000 != 0,
            rcode = flags and 0xF,
            truncated = flags and 0x0200 != 0,
            questions = questions,
            answers = answers,
        )
    }

    private fun record(): DnsRecord {
        val name = name()
        val type = u16()
        u16() // class
        val ttl = u32()
        val len = u16()
        need(len)
        val start = pos
        val record = when {
            type == 1 && len == 4 -> DnsRecord(name, type, ttl, InetAddress.getByAddress(b.copyOfRange(start, start + 4)), null, null)
            type == 28 && len == 16 -> DnsRecord(name, type, ttl, InetAddress.getByAddress(b.copyOfRange(start, start + 16)), null, null)
            type == 5 -> {
                val target = name()
                if (pos != start + len) throw DnsFormatException()
                DnsRecord(name, type, ttl, null, target, null)
            }
            else -> DnsRecord(name, type, ttl, null, null, b.copyOfRange(start, start + len))
        }
        pos = start + len
        return record
    }

    /** Reads a possibly compressed name at [pos]; [pos] ends after the name's bytes at its first location. */
    private fun name(): String {
        val out = StringBuilder()
        var p = pos
        var lowest = pos
        var resume = -1
        var jumps = 0
        var size = 0
        while (true) {
            if (p >= end) throw DnsFormatException()
            val len = b[p].toInt() and 0xFF
            when {
                len == 0 -> {
                    p++
                    break
                }
                len and 0xC0 == 0xC0 -> {
                    if (p + 1 >= end) throw DnsFormatException()
                    val target = ((len and 0x3F) shl 8) or (b[p + 1].toInt() and 0xFF)
                    if (++jumps > MaxPointerJumps || target >= lowest) throw DnsFormatException()
                    if (resume < 0) resume = p + 2
                    lowest = target
                    p = target
                }
                len and 0xC0 != 0 -> throw DnsFormatException()
                else -> {
                    if (p + 1 + len > end) throw DnsFormatException()
                    size += len + 1
                    if (size > MaxNameBytes) throw DnsFormatException()
                    if (out.isNotEmpty()) out.append('.')
                    for (i in p + 1..p + len) out.append((b[i].toInt() and 0xFF).toChar())
                    p += 1 + len
                }
            }
        }
        pos = if (resume >= 0) resume else p
        return out.toString()
    }

    private fun need(n: Int) {
        if (pos + n > end) throw DnsFormatException()
    }

    private fun u16(): Int {
        need(2)
        return ((b[pos++].toInt() and 0xFF) shl 8) or (b[pos++].toInt() and 0xFF)
    }

    private fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()
}

/**
 * A response to [query] (a DNS query with exactly one question) with [rcode] and one answer per address in
 * [addresses] for the question's name, each with [ttl] seconds. Null when [query] is not such a query. Used to answer
 * DNS here when this computer has no resolver file to forward to (Windows).
 */
fun dnsReply(query: ByteArray, rcode: Int, addresses: List<InetAddress>, ttl: Long = 60): ByteArray? {
    val q = decodeDns(query) ?: return null
    if (q.response || q.questions.size != 1) return null
    // The question section is copied as it came: everything after the header up to the end of the one question.
    val questionEnd = questionEnd(query) ?: return null
    val rd = query[2].toInt() and 0x01
    val out = ByteArrayOutputStream()
    DataOutputStream(out).apply {
        writeShort(q.id)
        writeByte(0x80 or rd) // QR, opcode 0, RD copied
        writeByte(0x80 or (rcode and 0xF)) // RA
        writeShort(1)
        writeShort(addresses.size)
        writeShort(0)
        writeShort(0)
        write(query, DnsHeaderBytes, questionEnd - DnsHeaderBytes)
        for (a in addresses) {
            writeShort(0xC00C) // the question's name
            writeShort(if (a is Inet6Address) 28 else 1)
            writeShort(1)
            writeInt(ttl.toInt())
            writeShort(a.address.size)
            write(a.address)
        }
    }
    return out.toByteArray()
}

/** Where the first question of [query] ends (its name must not be compressed, as in any query). */
private fun questionEnd(query: ByteArray): Int? {
    var p = DnsHeaderBytes
    while (p < query.size) {
        val len = query[p].toInt() and 0xFF
        if (len == 0) return (p + 1 + 4).takeIf { it <= query.size }
        if (len and 0xC0 != 0) return null
        p += 1 + len
    }
    return null
}

/** The address family a question of [type] asks for: A is IPv4, AAAA IPv6, others none. */
internal fun dnsFamily(type: Int): Class<out InetAddress>? = when (type) {
    1 -> Inet4Address::class.java
    28 -> Inet6Address::class.java
    else -> null
}

/** A record type's mnemonic, or `TYPEn` (RFC 3597) for one without a name here. */
fun dnsTypeName(type: Int): String = when (type) {
    1 -> "A"
    2 -> "NS"
    5 -> "CNAME"
    6 -> "SOA"
    12 -> "PTR"
    15 -> "MX"
    16 -> "TXT"
    28 -> "AAAA"
    33 -> "SRV"
    64 -> "SVCB"
    65 -> "HTTPS"
    255 -> "ANY"
    else -> "TYPE$type"
}

/** A response code's name, or `RCODEn`. */
fun dnsRcodeName(rcode: Int): String = when (rcode) {
    0 -> "NOERROR"
    1 -> "FORMERR"
    2 -> "SERVFAIL"
    3 -> "NXDOMAIN"
    4 -> "NOTIMP"
    5 -> "REFUSED"
    else -> "RCODE$rcode"
}
