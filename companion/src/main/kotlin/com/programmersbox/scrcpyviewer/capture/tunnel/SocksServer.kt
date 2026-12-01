package com.programmersbox.scrcpyviewer.capture.tunnel

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

const val SOCKS_CMD_CONNECT = 1

private const val HANDSHAKE_TIMEOUT_MS = 10_000

/** Flow threads only copy bytes; a small stack keeps hundreds of them cheap. */
internal const val FLOW_THREAD_STACK = 128L * 1024

/** hev's UDP-in-TCP command: datagrams follow the reply on the same stream, framed ([copyUdpFrames]). */
const val SOCKS_CMD_FWD_UDP = 5

private const val METHOD_USER_PASS = 2
private const val METHOD_NONE_ACCEPTABLE = 0xFF
private const val REFUSE_DRAIN_MS = 100
private const val REFUSE_DRAIN_BYTES = 1024
private const val REFUSE_QUEUE = 64

/**
 * One SOCKS5 request from hev. [tuple] is the flow as hev saw it in the tun (the username, [parseFlowUsername]); null
 * when the username was not a tuple. The requested destination is [address] or [host] (a domain request), and [port].
 */
data class SocksRequest(
    val tuple: FlowTuple?,
    val cmd: Int,
    val address: InetAddress?,
    val host: String?,
    val port: Int,
)

/**
 * Reads hev's greeting, user/password auth and request from [input], answering the first two on [output]. Only
 * user/password auth with [password] is accepted: the server's loopback port is reachable by every app on the phone,
 * and only hev knows the run's password. Returns null (after the refusal is written) when auth fails; throws
 * IOException on a malformed handshake. Does not write the request's reply ([writeSocksReply]).
 */
fun readSocksHandshake(input: InputStream, output: OutputStream, password: String): SocksRequest? {
    val d = DataInputStream(input)
    if (d.readUnsignedByte() != 5) throw IOException("not SOCKS5")
    val methods = ByteArray(d.readUnsignedByte()).also { d.readFully(it) }
    if (METHOD_USER_PASS.toByte() !in methods) {
        output.write(byteArrayOf(5, METHOD_NONE_ACCEPTABLE.toByte()))
        output.flush()
        return null
    }
    output.write(byteArrayOf(5, METHOD_USER_PASS.toByte()))
    output.flush()
    if (d.readUnsignedByte() != 1) throw IOException("bad auth version")
    val user = String(ByteArray(d.readUnsignedByte()).also { d.readFully(it) }, Charsets.US_ASCII)
    val pass = ByteArray(d.readUnsignedByte()).also { d.readFully(it) }
    if (!MessageDigest.isEqual(pass, password.toByteArray(Charsets.US_ASCII)) || password.isEmpty()) {
        output.write(byteArrayOf(1, 1))
        output.flush()
        return null
    }
    output.write(byteArrayOf(1, 0))
    output.flush()
    if (d.readUnsignedByte() != 5) throw IOException("bad request version")
    val cmd = d.readUnsignedByte()
    d.readUnsignedByte()
    var address: InetAddress? = null
    var host: String? = null
    when (val atyp = d.readUnsignedByte()) {
        1 -> address = InetAddress.getByAddress(ByteArray(4).also { d.readFully(it) })
        4 -> address = InetAddress.getByAddress(ByteArray(16).also { d.readFully(it) })
        3 -> host = String(ByteArray(d.readUnsignedByte()).also { d.readFully(it) }, Charsets.US_ASCII)
        else -> throw IOException("bad address type $atyp")
    }
    val port = d.readUnsignedShort()
    return SocksRequest(parseFlowUsername(user), cmd, address, host, port)
}

