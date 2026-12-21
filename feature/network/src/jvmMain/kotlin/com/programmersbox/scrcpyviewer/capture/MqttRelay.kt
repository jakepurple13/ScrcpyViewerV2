package com.programmersbox.scrcpyviewer.capture

import java.io.IOException

/**
 * Relays MQTT flows byte for byte both ways (like [RawRelay]) and records each as a [Kind.Mqtt] exchange whose
 * [Exchange.mqtt] holds the decoded packets ([MqttConversation] taps copies of both directions). When decoding
 * stops on a protocol violation the flow is still relayed; the exchange gets one [Exchange.note] saying so. No
 * traffic content is logged.
 */
internal class MqttRelay(private val proxy: CaptureProxy) : MqttHandler {
    override fun relay(flow: TcpFlow) {
        val scheme = if (flow.tls) "mqtts" else "mqtt"
        val rec = proxy.newRecorder(flow.uid, "MQTT", "$scheme://${authority(flow.name, flow.port, -1)}", flow.name, Kind.Mqtt, flow.reason, flow.anyApp)
        val upstream = flow.upstream
        rec.attach(upstream.shape)
        rec.update { it.copy(timing = it.timing.copy(connectMs = upstream.connectMs, tlsMs = upstream.tlsMs)) }
        val taps = mqttTaps(rec)
        val downStart = flow.appOut.count
        val upStart = upstream.output.count
        fun bytes(e: Exchange) = e.copy(bytesUp = upstream.output.count - upStart, bytesDown = flow.appOut.count - downStart)
        var firstDown = true
        val live = LiveBytes(rec, ::bytes)
        try {
            val clean = proxy.pipe(
                flow.app, flow.appIn, flow.appOut, upstream.socket, upstream.input, upstream.output,
                onUp = { b, off, n ->
                    live.tick()
                    taps.feedUp(b, off, n)
                },
                onDown = { b, off, n ->
                    if (firstDown) {
                        firstDown = false
                        val ttfb = rec.sinceStartMs()
                        rec.update { it.copy(timing = it.timing.copy(ttfbMs = ttfb)) }
                    }
                    live.tick()
                    taps.feedDown(b, off, n)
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

/**
 * Taps for an MQTT conversation recorded by [rec]: packets go to [ExchangeRecorder.addMqtt]; the first protocol
 * violation sets the exchange's note (once).
 */
internal fun mqttTaps(rec: ExchangeRecorder) = MqttConversation(
    clock = System::currentTimeMillis,
    onViolation = { why -> rec.update { if (it.note == null) it.copy(note = "MQTT decoding stopped: $why") else it } },
    onPacket = rec::addMqtt,
)
