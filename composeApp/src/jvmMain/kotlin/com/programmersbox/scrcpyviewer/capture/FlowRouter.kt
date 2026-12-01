package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import com.programmersbox.scrcpyviewer.capture.protocol.Proto
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.writeRelayAck
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.RejectedExecutionException

/**
 * Serves full-tunnel TCP flows (relay header v3, design 5.2): connects upstream, answers the companion with one
 * [RelayAck] byte, sniffs the app's first bytes and hands the flow on.
 *
 * Upstream first: the destination's address from the header (else its name, resolved once) goes through [proxy]'s
 * [UpstreamPolicy], then the TCP connect ([ProxyTimeouts.connectMs]). Its outcome is the ack: [RelayAck.Ok], or
 * [RelayAck.Refused] (blocked), [RelayAck.Unreachable], [RelayAck.Timeout], [RelayAck.Other]; a failed flow is recorded
 * with the error and closed. Only after Ok does the app send (the companion answers its SOCKS request then), so only
 * then is it sniffed: up to [SniffBytes] bytes within [sniffMs] ([sniff]).
 *
 * - TLS: intercepted like phase 1's `CONNECT` (leaf for the SNI, else the header's name or address; ALPN `http/1.1`
 *   and `mqtt`; an app that rejects the certificate is recorded and passed through on its retry). The origin's TLS
 *   is made on the connection already open, and the plaintext is sniffed again: HTTP or MQTT, else raw. TLS to a
 *   [blindPorts] port (DNS over TLS, 853) is always passed through: strict Private DNS checks the provider's
 *   certificate against the system store, so intercepting it only fails the phone's lookups.
 * - HTTP: [HttpSession] with the flow's fixed destination.
 * - MQTT: [mqtt].
 * - Nothing in time (server speaks first) or anything else: [raw].
 *
 * The header's name (fake-IP name or SNI) is what a flow is shown as and what TLS is verified against. On emulator
 * [serial]s the emulator's special addresses are mapped ([emulatorMapping]): `10.0.2.2` to this computer only with
 * [emulatorHostAccess], `10.0.2.3` port 53 to this computer's resolver ([resolver]); its other ports are refused. The
 * tunnel's DNS address is mapped the same way on every device ([specialMapping]). A destination with no name is shown
 * under the name the app last looked it up as ([names]), when its DNS answer passed through here.
 *
 * UDP streams are acked Ok at once and served by [udp].
 */
