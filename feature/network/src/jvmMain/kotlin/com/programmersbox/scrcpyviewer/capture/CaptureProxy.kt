package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeader
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * The proxy's own timeouts, in milliseconds. Once an exchange is in progress the proxy imposes none: long polls and
 * server-sent events may stay silent for minutes, and the app's own timeouts govern.
 *
 * [connectMs] bounds the TCP connect to an origin. [handshakeMs] bounds the wait for a relayed connection's first
 * byte, for the ClientHello and the app's TLS handshake after `CONNECT`, and the TLS handshake toward the origin.
 * [keepAliveIdleMs] closes a kept-alive app connection that sends no next request for that long. An app that hangs
 * up within [quickHangUpMs] of our TLS handshake without sending a request rejected our certificate (pinning); one
 * that hangs up later just didn't use the connection (a browser's speculative preconnect).
 */
data class ProxyTimeouts(
    val connectMs: Int = 10_000,
    val handshakeMs: Int = 30_000,
    val keepAliveIdleMs: Int = 60_000,
    val quickHangUpMs: Int = 1_000,
)

/** The error of an exchange whose origin's certificate this computer doesn't trust; the host is then passed through. */
const val UNTRUSTED_ORIGIN = "Server certificate not trusted by this computer"

/** Hosts remembered for blind tunneling after an app rejected our certificate. */
internal const val PassThroughLimit = 1_000

/**
 * The desktop side of network capture: a man-in-the-middle HTTP proxy for connections the phone's companion relays.
 *
 * Each relayed connection is either a plain-HTTP proxy request or a `CONNECT`. For `CONNECT` the proxy replies `200`,
 * reads the TLS ClientHello for its SNI host and terminates TLS with a leaf for that host signed by [ca], offering only
 * `http/1.1` in ALPN. It then opens its own TLS connection to the origin (SNI set, hostname verified against
 * [upstreamTrust], `http/1.1` only) and relays HTTP/1.1 exchanges, kept alive, recording each one. Websocket upgrades
 * are relayed with a [WsTap] on each direction.
 *
 * Forwarded bytes are identical to what was received, with one exception: a plain-HTTP absolute-form request line
 * (`GET http://host/path HTTP/1.1`) is sent to the origin in origin form (`GET /path HTTP/1.1`), as origins expect.
 * The Host header and everything else are untouched.
 *
 * **Encrypted fallback.** An app that does not trust our CA (or pins its certificates) fails the handshake, and that
 * connection cannot be saved: the ClientHello was answered by us, so it cannot be replayed to the origin. There is no
 * sound way to tell beforehand, since the ClientHello says nothing about the app's trust store. The proxy records
 * that attempt as a [Kind.Encrypted] exchange with the error "App rejected the certificate" and remembers its
 * `host:port` (up to [PassThroughLimit] entries). Later `CONNECT`s to it are tunneled blindly to the origin and
 * recorded as [Kind.Encrypted] exchanges with byte counts and timing. Apps retry failed connections, so the request
 * completes on the retry. A failed handshake counts unless it timed out; a hang-up without a request counts only
 * right after the handshake ([ProxyTimeouts.quickHangUpMs]), not when a connection was left unused for a while (a
 * browser's speculative preconnect). An origin whose certificate [upstreamTrust] rejects
 * (corporate TLS inspection, a dev server's private CA) is passed through the same way, so the app's own trust
 * decides ([UNTRUSTED_ORIGIN]). [forgetPassThrough] intercepts every host again.
 *
 * **This computer is off limits.** Origins are resolved once on this computer and refused when [upstreamPolicy]
 * blocks an address (by default anything on this computer: see [UpstreamPolicy.ThisComputer]); the exchange ends
 * with [BLOCKED_THIS_COMPUTER] and a plain request gets `403`.
 *
 * [onExchange] runs on the proxy's connection threads, possibly several at once; it must return quickly and must not
 * block. Each exchange is reported when it starts (status null) and again on every update with the same id; ids are
 * unique per proxy. When [scope] completes, or on [close], every open connection is closed and its open exchange ends
 * with an error.
 */
