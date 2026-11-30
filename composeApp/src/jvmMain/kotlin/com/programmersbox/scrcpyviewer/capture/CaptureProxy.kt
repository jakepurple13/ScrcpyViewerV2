package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeader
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
import java.net.InetSocketAddress
import java.net.Socket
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
 * [keepAliveIdleMs] closes a kept-alive app connection that sends no next request for that long.
 */
data class ProxyTimeouts(
    val connectMs: Int = 10_000,
    val handshakeMs: Int = 30_000,
    val keepAliveIdleMs: Int = 60_000,
)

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
 * completes on the retry.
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
) {
    internal val executor: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
    private val open = ConcurrentHashMap.newKeySet<Socket>()

    // Layered TLS socket to the TCP socket under it. Closing a TLS socket while another thread reads it can wait for
    // that read to time out, so the TCP socket is closed first.
    private val under = ConcurrentHashMap<Socket, Socket>()

    @Volatile
    private var closed = false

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
        val key = "${host.lowercase()}:$port"
        if (synchronized(passThrough) { passThrough[key] != null }) {
            return tunnel(header.uid, socket, input, output, host, port, name, tls = true, prefix = hello.raw)
        }

        // Hand the TLS engine the hello plus anything else already buffered, so no client byte is lost.
        val buffered = input.readNBytes(input.available())
        val tlsSocket = ca.serverContext(name).socketFactory
            .createSocket(socket, ByteArrayInputStream(hello.raw + buffered), true) as SSLSocket
        layered(tlsSocket, socket)
        try {
            tlsSocket.useClientMode = false
            tlsSocket.sslParameters = tlsSocket.sslParameters.apply { applicationProtocols = arrayOf("http/1.1") }
            try {
                tlsSocket.startHandshake()
            } catch (_: IOException) {
                rejected(header.uid, key, name, port, hello.raw.size)
                return
            }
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
                // the app then hangs up without sending a request. Treat that like a rejected certificate.
                if (session.hungUpBeforeRequest) rejected(header.uid, key, name, port, hello.raw.size)
            }
        } finally {
            release(tlsSocket)
        }
    }

    /** Remembers [key] for blind tunneling and records the failed attempt. */
    private fun rejected(uid: Int, key: String, name: String, port: Int, helloBytes: Int) {
        synchronized(passThrough) { passThrough[key] = Unit }
        newRecorder(uid, "CONNECT", "https://${authority(name, port, 443)}", name, Kind.Encrypted)
            .finish("App rejected the certificate") { it.copy(bytesUp = helloBytes.toLong()) }
    }

    /** Blindly relays bytes between the app and [host]:[port], recording a [Kind.Encrypted] exchange. */
    private fun tunnel(
        uid: Int, socket: Socket, input: InputStream, output: CountingOutputStream,
        host: String, port: Int, name: String, tls: Boolean, prefix: ByteArray,
    ) {
        val url = (if (tls) "https://" else "tcp://") + authority(name, port, if (tls) 443 else -1)
        val rec = newRecorder(uid, "CONNECT", url, name, Kind.Encrypted)
        rec.update { it }
        val upstream = try {
            connectUpstream(Target(host, port, tls = false, sni = null))
        } catch (e: IOException) {
            return rec.finish(connectError(e))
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

    internal fun newRecorder(uid: Int, method: String, url: String, host: String, kind: Kind) =
        ExchangeRecorder(ids.incrementAndGet(), uid, method, url, host, kind, onExchange)

    internal fun connectUpstream(target: Target): Upstream {
        val start = System.nanoTime()
        val raw = Socket()
        track(raw)
        try {
            raw.connect(InetSocketAddress(target.host, target.port), timeouts.connectMs)
            runCatching { raw.tcpNoDelay = true }
            val connectMs = (System.nanoTime() - start) / 1_000_000
            if (!target.tls) return Upstream(this, raw, target, connectMs, null)

            val tlsStart = System.nanoTime()
            val name = target.sni ?: target.host
            val s = upstreamContext.socketFactory.createSocket(raw, name, target.port, true) as SSLSocket
            layered(s, raw)
            s.sslParameters = s.sslParameters.apply {
                if (!isIpLiteral(name)) runCatching { serverNames = listOf(SNIHostName(name)) }
                endpointIdentificationAlgorithm = "HTTPS"
                applicationProtocols = arrayOf("http/1.1")
            }
            s.soTimeout = timeouts.handshakeMs
            try {
                s.startHandshake()
            } catch (e: IOException) {
                release(s)
                throw e
            }
            return Upstream(this, s, target, connectMs, (System.nanoTime() - tlsStart) / 1_000_000)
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
        fun copy(input: InputStream, output: OutputStream, tap: ((ByteArray, Int, Int) -> Unit)?) {
            var clean = false
            try {
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) {
                        clean = true
                        break
                    }
                    output.write(buf, 0, n)
                    output.flush()
                    tap?.invoke(buf, 0, n)
                }
            } catch (_: IOException) {
            }
            firstEnd.compareAndSet(null, clean)
            closeNow(app)
            closeNow(origin)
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
        open -= socket
        under.remove(socket)?.let {
            open -= it
            closeQuietly(it)
        }
        closeQuietly(socket)
    }

    companion object {
        private fun defaultTrust(): X509TrustManager {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        }
    }
}

/** Where an exchange goes. [sni] is the name the app asked for in TLS, if any; it is verified upstream. */
internal data class Target(val host: String, val port: Int, val tls: Boolean, val sni: String?)

/** An open connection to an origin. */
internal class Upstream(
    private val proxy: CaptureProxy,
    val socket: Socket,
    val target: Target,
    val connectMs: Long,
    val tlsMs: Long?,
) {
    val input = CaptureInput(BufferedInputStream(socket.getInputStream()))
    val output = CountingOutputStream(socket.getOutputStream())

    fun close() = proxy.release(socket)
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
