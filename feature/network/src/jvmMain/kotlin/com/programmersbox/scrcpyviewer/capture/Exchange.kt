package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.UidReason

/** What the proxy could see of an exchange. */
enum class Kind {
    /** An HTTP/1.1 request and response, read in full. */
    Http,

    /** An HTTP upgrade to websocket; [Exchange.wsMessages] holds its messages. */
    WebSocket,

    /** A blind tunnel: only the host, byte counts and timing are known. */
    Encrypted,

    /**
     * A full-tunnel TCP flow that is not HTTP: bytes each way, timing, and the first [RawCaptureBytes] of each
     * direction in [Exchange.requestBody] (app to server) and [Exchange.responseBody] (server to app).
     */
    Tcp,

    /** An MQTT connection (full tunnel): its decoded packets are in [Exchange.mqtt]. */
    Mqtt,

    /**
     * Full-tunnel UDP to one destination of one app socket: datagrams and bytes each way ([Exchange.udp]), and the
     * first [RawCaptureBytes] of each direction's payloads, like [Tcp]. QUIC has [Exchange.note] "QUIC".
     */
    Udp,

    /** One DNS query and its answer ([Exchange.dns]); the latency is [Timing.ttfbMs]. */
    Dns,
}

/** Datagram counts of a [Kind.Udp] exchange. [dropped] were not delivered: blocked, too big for the phone, or failed. */
data class UdpStats(val packetsUp: Long, val packetsDown: Long, val dropped: Long)

/**
 * A [Kind.Dns] exchange: the [question], the [answers] (A, AAAA and CNAME decoded, others raw; empty until answered),
 * the [rcode] (null until answered) and the [server] it was sent to (`ip:port` as the app saw it).
 */
data class DnsInfo(val question: DnsQuestion, val answers: List<DnsRecord>, val rcode: Int?, val server: String)

/**
 * Durations in milliseconds; null when the step did not happen for this exchange (for example [connectMs] and
 * [tlsMs] on the second request of a kept-alive connection) or has not happened yet.
 *
 * [connectMs] and [tlsMs] are the proxy's own TCP connect and TLS handshake toward the origin. [ttfbMs] runs from the
 * start of the exchange to the first response byte, [totalMs] to its end; [totalMs] is set once the exchange is over.
 */
/** [addedMs]: time the phone's network condition held this exchange (connect delay and waits); null at Normal. */
data class Timing(val connectMs: Long?, val tlsMs: Long?, val ttfbMs: Long?, val totalMs: Long?, val addedMs: Long? = null)

/**
 * One captured request and response, websocket, or encrypted tunnel, as a snapshot.
 *
 * The proxy reports an exchange when it starts (status null) and again on each update, with the same [id]; the
 * last report has [Timing.totalMs] set. [requestBody] and [responseBody] are live taps that may still be growing
 * in earlier reports. [startedAt] is wall-clock epoch milliseconds. [bytesUp] and [bytesDown] count the bytes the
 * proxy forwarded to the origin and to the app, heads and framing included.
 */
data class Exchange(
    val id: Long,
    val uid: Int,
    val method: String,
    val url: String,
    val host: String,
    val status: Int?,
    val kind: Kind,
    val requestHeaders: List<Pair<String, String>>,
    val responseHeaders: List<Pair<String, String>>,
    val requestBody: BodyTap?,
    val responseBody: BodyTap?,
    val wsMessages: List<WsMessage>,
    val startedAt: Long,
    val timing: Timing,
    val bytesUp: Long,
    val bytesDown: Long,
    val error: String?,
    /** Memory [wsMessages]' text holds, in bytes (two a character); counts toward the Network tab's body budget. */
    val wsTextBytes: Long = 0,
    /** Why the phone attributed a full-tunnel flow to [uid] (or could not: [uid] -1); null for proxy-mode exchanges. */
    val uidReason: UidReason? = null,
    /**
     * True for a full-tunnel flow accepted while the phone could be tunneling every app (All apps, or a switch away from
     * it not yet confirmed by the phone): with [uid] -1 it may be any app's, never "one of your watched apps".
     */
    val anyApp: Boolean = false,
    /** A short remark about the exchange, such as "QUIC" on a [Kind.Udp] flow; null when there is none. */
    val note: String? = null,
    /** Datagram counts; set on [Kind.Udp] exchanges only. */
    val udp: UdpStats? = null,
    /** Question and answer; set on [Kind.Dns] exchanges only. */
    val dns: DnsInfo? = null,
    /**
     * Decoded MQTT packets of a [Kind.Mqtt] exchange, or of a [Kind.WebSocket] one speaking MQTT: the last
     * [MaxMqttPackets] (and at most [MaxMqttBytes] of them), oldest first.
     */
    val mqtt: List<MqttPacket> = emptyList(),
    /** Memory [mqtt] holds, in bytes (payloads and text); counts toward the Network tab's body budget. */
    val mqttBytes: Long = 0,
    /** MQTT packets dropped from the front of [mqtt] to stay within its caps. */
    val mqttDropped: Long = 0,
    /**
     * The topic of the connection's last PUBLISH with one, kept up to date as packets arrive ([ExchangeRecorder.addMqtt]),
     * so a list row never scans [mqtt] for it. Stays when packets or payloads are dropped.
     */
    val mqttTopic: String? = null,
)