internal class FlowRouter(
    private val proxy: CaptureProxy,
    private val serial: String,
    private val emulatorHostAccess: Boolean = false,
    private val raw: RawRelay = RawRelay(proxy),
    private val mqtt: MqttHandler = MqttRelay(proxy),
    private val sniffMs: Int = SniffMs,
    private val resolver: () -> InetAddress? = ::computerResolver,
    /** This device's DNS answers, which name TCP and UDP flows whose header has none. */
    private val names: NameMap = NameMap(),
    private val udp: UdpRelay = UdpRelay(proxy, serial, emulatorHostAccess, resolver, names),
    /** TLS ports never intercepted (shown as encrypted connections): DNS over TLS. */
    private val blindPorts: Set<Int> = setOf(DOT_PORT),
) {
    /**
     * Serves one flow on a proxy thread and returns at once. [socket] must be positioned just after [header], whose
     * token and uid the caller already accepted; the router owns and closes it.
     */
    fun route(header: RelayHeaderV3, socket: Socket, anyApp: Boolean = false) {
        if (proxy.closed) return closeQuietly(socket)
        proxy.track(socket)
        try {
            proxy.executor.execute { serve(header, socket, anyApp) }
        } catch (_: RejectedExecutionException) {
            proxy.release(socket)
        }
    }

    private fun serve(header: RelayHeaderV3, socket: Socket, anyApp: Boolean) {
        var upstreamRaw: Socket? = null
        // Exactly one ack per header, on every path: a failure before it still answers Other.
        var acked = false
        fun ack(out: CountingOutputStream, a: RelayAck) {
            acked = true
            writeRelayAck(out, a)
        }
        try {
            runCatching { socket.tcpNoDelay = true }
            val out = CountingOutputStream(socket.getOutputStream())
            if (header.proto == Proto.UDP) {
                // No connect for UDP: each datagram's destination is checked as it comes ([UdpRelay]).
                ack(out, RelayAck.Ok)
                // The header's read timeout must not end a stream whose app only receives (server push).
                socket.soTimeout = 0
                return udp.relay(header, BufferedInputStream(socket.getInputStream()), out, anyApp)
            }
            val dst = header.dst ?: return ack(out, RelayAck.Other)
            val name = dst.name ?: names.nameFor(dst.ip!!) ?: dst.ip!!.hostAddress
            val start = System.nanoTime()
            var target: Target? = null
            val connected = try {
                proxy.openRaw(targetFor(dst, name).also { target = it })
            } catch (e: IOException) {
                ack(out, ackFor(e))
                proxy.newRecorder(header.uid, "TCP", "tcp://${authority(name, dst.port, -1)}", name, Kind.Tcp, header.reason, anyApp)
                    .finish(proxy.connectFailure(e))
                return
            }
            upstreamRaw = connected
            val connectTarget = target!!
            val connectMs = (System.nanoTime() - start) / 1_000_000
            ack(out, RelayAck.Ok)

            val input = BufferedInputStream(socket.getInputStream())
            val sniffed = sniffFlow(socket, input)
            val appIn = CaptureInput(input)
            fun plain() = Upstream(proxy, connected, connectTarget, connectMs, null)
            when (sniffed.kind) {
                Sniffed.Tls -> tls(header, socket, appIn, out, connectTarget, connected, connectMs, anyApp)
                Sniffed.Http -> {
                    socket.soTimeout = proxy.timeouts.keepAliveIdleMs
                    HttpSession(proxy, header.uid, socket, appIn, out, connectTarget, header.reason, plain(), anyApp).run(null)
                }
                Sniffed.Mqtt -> mqtt.relay(flow(header, socket, appIn, out, plain(), connectTarget, tls = false, anyApp))
                Sniffed.ServerFirst, Sniffed.Raw -> raw.relay(flow(header, socket, appIn, out, plain(), connectTarget, tls = false, anyApp))
            }
        } catch (_: Exception) {
            // The flow ends; any open exchange has already recorded why.
            if (!acked) runCatching { writeRelayAck(socket.getOutputStream(), RelayAck.Other) }
        } finally {
            upstreamRaw?.let(proxy::release)
            proxy.release(socket)
        }
    }

    private fun flow(
        header: RelayHeaderV3, app: Socket, appIn: CaptureInput, appOut: CountingOutputStream,
        upstream: Upstream, target: Target, tls: Boolean, anyApp: Boolean,
    ) = TcpFlow(header.uid, header.reason, app, appIn, appOut, upstream, target.sni ?: target.host, target.port, tls, anyApp)

    /** Where [dst] is connected: its address (mapped on emulators), or its name resolved by [CaptureProxy.openRaw]. */
    private fun targetFor(dst: Destination, name: String): Target {
        val ip = dst.ip ?: return Target(name, dst.port, tls = false, sni = null)
        return when (val m = specialMapping(serial, emulatorHostAccess, ip, dst.port, resolver)) {
            EmulatorMapping.None -> Target(name, dst.port, tls = false, sni = null, address = ip)
            EmulatorMapping.Blocked -> throw UpstreamBlockedException()
            EmulatorMapping.NoResolver -> throw UnknownHostException("No DNS server found on this computer")
            is EmulatorMapping.To -> Target(name, dst.port, tls = false, sni = null, address = m.address, guardExempt = true)
        }
    }

    private class SniffResult(val kind: Sniffed, val bytes: Int, val eof: Boolean)

    /** Peeks at [input]'s first bytes (left unread) with [socket]'s timeout cut to what is left of [sniffMs]. */
    private fun sniffFlow(socket: Socket, input: BufferedInputStream): SniffResult {
        input.mark(SniffBytes)
        val peek = ByteArray(SniffBytes)
        var n = 0
        var timedOut = false
        var eof = false
        val deadline = System.nanoTime() + sniffMs * 1_000_000L
        while (!sniffDecided(peek, n)) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) {
                timedOut = true
                break
            }
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val r = try {
                input.read(peek, n, SniffBytes - n)
            } catch (_: SocketTimeoutException) {
                timedOut = true
                break
            }
            if (r < 0) {
                eof = true
                break
            }
            n += r
        }
        input.reset()
        socket.soTimeout = 0
        return SniffResult(sniff(peek, n, timedOut), n, eof)
    }

    private fun tls(
        header: RelayHeaderV3, socket: Socket, input: CaptureInput, output: CountingOutputStream,
        target: Target, upstreamRaw: Socket, connectMs: Long, anyApp: Boolean,
    ) {
        val uid = header.uid
        val port = target.port
        socket.soTimeout = proxy.timeouts.handshakeMs
        val hello = readClientHello(input) ?: return
        val name = hello.sni ?: target.host
        val key = proxy.passThroughKey(name, port)
        if (port in blindPorts || proxy.isPassThrough(name, port)) {
            val pre = Upstream(proxy, upstreamRaw, target, connectMs, null)
            return proxy.tunnel(uid, socket, input, output, name, port, name, tls = true, prefix = hello.raw, pre = pre, reason = header.reason, anyApp = anyApp)
        }

        val buffered = input.readNBytes(input.available())
        val tlsSocket = proxy.mitm(socket, name, hello.raw, buffered, arrayOf("http/1.1", "mqtt"))
        try {
            try {
                tlsSocket.startHandshake()
            } catch (e: IOException) {
                if (!proxy.closed && e !is SocketTimeoutException) proxy.rejected(uid, key, name, port, hello.raw.size, header.reason, anyApp)
                return
            }
            val handshakeDone = System.nanoTime()
            val alpn = tlsSocket.applicationProtocol.orEmpty()
            val tlsTarget = target.copy(host = name, tls = true, sni = hello.sni, alpn = if (alpn.isEmpty()) emptyList() else listOf(alpn))
            val upstream = try {
                proxy.secure(upstreamRaw, tlsTarget, connectMs)
            } catch (e: IOException) {
                val rec = proxy.newRecorder(uid, "CONNECT", "https://${authority(name, port, 443)}", name, Kind.Encrypted, header.reason, anyApp)
                if (isUntrustedCertificate(e)) {
                    // The app's own trust decides on its retry, which is tunneled.
                    proxy.passThrough(tlsTarget)
                    rec.finish(UNTRUSTED_ORIGIN)
                } else {
                    rec.finish(proxy.connectFailure(e))
                }
                return
            }

            val plain = BufferedInputStream(tlsSocket.inputStream)
            val sniffed = sniffFlow(tlsSocket, plain)
            val plainIn = CaptureInput(plain)
            val plainOut = CountingOutputStream(tlsSocket.outputStream)
            if (sniffed.eof && sniffed.bytes == 0) {
                // Hanging up at once after the handshake: pinning (or a hostname check) rejected our certificate.
                val quick = (System.nanoTime() - handshakeDone) / 1_000_000 <= proxy.timeouts.quickHangUpMs
                if (quick && !proxy.closed) proxy.rejected(uid, key, name, port, hello.raw.size, header.reason, anyApp)
                upstream.close()
                return
            }
            when (sniffed.kind) {
                Sniffed.Http -> {
                    tlsSocket.soTimeout = proxy.timeouts.keepAliveIdleMs
                    HttpSession(proxy, uid, tlsSocket, plainIn, plainOut, tlsTarget, header.reason, upstream, anyApp).run(null)
                }
                Sniffed.Mqtt -> mqtt.relay(flow(header, tlsSocket, plainIn, plainOut, upstream, tlsTarget, tls = true, anyApp))
                else -> raw.relay(flow(header, tlsSocket, plainIn, plainOut, upstream, tlsTarget, tls = true, anyApp))
            }
        } finally {
            proxy.release(tlsSocket)
        }
    }
}

