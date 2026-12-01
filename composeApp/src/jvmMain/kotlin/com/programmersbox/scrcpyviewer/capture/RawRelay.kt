package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import java.io.IOException
import java.io.InputStream
import java.net.Socket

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
)

/** Relays MQTT flows. Task 7's decoder implements it; until then [PassThroughMqtt] relays them raw. */
internal fun interface MqttHandler {
    /** Relays [flow] until either side ends; returns when done. */
    fun relay(flow: TcpFlow)
}

/** Relays an MQTT flow unchanged and records it as a [Kind.Mqtt] exchange with [RawRelay]'s byte capture. */
internal class PassThroughMqtt(private val raw: RawRelay) : MqttHandler {
    override fun relay(flow: TcpFlow) = raw.relay(flow, Kind.Mqtt)
}

/**
 * Relays a flow's bytes both ways unchanged and records it: bytes each way, timing, and the first [RawCaptureBytes]
 * of each direction ([Exchange.requestBody] up, [Exchange.responseBody] down; both count toward the Network tab's
 * memory budget). No timeout while the flow is open (phase 1's rule: the app's own timeouts govern).
 */
internal class RawRelay(private val proxy: CaptureProxy) {
    fun relay(flow: TcpFlow, kind: Kind = Kind.Tcp) {
        val scheme = when (kind) {
            Kind.Mqtt -> if (flow.tls) "mqtts" else "mqtt"
            else -> if (flow.tls) "tls" else "tcp"
        }
        val method = if (kind == Kind.Mqtt) "MQTT" else "TCP"
        val rec = proxy.newRecorder(flow.uid, method, "$scheme://${authority(flow.name, flow.port, -1)}", flow.name, kind, flow.reason)
        val up = BodyTap(RawCaptureBytes)
        val down = BodyTap(RawCaptureBytes)
        val upstream = flow.upstream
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
        try {
            val clean = proxy.pipe(
                flow.app, flow.appIn, flow.appOut, upstream.socket, upstream.input, upstream.output,
                onUp = { b, off, n -> up.append(b, off, n) },
                onDown = { b, off, n ->
                    down.append(b, off, n)
                    if (firstDown) {
                        firstDown = false
                        val ttfb = rec.sinceStartMs()
                        rec.update { it.copy(timing = it.timing.copy(ttfbMs = ttfb)) }
                    }
                },
            )
            rec.finish(if (clean) null else "Interrupted") { bytes(it) }
        } catch (_: IOException) {
            rec.finish("Interrupted") { bytes(it) }
        } finally {
            upstream.close()
        }
    }
}
