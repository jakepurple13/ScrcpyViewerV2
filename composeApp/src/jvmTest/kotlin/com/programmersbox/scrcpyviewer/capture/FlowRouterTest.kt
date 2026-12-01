package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import com.programmersbox.scrcpyviewer.capture.protocol.Proto
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayAck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowRouterTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val proxyCa = CertAuthority(Files.createTempDirectory("router-proxy-ca"))
    private val originCa = CertAuthority(Files.createTempDirectory("router-origin-ca"))
    private val latest = ConcurrentHashMap<Long, Exchange>()
    private val scope = CoroutineScope(Job())
    private val closers = CopyOnWriteArrayList<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        closers.reversed().forEach { runCatching { it.close() } }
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

    private fun proxy(policy: UpstreamPolicy = UpstreamPolicy.AllowAll) = CaptureProxy(
        ca = proxyCa,
        scope = scope,
        onExchange = { latest[it.id] = it },
        upstreamTrust = trustFor(originCa.caCert),
        timeouts = ProxyTimeouts(connectMs = 2_000, handshakeMs = 2_000, keepAliveIdleMs = 2_000),
        upstreamPolicy = policy,
    )

    private fun router(
        policy: UpstreamPolicy = UpstreamPolicy.AllowAll,
        serial: String = "R5CX",
        emulatorHostAccess: Boolean = false,
        resolver: () -> InetAddress? = ::computerResolver,
    ) = FlowRouter(proxy(policy), serial = serial, emulatorHostAccess = emulatorHostAccess, resolver = resolver)

    private fun header(
        dst: Destination,
        uid: Int = 10243,
        reason: UidReason = UidReason.Resolved,
    ) = RelayHeaderV3(
        uid = uid, connId = 1, token = "t", proto = Proto.TCP,
        src = InetSocketAddress(InetAddress.getByName("198.18.0.1"), 40000), dst = dst, reason = reason,
    )

    private fun dst(port: Int, ip: String? = "127.0.0.1", name: String? = null) =
        Destination(ip?.let(InetAddress::getByName), name, port)

    /** Opens an app connection that [router] serves with [header] (already read); returns it and the ack. */
    private fun open(router: FlowRouter, header: RelayHeaderV3): Pair<Socket, RelayAck> {
        val relay = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) {
            val s = relay.accept()
            closers += s
            router.route(header, s)
        }
        val app = Socket(loopback, relay.localPort).also { closers += it }
        app.soTimeout = 8_000
        return app to readRelayAck(app.getInputStream())
    }

    /** A server answering each connection with [serve]; counts connections. */
    private fun server(serve: (Socket) -> Unit): Pair<Int, AtomicInteger> {
        val server = ServerSocket(0, 50, loopback).also { closers += it }
        val accepted = AtomicInteger()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                accepted.incrementAndGet()
                closers += s
                thread(isDaemon = true) { runCatching { s.use(serve) } }
            }
        }
        return server.localPort to accepted
    }

    private fun echo(s: Socket) {
        val buf = ByteArray(4096)
        val input = s.getInputStream()
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            s.getOutputStream().write(buf, 0, n)
            s.getOutputStream().flush()
        }
    }

    private fun httpOrigin(tls: Boolean): Int {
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
                            while (true) {
                                readHead(input) ?: break
                                s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello".toByteArray())
                                s.getOutputStream().flush()
                            }
                        }
                    }
                }
            }
        }
        return server.localPort
    }

    private fun readAll(app: Socket, n: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(n)
        while (out.size() < n) {
            val r = app.getInputStream().read(buf, 0, n - out.size())
            if (r < 0) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun waitForExchange(what: String, check: (Exchange) -> Boolean): Exchange {
        val end = System.currentTimeMillis() + 5_000
        while (latest.values.none(check)) {
            if (System.currentTimeMillis() > end) error("Timed out waiting for $what; exchanges: ${latest.values}")
            Thread.sleep(20)
        }
        return latest.values.first(check)
    }

    private fun done(e: Exchange) = e.timing.totalMs != null

    // ---- tests ----

    @Test
    fun httpsThroughTheTunnelIsRecordedLikeThroughTheProxy() {
        val port = httpOrigin(tls = true)
        val (app, ack) = open(router(), header(dst(port, name = "localhost")))
        assertEquals(RelayAck.Ok, ack)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustFor(proxyCa.caCert)), null) }
        val tls = ctx.socketFactory.createSocket(app, "localhost", port, true) as SSLSocket
        tls.sslParameters = tls.sslParameters.apply {
            serverNames = listOf(SNIHostName("localhost"))
            endpointIdentificationAlgorithm = "HTTPS"
        }
        tls.startHandshake()
        closers += tls
        tls.outputStream.write("GET /hello HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
        val head = assertNotNull(readHead(BufferedInputStream(tls.inputStream)))
        assertTrue(head.startLine.startsWith("HTTP/1.1 200"), head.startLine)

        val e = waitForExchange("https GET") { it.method == "GET" && done(it) }
        assertEquals(Kind.Http, e.kind)
        assertEquals("https://localhost:$port/hello", e.url)
        assertEquals("localhost", e.host)
        assertEquals(200, e.status)
        assertEquals(10243, e.uid)
        assertNotNull(e.timing.connectMs)
    }

    @Test
    fun plainHttpGoesToTheHeadersAddressAndShowsItsName() {
        val port = httpOrigin(tls = false)
        // The name is for display (a fake-IP or SNI name); the connection goes to the header's address.
        val (app, ack) = open(router(), header(dst(port, name = "api.example.test")))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write("GET /x HTTP/1.1\r\nHost: api.example.test\r\n\r\n".toByteArray())
        val head = assertNotNull(readHead(BufferedInputStream(app.getInputStream())))
        assertTrue(head.startLine.startsWith("HTTP/1.1 200"))
        val e = waitForExchange("http GET") { it.method == "GET" && done(it) }
        assertEquals("http://api.example.test:$port/x", e.url)
        assertEquals(Kind.Http, e.kind)
    }

    @Test
    fun plainTcpEchoIsRecordedRaw() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port)))
        assertEquals(RelayAck.Ok, ack)
        val sent = ByteArray(40) { (it * 7 + 1).toByte() }
        app.getOutputStream().write(sent)
        assertContentEquals(sent, readAll(app, sent.size))
        app.close()

        val e = waitForExchange("raw flow") { it.kind == Kind.Tcp && done(it) }
        assertEquals("tcp://127.0.0.1:$port", e.url)
        assertContentEquals(sent, e.requestBody?.bytes)
        assertContentEquals(sent, e.responseBody?.bytes)
        assertEquals(40L, e.bytesUp)
        assertEquals(40L, e.bytesDown)
        assertNull(e.error)
    }

    @Test
    fun rawFlowsKeepOnlyTheFirst64KbEachWay() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port)))
        assertEquals(RelayAck.Ok, ack)
        val sent = ByteArray(100_000) { (it % 251).toByte() }
        val reader = thread { readAll(app, sent.size) }
        app.getOutputStream().write(byteArrayOf(0x01) + sent.copyOfRange(1, sent.size))
        reader.join(8_000)
        app.close()
        val e = waitForExchange("big raw flow") { it.kind == Kind.Tcp && done(it) }
        assertEquals(RawCaptureBytes, e.requestBody!!.bytes.size)
        assertEquals(100_000L, e.requestBody!!.total)
        assertTrue(e.requestBody!!.truncated)
        assertEquals(RawCaptureBytes, e.responseBody!!.bytes.size)
    }

    @Test
    fun serverFirstProtocolIsRecorded() {
        val (port, _) = server { s ->
            s.getOutputStream().write("220 mail.test ESMTP ready\r\n".toByteArray())
            s.getOutputStream().flush()
            echo(s)
        }
        val (app, ack) = open(router(), header(dst(port, name = "mail.test")))
        assertEquals(RelayAck.Ok, ack)
        // The app sends nothing until it has read the banner.
        val banner = readAll(app, "220 mail.test ESMTP ready\r\n".length)
        assertEquals("220 mail.test ESMTP ready\r\n", String(banner))
        app.getOutputStream().write("EHLO me\r\n".toByteArray())
        assertEquals("EHLO me\r\n", String(readAll(app, 9)))
        app.close()

        val e = waitForExchange("server-first flow") { it.kind == Kind.Tcp && done(it) }
        assertEquals("tcp://mail.test:$port", e.url)
        assertTrue(String(e.responseBody!!.bytes).startsWith("220 mail.test"))
        assertEquals("EHLO me\r\n", String(e.requestBody!!.bytes))
    }

    @Test
    fun mqttConnectGoesToTheMqttHandler() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port, name = "broker.test")))
        assertEquals(RelayAck.Ok, ack)
        val connect = byteArrayOf(0x10, 0x10, 0, 4, 'M'.code.toByte(), 'Q'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 4, 2, 0, 60, 0, 4, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 'd'.code.toByte())
        app.getOutputStream().write(connect)
        assertContentEquals(connect, readAll(app, connect.size))
        app.close()
        val e = waitForExchange("mqtt flow") { it.kind == Kind.Mqtt && done(it) }
        assertEquals("mqtt://broker.test:$port", e.url)
    }

    @Test
    fun mqttInsideTlsIsFoundByTheSecondSniff() {
        // An MQTT-over-TLS broker (8883) that wants ALPN "mqtt", like cloud IoT brokers.
        val server = originCa.serverContext("localhost").serverSocketFactory.createServerSocket(0, 5, loopback) as javax.net.ssl.SSLServerSocket
        server.sslParameters = server.sslParameters.apply { applicationProtocols = arrayOf("mqtt") }
        closers += server
        val brokerAlpn = java.util.concurrent.atomic.AtomicReference<String?>()
        thread(isDaemon = true) {
            val s = server.accept() as SSLSocket
            closers += s
            s.startHandshake()
            brokerAlpn.set(s.applicationProtocol)
            runCatching { echo(s) }
        }
        val (app, ack) = open(router(), header(dst(server.localPort, name = "broker.test")))
        assertEquals(RelayAck.Ok, ack)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustFor(proxyCa.caCert)), null) }
        val tls = ctx.socketFactory.createSocket(app, "localhost", server.localPort, true) as SSLSocket
        tls.sslParameters = tls.sslParameters.apply {
            serverNames = listOf(SNIHostName("localhost"))
            applicationProtocols = arrayOf("mqtt")
        }
        tls.startHandshake()
        closers += tls
        assertEquals("mqtt", tls.applicationProtocol)
        val connect = byteArrayOf(0x10, 0x0c, 0, 4, 'M'.code.toByte(), 'Q'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 5, 2, 0, 60, 0, 0)
        tls.outputStream.write(connect)
        val back = ByteArray(connect.size)
        java.io.DataInputStream(tls.inputStream).readFully(back)
        assertContentEquals(connect, back)
        tls.close()
        val e = waitForExchange("mqtts flow") { it.kind == Kind.Mqtt && done(it) }
        assertEquals("mqtts://localhost:${server.localPort}", e.url)
        assertEquals("mqtt", brokerAlpn.get(), "the broker was offered the app's protocol")
    }

    @Test
    fun anUnknownUidIsKeptAndTaggedWithItsReason() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port), uid = -1, reason = UidReason.ShortLived))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(byteArrayOf(9, 9, 9))
        readAll(app, 3)
        app.close()
        val e = waitForExchange("unknown-uid flow") { done(it) }
        assertEquals(-1, e.uid)
        assertEquals(UidReason.ShortLived, e.uidReason)
    }

    @Test
    fun theGuardRefusesThisComputer() {
        val (port, accepted) = server(::echo)
        for (d in listOf(dst(port), dst(port, ip = null, name = "localhost"))) {
            val (app, ack) = open(router(policy = UpstreamPolicy.ThisComputer), header(d))
            assertEquals(RelayAck.Refused, ack, d.toString())
            assertEquals(-1, runCatching { app.getInputStream().read() }.getOrDefault(-1), "closed after the ack")
        }
        val e = waitForExchange("blocked flow") { it.error == BLOCKED_THIS_COMPUTER && done(it) }
        assertEquals(Kind.Tcp, e.kind)
        assertEquals(0, accepted.get(), "nothing reached the loopback server")
    }

    @Test
    fun aClosedPortIsUnreachable() {
        val closed = ServerSocket(0, 1, loopback).let { s -> s.localPort.also { s.close() } }
        val (_, ack) = open(router(), header(dst(closed)))
        assertEquals(RelayAck.Unreachable, ack)
    }

    @Test
    fun connectFailuresMapToAckCodes() {
        assertEquals(RelayAck.Refused, ackFor(UpstreamBlockedException()))
        assertEquals(RelayAck.Timeout, ackFor(SocketTimeoutException("connect timed out")))
        assertEquals(RelayAck.Unreachable, ackFor(ConnectException("Connection refused")))
        assertEquals(RelayAck.Unreachable, ackFor(NoRouteToHostException("No route to host")))
        assertEquals(RelayAck.Unreachable, ackFor(UnknownHostException("nope.invalid")))
        assertEquals(RelayAck.Other, ackFor(IOException("something else")))
    }

    @Test
    fun emulatorHostLoopbackIsReachableOnlyWithTheSetting() {
        val (port, accepted) = server(::echo)
        val on = router(policy = UpstreamPolicy.ThisComputer, serial = "emulator-5554", emulatorHostAccess = true)
        val (app, ack) = open(on, header(dst(port, ip = "10.0.2.2")))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2, 3), readAll(app, 3))
        assertEquals(1, accepted.get())

        val off = router(policy = UpstreamPolicy.ThisComputer, serial = "emulator-5554", emulatorHostAccess = false)
        assertEquals(RelayAck.Refused, open(off, header(dst(port, ip = "10.0.2.2"))).second)
        assertEquals(1, accepted.get(), "nothing more reached this computer")
    }

    @Test
    fun emulatorDnsAddressReachesOnlyTheResolversDnsPort() {
        // The resolver may be this computer (systemd-resolved, dnsmasq, a VPN client): 10.0.2.3 must not become a
        // way past the guard to its other services, with "Let emulator apps reach this computer" off.
        val (port, accepted) = server(::echo)
        val r = router(policy = UpstreamPolicy.ThisComputer, serial = "emulator-5554", emulatorHostAccess = false, resolver = { loopback })
        assertEquals(RelayAck.Refused, open(r, header(dst(port, ip = "10.0.2.3"))).second)
        Thread.sleep(100)
        assertEquals(0, accepted.get(), "nothing reached this computer")
    }

    @Test
    fun emulatorAddressesAreMappedOnlyForEmulators() {
        val resolver = InetAddress.getByName("192.0.2.53")
        val hostLoopback = InetAddress.getByName("10.0.2.2")
        val emulatorDns = InetAddress.getByName("10.0.2.3")
        val loop = InetAddress.getByName("127.0.0.1")
        assertEquals(EmulatorMapping.To(loop), emulatorMapping("emulator-5554", true, hostLoopback, 8080) { resolver })
        assertEquals(EmulatorMapping.Blocked, emulatorMapping("emulator-5554", false, hostLoopback, 8080) { resolver })
        // The emulator's DNS (port 53 only) always goes to this computer's resolver.
        assertEquals(EmulatorMapping.To(resolver), emulatorMapping("emulator-5554", false, emulatorDns, 53) { resolver })
        assertEquals(EmulatorMapping.To(resolver), emulatorMapping("emulator-5554", true, emulatorDns, 53) { resolver })
        // Any other port of it is refused, setting on or off: the resolver may be on this computer.
        assertEquals(EmulatorMapping.Blocked, emulatorMapping("emulator-5554", false, emulatorDns, 22) { resolver })
        assertEquals(EmulatorMapping.Blocked, emulatorMapping("emulator-5554", true, emulatorDns, 5037) { resolver })
        // A phone's 10.0.2.x is just an address on its network.
        assertEquals(EmulatorMapping.None, emulatorMapping("R5CX", true, hostLoopback, 8080) { resolver })
        assertEquals(EmulatorMapping.None, emulatorMapping("R5CX", true, emulatorDns, 53) { resolver })
        assertEquals(EmulatorMapping.None, emulatorMapping("emulator-5554", true, InetAddress.getByName("10.0.2.15"), 53) { resolver })
    }
}