/** Most websocket messages one exchange keeps; later ones are dropped from the capture (not from the connection). */
const val MaxWsMessages = 5_000

/**
 * Most memory one websocket's kept message text may hold, in bytes (two a character). Past it, later messages are
 * dropped from the capture, like past [MaxWsMessages]: a busy socket can't hold 5,000 × 64 KB.
 */
const val MaxWsTextBytes = 16L * 1024 * 1024

/** Most MQTT packets one exchange keeps; older ones are dropped from the capture (not from the connection). */
const val MaxMqttPackets = 5_000

/** Most memory one exchange's kept MQTT packets may hold ([MqttPacket.heldBytes]); older packets are dropped past it. */
const val MaxMqttBytes = 16L * 1024 * 1024

/**
 * Mutable state behind one [Exchange]. [emit] snapshots and reports it; emits for one exchange are serialized, so
 * the listener sees them in order even when both websocket directions report at once.
 */
internal class ExchangeRecorder(
    id: Long,
    uid: Int,
    method: String,
    url: String,
    host: String,
    kind: Kind,
    uidReason: UidReason? = null,
    anyApp: Boolean = false,
    private val listener: (Exchange) -> Unit,
) {
    private val startNanos = System.nanoTime()

    @Volatile
    var finished = false
        private set

    private var snapshot = Exchange(
        id = id, uid = uid, method = method, url = url, host = host, status = null, kind = kind,
        requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
        wsMessages = emptyList(), startedAt = System.currentTimeMillis(), timing = Timing(null, null, null, null),
        bytesUp = 0, bytesDown = 0, error = null, uidReason = uidReason, anyApp = anyApp,
    )
    /** Append-only, never resized: each snapshot is a view of its first n slots, so a message costs no list copy. */
    private var messages: Array<WsMessage?>? = null
    private var messageCount = 0
    private var textBytes = 0L

    /** Live MQTT packets are slots [mqttStart, mqttStart + mqttCount); a full array is copied into a new one, never reused. */
    private var mqttSlots: Array<MqttPacket?> = arrayOfNulls(0)
    private var mqttStart = 0
    private var mqttCount = 0
    private var mqttBytes = 0L
    private var mqttDropped = 0L

    /** Held bytes of dropped packets still in [mqttSlots] (before [mqttStart]). */
    private var mqttDeadBytes = 0L

    /** Held bytes of every packet [mqttSlots] still references, dropped ones included; for tests. */
    internal fun mqttReachableBytes(): Long = synchronized(this) { mqttSlots.sumOf { it?.heldBytes ?: 0L } }

    fun sinceStartMs(): Long = (System.nanoTime() - startNanos) / 1_000_000

    /** Applies [change] and reports the result. Ignored once [finish] has run. */
    fun update(change: (Exchange) -> Exchange) = synchronized(this) {
        if (finished) return
        snapshot = change(snapshot)
        report()
    }

    /**
     * Keeps [m] unless [MaxWsMessages] messages or [MaxWsTextBytes] of text are already kept (later ones are dropped
     * from the capture, not from the connection).
     */
    fun addMessage(m: WsMessage) = synchronized(this) {
        val cost = (m.text?.length ?: 0) * 2L
        if (finished || messageCount >= MaxWsMessages || textBytes + cost > MaxWsTextBytes) return
        val slots = messages ?: arrayOfNulls<WsMessage>(MaxWsMessages).also { messages = it }
        slots[messageCount++] = m
        textBytes += cost
        snapshot = snapshot.copy(wsMessages = MessagesView(slots, messageCount), wsTextBytes = textBytes)
        report()
    }

    /**
     * Appends [p], first dropping the oldest packets while [MaxMqttPackets] are kept or [MaxMqttBytes] would be
     * passed. Earlier snapshots keep their packets.
     */
    fun addMqtt(p: MqttPacket) = synchronized(this) {
        if (finished) return
        val cost = p.heldBytes
        while (mqttCount > 0 && (mqttCount >= MaxMqttPackets || mqttBytes + cost > MaxMqttBytes)) {
            val dropped = mqttSlots[mqttStart]!!.heldBytes
            mqttBytes -= dropped
            mqttDeadBytes += dropped
            mqttStart++
            mqttCount--
            mqttDropped++
        }
        // Dropped packets stay in the array (earlier snapshots may still show them) until it is copied: copy it once
        // they hold more than half the byte cap, so the array never keeps much more than [MaxMqttBytes] reachable.
        if (mqttStart + mqttCount == mqttSlots.size || mqttDeadBytes > MaxMqttBytes / 2) {
            val grown = arrayOfNulls<MqttPacket>(minOf(2 * MaxMqttPackets, maxOf(64, mqttCount * 2)))
            System.arraycopy(mqttSlots, mqttStart, grown, 0, mqttCount)
            mqttSlots = grown
            mqttStart = 0
            mqttDeadBytes = 0
        }
        mqttSlots[mqttStart + mqttCount++] = p
        mqttBytes += cost
        snapshot = snapshot.copy(
            mqtt = SlotsView(mqttSlots, mqttStart, mqttCount), mqttBytes = mqttBytes, mqttDropped = mqttDropped,
            mqttTopic = p.topic?.takeIf { p.type == MqttType.Publish && it.isNotEmpty() } ?: snapshot.mqttTopic,
        )
        report()
    }

    @Volatile private var shape: Shaper.FlowShape? = null
    @Volatile private var shapeBase = 0L

    /** The flow whose shaping this exchange counts from now on ([Timing.addedMs]). */
    @Synchronized fun attach(flow: Shaper.FlowShape) {
        if (shape === flow) return
        // A reconnect mid-exchange keeps what the old flow already added.
        shape?.let { old -> extraHeld.addAndGet((old.addedMs - shapeBase).coerceAtLeast(0)) }
        shapeBase = flow.claimBase()
        shape = flow
    }

    /** Adds [ms] the condition held this exchange outside a flow (a datagram's wait). */
    fun addHeld(ms: Long) {
        if (ms > 0) extraHeld.addAndGet(ms)
    }

    private val extraHeld = java.util.concurrent.atomic.AtomicLong()

    private fun addedMs(): Long? = ((shape?.let { it.addedMs - shapeBase } ?: 0L) + extraHeld.get()).takeIf { it > 0 }

    /** Sets [Timing.totalMs] (and [error], unless one is already set) and reports for the last time. */
    fun finish(error: String? = null, change: (Exchange) -> Exchange = { it }) = synchronized(this) {
        if (finished) return
        val changed = change(snapshot)
        snapshot = changed.copy(
            error = changed.error ?: error,
            timing = changed.timing.copy(totalMs = sinceStartMs(), addedMs = addedMs()),
        )
        finished = true
        report()
    }

    /**
     * The first [size] of [slots]. Slots below [size] are written before the view is made and never again, and the
     * view reaches other threads through the recorder's lock or a channel, so it is immutable to every reader.
     */
    private class MessagesView(private val slots: Array<WsMessage?>, override val size: Int) : AbstractList<WsMessage>() {
        override fun get(index: Int): WsMessage {
            if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
            return slots[index]!!
        }
    }

    private fun report() {
        try {
            listener(snapshot)
        } catch (_: Throwable) {
            // A failing listener must not break the connection.
        }
    }
}

