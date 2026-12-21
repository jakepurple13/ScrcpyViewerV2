package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/** Bytes of each direction a raw flow keeps for display; the rest is relayed but not kept. */
const val RawCaptureBytes = 64 * 1024

/**
 * A full-tunnel TCP flow after sniffing, with its upstream connected: the app side ([app], read through [appIn], which
 * still holds the sniffed bytes) and the [upstream] side. [name] and [port] are what the flow is shown as; [tls] is
 * true when both sides are the plaintext of an intercepted TLS connection. Whoever handles it owns both sockets.
 */
internal class TcpFlow(
    val uid: Int,
    val reason: UidReason?,
    val app: Socket,
    val appIn: InputStream,
    val appOut: CountingOutputStream,
    val upstream: Upstream,
    val name: String,
    val port: Int,
    val tls: Boolean,
    /** See [Exchange.anyApp]. */
    val anyApp: Boolean = false,
)

/** Relays MQTT flows ([MqttRelay]). */
internal fun interface MqttHandler {
    /** Relays [flow] until either side ends; returns when done. */
    fun relay(flow: TcpFlow)
}

/**
 * Relays a flow's bytes both ways unchanged and records it: bytes each way, timing, and the first [RawCaptureBytes]
 * of each direction ([Exchange.requestBody] up, [Exchange.responseBody] down; both count toward the Network tab's
 * memory budget). No timeout while the flow is open (phase 1's rule: the app's own timeouts govern). The byte counts
 * are reported while it is open ([LiveBytes]); an MQTT CONNECT's password is masked in the capture
 * ([ConnectPasswordMask]).
 */
internal class RawRelay(private val proxy: CaptureProxy) {
    fun relay(flow: TcpFlow, kind: Kind = Kind.Tcp) {
        val scheme = when (kind) {
            Kind.Mqtt -> if (flow.tls) "mqtts" else "mqtt"
            else -> if (flow.tls) "tls" else "tcp"
        }
        val method = if (kind == Kind.Mqtt) "MQTT" else "TCP"
        val rec = proxy.newRecorder(flow.uid, method, "$scheme://${authority(flow.name, flow.port, -1)}", flow.name, kind, flow.reason, flow.anyApp)
        val up = BodyTap(RawCaptureBytes)
        val down = BodyTap(RawCaptureBytes)
        val upstream = flow.upstream
        rec.attach(upstream.shape)
        rec.update {
            it.copy(
                requestBody = up, responseBody = down,
                timing = it.timing.copy(connectMs = upstream.connectMs, tlsMs = upstream.tlsMs),
            )
        }
        val downStart = flow.appOut.count
        val upStart = upstream.output.count
        fun bytes(e: Exchange) = e.copy(bytesUp = upstream.output.count - upStart, bytesDown = flow.appOut.count - downStart)
        var firstDown = true
        val live = LiveBytes(rec, ::bytes)
        // A CONNECT the sniffer missed must not keep its password in the capture.
        val upCapture = ConnectPasswordMask { b, off, n -> up.append(b, off, n) }
        try {
            val clean = proxy.pipe(
                flow.app, flow.appIn, flow.appOut, upstream.socket, upstream.input, upstream.output,
                onUp = { b, off, n ->
                    upCapture(b, off, n)
                    live.tick()
                },
                onDown = { b, off, n ->
                    down.append(b, off, n)
                    if (firstDown) {
                        firstDown = false
                        val ttfb = rec.sinceStartMs()
                        rec.update { it.copy(timing = it.timing.copy(ttfbMs = ttfb)) }
                    }
                    live.tick()
                },
            )
            upCapture.flush()
            rec.finish(if (clean) null else "Interrupted") { bytes(it) }
        } catch (_: IOException) {
            upCapture.flush()
            rec.finish("Interrupted") { bytes(it) }
        } finally {
            upstream.close()
        }
    }
}

/** How often an open raw or MQTT flow reports its byte counts ([LiveBytes]). */
const val LiveBytesMs = 1_000

/**
 * Reports an open flow's byte counts ([bytes]) to [rec] at most every [LiveBytesMs], on traffic: a long-lived row's
 * size moves instead of showing 0 B until the flow ends. Safe to call from both directions' threads.
 */
internal class LiveBytes(
    private val rec: ExchangeRecorder,
    private val bytes: (Exchange) -> Exchange,
    private val clock: () -> Long = System::nanoTime,
) {
    private val next = AtomicLong(clock() + LiveBytesMs * 1_000_000L)

    fun tick() {
        val now = clock()
        val due = next.get()
        if (now >= due && next.compareAndSet(due, now + LiveBytesMs * 1_000_000L)) rec.update(bytes)
    }
}