/** A SOCKS5 reply with [rep] and a zero IPv4 bind address (hev ignores it). */
fun writeSocksReply(output: OutputStream, rep: Int) {
    output.write(byteArrayOf(5, rep.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
    output.flush()
}

/**
 * Copies hev's UDP-in-TCP frames (`DATLEN(u16) HDRLEN(u8 = 3 + address length) ATYP ADDR PORT DATA`) from [input]
 * to [output] byte for byte, except frames whose destination port [drop] matches; [onDrop] gets their port. Returns at
 * end of stream; throws IOException on a malformed or truncated frame.
 */
fun copyUdpFrames(input: InputStream, output: OutputStream, drop: (port: Int) -> Boolean, onDrop: (port: Int) -> Unit) {
    val d = DataInputStream(input)
    val head = ByteArray(3)
    while (true) {
        val first = d.read()
        if (first < 0) return
        head[0] = first.toByte()
        d.readFully(head, 1, 2)
        val datLen = ((head[0].toInt() and 0xFF) shl 8) or (head[1].toInt() and 0xFF)
        val hdrLen = head[2].toInt() and 0xFF
        // The smallest address part is ATYP + a 1-byte name length + PORT.
        if (hdrLen < 3 + 4) throw IOException("bad UDP frame header length $hdrLen")
        val addrLen = hdrLen - 3
        // Sized per frame: a big buffer per UDP flow, up front, would cost ~64 KB each.
        val buf = ByteArray(3 + addrLen + datLen)
        System.arraycopy(head, 0, buf, 0, 3)
        d.readFully(buf, 3, addrLen + datLen)
        val port = ((buf[3 + addrLen - 2].toInt() and 0xFF) shl 8) or (buf[3 + addrLen - 1].toInt() and 0xFF)
        if (drop(port)) {
            onDrop(port)
            continue
        }
        output.write(buf, 0, 3 + addrLen + datLen)
        output.flush()
    }
}

/**
 * The full tunnel's SOCKS5 server: hev connects here for every flow. Listens on 127.0.0.1 (an explicit IPv4 address:
 * hev's config says 127.0.0.1, and getLoopbackAddress() is ::1 on Android) on an ephemeral [port]. Each accepted
 * connection runs on its own thread: the handshake ([readSocksHandshake] with [password]), then [onFlow] with the
 * request, the socket and the buffered input it must keep reading from. [onFlow] owns the reply; the socket is
 * closed when it returns.
 *
 * Bounded: at most [maxFlows] connections at once, counting those still in the handshake (any app on the phone can
 * open loopback connections). Past the bound a connection gets "no acceptable method" and is closed, which fails the
 * app's flow. A handshake that sends nothing for [handshakeTimeoutMs] is dropped. [log] gets per-flow failures,
 * [warn] the start of each overload burst.
 */
class SocksServer(
    private val password: String,
    private val onFlow: (SocksRequest, Socket, InputStream) -> Unit,
    private val log: (String) -> Unit,
    private val warn: (String) -> Unit = log,
    maxFlows: Int = MAX_TUNNEL_FLOWS,
    private val handshakeTimeoutMs: Int = HANDSHAKE_TIMEOUT_MS,
) {
    private val permits = Semaphore(maxFlows)
    private val overloaded = AtomicBoolean(false)
    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(Inet4Address.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 128)
    }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val refused = ArrayBlockingQueue<Socket>(REFUSE_QUEUE)
    private val refuser = Thread(null, ::refuseLoop, "tunnel-socks-refuse", FLOW_THREAD_STACK).apply { isDaemon = true }
    @Volatile private var accepting = true

    val port: Int get() = server.localPort

    fun start() {
        refuser.start()
        Thread(::acceptLoop, "tunnel-socks-accept").apply { isDaemon = true }.start()
    }

    /** Stops accepting new flows; open ones keep going until [closeAll]. */
    fun stopAccepting() {
        accepting = false
        runCatching { server.close() }
        refuser.interrupt()
    }

    /** Closes every open flow's socket. */
    fun closeAll() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private fun acceptLoop() {
        while (accepting) {
            val s = try {
                server.accept()
            } catch (e: IOException) {
                if (accepting) log("SOCKS accept failed: $e")
                return
            }
            if (!accepting) {
                runCatching { s.close() }
                return
            }
            if (!permits.tryAcquire()) {
                refuse(s)
                continue
            }
            overloaded.set(false)
            sockets += s
            try {
                Thread(null, { serve(s) }, "tunnel-socks-flow", FLOW_THREAD_STACK).apply { isDaemon = true }.start()
            } catch (e: OutOfMemoryError) {
                // No thread to be had: fail this flow, keep accepting.
                sockets -= s
                runCatching { s.close() }
                permits.release()
                warn("SOCKS flow thread failed: $e")
            }
        }
    }

    /**
     * Over the bound: "no acceptable method", a FIN, then close. Logged once per burst. The close waits on
     * [refuseLoop] until the client's pending bytes are read: closing a socket with unread input sends a RST, and the
     * RST can make the client lose the refusal it has not read yet.
     */
    private fun refuse(s: Socket) {
        if (overloaded.compareAndSet(false, true)) warn("SOCKS flow limit reached; refusing new flows")
        val sent = runCatching {
            s.soTimeout = REFUSE_DRAIN_MS
            s.getOutputStream().write(byteArrayOf(5, METHOD_NONE_ACCEPTABLE.toByte()))
            s.shutdownOutput()
        }.isSuccess
        if (!sent || !refused.offer(s)) runCatching { s.close() }
    }

    /**
     * Drains refused sockets one at a time (up to [REFUSE_DRAIN_BYTES], or until [REFUSE_DRAIN_MS] of silence or the
     * client's FIN), then closes them. One thread and a bounded queue: a refusal burst costs no more than that, and a
     * socket that finds the queue full is closed at once.
     */
    private fun refuseLoop() {
        val buf = ByteArray(256)
        while (true) {
            val s = try {
                refused.take()
            } catch (e: InterruptedException) {
                break
            }
            runCatching {
                val input = s.getInputStream()
                var total = 0
                while (total < REFUSE_DRAIN_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                }
            }
            runCatching { s.close() }
        }
        generateSequence { refused.poll() }.forEach { runCatching { it.close() } }
    }

    private fun serve(s: Socket) {
        try {
            s.tcpNoDelay = true
            s.soTimeout = handshakeTimeoutMs
            val input = BufferedInputStream(s.getInputStream())
            val request = readSocksHandshake(input, s.getOutputStream(), password)
            if (request == null) {
                log("SOCKS client refused: bad auth")
            } else {
                s.soTimeout = 0
                onFlow(request, s, input)
            }
        } catch (e: SocketTimeoutException) {
            log("SOCKS handshake timed out")
        } catch (e: EOFException) {
            // hev dropped the flow during the handshake (the app's end went away).
        } catch (e: IOException) {
            log("SOCKS flow failed: $e")
        } catch (e: RuntimeException) {
            log("SOCKS flow failed: $e")
        } finally {
            sockets -= s
            runCatching { s.close() }
            permits.release()
        }
    }
}