/** Slots [start, start + size) of [slots], which are written before the view is made and never again. */
private class SlotsView<T : Any>(private val slots: Array<T?>, private val start: Int, override val size: Int) : AbstractList<T>() {
    override fun get(index: Int): T {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        return slots[start + index]!!
    }
}

/**
 * [this] without what costs memory, for an exchange whose bodies were dropped to stay under the Network tab's
 * budget: no payloads (nor the will's), no properties, and strings cut to [MqttStripper.MaxChars] (at most
 * [MqttStripper.MaxItems] subscriptions and reason codes). Type, direction, time, topic, QoS, retain, ids, size and
 * reason codes stay.
 */
internal fun MqttPacket.withoutPayload(): MqttPacket {
    val n = MqttStripper.MaxChars
    return copy(
        topic = topic?.take(n),
        payload = null,
        properties = emptyMap(),
        reasonCodes = reasonCodes.take(MqttStripper.MaxItems),
        subscriptions = subscriptions.take(MqttStripper.MaxItems).map { it.copy(filter = it.filter.take(n)) },
        connect = connect?.copy(
            clientId = connect.clientId.take(n), username = connect.username?.take(n), willTopic = connect.willTopic?.take(n),
            willPayload = null, willProperties = emptyMap(),
        ),
    )
}