class CaptureProxy(
    private val ca: CertAuthority,
    scope: CoroutineScope,
    private val onExchange: (Exchange) -> Unit,
    upstreamTrust: X509TrustManager = defaultTrust(),
    internal val timeouts: ProxyTimeouts = ProxyTimeouts(),
    /** Numbers [Exchange.id]; a session passes one counter to every run's proxy, so ids never repeat on a device. */
    private val ids: AtomicLong = AtomicLong(),
    private val upstreamPolicy: UpstreamPolicy = UpstreamPolicy.ThisComputer,
    /** The phone's network condition; at Normal it adds nothing. */
    internal val shaper: Shaper = Shaper(),
) {
    /** Each open upstream TCP socket's shaping, from [openRaw] until its [Upstream] closes. */
    private val shapes = java.util.concurrent.ConcurrentHashMap<Socket, Shaper.FlowShape>()

    /** [raw]'s shaping (a fresh one for a socket [openRaw] didn't open). */
    internal fun shapeOf(raw: Socket): Shaper.FlowShape = shapes[raw] ?: shaper.flow()

    internal fun forgetShape(raw: Socket) {
        shapes.remove(raw)?.close()
    }
    internal val executor: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
    private val open = ConcurrentHashMap.newKeySet<Socket>()

    // Layered TLS socket to the TCP socket under it. Closing a TLS socket while another thread reads it can wait for
    // that read to time out, so the TCP socket is closed first.
    private val under = ConcurrentHashMap<Socket, Socket>()

    /** True once [close] ran (or the scope ended): connections failing now failed because the run ended. */
    @Volatile
    internal var closed = false
        private set

    private val upstreamContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(upstreamTrust), null) }

    private val passThrough = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>) = size > PassThroughLimit
    }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { close() }
    }

    /**
     * Serves one relayed connection on a proxy thread and returns at once. [socket] must be positioned just after the
     * relay header; the proxy owns and closes it.
     */
    fun handle(header: RelayHeader, socket: Socket) {
        if (closed) return closeQuietly(socket)
        track(socket)
        try {
            executor.execute { serve(header, socket) }
        } catch (_: RejectedExecutionException) {
            release(socket)
        }
    }

    /** Forgets every pass-through host, so the next connection to each is intercepted again. */
    fun forgetPassThrough() = synchronized(passThrough) { passThrough.clear() }

    /** Closes every open connection and stops serving new ones. */
    fun close() {
        closed = true
        executor.shutdown()
        // ArrayList(open) copies through toArray, which is safe while connections end; Kotlin's toList is not.
        ArrayList(open).sortedBy { it is SSLSocket }.forEach(::release)
    }

    private fun serve(header: RelayHeader, socket: Socket) {
        try {
            socket.soTimeout = timeouts.handshakeMs
            runCatching { socket.tcpNoDelay = true }
            val input = CaptureInput(BufferedInputStream(socket.getInputStream()))
            val output = CountingOutputStream(socket.getOutputStream())
            val first = input.readHeadRaw() ?: return
            if (first.first.startLine.startsWith("CONNECT ", ignoreCase = true)) {
                connect(header, socket, input, output, first.first)
            } else {
                HttpSession(this, header.uid, socket, input, output, fixed = null).run(first)
            }
        } catch (_: Exception) {
            // The connection ends; any open exchange has already recorded why.
        } finally {
            release(socket)
        }
    }

    private fun connect(header: RelayHeader, socket: Socket, input: CaptureInput, output: CountingOutputStream, head: HttpHead) {
        val (host, port) = parseAuthority(head.startLine.split(' ').getOrNull(1).orEmpty(), 443)
            ?: return writeStatus(output, "400 Bad Request")
        output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
        output.flush()

        socket.soTimeout = timeouts.handshakeMs
        input.mark(1)
        val first = input.read()
        input.reset()
        when {
            first < 0 -> return
            first == TlsHandshakeRecord -> tls(header, socket, input, output, host, port)
            first in 'A'.code..'Z'.code -> {
                socket.soTimeout = timeouts.keepAliveIdleMs
                HttpSession(this, header.uid, socket, input, output, Target(host, port, tls = false, sni = null)).run(null)
            }
            else -> tunnel(header.uid, socket, input, output, host, port, host, tls = false, prefix = ByteArray(0))
        }
    }

    private fun tls(header: RelayHeader, socket: Socket, input: CaptureInput, output: CountingOutputStream, host: String, port: Int) {
        val hello = readClientHello(input) ?: return
        val name = hello.sni ?: host
        val key = passThroughKey(host, port)
        if (isPassThrough(host, port)) {
            return tunnel(header.uid, socket, input, output, host, port, name, tls = true, prefix = hello.raw)
        }

        // Hand the TLS engine the hello plus anything else already buffered, so no client byte is lost.
        val buffered = input.readNBytes(input.available())
        val tlsSocket = mitm(socket, name, hello.raw, buffered, arrayOf("http/1.1"))
        try {
            try {
                tlsSocket.startHandshake()
            } catch (e: IOException) {
                // A rejecting app often closes before its alert reaches us (we then see a reset or a broken pipe),
                // so any failure counts, except a stall (the app or the link went quiet) and the run ending.
                if (!closed && e !is SocketTimeoutException) rejected(header.uid, key, name, port, hello.raw.size)
                return
            }
            val handshakeDone = System.nanoTime()
            tlsSocket.soTimeout = timeouts.keepAliveIdleMs
            val session = HttpSession(
                this, header.uid, tlsSocket,
                CaptureInput(BufferedInputStream(tlsSocket.inputStream)), CountingOutputStream(tlsSocket.outputStream),
                Target(host, port, tls = true, sni = hello.sni),
            )
            try {
                session.run(null)
            } finally {
                // Certificate pinning (OkHttp's CertificatePinner) and some hostname checks run after the handshake:
                // the app then hangs up at once without sending a request. Treat that like a rejected certificate.
                // A connection closed unused later is a preconnect the app didn't need.
                val quick = (System.nanoTime() - handshakeDone) / 1_000_000 <= timeouts.quickHangUpMs
                if (session.hungUpBeforeRequest && quick && !closed) rejected(header.uid, key, name, port, hello.raw.size)
            }
        } finally {
            release(tlsSocket)
        }
    }

    /** Remembers [key] for blind tunneling and records the failed attempt. */
    internal fun rejected(
        uid: Int, key: String, name: String, port: Int, helloBytes: Int, reason: UidReason? = null, anyApp: Boolean = false,
    ) {
        passThroughHost(key)
        newRecorder(uid, "CONNECT", "https://${authority(name, port, 443)}", name, Kind.Encrypted, reason, anyApp)
            .finish("App rejected the certificate") { it.copy(bytesUp = helloBytes.toLong()) }
    }

    /** Later connections to [target] are tunneled blindly ([target] as `CONNECT` named it). */
    internal fun passThrough(target: Target) = passThroughHost(passThroughKey(target.host, target.port))

    /** True when connections to [host]:[port] are tunneled blindly (an app rejected our certificate for it). */
    internal fun isPassThrough(host: String, port: Int) =
        synchronized(passThrough) { passThrough[passThroughKey(host, port)] != null }

    internal fun passThroughKey(host: String, port: Int) = "${host.lowercase()}:$port"

    private fun passThroughHost(key: String) = synchronized(passThrough) { passThrough[key] = Unit }

    /**
     * A TLS server socket over [socket] presenting a leaf for [name], fed [hello] plus anything buffered after it, so
     * no client byte is lost. Tracked as layered over [socket]; offers [protocols] in ALPN.
     */
    internal fun mitm(socket: Socket, name: String, hello: ByteArray, buffered: ByteArray, protocols: Array<String>): SSLSocket {
        val tlsSocket = ca.serverContext(name).socketFactory
            .createSocket(socket, ByteArrayInputStream(hello + buffered), true) as SSLSocket
        layered(tlsSocket, socket)
        tlsSocket.useClientMode = false
        tlsSocket.sslParameters = tlsSocket.sslParameters.apply { applicationProtocols = protocols }
        return tlsSocket
    }

    /**
     * Blindly relays bytes between the app and [host]:[port], recording a [Kind.Encrypted] exchange. A full-tunnel
     * flow passes its already connected [pre] upstream; otherwise the proxy connects.
     */
    internal fun tunnel(
        uid: Int, socket: Socket, input: InputStream, output: CountingOutputStream,
        host: String, port: Int, name: String, tls: Boolean, prefix: ByteArray,
        pre: Upstream? = null, reason: UidReason? = null, anyApp: Boolean = false,
    ) {
        val url = (if (tls) "https://" else "tcp://") + authority(name, port, if (tls) 443 else -1)
        val rec = newRecorder(uid, "CONNECT", url, name, Kind.Encrypted, reason, anyApp)
        rec.update { it }
        val upstream = pre ?: try {
            connectUpstream(Target(host, port, tls = false, sni = null))
        } catch (e: IOException) {
            return rec.finish(connectFailure(e))
        }
        try {
            rec.update { it.copy(timing = it.timing.copy(connectMs = upstream.connectMs)) }
            val downStart = output.count
            upstream.output.write(prefix)
            upstream.output.flush()
            var firstByte = true
            val clean = pipe(socket, input, output, upstream.socket, upstream.input, upstream.output, onUp = null) { _, _, _ ->
                if (firstByte) {
                    firstByte = false
                    rec.update { it.copy(timing = it.timing.copy(ttfbMs = rec.sinceStartMs())) }
                }
            }
            rec.finish(if (clean) null else "Interrupted") {
                it.copy(bytesUp = upstream.output.count, bytesDown = output.count - downStart)
            }
        } catch (e: IOException) {
            rec.finish("Interrupted") { it.copy(bytesUp = upstream.output.count) }
        } finally {
            upstream.close()
        }
    }

    // ---- shared with HttpSession ----

    internal fun newRecorder(
        uid: Int, method: String, url: String, host: String, kind: Kind, reason: UidReason? = null, anyApp: Boolean = false,
    ) = ExchangeRecorder(ids.incrementAndGet(), uid, method, url, host, kind, reason, anyApp, onExchange)

    /** The error for an exchange whose origin connect failed with [e]: why, or "Interrupted" when the run ended. */
    internal fun connectFailure(e: IOException): String = when {
        e is UpstreamBlockedException -> BLOCKED_THIS_COMPUTER
        // The run ended while connecting; the socket failed because the proxy closed it.
        closed -> "Interrupted"
        else -> connectError(e)
    }

    /**
     * Connects to [target]: resolves its name once, refuses it when [upstreamPolicy] blocks any of its addresses
     * ([UpstreamBlockedException]), and connects to the first address, the one checked (no second lookup).
     */
    internal fun connectUpstream(target: Target): Upstream {
        val start = System.nanoTime()
        val raw = openRaw(target)
        return secure(raw, target, (System.nanoTime() - start) / 1_000_000)
    }

    /** True when the upstream guard refuses [address]; the UDP relay checks each destination with it. */
    internal fun guardBlocks(address: InetAddress): Boolean = upstreamPolicy.blocks(address)

    /**
     * The TCP half of [connectUpstream]: connects to [Target.address], or else resolves [Target.host] once, and
     * refuses an address [upstreamPolicy] blocks (unless [Target.guardExempt]). The socket is tracked.
     */
    internal fun openRaw(target: Target): Socket {
        // Offline: refused before anything leaves, as an unreachable network (RelayAck.Unreachable).
        if (shaper.refuseNew()) throw java.net.ConnectException("Offline (network conditions)")
        val raw = Socket()
        track(raw)
        try {
            val addresses = target.address?.let { arrayOf(it) } ?: InetAddress.getAllByName(target.host)
            if (!target.guardExempt && addresses.any(upstreamPolicy::blocks)) throw UpstreamBlockedException()
            raw.connect(InetSocketAddress(addresses.first(), target.port), timeouts.connectMs)
            runCatching { raw.tcpNoDelay = true }
            shapes[raw] = shaper.flow().also { it.track(raw); it.connect() }
            return raw
        } catch (e: IOException) {
            release(raw)
            throw e
        }
    }

    /** The TLS half of [connectUpstream], on [raw] (released on failure); plain targets are returned as they are. */
    internal fun secure(raw: Socket, target: Target, connectMs: Long): Upstream {
        if (!target.tls) return Upstream(this, raw, target, connectMs, null, raw)
        try {
            val tlsStart = System.nanoTime()
            val name = target.sni ?: target.host
            val s = upstreamContext.socketFactory.createSocket(raw, name, target.port, true) as SSLSocket
            layered(s, raw)
            s.sslParameters = s.sslParameters.apply {
                if (!isIpLiteral(name)) runCatching { serverNames = listOf(SNIHostName(name)) }
                endpointIdentificationAlgorithm = "HTTPS"
                if (target.alpn.isNotEmpty()) applicationProtocols = target.alpn.toTypedArray()
            }
            s.soTimeout = timeouts.handshakeMs
            try {
                s.startHandshake()
            } catch (e: IOException) {
                release(s)
                throw e
            }
            return Upstream(this, s, target, connectMs, (System.nanoTime() - tlsStart) / 1_000_000, raw)
        } catch (e: IOException) {
            release(raw)
            throw e
        }
    }

    /**
     * Copies bytes both ways until either side ends, then closes both. [onUp] sees app-to-origin bytes, [onDown]
     * origin-to-app bytes, each on its own thread. Returns true when the first side to end did so at a clean EOF.
     */
    internal fun pipe(
        app: Socket, appIn: InputStream, appOut: OutputStream,
        origin: Socket, originIn: InputStream, originOut: OutputStream,
        onUp: ((ByteArray, Int, Int) -> Unit)?, onDown: ((ByteArray, Int, Int) -> Unit)?,
    ): Boolean {
        runCatching { app.soTimeout = 0 }
        runCatching { origin.soTimeout = 0 }
        val firstEnd = AtomicReference<Boolean?>(null)
        fun copy(input: InputStream, output: OutputStream, firstTap: ((ByteArray, Int, Int) -> Unit)?) {
            var clean = false
            var tap = firstTap
            try {
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) {
                        clean = true
                        break
                    }
                    // Tapped before it is forwarded: what the other side sends in answer is recorded after it, so
                    // the two directions' records keep the conversation's order (a reply never shows before its
                    // request). A tap that throws stops recording this direction; the chunk is still forwarded. An
                    // Error counts too (a decoder's StackOverflowError), short of the JVM failing (out of memory).
                    try {
                        tap?.invoke(buf, 0, n)
                    } catch (e: Throwable) {
                        if (e is VirtualMachineError && e !is StackOverflowError) throw e
                        tap = null
                        log.log(System.Logger.Level.WARNING, "Stopped recording a relayed flow: its decoder failed", e)
                    }
                    output.write(buf, 0, n)
                    output.flush()
                }
            } catch (_: IOException) {
            } finally {
                // Whatever ended this direction, the other must not stay open.
                firstEnd.compareAndSet(null, clean)
                closeNow(app)
                closeNow(origin)
            }
        }
        val up = try {
            executor.submit { copy(appIn, originOut, onUp) }
        } catch (_: RejectedExecutionException) {
            return false
        }
        copy(originIn, appOut, onDown)
        runCatching { up.get() }
        return firstEnd.get() == true
    }

    internal fun track(socket: Socket) {
        open += socket
        if (closed) release(socket)
    }

    private fun layered(tls: Socket, tcp: Socket) {
        shapes[tcp]?.let { shapes[tls] = it }
        under[tls] = tcp
        track(tls)
    }

    /** Closes [socket] without waiting on a blocked reader. */
    private fun closeNow(socket: Socket) {
        under[socket]?.let(::closeQuietly)
        closeQuietly(socket)
    }

    /** Closes [socket] (and the TCP socket under it, if layered) and stops tracking both. */
    internal fun release(socket: Socket) {
        shapes.remove(socket)?.close()
        open -= socket
        under.remove(socket)?.let {
            open -= it
            closeQuietly(it)
        }
        closeQuietly(socket)
    }

    companion object {
        private val log: System.Logger = System.getLogger("scrcpyviewer.CaptureProxy")

        private fun defaultTrust(): X509TrustManager {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        }
    }
}

