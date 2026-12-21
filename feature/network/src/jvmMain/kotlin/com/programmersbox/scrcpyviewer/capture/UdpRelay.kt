package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// ---- hev's UDP-in-TCP frames ----

/** One datagram on a UDP-in-TCP stream: to [dst] when the app sends it, from [dst] (as the app sees it) when it gets it. */
class UdpFrame(val dst: Destination, val data: ByteArray)

/** A UDP-in-TCP frame that is not well formed; the stream carrying it is closed. */
class MalformedUdpFrameException(message: String) : IOException(message)

private const val AtypIpv4 = 1
private const val AtypName = 3
private const val AtypIpv6 = 4

/**
 * Reads one frame in hev-socks5-tunnel's UDP-in-TCP format (`hev_socks5_udp_sendmmsg_tcp` /
 * `hev_socks5_udp_recvmmsg_tcp`): `DATLEN` (u16, big-endian), `HDRLEN` (u8, 3 + the address's length), the SOCKS5
 * address (`ATYP` 1 = IPv4, 3 = name with a length byte, 4 = IPv6, then the big-endian port), then `DATLEN` bytes of
 * datagram. Null at a clean end of [input] between frames. HDRLEN must match the address exactly, so a frame is at most
 * 3 + 259 + 65535 bytes; anything else throws [MalformedUdpFrameException].
 */
fun parseUdpFrame(input: InputStream): UdpFrame? {
    val d = DataInputStream(input)
    val first = d.read()
    if (first < 0) return null
    try {
        val datLen = (first shl 8) or d.readUnsignedByte()
        val hdrLen = d.readUnsignedByte()
        val atyp = d.readUnsignedByte()
        val dst = when (atyp) {
            AtypIpv4, AtypIpv6 -> {
                val n = if (atyp == AtypIpv4) 4 else 16
                if (hdrLen != 3 + 1 + n + 2) throw MalformedUdpFrameException("bad UDP frame header length $hdrLen")
                val ip = ByteArray(n).also(d::readFully)
                Destination(InetAddress.getByAddress(ip), null, d.readUnsignedShort())
            }
            AtypName -> {
                val n = d.readUnsignedByte()
                if (n == 0 || hdrLen != 3 + 2 + n + 2) throw MalformedUdpFrameException("bad UDP frame header length $hdrLen")
                val name = String(ByteArray(n).also(d::readFully), Charsets.ISO_8859_1)
                Destination(null, name, d.readUnsignedShort())
            }
            else -> throw MalformedUdpFrameException("bad UDP frame address type $atyp")
        }
        return UdpFrame(dst, ByteArray(datLen).also(d::readFully))
    } catch (_: EOFException) {
        throw MalformedUdpFrameException("truncated UDP frame")
    }
}

/** Bytes [dst] takes in a frame: ATYP, the address (with a length byte for a name), and the port. */
private fun addressBytes(dst: Destination): Int = when {
    dst.name != null -> 1 + 1 + dst.name!!.length + 2
    dst.ip is Inet6Address -> 1 + 16 + 2
    else -> 1 + 4 + 2
}

/** Writes [frame] in hev's format ([parseUdpFrame]); a destination with a name is written as the name. */
fun writeUdpFrame(out: OutputStream, frame: UdpFrame) {
    val dst = frame.dst
    require(frame.data.size <= 0xFFFF) { "datagram too big" }
    val head = ByteArray(3 + addressBytes(dst))
    head[0] = (frame.data.size shr 8).toByte()
    head[1] = frame.data.size.toByte()
    head[2] = head.size.toByte()
    var p = 3
    val name = dst.name
    if (name != null) {
        val bytes = name.toByteArray(Charsets.ISO_8859_1)
        require(bytes.size in 1..255) { "bad name length" }
        head[p++] = AtypName.toByte()
        head[p++] = bytes.size.toByte()
        bytes.copyInto(head, p)
        p += bytes.size
    } else {
        val ip = dst.ip!!.address
        head[p++] = (if (ip.size == 4) AtypIpv4 else AtypIpv6).toByte()
        ip.copyInto(head, p)
        p += ip.size
    }
    head[p++] = (dst.port shr 8).toByte()
    head[p] = dst.port.toByte()
    out.write(head)
    out.write(frame.data)
}

// ---- the relay ----

/**
 * Bounds of the UDP relay: a destination closes after [idleMs] without a datagram either way (hev's own
 * `udp-read-write-timeout` is 60 s); one stream keeps at most [maxDestinations] destinations and one device at most
 * [maxChannels] open channels, the least recently used going first past either.
 */