/** What [MqttStripper.strip] keeps: the last stripped [packets], and how many came before them ([dropped]). */
internal class StrippedMqtt(val packets: List<MqttPacket>, val dropped: Long)

/**
 * Strips ([withoutPayload]) the successive [Exchange.mqtt] snapshots of one exchange, keeping only the last
 * [MaxKept] packets: stripped metadata is not counted toward the budget, so it must stay small. A snapshot is a
 * window of the connection's packets that loses packets at the front and gains them at the back, so each call
 * strips only the packets it has not seen; [strip] is given the window and the count of packets dropped before it
 * ([Exchange.mqttDropped]), and returns that count plus the packets it left out. Returned lists never change
 * afterwards.
 */
internal class MqttStripper {
    private var slots: Array<MqttPacket?> = arrayOfNulls(0)
    private var start = 0
    private var count = 0

    /** Packets of the connection before slot [start]. */
    private var dropped = 0L

    fun strip(window: List<MqttPacket>, droppedBefore: Long): StrippedMqtt {
        if (window.isEmpty()) return StrippedMqtt(emptyList(), droppedBefore)
        val leftOut = maxOf(0, window.size - MaxKept)
        val first = droppedBefore + leftOut // the connection's index of the first packet kept
        val kept = window.size - leftOut
        val skip = first - dropped
        if (skip < 0 || skip > count || kept < count - skip) {
            // Not a continuation of what was kept: start over in a new array, so earlier lists keep their slots.
            slots = arrayOfNulls(0)
            start = 0
            count = 0
        } else {
            start += skip.toInt()
            count -= skip.toInt()
        }
        dropped = first
        if (start + kept > slots.size) {
            val grown = arrayOfNulls<MqttPacket>(maxOf(64, kept * 2))
            System.arraycopy(slots, start, grown, 0, count)
            slots = grown
            start = 0
        }
        for (i in count until kept) slots[start + i] = window[leftOut + i].withoutPayload()
        count = kept
        return StrippedMqtt(SlotsView(slots, start, count), first)
    }

    companion object {
        /** Most packets a stripped exchange keeps; older ones count as dropped. */
        const val MaxKept = 300

        /** Longest string a stripped packet keeps. */
        const val MaxChars = 128

        /** Most subscriptions and reason codes a stripped packet keeps. */
        const val MaxItems = 8
    }
}

/**
 * Memory [this] holds, roughly: two bytes a character of its strings, an address or the raw data of each answer,
 * and a fixed cost per object. Counts toward the Network tab's body budget.
 */
internal val DnsInfo.heldBytes: Long
    get() = 64 + 2L * (question.name.length + server.length) + answers.sumOf { a ->
        64 + 2L * (a.name.length + (a.target?.length ?: 0)) + (a.address?.address?.size ?: 0) + (a.raw?.size ?: 0)
    }