/**
 * Where an exchange goes. [sni] is the name the app asked for in TLS, if any; it is verified upstream.
 *
 * A full-tunnel flow knows its [address] already: the proxy connects there instead of resolving [host], which is then
 * only the name shown (and verified in TLS). [guardExempt] lets an emulator mapping past the [UpstreamPolicy] (see
 * [emulatorMapping]). [alpn] is offered to a TLS origin; empty offers none.
 */
internal data class Target(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val sni: String?,
    val address: InetAddress? = null,
    val guardExempt: Boolean = false,
    val alpn: List<String> = listOf("http/1.1"),
)

/** An open connection to an origin. */
internal class Upstream(
    private val proxy: CaptureProxy,
    val socket: Socket,
    val target: Target,
    val connectMs: Long,
    val tlsMs: Long?,
    /** The TCP socket under [socket] (itself when plain): its shaping is this upstream's. */
    private val raw: Socket = socket,
) {
    /** This flow's shaping: data from the origin waits in [input], data to it in [output]. */
    val shape: Shaper.FlowShape = proxy.shapeOf(raw)
    val input = CaptureInput(BufferedInputStream(ShapedInput(socket.getInputStream(), shape, socket)))
    val output = CountingOutputStream(ShapedOutput(socket.getOutputStream(), shape, socket))

    fun close() {
        proxy.forgetShape(raw)
        proxy.release(socket)
    }
}