/** The one-byte answer for an upstream connect that failed with [e]. */
internal fun ackFor(e: IOException): RelayAck = when (e) {
    is UpstreamBlockedException -> RelayAck.Refused
    is SocketTimeoutException -> RelayAck.Timeout
    is ConnectException, is NoRouteToHostException, is UnknownHostException, is PortUnreachableException -> RelayAck.Unreachable
    else -> RelayAck.Other
}

/** How an emulator's special address is reached from this computer (research 5, design 5.6). */
internal sealed interface EmulatorMapping {
    /** Not special (or not an emulator): connect as it is. */
    data object None : EmulatorMapping

    /**
     * `10.0.2.2` without "Let emulator apps reach this computer", or `10.0.2.3` on a port other than 53: refused like
     * any address on this computer.
     */
    data object Blocked : EmulatorMapping

    /** `10.0.2.3` with no DNS server found on this computer. */
    data object NoResolver : EmulatorMapping

    /** Connect to [address] instead, past the upstream guard (only this mapped address and port are exempt). */
    data class To(val address: InetAddress) : EmulatorMapping
}

private val TunnelDns: InetAddress = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 0, 2))
private val EmulatorHost: InetAddress = InetAddress.getByAddress(byteArrayOf(10, 0, 2, 2))
private val EmulatorDns: InetAddress = InetAddress.getByAddress(byteArrayOf(10, 0, 2, 3))
private val Loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
private const val DnsPort = 53