internal data class UdpLimits(val idleMs: Long = 60_000, val maxDestinations: Int = 64, val maxChannels: Int = 512)

/** The error of a UDP flow closed to make room for another destination. */
internal const val UDP_TOO_MANY = "Closed: too many UDP destinations"

/** [Exchange.note] of a DNS query this computer answered itself (no resolver file to forward to). */
internal const val DNS_ANSWERED_HERE = "Answered by this computer's system resolver"

/**
 * hev reads each frame from the desktop into a buffer of 1500 + 256 bytes (`hev-socks5-session-udp.c`, `size =
 * UDP_BUF_SIZE + 256`); a bigger frame ends its whole UDP session, so such replies are dropped instead.
 */
private const val HevFrameBuffer = 1500 + 256

/** Most DNS queries one destination waits on; past it the oldest is recorded as unanswered. */
private const val MaxPendingDns = 256

/** Least time between two updates of a busy UDP exchange; the last state is always reported when it ends. */
private const val UdpReportMs = 250L

/** Sends the throttled last update of a UDP exchange once [UdpReportMs] is over; one daemon thread for every flow. */
private val udpReportTimer: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { Thread(it, "udp-report").apply { isDaemon = true } }
}

/** Sends datagrams a network condition holds, when their wait is over; one daemon thread for every flow. */
private val udpShapeTimer: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { Thread(it, "udp-shape").apply { isDaemon = true } }
}

/**
 * Runs [block] now when [ms] is 0, else after [ms] on its own virtual thread: the reader goes on reading, so the
 * datagrams behind this one wait at the same time instead of one after another.
 */
private fun afterShaping(ms: Long, block: () -> Unit) {
    if (ms <= 0) block() else udpShapeTimer.schedule({ Thread.ofVirtual().start(block) }, ms, TimeUnit.MILLISECONDS)
}

private const val NO_DNS_ANSWER = "No answer"

/**
 * Serves full-tunnel UDP streams (relay header v3, proto UDP; design 5.2, research 4). A stream carries one app
 * socket's datagrams as [UdpFrame]s, each to its own destination; there is no connect, so the router acks Ok first.
 *
 * Per destination, one connected [DatagramChannel]: the destination's address (mapped by [specialMapping]: the tunnel's
 * DNS and the emulator's), or its name resolved once with [lookup]; then [proxy]'s upstream guard. A blocked destination
 * gets no channel: its datagrams are dropped and counted, never sent. Replies are framed back with the destination as
 * the app saw it. A destination closes after [UdpLimits.idleMs]; caps per stream and per device evict the least
 * recently used.
 *
 * Recording: one [Kind.Udp] exchange per (stream, destination), QUIC long headers noted. Port 53 is DNS: one
 * [Kind.Dns] exchange per query, matched to its answer by id, whose A/AAAA answers go into [names]. When this computer
 * has no resolver file (Windows), the tunnel's and the emulator's DNS are answered here: A and AAAA through [lookup]
 * (the JVM's resolver), SERVFAIL for any other type or a failed lookup. No traffic content is logged.
 *
 * [redirect] replaces the address a destination is sent to (tests run their DNS server off port 53).
 */