/** Reads from the origin, then waits as the condition says before the bytes go on to the app. */
internal class ShapedInput(input: InputStream, private val shape: Shaper.FlowShape, private val socket: Socket) : FilterInputStream(input) {
    override fun read(): Int {
        val b = super.read()
        if (b >= 0) pass(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) pass(n)
        return n
    }

    private fun pass(n: Int) {
        if (!shape.down(n)) {
            runCatching { socket.close() }
            throw java.net.SocketException("Connection reset (network conditions: loss)")
        }
    }
}

/** Waits as the condition says, then writes to the origin. */
internal class ShapedOutput(output: OutputStream, private val shape: Shaper.FlowShape, private val socket: Socket) : FilterOutputStream(output) {
    override fun write(b: Int) {
        pass(1)
        out.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len > 0) pass(len)
        out.write(b, off, len)
    }

    private fun pass(n: Int) {
        if (!shape.up(n)) {
            runCatching { socket.close() }
            throw java.net.SocketException("Connection reset (network conditions: loss)")
        }
    }
}

/** An input stream that can record the raw bytes of an HTTP head while [readHead] parses it. */
internal class CaptureInput(input: InputStream) : FilterInputStream(input) {
    private var recording: ByteArrayOutputStream? = null

    /** Bytes read so far. */
    var bytesRead = 0L
        private set

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            bytesRead++
            recording?.write(b)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            bytesRead += n
            recording?.write(b, off, n)
        }
        return n
    }

    /** Reads one head; returns it with its exact bytes, or null at a clean EOF. */
    fun readHeadRaw(): Pair<HttpHead, ByteArray>? {
        val bytes = ByteArrayOutputStream()
        recording = bytes
        try {
            val head = readHead(this) ?: return null
            return head to bytes.toByteArray()
        } finally {
            recording = null
        }
    }
}

