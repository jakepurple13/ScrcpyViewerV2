package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayOutputStream

/** MQTT control packet types (the fixed header's high nibble). [Auth] exists in MQTT 5 only. */
enum class MqttType(val code: Int) {
    Connect(1), Connack(2), Publish(3), Puback(4), Pubrec(5), Pubrel(6), Pubcomp(7), Subscribe(8), Suback(9),
    Unsubscribe(10), Unsuback(11), Pingreq(12), Pingresp(13), Disconnect(14), Auth(15);

    companion object {
        fun of(code: Int): MqttType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * One topic filter of a SUBSCRIBE (with its requested [qos] and the whole [options] byte: in MQTT 5 also No Local,
 * Retain As Published and Retain Handling) or of an UNSUBSCRIBE ([qos] and [options] null).
 */
data class MqttSubscription(val filter: String, val qos: Int?, val options: Int?)

/**
 * What a CONNECT says. [protocolName] and [level] give the version ("MQIsdp" 3 is 3.1, "MQTT" 4 is 3.1.1, 5 is 5.0).
 * [password] is never kept: it is "•••" when the client sent one, else null. The will fields are null without a will.
 */
data class MqttConnect(
    val protocolName: String,
    val level: Int,
    val clientId: String,
    val username: String?,
    val password: String?,
    val keepAlive: Int,
    val cleanStart: Boolean,
    val willTopic: String? = null,
    val willPayload: BodyTap? = null,
    val willQos: Int? = null,
    val willRetain: Boolean? = null,
    val willProperties: Map<String, String> = emptyMap(),
)

/**
 * One decoded MQTT control packet.
 *
 * [at] is when its first byte was seen; [size] its bytes on the wire (fixed header included). [topic], [qos],
 * [retain], [dup] and [payload] are set on PUBLISH ([topic] resolved through MQTT 5 topic aliases). [packetId] is
 * set on the packets that carry one. [reasonCode] is CONNACK's return or reason code, and MQTT 5's reason code on
 * acks, DISCONNECT and AUTH (0 when the packet left it out); [reasonCodes] holds SUBACK's and UNSUBACK's.
 * [properties] are MQTT 5 properties by name ("User Property: name" for user properties, "0x7e" for an unknown id,
 * binary values in hex, Authentication Data masked). [undecoded] is true when the packet was too big to decode
 * past its fixed header ([MqttTap.MaxHeaderBytes]).
 */
data class MqttPacket(
    val type: MqttType,
    val outgoing: Boolean,
    val at: Long,
    val topic: String? = null,
    val qos: Int? = null,
    val retain: Boolean? = null,
    val packetId: Int? = null,
    val payload: BodyTap? = null,
    val properties: Map<String, String> = emptyMap(),
    val reasonCode: Int? = null,
    val dup: Boolean = false,
    val size: Long = 0,
    val reasonCodes: List<Int> = emptyList(),
    val subscriptions: List<MqttSubscription> = emptyList(),
    val connect: MqttConnect? = null,
    val sessionPresent: Boolean? = null,
    val undecoded: Boolean = false,
)

/** Memory [this] holds, roughly: its payload buffers plus two bytes a character of its strings. */
internal val MqttPacket.heldBytes: Long
    get() {
        var chars = (topic?.length ?: 0).toLong()
        properties.forEach { (k, v) -> chars += k.length + v.length }
        subscriptions.forEach { chars += it.filter.length }
        connect?.let { c ->
            chars += c.clientId.length + (c.username?.length ?: 0) + (c.willTopic?.length ?: 0)
            c.willProperties.forEach { (k, v) -> chars += k.length + v.length }
        }
        return 64 + chars * 2 + (payload?.heldBytes ?: 0) + (connect?.willPayload?.heldBytes ?: 0) + reasonCodes.size * 4L
    }

/** The packet broke the grammar; the tap stops decoding. */
private class Malformed(val why: String) : Exception(why, null, false, false)

/**
 * Decodes one direction of an MQTT connection. Bytes may be split anywhere across [feed] calls. Never throws from
 * [feed]; on a protocol violation it reports one note through [onViolation], goes [inert] and ignores later bytes.
 *
 * Memory is bounded: a packet's body is buffered only up to [MaxHeaderBytes] (for PUBLISH, only its topic, packet
 * id and properties; the payload streams into a [BodyTap] keeping the first [payloadCap] bytes and counting the rest).
 * A bigger non-PUBLISH packet is reported [MqttPacket.undecoded] and skipped. Stored property text is capped at
 * [MaxPropertyChars] a packet.
 *
 * [version] is the protocol level (3, 4 or 5) used to decode; a CONNECT seen by this tap sets it and calls
 * [onVersion]. The server direction gets it from the client's CONNECT ([MqttConversation]).
 */
class MqttTap(
    private val outgoing: Boolean,
    version: Int = 4,
    private val clock: () -> Long,
    private val payloadCap: Int = MaxPayloadBytes,
    private val onVersion: (Int) -> Unit = {},
    private val onViolation: (String) -> Unit = {},
    private val onPacket: (MqttPacket) -> Unit,
) {
    companion object {
        const val MaxPayloadBytes = 2 * 1024 * 1024
        const val MaxHeaderBytes = 64 * 1024
        const val MaxPropertyChars = 64 * 1024
        private const val MaxAliases = 1024
        private const val MaxAliasChars = 256 * 1024
    }

    @Volatile
    var version: Int = version

    @Volatile
    var inert = false
        private set

    // 0: first byte, 1: remaining length, 2: body
    private var stage = 0
    private var first = 0
    private var type = MqttType.Connect
    private var lenValue = 0
    private var lenBytes = 0
    private var bodyLen = 0
    private var remaining = 0
    private var at = 0L

    private var buf = ByteArray(512)
    private var bufLen = 0
    private var skipping = false

    // PUBLISH once its variable header is decoded
    private var publish: MqttPacket? = null
    private var payload: BodyTap? = null

    private val aliases = HashMap<Int, String>()
    private var aliasChars = 0

    fun feed(bytes: ByteArray, off: Int, len: Int) {
        if (inert) return
        try {
            var i = off
            val end = off + len
            while (i < end && !inert) {
                when (stage) {
                    0 -> startPacket(bytes[i++].toInt() and 0xff)
                    1 -> lengthByte(bytes[i++].toInt() and 0xff)
                    else -> i += body(bytes, i, end - i)
                }
            }
        } catch (e: Malformed) {
            violation(e.why)
        } catch (_: Throwable) {
            violation("Unreadable packet")
        }
    }

    private fun startPacket(b: Int) {
        val t = MqttType.of(b ushr 4) ?: throw Malformed("Reserved packet type")
        val flags = b and 0x0f
        when (t) {
            MqttType.Pubrel, MqttType.Subscribe, MqttType.Unsubscribe -> if (flags != 2) throw Malformed("Bad ${t.name} flags")
            MqttType.Publish -> if ((flags shr 1) and 3 == 3) throw Malformed("PUBLISH with QoS 3")
            MqttType.Auth -> if (version < 5) throw Malformed("AUTH before MQTT 5")
            else -> {}
        }
        first = b
        type = t
        at = clock()
        lenValue = 0
        lenBytes = 0
        stage = 1
    }

    private fun lengthByte(b: Int) {
        lenValue = lenValue or ((b and 0x7f) shl (7 * lenBytes))
        lenBytes++
        if (b and 0x80 != 0) {
            if (lenBytes == 4) throw Malformed("Remaining length longer than 4 bytes")
            return
        }
        bodyLen = lenValue
        remaining = lenValue
        bufLen = 0
        skipping = false
        publish = null
        payload = null
        stage = 2
        if (remaining == 0) endPacket()
    }

    /** Consumes up to [n] body bytes from [bytes] at [off]; returns how many. */
    private fun body(bytes: ByteArray, off: Int, n: Int): Int {
        val take = minOf(n, remaining)
        val p = payload
        if (p != null) {
            p.append(bytes, off, take)
        } else if (!skipping) {
            val keep = minOf(take, MaxHeaderBytes - bufLen)
            ensure(bufLen + keep)
            System.arraycopy(bytes, off, buf, bufLen, keep)
            bufLen += keep
            if (type == MqttType.Publish) {
                val h = publishHeader(complete = remaining - keep == 0)
                if (h >= 0) {
                    val payloadLen = bodyLen - h
                    val tap = BodyTap(minOf(payloadCap, payloadLen))
                    tap.append(buf, h, bufLen - h)
                    tap.append(bytes, off + keep, take - keep)
                    payload = tap
                } else if (bufLen == MaxHeaderBytes) {
                    skipping = true
                }
            } else if (bufLen == MaxHeaderBytes && remaining > keep) {
                skipping = true
            }
        }
        remaining -= take
        if (remaining == 0) endPacket()
        return take
    }

    private fun ensure(size: Int) {
        if (size > buf.size) buf = buf.copyOf(minOf(MaxHeaderBytes, maxOf(buf.size * 2, size)))
    }

    /**
     * Decodes a PUBLISH's variable header from the buffer into [publish]; returns its length, or -1 when more bytes
     * are needed. [complete] means the whole body is buffered, so a short header is malformed.
     */
    private fun publishHeader(complete: Boolean): Int {
        val qos = (first shr 1) and 3
        // Cheap check first, so a header arriving a byte at a time isn't decoded again on every byte.
        if (!complete && (bufLen < 2 || bufLen < 2 + (((buf[0].toInt() and 0xff) shl 8) or (buf[1].toInt() and 0xff)))) return -1
        val r = Reader(buf, bufLen)
        val packet = try {
            val topic = r.str()
            val id = if (qos > 0) r.u16() else null
            val props = if (version >= 5) properties(r, PropertyBudget()) else emptyMap()
            if (r.pos > bodyLen) throw Malformed("PUBLISH header past its end")
            MqttPacket(
                type = MqttType.Publish, outgoing = outgoing, at = at, topic = resolveTopic(topic, props),
                qos = qos, retain = first and 1 != 0, dup = first and 8 != 0, packetId = id, properties = props,
            )
        } catch (_: NeedMore) {
            if (complete || bufLen >= bodyLen) throw Malformed("Short PUBLISH")
            return -1
        }
        publish = packet
        return r.pos
    }

    private fun resolveTopic(topic: String, props: Map<String, String>): String {
        val alias = props["Topic Alias"]?.toIntOrNull() ?: return topic
        if (topic.isEmpty()) return aliases[alias] ?: topic
        val old = aliases[alias]
        if (old != null || (aliases.size < MaxAliases && aliasChars + topic.length <= MaxAliasChars)) {
            aliasChars += topic.length - (old?.length ?: 0)
            aliases[alias] = topic
        }
        return topic
    }

    private fun endPacket() {
        stage = 0
        val size = 1L + lenBytes + bodyLen
        val packet = when {
            type == MqttType.Publish && publish != null -> publish!!.copy(payload = payload ?: BodyTap(0), size = size)
            skipping -> MqttPacket(
                type, outgoing, at, size = size, undecoded = true,
                qos = if (type == MqttType.Publish) (first shr 1) and 3 else null,
                retain = if (type == MqttType.Publish) first and 1 != 0 else null,
            )
            else -> try {
                decode(Reader(buf, bufLen), size)
            } catch (_: NeedMore) {
                throw Malformed("${type.name} shorter than its contents")
            }
        }
        publish = null
        payload = null
        if (bufLen > 4096) {
            buf = ByteArray(512)
        }
        bufLen = 0
        emit(packet)
    }

    private fun decode(r: Reader, size: Long): MqttPacket {
        val base = MqttPacket(type, outgoing, at, size = size)
        val v5 = version >= 5
        val budget = PropertyBudget()
        val packet = when (type) {
            MqttType.Connect -> connect(r, base, budget)
            MqttType.Connack -> {
                val flags = r.u8()
                val rc = r.u8()
                val props = if (v5 && r.left > 0) properties(r, budget) else emptyMap()
                base.copy(sessionPresent = flags and 1 != 0, reasonCode = rc, properties = props)
            }
            MqttType.Puback, MqttType.Pubrec, MqttType.Pubrel, MqttType.Pubcomp -> {
                val id = r.u16()
                val rc = if (v5) (if (r.left > 0) r.u8() else 0) else null
                val props = if (v5 && r.left > 0) properties(r, budget) else emptyMap()
                base.copy(packetId = id, reasonCode = rc, properties = props)
            }
            MqttType.Subscribe -> {
                val id = r.u16()
                val props = if (v5) properties(r, budget) else emptyMap()
                val subs = ArrayList<MqttSubscription>()
                while (r.left > 0) {
                    val filter = r.str()
                    val opts = r.u8()
                    subs += MqttSubscription(filter, opts and 3, opts)
                }
                base.copy(packetId = id, properties = props, subscriptions = subs)
            }
            MqttType.Suback, MqttType.Unsuback -> {
                val id = r.u16()
                val props = if (v5) properties(r, budget) else emptyMap()
                val codes = ArrayList<Int>()
                while (r.left > 0) codes += r.u8()
                base.copy(packetId = id, properties = props, reasonCodes = codes)
            }
            MqttType.Unsubscribe -> {
                val id = r.u16()
                val props = if (v5) properties(r, budget) else emptyMap()
                val subs = ArrayList<MqttSubscription>()
                while (r.left > 0) subs += MqttSubscription(r.str(), null, null)
                base.copy(packetId = id, properties = props, subscriptions = subs)
            }
            MqttType.Pingreq, MqttType.Pingresp -> base
            MqttType.Disconnect, MqttType.Auth -> {
                val rc = if (v5) (if (r.left > 0) r.u8() else 0) else null
                val props = if (v5 && r.left > 0) properties(r, budget) else emptyMap()
                base.copy(reasonCode = rc, properties = props)
            }
            MqttType.Publish -> throw Malformed("Short PUBLISH")
        }
        if (r.left != 0) throw Malformed("${type.name} longer than its contents")
        return packet
    }

    private fun connect(r: Reader, base: MqttPacket, budget: PropertyBudget): MqttPacket {
        val name = r.str()
        val level = r.u8() and 0x7f // bridges set the top bit
        val known = (name == "MQTT" && (level == 4 || level == 5)) || (name == "MQIsdp" && level == 3)
        if (!known) throw Malformed("Unknown MQTT protocol")
        val flags = r.u8()
        val keepAlive = r.u16()
        val v5 = level >= 5
        val props = if (v5) properties(r, budget) else emptyMap()
        val clientId = r.str()
        val hasWill = flags and 4 != 0
        val willProps = if (hasWill && v5) properties(r, budget) else emptyMap()
        val willTopic = if (hasWill) r.str() else null
        val willPayload = if (hasWill) {
            val n = r.u16()
            BodyTap(minOf(payloadCap, n)).also { it.append(r.buf, r.take(n), n) }
        } else null
        val username = if (flags and 0x80 != 0) r.str() else null
        val password = if (flags and 0x40 != 0) {
            r.take(r.u16())
            "•••"
        } else null
        if (version != level) version = level
        try {
            onVersion(level)
        } catch (_: Throwable) {
        }
        return base.copy(
            properties = props,
            connect = MqttConnect(
                protocolName = name, level = level, clientId = clientId, username = username, password = password,
                keepAlive = keepAlive, cleanStart = flags and 2 != 0, willTopic = willTopic, willPayload = willPayload,
                willQos = if (hasWill) (flags shr 3) and 3 else null, willRetain = if (hasWill) flags and 0x20 != 0 else null,
                willProperties = willProps,
            ),
        )
    }

    private fun emit(p: MqttPacket) {
        try {
            onPacket(p)
        } catch (_: Throwable) {
        }
    }

    /** Stops decoding because the byte stream feeding this tap lost bytes; reports [why] like a violation. */
    fun stop(why: String) = violation(why)

    private fun violation(why: String) {
        if (inert) return
        inert = true
        buf = ByteArray(0)
        bufLen = 0
        publish = null
        payload = null
        aliases.clear()
        try {
            onViolation(why)
        } catch (_: Throwable) {
        }
    }
}

/** Not enough bytes buffered yet (or the packet is shorter than its contents). */
private object NeedMore : Exception(null, null, false, false)

/** Reads the first [limit] bytes of [buf]. */
private class Reader(val buf: ByteArray, private val limit: Int) {
    var pos = 0

    val left: Int get() = limit - pos

    /** Skips [n] bytes; returns where they start. */
    fun take(n: Int): Int {
        if (n > left) throw NeedMore
        val at = pos
        pos += n
        return at
    }

    fun u8(): Int = buf[take(1)].toInt() and 0xff

    fun u16(): Int {
        val p = take(2)
        return ((buf[p].toInt() and 0xff) shl 8) or (buf[p + 1].toInt() and 0xff)
    }

    fun u32(): Long {
        val p = take(4)
        var v = 0L
        for (k in 0 until 4) v = (v shl 8) or (buf[p + k].toLong() and 0xff)
        return v
    }

    fun varint(): Int {
        var v = 0
        for (k in 0 until 4) {
            val b = u8()
            v = v or ((b and 0x7f) shl (7 * k))
            if (b and 0x80 == 0) return v
        }
        throw Malformed("Variable byte integer longer than 4 bytes")
    }

    fun str(): String {
        val n = u16()
        return String(buf, take(n), n, Charsets.UTF_8)
    }
}

/** What a packet's properties may still store, in characters. */
private class PropertyBudget(var chars: Int = MqttTap.MaxPropertyChars)

private enum class PropKind { Byte, Two, Four, Var, Str, Bin, Pair }

private val PropertyNames: Map<Int, kotlin.Pair<String, PropKind>> = mapOf(
    0x01 to ("Payload Format Indicator" to PropKind.Byte),
    0x02 to ("Message Expiry Interval" to PropKind.Four),
    0x03 to ("Content Type" to PropKind.Str),
    0x08 to ("Response Topic" to PropKind.Str),
    0x09 to ("Correlation Data" to PropKind.Bin),
    0x0B to ("Subscription Identifier" to PropKind.Var),
    0x11 to ("Session Expiry Interval" to PropKind.Four),
    0x12 to ("Assigned Client Identifier" to PropKind.Str),
    0x13 to ("Server Keep Alive" to PropKind.Two),
    0x15 to ("Authentication Method" to PropKind.Str),
    0x16 to ("Authentication Data" to PropKind.Bin),
    0x17 to ("Request Problem Information" to PropKind.Byte),
    0x18 to ("Will Delay Interval" to PropKind.Four),
    0x19 to ("Request Response Information" to PropKind.Byte),
    0x1A to ("Response Information" to PropKind.Str),
    0x1C to ("Server Reference" to PropKind.Str),
    0x1F to ("Reason String" to PropKind.Str),
    0x21 to ("Receive Maximum" to PropKind.Two),
    0x22 to ("Topic Alias Maximum" to PropKind.Two),
    0x23 to ("Topic Alias" to PropKind.Two),
    0x24 to ("Maximum QoS" to PropKind.Byte),
    0x25 to ("Retain Available" to PropKind.Byte),
    0x26 to ("User Property" to PropKind.Pair),
    0x27 to ("Maximum Packet Size" to PropKind.Four),
    0x28 to ("Wildcard Subscription Available" to PropKind.Byte),
    0x29 to ("Subscription Identifier Available" to PropKind.Byte),
    0x2A to ("Shared Subscription Available" to PropKind.Byte),
)

private fun hex(buf: ByteArray, off: Int, n: Int): String {
    val shown = minOf(n, 1024)
    val sb = StringBuilder(shown * 2 + 1)
    for (k in 0 until shown) {
        val b = buf[off + k].toInt() and 0xff
        sb.append("0123456789abcdef"[b shr 4]).append("0123456789abcdef"[b and 0xf])
    }
    if (n > shown) sb.append('…')
    return sb.toString()
}

/**
 * Reads an MQTT 5 property block: its length, then the properties. Known ids are stored by name; an unknown id
 * (whose length can't be known) is stored as its hex id with the rest of the block in hex, and ends the block.
 * Repeated properties are joined with ", ". Text past [budget] is cut.
 */
private fun properties(r: Reader, budget: PropertyBudget): Map<String, String> {
    val len = r.varint()
    if (len > r.left) throw NeedMore
    val end = r.pos + len
    val map = LinkedHashMap<String, String>()
    fun put(key: String, value: String) {
        if (budget.chars <= 0) return
        val v = if (key.length + value.length > budget.chars) value.take((budget.chars - key.length).coerceAtLeast(0)) + "…" else value
        budget.chars -= key.length + v.length
        map[key] = map[key]?.let { "$it, $v" } ?: v
    }
    while (r.pos < end) {
        val id = r.varint()
        val known = PropertyNames[id]
        if (known == null) {
            if (r.pos > end) throw Malformed("Property past its block")
            put("0x%02x".format(id), hex(r.buf, r.pos, end - r.pos))
            r.pos = end
            break
        }
        val (name, kind) = known
        when (kind) {
            PropKind.Byte -> put(name, r.u8().toString())
            PropKind.Two -> put(name, r.u16().toString())
            PropKind.Four -> put(name, r.u32().toString())
            PropKind.Var -> put(name, r.varint().toString())
            PropKind.Str -> put(name, r.str())
            PropKind.Bin -> {
                val n = r.u16()
                val at = r.take(n)
                put(name, if (id == 0x16) "••• ($n bytes)" else hex(r.buf, at, n))
            }
            PropKind.Pair -> {
                val k = r.str()
                put("User Property: $k", r.str())
            }
        }
        if (r.pos > end) throw Malformed("Property past its block")
    }
    return map
}

/**
 * Both directions of one MQTT connection: [feedUp] (client to server) and [feedDown] (server to client) taps whose
 * packets go to [onPacket]. The server direction is decoded with the version the client's CONNECT gives. The relay
 * taps each chunk before forwarding it, so a CONNACK normally comes after its CONNECT; server bytes that still arrive
 * before the client's first packet is decoded (a server that speaks first, or a client stream that isn't MQTT) wait,
 * up to [MaxPendingBytes], then decode as 3.1.1. Thread-safe; never throws.
 * [onViolation] gets at most one note a direction.
 */
internal class MqttConversation(
    clock: () -> Long,
    private val onViolation: (String) -> Unit,
    private val onPacket: (MqttPacket) -> Unit,
) {
    companion object {
        const val MaxPendingBytes = 64 * 1024
    }

    private val lock = Any()
    private var versionKnown = false
    private val pending = ByteArrayOutputStream()

    private val down = MqttTap(outgoing = false, clock = clock, onViolation = onViolation, onPacket = onPacket)
    private val up = MqttTap(
        outgoing = true, clock = clock,
        onViolation = {
            onViolation(it)
            settle()
        },
        onPacket = {
            onPacket(it) // the client's first packet before the server packets that waited for it
            settle()
        },
    )

    /** Fixes the server direction's version from the client's and decodes what waited. Called under [lock]. */
    private fun settle() {
        if (versionKnown) return
        versionKnown = true
        down.version = up.version
        if (pending.size() > 0) {
            val b = pending.toByteArray()
            pending.reset()
            down.feed(b, 0, b.size)
        }
    }

    fun feedUp(bytes: ByteArray, off: Int, len: Int) = synchronized(lock) {
        up.feed(bytes, off, len)
    }

    fun feedDown(bytes: ByteArray, off: Int, len: Int) = synchronized(lock) {
        if (!versionKnown) {
            if (pending.size() + len <= MaxPendingBytes) {
                pending.write(bytes, off, len)
                return
            }
            settle()
        }
        down.feed(bytes, off, len)
    }

    /** The client direction's stream lost bytes ([why], e.g. websocket inflating failed): stop decoding it. */
    fun breakUp(why: String) = synchronized(lock) { up.stop(why) }

    /** The server direction's stream lost bytes: stop decoding it (what waited for the version is dropped). */
    fun breakDown(why: String) = synchronized(lock) {
        pending.reset()
        down.stop(why)
    }
}