/**
 * A tap in front of [next] that masks the password of an MQTT CONNECT starting a flow's sent bytes, for a flow the
 * sniffer didn't take as MQTT (a CONNECT split oddly, or an unusual protocol name), so a raw capture never keeps it
 * in clear. The relayed bytes are not changed; only what [next] records. The password's bytes become `*`; a CONNECT
 * whose password can't be located has its whole body masked. Other flows pass unchanged.
 */
internal class ConnectPasswordMask(private val next: (ByteArray, Int, Int) -> Unit) : (ByteArray, Int, Int) -> Unit {
    /** Bytes held until the first packet is complete; null once decided. */
    private var held: ByteArrayOutputStream? = ByteArrayOutputStream()

    /** Body bytes of an oversized CONNECT still to be masked as they pass. */
    private var maskLeft = 0L

    override fun invoke(b: ByteArray, off: Int, n: Int) {
        if (maskLeft > 0) return passMasked(b, off, n)
        val h = held ?: return next(b, off, n)
        h.write(b, off, n)
        val buf = h.toByteArray()
        val size = connectSize(buf)
        when {
            size == null -> if (buf.size < RawCaptureBytes) return else maskBody(buf, buf.size)
            size < 0 -> Unit
            buf.size < size -> {
                if (size <= RawCaptureBytes) return
                // Too big to hold: mask the rest of its body as it comes.
                maskBody(buf, buf.size)
                maskLeft = size - buf.size
            }
            else -> maskPassword(buf, size.toInt())
        }
        held = null
        next(buf, 0, buf.size)
    }

    /** The flow ended: passes on what is still held, its CONNECT body masked (it never completed). */
    fun flush() {
        val buf = held?.toByteArray() ?: return
        held = null
        if (buf.isNotEmpty() && connectSize(buf) != -1L) maskBody(buf, buf.size)
        next(buf, 0, buf.size)
    }

    private fun passMasked(b: ByteArray, off: Int, n: Int) {
        val k = minOf(n.toLong(), maskLeft).toInt()
        maskLeft -= k
        next(ByteArray(k) { MASK }, 0, k)
        if (n > k) next(b, off + k, n - k)
    }

    /** The CONNECT's total size; -1 when [buf] doesn't start one, null when its length isn't complete yet. */
    private fun connectSize(buf: ByteArray): Long? {
        if (buf.isEmpty()) return null
        if (buf[0].toInt() and 0xff != 0x10) return -1
        var len = 0L
        for (i in 1..4) {
            if (i >= buf.size) return null
            val v = buf[i].toInt() and 0xff
            len += (v and 0x7f).toLong() shl (7 * (i - 1))
            if (v and 0x80 == 0) return i + 1 + len
        }
        return -1
    }

    private fun bodyStart(buf: ByteArray): Int {
        var i = 1
        while (i < buf.size && buf[i].toInt() and 0x80 != 0) i++
        return i + 1
    }

    private fun maskBody(buf: ByteArray, end: Int) {
        for (i in bodyStart(buf).coerceAtMost(end) until end) buf[i] = MASK
    }

    private fun maskPassword(buf: ByteArray, end: Int) {
        val at = passwordAt(buf, bodyStart(buf), end)
        when {
            at == null -> maskBody(buf, end)
            at.first >= 0 -> for (i in at.first until at.first + at.second) buf[i] = MASK
        }
    }

    /** The password's offset and length between [start] and [end]; (-1, 0) when there is none; null when malformed. */
    private fun passwordAt(buf: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
        var i = start
        fun u8(): Int? = if (i < end) buf[i++].toInt() and 0xff else null
        fun u16(): Int? {
            val hi = u8() ?: return null
            val lo = u8() ?: return null
            return (hi shl 8) or lo
        }
        fun skip(n: Int): Boolean {
            if (n < 0 || i + n > end) return false
            i += n
            return true
        }
        fun skipField(): Boolean = skip(u16() ?: return false)
        fun skipProperties(): Boolean {
            var len = 0
            for (k in 0 until 4) {
                val v = u8() ?: return false
                len += (v and 0x7f) shl (7 * k)
                if (v and 0x80 == 0) return skip(len)
            }
            return false
        }
        if (!skipField()) return null // protocol name
        val level = u8() ?: return null
        val flags = u8() ?: return null
        if (!skip(2)) return null // keep alive
        if (level == 5 && !skipProperties()) return null
        if (!skipField()) return null // client id
        if (flags and 0x04 != 0) {
            if (level == 5 && !skipProperties()) return null
            if (!skipField() || !skipField()) return null // will topic, will payload
        }
        if (flags and 0x80 != 0 && !skipField()) return null // username
        if (flags and 0x40 == 0) return -1 to 0
        val len = u16() ?: return null
        if (i + len > end) return null
        return i to len
    }

    private companion object {
        const val MASK = '*'.code.toByte()
    }
}