/** Counts bytes written. Written by one thread at a time. */
internal class CountingOutputStream(output: OutputStream) : FilterOutputStream(output) {
    @Volatile
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        count += len
    }
}

internal fun closeQuietly(socket: Socket) {
    try {
        socket.close()
    } catch (_: IOException) {
    }
}

internal fun writeStatus(output: OutputStream, status: String) {
    try {
        output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        output.flush()
    } catch (_: IOException) {
    }
}

internal fun connectError(e: IOException) = "Couldn't connect: ${e.message ?: e.javaClass.simpleName}"

/** True when a client-side handshake failed because the server's certificate isn't trusted (or doesn't match). */
internal fun isUntrustedCertificate(e: IOException): Boolean {
    if (e !is javax.net.ssl.SSLHandshakeException && e !is javax.net.ssl.SSLPeerUnverifiedException) return false
    return generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }
}

private val IPV4_LITERAL = Regex("""\d{1,3}(\.\d{1,3}){3}""")

internal fun isIpLiteral(host: String) = host.contains(':') || IPV4_LITERAL.matches(host)

/** `host`, `host:port` or `[v6]:port` to host and port; null when malformed. */
internal fun parseAuthority(authority: String, defaultPort: Int): Pair<String, Int>? {
    val a = authority.substringAfterLast('@')
    if (a.isEmpty()) return null
    if (a.startsWith("[")) {
        val close = a.indexOf(']')
        if (close < 0) return null
        val host = a.substring(1, close)
        val rest = a.substring(close + 1)
        val port = if (rest.isEmpty()) defaultPort else rest.removePrefix(":").toIntOrNull() ?: return null
        return (host to port).takeIf { host.isNotEmpty() && port in 1..65535 }
    }
    val colon = a.lastIndexOf(':')
    if (colon < 0) return a to defaultPort
    val port = a.substring(colon + 1).toIntOrNull() ?: return null
    val host = a.substring(0, colon)
    return (host to port).takeIf { host.isNotEmpty() && port in 1..65535 }
}

/** `host` plus `:port` unless it is [defaultPort]; IPv6 literals bracketed. */
internal fun authority(host: String, port: Int, defaultPort: Int): String {
    val h = if (host.contains(':')) "[$host]" else host
    return if (port == defaultPort) h else "$h:$port"
}