internal class UdpRelay(
    private val proxy: CaptureProxy,
    private val serial: String,
    private val emulatorHostAccess: Boolean,
    private val resolver: () -> InetAddress?,
    private val names: NameMap,
    private val limits: UdpLimits = UdpLimits(),
    private val lookup: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    private val redirect: ((InetSocketAddress) -> InetSocketAddress)? = null,
) {
    private val channels = ChannelBudget(limits.maxChannels)

    /** Relays one stream until the app ends it (or sends a malformed frame); closes every destination it opened. */
    fun relay(header: RelayHeaderV3, appIn: InputStream, appOut: OutputStream, anyApp: Boolean = false) {
        val stream = Stream(header, appOut, anyApp)
        try {
            while (!proxy.closed) {
                val frame = parseUdpFrame(appIn) ?: break
                stream.send(frame)
            }
        } finally {
            stream.closeAll()
        }
    }

    /** Device-wide count of open channels; evicts the least recently active past [max]. */
    private class ChannelBudget(private val max: Int) {
        private val open = LinkedHashMap<Stream.Flow, Unit>(16, 0.75f, true)

        fun add(flow: Stream.Flow) {
            val evict = synchronized(open) {
                open[flow] = Unit
                if (open.size > max) open.keys.first().also { open.remove(it) } else null
            }
            evict?.close(UDP_TOO_MANY)
        }

        fun touch(flow: Stream.Flow) = synchronized(open) { open[flow] }

        fun remove(flow: Stream.Flow) = synchronized(open) { open.remove(flow) }
    }

    private inner class Stream(val header: RelayHeaderV3, private val appOut: OutputStream, val anyApp: Boolean) {
        private val flows = LinkedHashMap<String, Flow>(16, 0.75f, true)

        fun send(frame: UdpFrame) {
            val key = (frame.dst.name ?: frame.dst.ip!!.hostAddress) + "|" + frame.dst.port
            val (flow, evict) = synchronized(flows) {
                val existing = flows[key]
                if (existing != null) return@synchronized existing to null
                val evict = if (flows.size >= limits.maxDestinations) flows.values.first() else null
                if (evict != null) flows.remove(evict.key)
                val created = Flow(key, frame.dst)
                flows[key] = created
                created to evict
            }
            evict?.close(UDP_TOO_MANY)
            flow.start()
            flow.fromApp(frame.data)
        }

        fun closeAll() {
            val all = synchronized(flows) { flows.values.toList().also { flows.clear() } }
            all.forEach { it.close(null) }
        }

        /** [data] from [flow]'s destination fits one frame hev takes; a bigger one is dropped. */
        fun fitsApp(flow: Flow, data: ByteArray): Boolean = data.size <= HevFrameBuffer - addressBytes(flow.shown)

        /** Frames [data] from [flow]'s destination to the app; check [fitsApp] first. */
        fun toApp(flow: Flow, data: ByteArray) {
            synchronized(appOut) {
                writeUdpFrame(appOut, UdpFrame(flow.shown, data))
                appOut.flush()
            }
        }

        private fun forget(flow: Flow) = synchronized(flows) {
            if (flows[flow.key] === flow) flows.remove(flow.key)
        }

        /** One destination of this stream, as the app addressed it ([shown]). */
        inner class Flow(val key: String, val shown: Destination) {
            private val dns = shown.port == 53
            private val server = (shown.name ?: shown.ip!!.hostAddress).let { authority(it, shown.port, -1) }
            private val label = shown.name ?: shown.ip?.let(names::nameFor) ?: shown.ip!!.hostAddress
            private val closed = AtomicBoolean(false)
            private var started = false

            @Volatile
            private var lastActive = System.nanoTime()

            private var channel: DatagramChannel? = null
            private var blocked: String? = null
            private var answerHere = false

            private var rec: ExchangeRecorder? = null
            private var up: BodyTap? = null
            private var down: BodyTap? = null
            private var packetsUp = 0L
            private var packetsDown = 0L
            private var bytesUp = 0L
            private var bytesDown = 0L
            private var dropped = 0L
            @Volatile
            private var lastReport = 0L

            /** True while a throttled [report] waits on [udpReportTimer]. */
            private val reportPending = AtomicBoolean(false)
            private var firstDown = true
            private val pending = LinkedHashMap<Int, ExchangeRecorder>()

            /** Opens the channel (or decides the destination is blocked) on the first datagram. Reader thread only. */
            fun start() {
                if (started) return
                started = true
                try {
                    val target = target()
                    if (target == null) {
                        answerHere = true
                        return
                    }
                    val ch = DatagramChannel.open()
                    try {
                        ch.connect(redirect?.invoke(target) ?: target)
                    } catch (e: IOException) {
                        runCatching { ch.close() }
                        throw e
                    }
                    channel = ch
                    channels.add(this)
                    receiveLoop(ch)
                } catch (e: IOException) {
                    blocked = proxy.connectFailure(e)
                    udpRecorder().update { it.copy(error = blocked) }
                }
            }

            /** Where datagrams go; null when DNS is answered here; throws when blocked or unresolvable. */
            private fun target(): InetSocketAddress? {
                val ip = shown.ip
                if (ip == null) {
                    val all = lookup(shown.name!!)
                    if (all.isEmpty()) throw UnknownHostException(shown.name)
                    if (all.any(proxy::guardBlocks)) throw UpstreamBlockedException()
                    return InetSocketAddress(all.first(), shown.port)
                }
                return when (val m = specialMapping(serial, emulatorHostAccess, ip, shown.port, resolver)) {
                    EmulatorMapping.None -> {
                        if (proxy.guardBlocks(ip)) throw UpstreamBlockedException()
                        InetSocketAddress(ip, shown.port)
                    }
                    EmulatorMapping.Blocked -> throw UpstreamBlockedException()
                    EmulatorMapping.NoResolver -> null
                    is EmulatorMapping.To -> InetSocketAddress(m.address, shown.port)
                }
            }

            private fun receiveLoop(ch: DatagramChannel) {
                val task = Runnable {
                    val socket = ch.socket()
                    val buf = ByteArray(65535)
                    try {
                        while (!closed.get()) {
                            val idleLeft = limits.idleMs - (System.nanoTime() - lastActive) / 1_000_000
                            if (idleLeft <= 0) break
                            socket.soTimeout = idleLeft.toInt().coerceAtLeast(1)
                            val packet = DatagramPacket(buf, buf.size)
                            try {
                                socket.receive(packet)
                            } catch (_: SocketTimeoutException) {
                                continue
                            } catch (_: java.net.PortUnreachableException) {
                                continue
                            }
                            fromUpstream(buf.copyOf(packet.length))
                        }
                    } catch (_: IOException) {
                        // Closed, or the stream ended.
                    }
                    close(null)
                }
                try {
                    proxy.executor.execute(task)
                } catch (_: RejectedExecutionException) {
                    close(null)
                }
            }

            /** A datagram from the app. Reader thread only. */
            fun fromApp(data: ByteArray) {
                lastActive = System.nanoTime()
                channels.touch(this)
                // The network condition: a lost datagram (or every one, Offline) never leaves; the rest wait.
                val heldMs = proxy.shaper.datagramDelay(Direction.Up, data.size)
                if (heldMs < 0) {
                    synchronized(this) { dropped++ }
                    return report(force = false)
                }
                afterShaping(heldMs) { if (!closed.get()) sendFromApp(data, heldMs) }
            }

            private fun sendFromApp(data: ByteArray, heldMs: Long) {
                if (answerHere) return answerDns(data)
                val ch = channel
                if (ch == null) {
                    synchronized(this) { dropped++ }
                    return report(force = false)
                }
                val query = if (dns) decodeDns(data)?.takeIf { !it.response && it.questions.isNotEmpty() } else null
                if (query != null) dnsQuery(query, data.size) else upCount(data).also { synchronized(this) { rec }?.addHeld(heldMs) }
                try {
                    ch.write(ByteBuffer.wrap(data))
                } catch (_: IOException) {
                    synchronized(this) { dropped++ }
                }
            }

            private fun upCount(data: ByteArray) {
                val first = synchronized(this) {
                    val r = rec == null
                    packetsUp++
                    bytesUp += data.size
                    r
                }
                udpRecorder()
                if (first && isQuicLongHeader(data)) rec!!.update { it.copy(note = "QUIC") }
                up!!.append(data, 0, data.size)
                report(force = false)
            }

            /** A datagram from the destination: recorded, then framed to the app. */
            private fun fromUpstream(data: ByteArray) {
                lastActive = System.nanoTime()
                channels.touch(this)
                val heldMs = proxy.shaper.datagramDelay(Direction.Down, data.size)
                if (heldMs < 0) {
                    synchronized(this) { dropped++ }
                    return report(force = false)
                }
                afterShaping(heldMs) { if (!closed.get()) deliverFromUpstream(data, heldMs) }
            }

            private fun deliverFromUpstream(data: ByteArray, heldMs: Long) {
                val answer = if (dns) decodeDns(data)?.takeIf { it.response } else null
                // Recorded before it is forwarded, like a relayed TCP chunk: an app that hangs up on the reply it just
                // got ends the flow at once, and the recording must already count that reply.
                val delivered = fitsApp(this, data)
                val dnsDone = answer != null && dnsAnswer(answer, data.size, delivered)
                if (!dnsDone) {
                    udpRecorder()
                    synchronized(this) { rec }?.addHeld(heldMs)
                    synchronized(this) {
                        if (delivered) {
                            packetsDown++
                            bytesDown += data.size
                        } else {
                            dropped++
                        }
                    }
                    if (delivered) {
                        down!!.append(data, 0, data.size)
                        if (firstDown) {
                            firstDown = false
                            val ttfb = rec!!.sinceStartMs()
                            rec!!.update { it.copy(timing = it.timing.copy(ttfbMs = ttfb)) }
                        }
                    }
                }
                if (delivered) {
                    try {
                        toApp(this, data)
                    } catch (_: IOException) {
                        close(null)
                        return
                    }
                }
                if (!dnsDone) report(force = false)
            }

            private fun dnsQuery(query: DnsMessage, size: Int) {
                val q = query.questions.first()
                val r = proxy.newRecorder(header.uid, "DNS", "dns://$server/${q.name}", q.name, Kind.Dns, header.reason, anyApp)
                r.update { it.copy(dns = DnsInfo(q, emptyList(), null, server), bytesUp = size.toLong()) }
                val old = synchronized(pending) {
                    val replaced = pending.remove(query.id)
                    pending[query.id] = r
                    replaced ?: if (pending.size > MaxPendingDns) pending.remove(pending.keys.first()) else null
                }
                old?.finish(NO_DNS_ANSWER)
            }

            /** Finishes the query [answer] answers; false when no query waits on its id. */
            private fun dnsAnswer(answer: DnsMessage, size: Int, delivered: Boolean): Boolean {
                val r = synchronized(pending) { pending.remove(answer.id) } ?: return false
                if (delivered) names.record(answer.answers)
                val ttfb = r.sinceStartMs()
                r.finish(if (delivered) null else "Answer too big for the phone") {
                    it.copy(
                        dns = it.dns?.copy(answers = answer.answers, rcode = answer.rcode),
                        bytesDown = size.toLong(),
                        timing = it.timing.copy(ttfbMs = ttfb),
                    )
                }
                return true
            }

            /** Answers a DNS query here (no resolver file on this computer), off the reader thread. */
            private fun answerDns(data: ByteArray) {
                val query = decodeDns(data)?.takeIf { !it.response && it.questions.size == 1 }
                if (query == null) {
                    synchronized(this) { dropped++ }
                    udpRecorder()
                    return report(force = false)
                }
                dnsQuery(query, data.size)
                synchronized(pending) { pending[query.id] }?.update { it.copy(note = DNS_ANSWERED_HERE) }
                val q = query.questions.first()
                val task = Runnable {
                    val family = dnsFamily(q.type)
                    val reply = if (family == null) {
                        dnsReply(data, 2, emptyList())
                    } else {
                        try {
                            dnsReply(data, 0, lookup(q.name).filter(family::isInstance))
                        } catch (_: IOException) {
                            dnsReply(data, 2, emptyList())
                        }
                    }
                    if (reply != null && !closed.get()) fromUpstream(reply)
                }
                try {
                    proxy.executor.execute(task)
                } catch (_: RejectedExecutionException) {
                    close(null)
                }
            }

            private fun udpRecorder(): ExchangeRecorder = synchronized(this) {
                rec ?: proxy.newRecorder(header.uid, "UDP", "udp://${authority(label, shown.port, -1)}", label, Kind.Udp, header.reason, anyApp)
                    .also { r ->
                        val u = BodyTap(RawCaptureBytes)
                        val d = BodyTap(RawCaptureBytes)
                        up = u
                        down = d
                        rec = r
                        r.update { it.copy(requestBody = u, responseBody = d, udp = UdpStats(0, 0, 0)) }
                    }
            }

            private fun report(force: Boolean) {
                val r = synchronized(this) { rec } ?: return
                val now = System.nanoTime() / 1_000_000
                val wait = UdpReportMs - (now - lastReport)
                if (!force && wait > 0) {
                    // Throttled: the latest counts still go out once the interval is over, so a reply that came
                    // right after its request doesn't wait for the destination to close.
                    if (reportPending.compareAndSet(false, true)) {
                        udpReportTimer.schedule({
                            reportPending.set(false)
                            if (!closed.get()) report(force = true)
                        }, wait, TimeUnit.MILLISECONDS)
                    }
                    return
                }
                lastReport = now
                r.update(::stats)
            }

            private fun stats(e: Exchange): Exchange = synchronized(this) {
                e.copy(udp = UdpStats(packetsUp, packetsDown, dropped), bytesUp = bytesUp, bytesDown = bytesDown)
            }

            /** Closes the channel and finishes the recording; [error] null for a normal end (idle, stream over). */
            fun close(error: String?) {
                if (!closed.compareAndSet(false, true)) return
                channel?.let { runCatching { it.close() } }
                channels.remove(this)
                forget(this)
                val waiting = synchronized(pending) { pending.values.toList().also { pending.clear() } }
                waiting.forEach { it.finish(NO_DNS_ANSWER) }
                synchronized(this) { rec }?.finish(error ?: blocked) { stats(it) }
            }
        }
    }
}

/**
 * True when [data] starts like a QUIC long-header packet (RFC 9000 17.2: header form and fixed bit set) of a known
 * version: 1, 2 (RFC 9369), an IETF draft (0xff0000xx), or version negotiation (0).
 */
internal fun isQuicLongHeader(data: ByteArray): Boolean {
    if (data.size < 5 || data[0].toInt() and 0xC0 != 0xC0) return false
    val v = ((data[1].toLong() and 0xFF) shl 24) or ((data[2].toLong() and 0xFF) shl 16) or
        ((data[3].toLong() and 0xFF) shl 8) or (data[4].toLong() and 0xFF)
    return v == 1L || v == 0x6b3343cfL || v == 0L || (v shr 8) == 0xff0000L
}

