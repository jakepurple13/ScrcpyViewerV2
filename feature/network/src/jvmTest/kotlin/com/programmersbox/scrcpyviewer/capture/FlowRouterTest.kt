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

    private fun proxy(policy: UpstreamPolicy = UpstreamPolicy.AllowAll, shaper: Shaper = Shaper()) = CaptureProxy(
        ca = proxyCa,
        scope = scope,
        onExchange = { latest[it.id] = it },
        upstreamTrust = trustFor(originCa.caCert),
        timeouts = ProxyTimeouts(connectMs = 2_000, handshakeMs = 2_000, keepAliveIdleMs = 2_000),
        upstreamPolicy = policy,
        shaper = shaper,
    )

    private fun router(
        policy: UpstreamPolicy = UpstreamPolicy.AllowAll,
        serial: String = "R5CX",
        emulatorHostAccess: Boolean = false,
        resolver: () -> InetAddress? = ::computerResolver,
        shaper: Shaper = Shaper(),
    ) = FlowRouter(proxy(policy, shaper), serial = serial, emulatorHostAccess = emulatorHostAccess, resolver = resolver)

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
    fun anOpenRawFlowReportsItsBytesAsTheyGo() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port)))
        assertEquals(RelayAck.Ok, ack)
        val chunk = ByteArray(40) { (it + 1).toByte() }
        app.getOutputStream().write(chunk)
        assertContentEquals(chunk, readAll(app, chunk.size))
        Thread.sleep(LiveBytesMs + 200L)
        app.getOutputStream().write(chunk)
        assertContentEquals(chunk, readAll(app, chunk.size))
        val e = waitForExchange("open raw flow with counts") { it.kind == Kind.Tcp && it.bytesUp >= 40 && it.bytesDown >= 40 }
        assertNull(e.timing.totalMs, "reported while the flow is still open")
        app.close()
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
        val connect = byteArrayOf(0x10, 0x0d, 0, 4, 'M'.code.toByte(), 'Q'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 5, 2, 0, 60, 0, 0, 0)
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
    fun dnsOverTlsIsPassedThroughUntouched() {
        // Strict Private DNS: netd checks the provider's certificate against the system store, so ours would fail it.
        val server = originCa.serverContext("localhost").serverSocketFactory.createServerSocket(0, 5, loopback)
        closers += server
        thread(isDaemon = true) {
            val s = server.accept()
            closers += s
            runCatching { echo(s) }
        }
        val router = FlowRouter(proxy(), serial = "R5CX", blindPorts = setOf(server.localPort))
        val (app, ack) = open(router, header(dst(server.localPort, name = "dns.google"), uid = -1, reason = UidReason.SystemDns))
        assertEquals(RelayAck.Ok, ack)
        // Trusts the origin's CA only: an intercepted handshake would fail.
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustFor(originCa.caCert)), null) }
        val tls = ctx.socketFactory.createSocket(app, "localhost", server.localPort, true) as SSLSocket
        tls.sslParameters = tls.sslParameters.apply { serverNames = listOf(SNIHostName("localhost")) }
        tls.startHandshake()
        closers += tls
        tls.outputStream.write(byteArrayOf(0, 2, 7, 7))
        val back = ByteArray(4)
        java.io.DataInputStream(tls.inputStream).readFully(back)
        assertContentEquals(byteArrayOf(0, 2, 7, 7), back)
        tls.close()
        val e = waitForExchange("dot flow") { done(it) }
        assertEquals(Kind.Encrypted, e.kind)
        assertNull(e.error, "passed through, not rejected")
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

    // ---- MQTT ----

    /** Reads one whole MQTT packet (fixed header included); null at end of stream. */
    private fun readMqtt(input: java.io.InputStream): ByteArray? {
        val first = input.read()
        if (first < 0) return null
        val out = ByteArrayOutputStream()
        out.write(first)
        var len = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            len = len or ((b and 0x7f) shl shift)
            shift += 7
            if (b and 0x80 == 0) break
        }
        val body = ByteArray(len)
        java.io.DataInputStream(input).readFully(body)
        out.write(body)
        return out.toByteArray()
    }

    private fun varintSize(p: ByteArray): Int {
        var n = 1
        while (p[n].toInt() and 0x80 != 0) n++
        return n
    }

    /**
     * A tiny MQTT 3.1.1 broker for one client: CONNACK to CONNECT, SUBACK (granting what was asked), PUBLISH echoed
     * back (with a PUBACK first for QoS 1), PINGRESP; ends on DISCONNECT. Everything it reads goes to [received].
     */
    private fun broker(s: Socket, received: ByteArrayOutputStream) {
        val input = BufferedInputStream(s.getInputStream())
        val out = s.getOutputStream()
        while (true) {
            val p = readMqtt(input) ?: break
            synchronized(received) { received.write(p) }
            val body = p.copyOfRange(1 + varintSize(p), p.size)
            when ((p[0].toInt() and 0xff) ushr 4) {
                1 -> out.write(Mq.bytes(0x20, 2, 0, 0))
                3 -> {
                    val qos = (p[0].toInt() shr 1) and 3
                    if (qos == 1) {
                        val topicLen = ((body[0].toInt() and 0xff) shl 8) or (body[1].toInt() and 0xff)
                        out.write(Mq.packet(0x40, body.copyOfRange(2 + topicLen, 4 + topicLen)))
                    }
                    out.write(p)
                }
                8 -> {
                    var i = 2
                    val codes = ByteArrayOutputStream()
                    while (i < body.size) {
                        val n = ((body[i].toInt() and 0xff) shl 8) or (body[i + 1].toInt() and 0xff)
                        i += 2 + n
                        codes.write(body[i].toInt() and 3)
                        i++
                    }
                    out.write(Mq.packet(0x90, body.copyOfRange(0, 2) + codes.toByteArray()))
                }
                12 -> out.write(Mq.bytes(0xD0, 0))
                14 -> break
            }
            out.flush()
        }
    }

    /** The client side of a short MQTT session over [input]/[output]; returns every byte the client sent. */
    private fun mqttSession(input: java.io.InputStream, output: java.io.OutputStream): ByteArray {
        val sent = ByteArrayOutputStream()
        fun send(b: ByteArray) {
            sent.write(b)
            output.write(b)
            output.flush()
        }
        fun expect(type: Int): ByteArray {
            val p = assertNotNull(readMqtt(input))
            assertEquals(type, (p[0].toInt() and 0xff) ushr 4)
            return p
        }
        send(Mq.connect(level = 4, clientId = "phone-1", username = "alice", password = "s3cret"))
        expect(2)
        send(Mq.packet(0x82, Mq.u16(1) + Mq.str("sensors/#") + Mq.bytes(1)))
        expect(9)
        val publish = Mq.publish("sensors/temp", "21.5".toByteArray(), qos = 1, retain = true, packetId = 5)
        send(publish)
        expect(4)
        assertContentEquals(publish, expect(3))
        send(Mq.bytes(0xC0, 0))
        expect(13)
        send(Mq.bytes(0xE0, 0))
        return sent.toByteArray()
    }

    private fun assertMqttSession(e: Exchange) {
        val types = e.mqtt.map { (if (it.outgoing) ">" else "<") + it.type.name }
        assertEquals(
            listOf(">Connect", "<Connack", ">Subscribe", "<Suback", ">Publish", "<Puback", "<Publish", ">Pingreq", "<Pingresp", ">Disconnect"),
            types,
        )
        val connect = e.mqtt.first().connect!!
        assertEquals("phone-1", connect.clientId)
        assertEquals("alice", connect.username)
        assertEquals("•••", connect.password)
        assertEquals(60, connect.keepAlive)
        assertTrue(e.mqtt.none { it.toString().contains("s3cret") })
        val pub = e.mqtt.first { it.type == MqttType.Publish && it.outgoing }
        assertEquals("sensors/temp", pub.topic)
        assertEquals(1, pub.qos)
        assertEquals(true, pub.retain)
        assertEquals(5, pub.packetId)
        assertEquals("21.5", String(pub.payload!!.bytes))
        assertEquals(listOf(1), e.mqtt.first { it.type == MqttType.Suback }.reasonCodes)
        assertEquals(e.mqtt.sumOf { it.heldBytes }, e.mqttBytes)
        assertNull(e.note)
    }

    @Test
    fun mqttIsRelayedByteForByteAndDecoded() {
        val received = ByteArrayOutputStream()
        val (port, _) = server { broker(it, received) }
        val (app, ack) = open(router(), header(dst(port, name = "broker.test")))
        assertEquals(RelayAck.Ok, ack)
        val sent = mqttSession(app.getInputStream(), app.getOutputStream())
        val e = waitForExchange("mqtt session") { it.kind == Kind.Mqtt && done(it) }
        assertEquals("mqtt://broker.test:$port", e.url)
        assertEquals("MQTT", e.method)
        assertMqttSession(e)
        assertContentEquals(sent, synchronized(received) { received.toByteArray() }, "the broker got the app's bytes unchanged")
        assertEquals(sent.size.toLong(), e.bytesUp)
        assertTrue(e.bytesDown > 0)
        app.close()
    }

    @Test
    fun mqttOverTlsWithAlpnMqttIsDecoded() {
        val server = originCa.serverContext("localhost").serverSocketFactory.createServerSocket(0, 5, loopback) as javax.net.ssl.SSLServerSocket
        server.sslParameters = server.sslParameters.apply { applicationProtocols = arrayOf("mqtt") }
        closers += server
        val received = ByteArrayOutputStream()
        thread(isDaemon = true) {
            val s = server.accept() as SSLSocket
            closers += s
            runCatching { broker(s, received) }
            runCatching { s.close() }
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
        val sent = mqttSession(tls.inputStream, tls.outputStream)
        val e = waitForExchange("mqtts session") { it.kind == Kind.Mqtt && done(it) }
        assertEquals("mqtts://localhost:${server.localPort}", e.url)
        assertMqttSession(e)
        assertContentEquals(sent, synchronized(received) { received.toByteArray() })
    }

    @Test
    fun aBrokenMqttStreamIsStillRelayedWithOneNote() {
        val (port, _) = server(::echo)
        val (app, ack) = open(router(), header(dst(port, name = "broker.test")))
        assertEquals(RelayAck.Ok, ack)
        val connect = Mq.connect(level = 4)
        val junk = Mq.bytes(0x00, 0x00, 0x30, 0xFF, 0xFF, 0xFF, 0xFF, 0x01)
        app.getOutputStream().write(connect + junk)
        assertContentEquals(connect + junk, readAll(app, connect.size + junk.size))
        app.close()
        val e = waitForExchange("broken mqtt") { it.kind == Kind.Mqtt && done(it) }
        assertEquals(MqttType.Connect, e.mqtt.first().type)
        val note = assertNotNull(e.note)
        assertTrue(note.startsWith("MQTT decoding stopped"), note)
    }

    /** One websocket frame carrying [payload] with [opcode] (FIN set unless [fin] is false). */
    private fun wsFrame(opcode: Int, payload: ByteArray, masked: Boolean, fin: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((if (fin) 0x80 else 0) or opcode)
        val m = if (masked) 0x80 else 0
        if (payload.size < 126) {
            out.write(m or payload.size)
        } else {
            out.write(m or 126)
            out.write(payload.size shr 8)
            out.write(payload.size and 0xff)
        }
        if (masked) {
            val mask = byteArrayOf(7, 1, 3, 9)
            out.write(mask)
            payload.forEachIndexed { i, b -> out.write(b.toInt() xor mask[i % 4].toInt()) }
        } else {
            out.write(payload)
        }
        return out.toByteArray()
    }

    /** Reads one websocket frame's payload, unmasked; null at end of stream. */
    private fun readWsPayload(input: java.io.InputStream): ByteArray? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        var len = b1 and 0x7f
        if (len == 126) len = (input.read() shl 8) or input.read()
        val mask = if (b1 and 0x80 != 0) input.readNBytes(4) else null
        val payload = input.readNBytes(len)
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        return payload
    }

    /** The payloads of the frames [next] reads, as one byte stream (an MQTT packet may span frames). */
    private class WsPayloadStream(private val next: () -> ByteArray?) : java.io.InputStream() {
        private var cur = ByteArray(0)
        private var pos = 0
        override fun read(): Int {
            while (pos >= cur.size) {
                cur = next() ?: return -1
                pos = 0
            }
            return cur[pos++].toInt() and 0xff
        }
    }

    @Test
    fun mqttOverWebsocketShowsMessagesAndPackets() {
        val (port, _) = server { s ->
            val input = BufferedInputStream(s.getInputStream())
            assertNotNull(readHead(input))
            val out = s.getOutputStream()
            out.write(
                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: x\r\nSec-WebSocket-Protocol: mqtt\r\n\r\n").toByteArray(),
            )
            out.flush()
            val packets = WsPayloadStream { readWsPayload(input) }
            while (true) {
                val p = readMqtt(packets) ?: break
                when ((p[0].toInt() and 0xff) ushr 4) {
                    1 -> out.write(wsFrame(2, Mq.bytes(0x20, 3, 0, 0, 0), masked = false))
                    3 -> out.write(wsFrame(2, p, masked = false))
                    14 -> break
                }
                out.flush()
            }
        }
        val (app, ack) = open(router(), header(dst(port, name = "broker.test")))
        assertEquals(RelayAck.Ok, ack)
        val out = app.getOutputStream()
        out.write(
            ("GET /mqtt HTTP/1.1\r\nHost: broker.test\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: x\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Protocol: mqtt\r\n\r\n").toByteArray(),
        )
        out.flush()
        val input = BufferedInputStream(app.getInputStream())
        assertTrue(assertNotNull(readHead(input)).startLine.startsWith("HTTP/1.1 101"))
        // The CONNECT spans two frames (one fragmented message); the PUBLISH comes whole.
        val connect = Mq.connect(level = 5, clientId = "ws-1")
        out.write(wsFrame(2, connect.copyOfRange(0, 5), masked = true, fin = false))
        out.write(wsFrame(0, connect.copyOfRange(5, connect.size), masked = true))
        out.flush()
        assertContentEquals(Mq.bytes(0x20, 3, 0, 0, 0), readWsPayload(input))
        val publish = Mq.publish("ws/topic", "over websocket".toByteArray(), v5 = true)
        out.write(wsFrame(2, publish, masked = true))
        out.flush()
        assertContentEquals(publish, readWsPayload(input))
        out.write(wsFrame(2, Mq.bytes(0xE0, 0), masked = true))
        out.flush()

        val e = waitForExchange("mqtt over websocket") { it.kind == Kind.WebSocket && it.mqtt.size == 5 }
        assertEquals(
            listOf(MqttType.Connect, MqttType.Connack, MqttType.Publish, MqttType.Publish, MqttType.Disconnect),
            e.mqtt.map { it.type },
        )
        assertEquals(listOf(true, false, true, false, true), e.mqtt.map { it.outgoing })
        assertEquals("ws-1", e.mqtt[0].connect!!.clientId)
        assertEquals(0, e.mqtt[1].reasonCode, "the server direction is decoded as MQTT 5")
        assertEquals("ws/topic", e.mqtt[2].topic)
        assertEquals("over websocket", String(e.mqtt[3].payload!!.bytes))
        assertTrue(e.wsMessages.size >= 4, "the websocket messages are kept too: ${e.wsMessages.size}")
        app.close()
    }

    // ---- network conditions ----

    @Test
    fun latencyIsAddedToTcpAndRecorded() {
        val (port, _) = server(::echo)
        val shaper = Shaper().apply { condition = NetworkCondition(ConditionPreset.Custom, latencyMs = 300) }
        val start = System.nanoTime()
        val (app, ack) = open(router(shaper = shaper), header(dst(port)))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(ByteArray(10) { 1 })
        readAll(app, 10)
        assertTrue((System.nanoTime() - start) / 1_000_000 >= 300, "the connect waited the latency")
        app.close()
        val e = waitForExchange("shaped raw flow") { it.kind == Kind.Tcp && done(it) }
        // The connect's 300 ms counts too, beside the two half-latency waits for the first data each way.
        assertTrue((e.timing.addedMs ?: 0) >= 550, "addedMs ${e.timing.addedMs}")
    }

    @Test
    fun normalLeavesAddedMsNull() {
        val (port, _) = server(::echo)
        val (app, _) = open(router(), header(dst(port)))
        app.getOutputStream().write(ByteArray(10) { 1 })
        readAll(app, 10)
        app.close()
        assertNull(waitForExchange("raw flow") { it.kind == Kind.Tcp && done(it) }.timing.addedMs)
    }

    @Test
    fun offlineRefusesNewFlowsAsUnreachable() {
        val (port, accepted) = server(::echo)
        val shaper = Shaper().apply { condition = NetworkCondition.of(ConditionPreset.Offline) }
        val r = router(shaper = shaper)
        assertEquals(RelayAck.Unreachable, open(r, header(dst(port))).second)
        assertEquals(0, accepted.get(), "nothing reached the server")
        shaper.condition = NetworkCondition.Normal
        assertEquals(RelayAck.Ok, open(r, header(dst(port))).second)
    }

    @Test
    fun offlineClosesAnOpenFlow() {
        val (port, _) = server(::echo)
        val shaper = Shaper()
        val (app, ack) = open(router(shaper = shaper), header(dst(port)))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(ByteArray(4) { 1 })
        readAll(app, 4)
        shaper.condition = NetworkCondition.of(ConditionPreset.Offline)
        app.soTimeout = 2_000
        assertEquals(-1, runCatching { app.getInputStream().read() }.getOrDefault(-1), "the app's connection ends")
    }
}
