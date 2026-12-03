package com.programmersbox.scrcpyviewer.capture

import android.net.ConnectivityManager
import android.system.OsConstants
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_DEVICE_PORT
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_UPSTREAM_PORT
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeader
import com.programmersbox.scrcpyviewer.capture.protocol.write
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "CaptureRelay"
private const val UPSTREAM_CONNECT_TIMEOUT_MS = 5_000
private const val UID_RETRY_DELAY_MS = 50L
private const val FIRST_LINE_SCAN_LIMIT = 8 * 1024

/**
 * The VPN's HTTP proxy. Listens on 127.0.0.1:[RELAY_DEVICE_PORT] (explicitly IPv4: the proxy address is 127.0.0.1,
 * and getLoopbackAddress() is ::1 on Android). Per connection it finds the app's uid, connects to
 * 127.0.0.1:[RELAY_UPSTREAM_PORT] (the desktop's `adb reverse`), writes a [RelayHeader] with the run's [token] and pipes
 * both ways. Connections from apps outside [watchedUids] are closed ([relayable]). [onRequest] gets the uid when a
 * connection's first request line arrives.
 */
class Relay(private val connectivity: ConnectivityManager, private val onRequest: (uid: Int) -> Unit) {
    /** The run's relay token from the desktop's Start; the desktop drops connections without it. */
    @Volatile var token: String = ""

    /** Uids of the watched apps. */
    @Volatile var watchedUids: Set<Int> = emptySet()

    private val loopback: InetAddress = Inet4Address.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(loopback, RELAY_DEVICE_PORT), 50)
    }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val nextConnId = AtomicLong(1)
    @Volatile private var closed = false

    fun start() {
        Thread(::acceptLoop, "capture-relay-accept").apply { isDaemon = true }.start()
    }

    /** Stops listening and closes every relayed connection, so apps reconnect directly. */
    fun close() {
        closed = true
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private fun acceptLoop() {
        while (!closed) {
            val app = try {
                server.accept()
            } catch (e: IOException) {
                if (!closed) Log.w(TAG, "relay accept failed", e)
                return
            }
            if (!track(app)) continue
            Thread({ handle(app) }, "capture-relay-conn").apply { isDaemon = true }.start()
        }
    }

    private fun handle(app: Socket) {
        val uid = ownerUid(app)
        if (!relayable(uid, watchedUids)) {
            Log.w(TAG, if (uid < 0) "refused a connection from an app outside the VPN" else "refused a connection from unwatched uid $uid")
            sockets -= app
            runCatching { app.close() }
            return
        }
        val upstream = Socket()
        if (!track(upstream)) return closeBoth(app, upstream)
        try {
            upstream.tcpNoDelay = true
            upstream.connect(InetSocketAddress(loopback, RELAY_UPSTREAM_PORT), UPSTREAM_CONNECT_TIMEOUT_MS)
            RelayHeader(uid = uid, connId = nextConnId.getAndIncrement(), localPort = app.port, token = token).write(upstream.outputStream)
        } catch (e: IOException) {
            Log.w(TAG, "upstream connect failed: $e")
            return closeBoth(app, upstream)
        }
        // Each pump half-closes its target at EOF; the second one to finish closes both sockets.
        val open = AtomicInteger(2)
        val done = { if (open.decrementAndGet() == 0) closeBoth(app, upstream) }
        Thread({ pump(app, upstream, onFirstLine = { onRequest(uid) }); done() }, "capture-relay-up").apply { isDaemon = true }.start()
        pump(upstream, app, onFirstLine = null)
        done()
    }

    /** The app's end is the accepted socket's remote address; ours (127.0.0.1:8899) is its local one. */
    private fun ownerUid(app: Socket): Int {
        val appEnd = app.remoteSocketAddress as? InetSocketAddress ?: return -1
        val ourEnd = app.localSocketAddress as? InetSocketAddress ?: return -1
        fun lookup() = try {
            connectivity.getConnectionOwnerUid(OsConstants.IPPROTO_TCP, appEnd, ourEnd)
        } catch (e: RuntimeException) {
            Log.w(TAG, "uid lookup failed: $e")
            -1
        }
        val first = lookup()
        if (first != -1) return first
        Thread.sleep(UID_RETRY_DELAY_MS)
        return lookup()
    }

    private fun pump(from: Socket, to: Socket, onFirstLine: (() -> Unit)?) {
        val buf = ByteArray(16 * 1024)
        var scanned = 0
        var lineSeen = onFirstLine == null
        try {
            val input = from.getInputStream()
            val output = to.getOutputStream()
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
                if (!lineSeen) {
                    val newline = (0 until n).any { buf[it] == '\n'.code.toByte() }
                    scanned += n
                    if (newline || scanned >= FIRST_LINE_SCAN_LIMIT) {
                        lineSeen = true
                        onFirstLine?.invoke()
                    }
                }
            }
            runCatching { to.shutdownOutput() }
        } catch (_: IOException) {
            closeBoth(from, to)
        }
    }

    /** Registers [s] for [close]; false (and closes it) if the relay is already closed. */
    private fun track(s: Socket): Boolean {
        sockets += s
        if (closed) {
            sockets -= s
            runCatching { s.close() }
            return false
        }
        return true
    }

    private fun closeBoth(a: Socket, b: Socket) {
        runCatching { a.close() }
        runCatching { b.close() }
        sockets -= a
        sockets -= b
    }
}

/**
 * Whether a connection from [uid] may be relayed: only the watched apps' (the VPN's allowed apps), since any app on
 * the phone can connect to 127.0.0.1:8899 itself. -1 never is: Android answers it for a connection whose owner isn't
 * under our VPN, so a watched app always resolves (after the one retry) and -1 is another app.
 */
internal fun relayable(uid: Int, watched: Set<Int>): Boolean = uid >= 0 && uid in watched