/**
 * Maps [address]:[port] for an emulator [serial] (`emulator-*`): inside the emulator `10.0.2.2` is this computer's
 * loopback (allowed only with [hostAccess]) and `10.0.2.3` its DNS. Only port 53 of `10.0.2.3` goes to [resolver] (always),
 * as the emulator itself does: the resolver is often on this computer (systemd-resolved, dnsmasq, VPN clients), so
 * any other port would reach this computer's services past the guard. Other serials: [EmulatorMapping.None].
 */
internal fun emulatorMapping(serial: String, hostAccess: Boolean, address: InetAddress, port: Int, resolver: () -> InetAddress?): EmulatorMapping {
    if (!serial.startsWith("emulator-")) return EmulatorMapping.None
    return when (address) {
        EmulatorHost -> if (hostAccess) EmulatorMapping.To(Loopback) else EmulatorMapping.Blocked
        EmulatorDns -> when {
            port != DnsPort -> EmulatorMapping.Blocked
            else -> resolver()?.let { EmulatorMapping.To(it) } ?: EmulatorMapping.NoResolver
        }
        else -> EmulatorMapping.None
    }
}

/**
 * [emulatorMapping], plus the full tunnel's own DNS address `198.18.0.2` (the companion's `TUN_DNS_IPV4`, the phone's
 * DNS server while it captures) on every serial: port 53 goes to [resolver], like the emulator's DNS; any other port is
 * refused (spike finding 1: the tunnel's DNS address is never forwarded on another port, so Private DNS on 853 fails
 * and Android falls back to port 53).
 */
internal fun specialMapping(serial: String, hostAccess: Boolean, address: InetAddress, port: Int, resolver: () -> InetAddress?): EmulatorMapping =
    if (address == TunnelDns) {
        when {
            port != DnsPort -> EmulatorMapping.Blocked
            else -> resolver()?.let { EmulatorMapping.To(it) } ?: EmulatorMapping.NoResolver
        }
    } else {
        emulatorMapping(serial, hostAccess, address, port, resolver)
    }

/** This computer's first DNS server from `/etc/resolv.conf` (macOS, Linux); null when none is found (Windows). */
internal fun computerResolver(): InetAddress? = try {
    File("/etc/resolv.conf").readLines()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size >= 2 && it[0] == "nameserver" }
        ?.let { InetAddress.getByName(it[1].substringBefore('%')) }
} catch (_: Exception) {
    null
}

/** DNS over TLS (Private DNS), RFC 7858. */
internal const val DOT_PORT = 853
