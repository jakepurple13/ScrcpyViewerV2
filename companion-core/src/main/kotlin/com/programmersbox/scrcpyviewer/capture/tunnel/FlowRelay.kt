package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import com.programmersbox.scrcpyviewer.capture.protocol.Proto
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.write
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val RELAY_CONNECT_TIMEOUT_MS = 5_000

/** The desktop acks after its upstream connect, which has its own timeout; this only guards a desktop that hangs. */
private const val RELAY_ACK_TIMEOUT_MS = 30_000

private const val SOCKS_COMMAND_NOT_SUPPORTED = 7

/**
 * Relays each full-tunnel flow to the desktop: [handle] is the [SocksServer]'s `onFlow`. Per flow it refuses netd's
 * Private DNS probe ([refusesPrivateDnsProbe]), finds the uid ([attribute] with [lookup]), connects to
 * 127.0.0.1:[relayPort] (the desktop's `adb reverse`), writes a [RelayHeaderV3] with the run's [token] and holds the
 * SOCKS reply until the desktop's [RelayAck]: Ok becomes SOCKS success, a failure the matching SOCKS error, so hev
 * fails the app's flow and the app can fall back. UDP streams drop datagrams to port 443 while [blockQuic] is on.
 * [onFlow] gets the uid of each flow that was relayed.
 */
class FlowRelay(
    private val relayPort: Int,
    private val lookup: (proto: Int, local: InetSocketAddress, remote: InetSocketAddress) -> Int,
    private val onFlow: (uid: Int) -> Unit,
    private val log: (String) -> Unit,
) {
    @Volatile var token: String = ""
    @Volatile var blockQuic: Boolean = true

    private val loopback = Inet4Address.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val nextConnId = AtomicLong(1)
    private val upstreams = ConcurrentHashMap.newKeySet<Socket>()
    @Volatile private var closed = false

    /** Closes every relay connection; [handle] refuses new flows from now on. */
    fun closeAll() {
        closed = true
        upstreams.forEach { runCatching { it.close() } }
        upstreams.clear()
    }

    fun handle(request: SocksRequest, app: Socket, input: InputStream) {
        val reply = app.getOutputStream()
        val t = request.tuple
        if (t == null) {
            log("SOCKS request without a flow tuple; refused")
            return writeSocksReply(reply, SOCKS_GENERAL_FAILURE)
        }
        val udp = request.cmd == SOCKS_CMD_FWD_UDP
        if (!udp && request.cmd != SOCKS_CMD_CONNECT) return writeSocksReply(reply, SOCKS_COMMAND_NOT_SUPPORTED)
        if (refusesPrivateDnsProbe(t)) {
            log("refused the Private DNS probe ${t.src} -> ${t.dst}")
            return writeSocksReply(reply, SOCKS_CONNECTION_REFUSED)
        }
        val (uid, reason) = attribute(t, lookup, Thread::sleep) { peerClosed(app, input) }
        val dst = t.dst?.let { Destination(ip = it.address, name = request.host, port = it.port) }
        val header = RelayHeaderV3(
            uid = uid,
            connId = nextConnId.getAndIncrement(),
            token = token,
            proto = if (udp) Proto.UDP else Proto.TCP,
            src = t.src,
            dst = dst,
            reason = reason,
        )
        val upstream = Socket()
        if (!track(upstream)) return writeSocksReply(reply, SOCKS_GENERAL_FAILURE)
        val ack = try {
            upstream.tcpNoDelay = true
            upstream.connect(InetSocketAddress(loopback, relayPort), RELAY_CONNECT_TIMEOUT_MS)
            header.write(BufferedOutputStream(upstream.getOutputStream()))
            upstream.soTimeout = RELAY_ACK_TIMEOUT_MS
            readRelayAck(upstream.getInputStream()).also { upstream.soTimeout = 0 }
        } catch (e: IOException) {
            // adb reverse accepts even with no desktop listening; the missing ack shows up here as EOF.
            log("relay failed for ${t.proto} ${t.src} -> ${t.dst}: $e")
            null
        }
        if (ack != RelayAck.Ok) {
            close(upstream)
            return writeSocksReply(reply, if (ack == null) SOCKS_GENERAL_FAILURE else socksReplyFor(ack))
        }
        writeSocksReply(reply, SOCKS_SUCCEEDED)
        if (uid >= 0) runCatching { onFlow(uid) }
        // Each pump half-closes its target at EOF. The SocksServer closes the app's socket when this returns, so wait
        // for both directions.
        val up = Thread(null, {
            pump(app, upstream) { out ->
                if (udp) copyUdpFrames(input, out, drop = { dropsDatagram(blockQuic, it) }) {} else input.copyTo(out)
            }
        }, "tunnel-flow-up", FLOW_THREAD_STACK).apply { isDaemon = true }
        up.start()
        pump(upstream, app) { out -> upstream.getInputStream().copyTo(out) }
        up.join()
        close(upstream)
    }

    /** Runs [copy] into [to]'s output, then half-closes [to]; an error closes both. */
    private fun pump(from: Socket, to: Socket, copy: (java.io.OutputStream) -> Unit) {
        try {
            copy(to.getOutputStream())
            runCatching { to.shutdownOutput() }
        } catch (_: IOException) {
            runCatching { from.close() }
            runCatching { to.close() }
        }
    }

    /**
     * Whether the app's end of the flow is already gone: hev closes the SOCKS connection when the tun flow ends. Peeks
     * one byte without consuming it (hev sends nothing before the reply, so this normally times out at once).
     */
    private fun peerClosed(app: Socket, input: InputStream): Boolean = try {
        app.soTimeout = 1
        input.mark(1)
        val b = input.read()
        input.reset()
        b < 0
    } catch (_: SocketTimeoutException) {
        runCatching { input.reset() }
        false
    } catch (_: IOException) {
        true
    } finally {
        runCatching { app.soTimeout = 0 }
    }

    private fun track(s: Socket): Boolean {
        upstreams += s
        if (closed) {
            close(s)
            return false
        }
        return true
    }

    private fun close(s: Socket) {
        upstreams -= s
        runCatching { s.close() }
    }
}
