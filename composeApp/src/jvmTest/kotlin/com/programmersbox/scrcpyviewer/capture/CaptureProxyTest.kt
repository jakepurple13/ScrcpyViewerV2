package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureProxyTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val proxyCa = CertAuthority(Files.createTempDirectory("proxy-ca"))
    private val originCa = CertAuthority(Files.createTempDirectory("origin-ca"))
    private val latest = ConcurrentHashMap<Long, Exchange>()
    private val events = CopyOnWriteArrayList<Exchange>()
    private val scope = CoroutineScope(Job())
    private val proxy = CaptureProxy(
        ca = proxyCa,
        scope = scope,
        onExchange = { events += it; latest[it.id] = it },
        upstreamTrust = trustFor(originCa.caCert),
        // Short, so tests can show the proxy imposes no timeout mid-exchange.
        timeouts = ProxyTimeouts(connectMs = 2_000, handshakeMs = SHORT_HANDSHAKE_MS, keepAliveIdleMs = SHORT_IDLE_MS),
    )
    private val closers = CopyOnWriteArrayList<AutoCloseable>()
    private val relayPort = startRelay()

    @AfterTest
    fun tearDown() {
        closers.forEach { runCatching { it.close() } }
        scope.cancel()
    }

    // ---- helpers ----

    private fun trustFor(cert: X509Certificate): X509TrustManager {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", cert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private fun clientContext(trust: X509Certificate): SSLContext =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustFor(trust)), null) }

    /** Stands in for the relay server: hands each accepted socket to the proxy (no relay header on the wire). */
    private fun startRelay(): Int {
        val server = ServerSocket(0, 50, loopback)
        closers += server
        val ids = AtomicLong()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                proxy.handle(RelayHeader(uid = 1234, connId = ids.incrementAndGet(), localPort = 0), s)
            }
        }
        return server.localPort
    }

    private class Request(val head: HttpHead, val body: ByteArray)

    /** A small HTTP/1.1 origin. [handler] writes the response; returning false closes the connection. */
    private fun startOrigin(tls: Boolean, handler: (Request, InputStream, OutputStream, Socket) -> Boolean): Int {
        val server = if (tls) {
            originCa.serverContext("localhost").serverSocketFactory.createServerSocket(0, 50, loopback)
        } else {
            ServerSocket(0, 50, loopback)
        }
        closers += server
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                closers += s
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            val input = BufferedInputStream(s.getInputStream())
                            val out = s.getOutputStream()
                            while (true) {
                                val head = readHead(input) ?: break
                                val body = ByteArrayOutputStream()
                                copyBody(framingFor(head, false, null), input, body, BodyTap())
                                if (!handler(Request(head, body.toByteArray()), input, out, s)) break
                            }
                        }
                    }
                }
            }
        }
        return server.localPort
    }

    private fun respond(out: OutputStream, body: ByteArray, extra: String = "") {
        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n$extra\r\n".toByteArray())
        out.write(body)
        out.flush()
    }

    /** Opens a CONNECT tunnel through the proxy and returns the raw socket after the 200. */
    private fun connect(port: Int): Socket {
        val s = Socket(loopback, relayPort)
        closers += s
        s.soTimeout = 8_000
        s.getOutputStream().write("CONNECT localhost:$port HTTP/1.1\r\nHost: localhost:$port\r\n\r\n".toByteArray())
        val head = assertNotNull(readHead(s.getInputStream()))
        assertTrue(head.startLine.startsWith("HTTP/1.1 200"), head.startLine)
        return s
    }

    private fun tls(raw: Socket, port: Int, trust: X509Certificate): SSLSocket {
        val s = clientContext(trust).socketFactory.createSocket(raw, "localhost", port, true) as SSLSocket
        s.sslParameters = s.sslParameters.apply {
            serverNames = listOf(SNIHostName("localhost"))
            endpointIdentificationAlgorithm = "HTTPS"
        }
        s.startHandshake()
        closers += s
        return s
    }

    private class Response(val head: HttpHead, val body: ByteArray)

    private fun readResponse(input: InputStream, method: String = "GET"): Response {
        val head = assertNotNull(readHead(input))
        val body = ByteArrayOutputStream()
        copyBody(framingFor(head, true, method), input, body, BodyTap())
        return Response(head, body.toByteArray())
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check()) {
            if (System.currentTimeMillis() > end) error("Timed out waiting for $what; exchanges: ${latest.values}")
            Thread.sleep(20)
        }
    }

    private fun waitForExchange(what: String, check: (Exchange) -> Boolean): Exchange {
        waitFor(what) { latest.values.any(check) }
        return latest.values.first(check)
    }

    private fun done(e: Exchange) = e.timing.totalMs != null

    // ---- tests ----

    @Test
    fun getOverConnectAndTlsIsRecorded() {
        val port = startOrigin(tls = true) { _, _, out, _ ->
            respond(out, "hello".toByteArray(), "Content-Type: text/plain\r\n"); true
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /hello?x=1 HTTP/1.1\r\nHost: localhost:$port\r\nX-Test: yes\r\n\r\n".toByteArray())
        val resp = readResponse(BufferedInputStream(s.inputStream))
        assertEquals("hello", String(resp.body))

        val e = waitForExchange("finished GET") { it.method == "GET" && done(it) }
        assertEquals(1234, e.uid)
        assertEquals(Kind.Http, e.kind)
        assertEquals("https://localhost:$port/hello?x=1", e.url)
        assertEquals("localhost", e.host)
        assertEquals(200, e.status)
        assertTrue(("X-Test" to "yes") in e.requestHeaders)
        assertTrue(("Content-Type" to "text/plain") in e.responseHeaders)
        assertEquals("hello", String(assertNotNull(e.responseBody).bytes))
        assertNull(e.error)
        assertTrue(e.bytesUp > 0 && e.bytesDown > 0)
        assertNotNull(e.timing.connectMs)
        assertNotNull(e.timing.tlsMs)
        assertNotNull(e.timing.ttfbMs)
        // The first report is the start, before any response.
        assertNull(events.first { it.id == e.id }.status)
    }

    @Test
    fun postJsonBodyIsCaptured() {
        val received = CopyOnWriteArrayList<String>()
        val port = startOrigin(tls = true) { req, _, out, _ ->
            received += String(req.body); respond(out, "{}".toByteArray()); true
        }
        val json = """{"name":"scrcpy","n":[1,2,3]}"""
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write(
            ("POST /items HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${json.length}\r\n\r\n$json").toByteArray(),
        )
        assertEquals("{}", String(readResponse(BufferedInputStream(s.inputStream)).body))
        assertEquals(listOf(json), received)

        val e = waitForExchange("finished POST") { it.method == "POST" && done(it) }
        assertEquals(json, String(assertNotNull(e.requestBody).bytes))
        assertEquals(200, e.status)
    }

    @Test
    fun twoRequestsOnOneKeepAliveConnectionAreTwoExchanges() {
        val port = startOrigin(tls = true) { req, _, out, _ ->
            respond(out, req.head.startLine.split(' ')[1].toByteArray()); true
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        val input = BufferedInputStream(s.inputStream)
        for (path in listOf("/a", "/b")) {
            s.outputStream.write("GET $path HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            assertEquals(path, String(readResponse(input).body))
        }
        waitFor("two finished exchanges") { latest.values.count(::done) == 2 }
        val urls = latest.values.sortedBy { it.id }.map { it.url.substringAfterLast('/') }
        assertEquals(listOf("a", "b"), urls)
        assertEquals(2, latest.keys.size)
    }

    @Test
    fun clientThatRejectsTheCaFallsBackToTunnelOnRetry() {
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, "through".toByteArray()); true }

        // The app trusts only the real origin's CA, so it rejects the proxy's certificate.
        assertFailsWith<SSLException> { tls(connect(port), port, originCa.caCert) }
        val rejected = waitForExchange("rejected attempt") { it.kind == Kind.Encrypted && done(it) }
        assertEquals("App rejected the certificate", rejected.error)
        assertEquals("localhost", rejected.host)

        // Its retry is tunneled blindly to the origin, so it completes.
        val s = tls(connect(port), port, originCa.caCert)
        s.outputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        assertEquals("through", String(readResponse(BufferedInputStream(s.inputStream)).body))
        s.close()

        val tunneled = waitForExchange("tunneled retry") { it.kind == Kind.Encrypted && it.id != rejected.id && done(it) }
        assertNull(tunneled.error)
        assertEquals("localhost", tunneled.host)
        assertTrue(tunneled.bytesUp > 0 && tunneled.bytesDown > 0, "bytes ${tunneled.bytesUp}/${tunneled.bytesDown}")
        assertNull(tunneled.status)
    }

    private fun wsFrame(payload: ByteArray, masked: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x81)
        out.write((if (masked) 0x80 else 0) or payload.size)
        if (masked) {
            val mask = byteArrayOf(7, 1, 3, 9)
            out.write(mask)
            payload.forEachIndexed { i, b -> out.write(b.toInt() xor mask[i % 4].toInt()) }
        } else {
            out.write(payload)
        }
        return out.toByteArray()
    }

    private fun readWsFrame(input: InputStream): ByteArray {
        val b0 = input.read()
        val b1 = input.read()
        assertEquals(0x81, b0)
        val len = b1 and 0x7f
        val mask = if (b1 and 0x80 != 0) input.readNBytes(4) else null
        val payload = input.readNBytes(len)
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        return payload
    }

    @Test
    fun websocketMessagesAreRecordedBothWays() {
        val port = startOrigin(tls = true) { req, input, out, _ ->
            val key = assertNotNull(req.head.header("Sec-WebSocket-Key"))
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
            )
            out.write(
                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
            )
            out.flush()
            out.write(wsFrame(readWsFrame(input), masked = false))
            out.flush()
            input.read() // wait for the client to go away
            false
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write(
            ("GET /ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n").toByteArray(),
        )
        val input = BufferedInputStream(s.inputStream)
        val head = assertNotNull(readHead(input))
        assertTrue(head.startLine.startsWith("HTTP/1.1 101"))
        s.outputStream.write(wsFrame("ping me".toByteArray(), masked = true))
        assertEquals("ping me", String(readWsFrame(input)))

        val e = waitForExchange("two websocket messages") { it.kind == Kind.WebSocket && it.wsMessages.size == 2 }
        assertEquals(101, e.status)
        // The two directions are recorded by separate pump threads, so only the order within a direction is fixed.
        val messages = e.wsMessages.map { it.outgoing to it.text }
        assertEquals(listOf("ping me"), messages.filter { it.first }.map { it.second })
        assertEquals(listOf("ping me"), messages.filter { !it.first }.map { it.second })
        s.close()
        waitForExchange("websocket closed") { it.kind == Kind.WebSocket && done(it) }
    }

    @Test
    fun upstreamClosingMidBodyMarksExchangeInterrupted() {
        val port = startOrigin(tls = true) { _, _, out, s ->
            out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n0123456789".toByteArray())
            out.flush()
            s.close()
            false
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /cut HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        val input = BufferedInputStream(s.inputStream)
        assertNotNull(readHead(input))
        // The client gets the 10 bytes, then the connection ends.
        val got = runCatching { input.readAllBytes() }.getOrDefault(ByteArray(0))
        assertTrue(got.size < 1000)

        val e = waitForExchange("interrupted exchange") { it.error != null }
        assertEquals("Interrupted", e.error)
        assertEquals(200, e.status)
    }

    @Test
    fun largeResponseIsForwardedWholeAndTruncatedInCapture() {
        val size = 3 * 1024 * 1024
        val payload = ByteArray(size) { (it % 251).toByte() }
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, payload); true }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /big HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        val resp = readResponse(BufferedInputStream(s.inputStream))
        assertContentEquals(payload, resp.body)

        val e = waitForExchange("finished big response") { done(it) }
        val body = assertNotNull(e.responseBody)
        assertTrue(body.truncated)
        assertEquals(size.toLong(), body.total)
        assertEquals(2 * 1024 * 1024, body.bytes.size)
    }

    @Test
    fun plainAbsoluteFormRequestIsForwardedInOriginForm() {
        val seen = CopyOnWriteArrayList<HttpHead>()
        val port = startOrigin(tls = false) { req, _, out, _ -> seen += req.head; respond(out, "plain".toByteArray()); true }
        val s = Socket(loopback, relayPort)
        closers += s
        s.soTimeout = 8_000
        s.getOutputStream().write(
            "GET http://127.0.0.1:$port/plain?q=1 HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nX-A:  spaced\r\n\r\n".toByteArray(),
        )
        assertEquals("plain", String(readResponse(BufferedInputStream(s.getInputStream())).body))

        assertEquals("GET /plain?q=1 HTTP/1.1", seen.single().startLine)
        assertEquals("127.0.0.1:$port", seen.single().header("Host"))
        val e = waitForExchange("plain exchange") { done(it) }
        assertEquals("http://127.0.0.1:$port/plain?q=1", e.url)
        assertEquals("127.0.0.1", e.host)
        assertEquals(200, e.status)
        assertEquals(Kind.Http, e.kind)
    }

    @Test
    fun unreachableOriginGets502AndAnError() {
        val dead = ServerSocket(0, 1, loopback).also { it.close() }.localPort
        val s = Socket(loopback, relayPort)
        closers += s
        s.soTimeout = 8_000
        s.getOutputStream().write("GET http://127.0.0.1:$dead/ HTTP/1.1\r\nHost: 127.0.0.1:$dead\r\n\r\n".toByteArray())
        val head = assertNotNull(readHead(BufferedInputStream(s.getInputStream())))
        assertTrue(head.startLine.startsWith("HTTP/1.1 502"), head.startLine)
        val e = waitForExchange("failed exchange") { it.error != null }
        assertTrue(e.error!!.startsWith("Couldn't connect"), e.error)
    }

    @Test
    fun exchangeIdsAreUnique() {
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, "x".toByteArray()); true }
        repeat(3) {
            val s = tls(connect(port), port, proxyCa.caCert)
            s.outputStream.write("GET /$it HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            readResponse(BufferedInputStream(s.inputStream))
        }
        waitFor("three exchanges") { latest.values.count(::done) == 3 }
        assertEquals(3, latest.keys.size)
    }
    @Test
    fun cancellingTheScopeInterruptsOpenExchanges() {
        val port = startOrigin(tls = true) { _, input, _, _ -> input.read(); false } // never answers
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /slow HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        waitForExchange("started exchange") { it.method == "GET" }
        scope.cancel()
        val e = waitForExchange("interrupted exchange") { done(it) }
        assertEquals("Interrupted", e.error)
    }

    @Test
    fun staleKeptAliveOriginConnectionIsRetried() {
        // The origin answers once per connection, then closes it without saying so.
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, "ok".toByteArray()); false }
        val s = tls(connect(port), port, proxyCa.caCert)
        val input = BufferedInputStream(s.inputStream)
        repeat(2) {
            s.outputStream.write("GET /$it HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            assertEquals("ok", String(readResponse(input).body))
            Thread.sleep(100)
        }
        waitFor("two finished exchanges") { latest.values.count(::done) == 2 }
        assertTrue(latest.values.all { it.error == null && it.status == 200 })
    }

    /** Longer than every proxy timeout in this test class. */
    private val silence = SHORT_HANDSHAKE_MS + 500L

    @Test
    fun originSilentBeforeRespondingIsNotTimedOut() {
        val port = startOrigin(tls = true) { _, _, out, _ ->
            Thread.sleep(silence)
            respond(out, "late".toByteArray()); true
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /poll HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        assertEquals("late", String(readResponse(BufferedInputStream(s.inputStream)).body))
        val e = waitForExchange("long poll") { done(it) }
        assertNull(e.error)
        assertEquals(200, e.status)
    }

    @Test
    fun streamPausingMidBodyIsNotTimedOut() {
        val port = startOrigin(tls = true) { _, _, out, _ ->
            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray())
            out.write("7\r\ndata: 1\r\n".toByteArray())
            out.flush()
            Thread.sleep(silence)
            out.write("7\r\ndata: 2\r\n0\r\n\r\n".toByteArray())
            out.flush()
            true
        }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET /events HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        // readResponse keeps the chunk framing (copyBody forwards it unchanged).
        assertEquals("7\r\ndata: 1\r\n7\r\ndata: 2\r\n0\r\n\r\n", String(readResponse(BufferedInputStream(s.inputStream)).body))
        val e = waitForExchange("event stream") { done(it) }
        assertNull(e.error)
        assertEquals("data: 1data: 2", String(assertNotNull(e.responseBody).bytes))
    }

    @Test
    fun appPausingMidUploadIsNotTimedOut() {
        val port = startOrigin(tls = true) { req, _, out, _ -> respond(out, req.body); true }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("POST /up HTTP/1.1\r\nHost: localhost\r\nContent-Length: 10\r\n\r\nhello".toByteArray())
        s.outputStream.flush()
        Thread.sleep(SHORT_IDLE_MS + 500L)
        s.outputStream.write("world".toByteArray())
        assertEquals("helloworld", String(readResponse(BufferedInputStream(s.inputStream)).body))
        val e = waitForExchange("slow upload") { done(it) }
        assertNull(e.error)
    }

    @Test
    fun appHangingUpAfterTheHandshakeFallsBackToTunnelOnRetry() {
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, "through".toByteArray()); true }

        // Like OkHttp's CertificatePinner: the handshake succeeds, then the app closes without sending a request.
        tls(connect(port), port, proxyCa.caCert).close()
        val rejected = waitForExchange("pinned attempt") { it.kind == Kind.Encrypted && done(it) }
        assertEquals("App rejected the certificate", rejected.error)
        assertEquals("localhost", rejected.host)

        val s = tls(connect(port), port, originCa.caCert)
        s.outputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        assertEquals("through", String(readResponse(BufferedInputStream(s.inputStream)).body))
        s.close()
        val tunneled = waitForExchange("tunneled retry") { it.kind == Kind.Encrypted && it.id != rejected.id && done(it) }
        assertNull(tunneled.error)
        assertTrue(tunneled.bytesUp > 0 && tunneled.bytesDown > 0)
    }

    @Test
    fun idleKeptAliveConnectionWithoutRequestsIsNotMarkedRejected() {
        val port = startOrigin(tls = true) { _, _, out, _ -> respond(out, "x".toByteArray()); true }
        val s = tls(connect(port), port, proxyCa.caCert)
        s.outputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        readResponse(BufferedInputStream(s.inputStream))
        s.close()
        // A later connection is still intercepted (the host was not put on the pass-through list).
        val again = tls(connect(port), port, proxyCa.caCert)
        again.outputStream.write("GET /2 HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        readResponse(BufferedInputStream(again.inputStream))
        waitFor("two http exchanges") { latest.values.count { it.kind == Kind.Http && done(it) } == 2 }
        assertTrue(latest.values.none { it.kind == Kind.Encrypted })
    }

    private companion object {
        const val SHORT_HANDSHAKE_MS = 2_000
        const val SHORT_IDLE_MS = 300
    }
}
