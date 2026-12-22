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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UdpRelayTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val latest = ConcurrentHashMap<Long, Exchange>()
    private val scope = CoroutineScope(Job())
    private val closers = CopyOnWriteArrayList<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        closers.reversed().forEach { runCatching { it.close() } }
        scope.cancel()
    }

    // ---- helpers ----

    private fun proxy(policy: UpstreamPolicy, shaper: Shaper = Shaper()) = CaptureProxy(
        ca = CertAuthority(Files.createTempDirectory("udp-ca")),
        scope = scope,
        onExchange = { latest[it.id] = it },
        upstreamPolicy = policy,
        shaper = shaper,
    ).also { p -> closers += AutoCloseable { p.close() } }

    private fun router(
        policy: UpstreamPolicy = UpstreamPolicy.AllowAll,
        serial: String = "R5CX",
        limits: UdpLimits = UdpLimits(),
        resolver: () -> InetAddress? = ::computerResolver,
        lookup: (String) -> Array<InetAddress> = InetAddress::getAllByName,
        names: NameMap = NameMap(),
        shaper: Shaper = Shaper(),
    ): FlowRouter {
        val p = proxy(policy, shaper)
        return FlowRouter(
            p, serial = serial, resolver = resolver, names = names,
            udp = UdpRelay(p, serial, emulatorHostAccess = false, resolver = resolver, names = names, limits = limits, lookup = lookup),
        )
    }

    private fun header(proto: Proto = Proto.UDP, dst: Destination? = Destination(InetAddress.getByName("0.0.0.0"), null, 0)) =
        RelayHeaderV3(
            uid = 10243, connId = 1, token = "t", proto = proto,
            src = InetSocketAddress(InetAddress.getByName("198.18.0.1"), 40000), dst = dst, reason = UidReason.UnconnectedUdp,
        )

    private class App(val socket: Socket, val ack: RelayAck) {
        val input = BufferedInputStream(socket.getInputStream())
        fun send(dst: Destination, data: ByteArray) {
            writeUdpFrame(socket.getOutputStream(), UdpFrame(dst, data))
            socket.getOutputStream().flush()
        }

        fun receive(): UdpFrame? = parseUdpFrame(input)
    }

    /** [headerTimeoutMs]: the read timeout the session left on the socket while it read the header (0: none). */
    private fun open(router: FlowRouter, header: RelayHeaderV3 = header(), headerTimeoutMs: Int = 0): App {
        val relay = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) {
            val s = relay.accept()
            closers += s
            s.soTimeout = headerTimeoutMs
            router.route(header, s)
        }
        val app = Socket(loopback, relay.localPort).also { closers += it }
        app.soTimeout = 5_000
        return App(app, readRelayAck(app.getInputStream()))
    }

    /** A UDP server on loopback answering each datagram with [answer] (null: no answer); counts datagrams. */
    private fun udpServer(answer: (ByteArray) -> ByteArray? = { it }): Pair<Int, AtomicInteger> {
        val s = DatagramSocket(0, loopback).also { closers += it }
        val got = AtomicInteger()
        thread(isDaemon = true) {
            val buf = ByteArray(65535)
            while (!s.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                runCatching { s.receive(p) }.getOrNull() ?: break
                got.incrementAndGet()
                val reply = answer(p.data.copyOf(p.length)) ?: continue
                runCatching { s.send(DatagramPacket(reply, reply.size, p.socketAddress)) }
            }
        }
        return s.localPort to got
    }

    private fun dst(port: Int, ip: String = "127.0.0.1") = Destination(InetAddress.getByName(ip), null, port)

    private fun waitForExchange(what: String, check: (Exchange) -> Boolean): Exchange {
        val end = System.currentTimeMillis() + 5_000
        while (latest.values.none(check)) {
            if (System.currentTimeMillis() > end) error("Timed out waiting for $what; exchanges: ${latest.values}")
            Thread.sleep(10)
        }
        return latest.values.first(check)
    }

    private fun done(e: Exchange) = e.timing.totalMs != null

    // ---- tests ----

    @Test
    fun echoRoundTripsThroughTheRouter() {
        val (port, got) = udpServer()
        val app = open(router())
        assertEquals(RelayAck.Ok, app.ack, "UDP has no connect: Ok once accepted")
        app.send(dst(port), "ping-1".toByteArray())
        app.send(dst(port), "ping-2".toByteArray())
        val r1 = app.receive()!!
        val r2 = app.receive()!!
        assertEquals(dst(port), r1.dst, "framed with the destination as the app saw it")
        assertContentEquals("ping-1".toByteArray(), r1.data)
        assertContentEquals("ping-2".toByteArray(), r2.data)
        assertEquals(2, got.get())
        app.socket.close()

        val e = waitForExchange("udp flow") { it.kind == Kind.Udp && done(it) }
        assertEquals("udp://127.0.0.1:$port", e.url)
        assertEquals(10243, e.uid)
        assertEquals(UidReason.UnconnectedUdp, e.uidReason)
        assertEquals(UdpStats(packetsUp = 2, packetsDown = 2, dropped = 0), e.udp)
        assertEquals(12L, e.bytesUp)
        assertEquals(12L, e.bytesDown)
        assertContentEquals("ping-1ping-2".toByteArray(), e.requestBody!!.bytes)
        assertContentEquals("ping-1ping-2".toByteArray(), e.responseBody!!.bytes)
        assertNull(e.error)
    }

    @Test
    fun aSilentAppKeepsItsStreamPastTheHeaderTimeout() {
        // The session reads the header with a timeout (10 s; 300 ms here). A server-push flow: the app sends once,
        // then only receives. Its stream must stay open after the header timeout, so later replies still arrive.
        val s = DatagramSocket(0, loopback).also { closers += it }
        thread(isDaemon = true) {
            val p = DatagramPacket(ByteArray(2048), 2048)
            runCatching { s.receive(p) }.getOrNull() ?: return@thread
            val from = p.socketAddress
            for (i in 1..3) {
                val reply = "push-$i".toByteArray()
                runCatching { s.send(DatagramPacket(reply, reply.size, from)) }
                Thread.sleep(500)
            }
        }
        val app = open(router(), headerTimeoutMs = 300)
        assertEquals(RelayAck.Ok, app.ack)
        app.send(dst(s.localPort), "subscribe".toByteArray())
        for (i in 1..3) {
            val r = assertNotNull(app.receive(), "push $i arrives (${i * 500 - 500} ms after the app went silent)")
            assertContentEquals("push-$i".toByteArray(), r.data)
        }
    }

    @Test
    fun aQuickReplyIsReportedWhileTheFlowIsStillOpen() {
        // The reply comes well within the report interval of the request: it must still show without waiting for the
        // destination to close (60 s idle).
        val (port, _) = udpServer()
        val app = open(router())
        app.send(dst(port), "ping".toByteArray())
        assertContentEquals("ping".toByteArray(), app.receive()!!.data)
        val e = waitForExchange("the reply's counts") { it.kind == Kind.Udp && it.udp?.packetsDown == 1L }
        assertEquals(UdpStats(packetsUp = 1, packetsDown = 1, dropped = 0), e.udp)
        assertEquals(null, e.timing.totalMs, "still open")
        app.socket.close()
    }

    @Test
    fun aNameDestinationIsResolvedOnceAndRepliesCarryTheName() {
        val (port, _) = udpServer()
        val lookups = AtomicInteger()
        val app = open(router(lookup = { lookups.incrementAndGet(); arrayOf(loopback) }))
        val d = Destination(null, "echo.test", port)
        app.send(d, "a".toByteArray())
        assertEquals(d, app.receive()!!.dst)
        app.send(d, "b".toByteArray())
        assertEquals(d, app.receive()!!.dst)
        assertEquals(1, lookups.get())
        app.socket.close()
        val e = waitForExchange("named udp") { it.kind == Kind.Udp && done(it) }
        assertEquals("echo.test", e.host)
    }

    @Test
    fun theGuardDropsDatagramsToThisComputer() {
        val (port, got) = udpServer()
        val app = open(router(policy = UpstreamPolicy.ThisComputer))
        assertEquals(RelayAck.Ok, app.ack)
        app.send(dst(port), "secret".toByteArray())
        app.send(dst(port), "again".toByteArray())
        val blocked = waitForExchange("blocked udp") { it.kind == Kind.Udp && it.error == BLOCKED_THIS_COMPUTER }
        assertEquals("udp://127.0.0.1:$port", blocked.url)
        app.socket.close()
        val e = waitForExchange("blocked udp done") { it.kind == Kind.Udp && done(it) }
        assertEquals(2L, e.udp!!.dropped)
        assertEquals(0L, e.udp!!.packetsUp)
        Thread.sleep(100)
        assertEquals(0, got.get(), "nothing reached this computer")
    }

    @Test
    fun anIdleDestinationClosesAndAReturnOpensAFreshOne() {
        val (port, _) = udpServer()
        val app = open(router(limits = UdpLimits(idleMs = 300)))
        app.send(dst(port), "x".toByteArray())
        app.receive()
        val first = waitForExchange("idle close") { it.kind == Kind.Udp && done(it) }
        assertNull(first.error)
        app.send(dst(port), "y".toByteArray())
        assertContentEquals("y".toByteArray(), app.receive()!!.data, "the stream stays open")
        assertEquals(2, latest.values.count { it.kind == Kind.Udp })
    }

    @Test
    fun destinationsPerStreamAreCapped() {
        val servers = List(3) { udpServer().first }
        val app = open(router(limits = UdpLimits(maxDestinations = 2)))
        for (p in servers) {
            app.send(dst(p), "hi".toByteArray())
            app.receive()
        }
        val evicted = waitForExchange("evicted") { it.kind == Kind.Udp && done(it) }
        assertEquals("udp://127.0.0.1:${servers[0]}", evicted.url, "the least recently used destination goes")
        assertEquals(UDP_TOO_MANY, evicted.error)
        assertEquals(1, latest.values.count { it.kind == Kind.Udp && done(it) })
    }

    @Test
    fun channelsPerDeviceAreCapped() {
        val (p1, _) = udpServer()
        val (p2, _) = udpServer()
        val r = router(limits = UdpLimits(maxChannels = 1))
        val a = open(r)
        a.send(dst(p1), "a".toByteArray())
        a.receive()
        val b = open(r)
        b.send(dst(p2), "b".toByteArray())
        b.receive()
        val evicted = waitForExchange("evicted across streams") { it.kind == Kind.Udp && done(it) }
        assertEquals("udp://127.0.0.1:$p1", evicted.url)
    }

    @Test
    @com.programmersbox.scrcpyviewer.Flaky(
        reason = "On macOS CI the read that should time out ended another way (a frame, the relay closing the socket, or " +
            "another exception): run 51073563342 on PR #215. The assertion now says which, to find the cause. " +
            "Not seen again in 39 CI runs to 2026-12-22, nor in 300 local runs of its body.",
        retries = 1,
    )
    fun repliesTooBigForHevAreDropped() {
        val (port, _) = udpServer { ByteArray(1800) }
        val app = open(router())
        app.send(dst(port), "big?".toByteArray())
        app.socket.soTimeout = 500
        val read = runCatching { app.receive() }
        assertTrue(read.exceptionOrNull() is SocketTimeoutException, "expected no reply until the timeout, got $read")
        app.socket.close()
        val e = waitForExchange("dropped reply") { it.kind == Kind.Udp && done(it) }
        assertEquals(1L, e.udp!!.dropped)
    }

    @Test
    fun quicIsRecordedAsUdpWithANote() {
        val (port, _) = udpServer { null }
        val app = open(router())
        // Long header (0xC3), version 1, then junk.
        app.send(dst(port), byteArrayOf(0xC3.toByte(), 0, 0, 0, 1, 8, 1, 2, 3, 4, 5, 6, 7, 8))
        val e = waitForExchange("quic") { it.kind == Kind.Udp && it.note == "QUIC" }
        assertEquals("udp://127.0.0.1:$port", e.url)
    }

    @Test
    fun aMalformedFrameClosesTheStream() {
        val app = open(router())
        app.socket.getOutputStream().write(byteArrayOf(0, 1, 2, 9, 9, 9))
        app.socket.getOutputStream().flush()
        assertEquals(-1, runCatching { app.input.read() }.getOrDefault(-1))
    }

    @Test
    fun dnsIsDecodedRecordedAndFedToTheNameMap() {
        // A resolver answering the captured example.com reply with the query's id.
        val (port, _) = udpServer { q -> DnsFixtures.exampleA.copyOf().also { it[0] = q[0]; it[1] = q[1] } }
        val names = NameMap()
        val dns = Destination(loopback, null, 53)
        val p = proxy(UpstreamPolicy.AllowAll)
        // Port 53 is what makes it DNS; the test resolver listens elsewhere, so map the shown destination to it.
        val udp = UdpRelay(p, "R5CX", false, { null }, names, lookup = InetAddress::getAllByName, redirect = { InetSocketAddress(loopback, port) })
        val app = open(FlowRouter(p, "R5CX", names = names, udp = udp))
        app.send(dns, DnsFixtures.exampleAQuery)
        val reply = app.receive()!!
        assertEquals(dns, reply.dst)
        val e = waitForExchange("dns") { it.kind == Kind.Dns && done(it) }
        assertEquals("example.com", e.host)
        val info = assertNotNull(e.dns)
        assertEquals(DnsQuestion("example.com", 1), info.question)
        assertEquals(0, info.rcode)
        assertEquals(listOf("172.66.147.243", "104.20.23.154"), info.answers.map { it.data })
        assertNotNull(e.timing.ttfbMs)
        assertEquals("example.com", names.nameFor(InetAddress.getByName("104.20.23.154")))
        assertTrue(latest.values.none { it.kind == Kind.Udp }, "DNS is not also shown as raw UDP")
    }

    @Test
    fun aTcpFlowWithoutANameIsLabeledFromDns() {
        val server = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) { runCatching { server.accept().use { it.getInputStream().read() } } }
        val names = NameMap()
        names.record(listOf(DnsRecord("api.test", 1, 300, loopback, null, null)))
        val app = open(router(names = names), header(Proto.TCP, dst(server.localPort)))
        assertEquals(RelayAck.Ok, app.ack)
        app.socket.close()
        val e = waitForExchange("labeled tcp") { it.kind == Kind.Tcp && done(it) }
        assertEquals("api.test", e.host)
        assertEquals("tcp://api.test:${server.localPort}", e.url)
    }

    private fun localDnsAnswers(serial: String, server: String) {
        val r = router(serial = serial, resolver = { null }, lookup = { name ->
            assertEquals("example.com", name)
            arrayOf(InetAddress.getByName("192.0.2.7"), InetAddress.getByName("2001:db8::7"))
        })
        val app = open(r)
        val dns = dst(53, ip = server)
        app.send(dns, DnsFixtures.exampleAQuery)
        val a = app.receive()!!
        assertEquals(dns, a.dst)
        val m = decodeDns(a.data)!!
        assertEquals(0x1a2b, m.id)
        assertEquals(listOf("192.0.2.7"), m.answers.map { it.data })

        val aaaa = DnsFixtures.exampleAQuery.copyOf().also { it[it.size - 3] = 28 }
        app.send(dns, aaaa)
        assertEquals(listOf("2001:db8::7"), decodeDns(app.receive()!!.data)!!.answers.map { it.data })

        val txt = DnsFixtures.exampleAQuery.copyOf().also { it[it.size - 3] = 16 }
        app.send(dns, txt)
        assertEquals(2, decodeDns(app.receive()!!.data)!!.rcode, "SERVFAIL for other types")

        val e = waitForExchange("local dns") { it.kind == Kind.Dns && done(it) && it.dns?.question?.type == 1 }
        assertEquals(listOf("192.0.2.7"), e.dns!!.answers.map { it.data })
        assertEquals(DNS_ANSWERED_HERE, e.note)
    }

    @Test
    fun withoutAResolverFileEmulatorDnsIsAnsweredByTheJvmResolver() = localDnsAnswers("emulator-5554", "10.0.2.3")

    @Test
    fun withoutAResolverFileTheTunnelsDnsIsAnsweredByTheJvmResolver() = localDnsAnswers("R5CX", "198.18.0.2")

    @Test
    fun theTunnelsDnsAddressIsOnlyPort53() {
        val resolver = InetAddress.getByName("192.0.2.53")
        val tunDns = InetAddress.getByName("198.18.0.2")
        assertEquals(EmulatorMapping.To(resolver), specialMapping("R5CX", false, tunDns, 53) { resolver })
        assertEquals(EmulatorMapping.Blocked, specialMapping("R5CX", false, tunDns, 853) { resolver })
        assertEquals(EmulatorMapping.NoResolver, specialMapping("R5CX", false, tunDns, 53) { null })
        assertEquals(EmulatorMapping.None, specialMapping("R5CX", false, InetAddress.getByName("198.18.0.3"), 53) { resolver })
    }

    @Test
    fun lossAndOfflineDropDatagrams() {
        val (port, got) = udpServer()
        val shaper = Shaper(random = { 0.0 })
        val app = open(router(shaper = shaper))
        app.send(dst(port), "one".toByteArray())
        assertContentEquals("one".toByteArray(), app.receive()!!.data)
        shaper.condition = NetworkCondition(ConditionPreset.Custom, lossPercent = 50)
        app.send(dst(port), "lost".toByteArray())
        Thread.sleep(300)
        assertEquals(1, got.get(), "the lost datagram never left")
        shaper.condition = NetworkCondition.of(ConditionPreset.Offline)
        app.send(dst(port), "offline".toByteArray())
        Thread.sleep(300)
        assertEquals(1, got.get())
        shaper.condition = NetworkCondition.Normal
        app.send(dst(port), "back".toByteArray())
        assertContentEquals("back".toByteArray(), app.receive()!!.data)
    }

    @Test
    fun aBurstOfDatagramsWaitsTogether() {
        val (port, got) = udpServer()
        val shaper = Shaper().apply { condition = NetworkCondition.custom(400, 20000, 20000, 0) }
        val app = open(router(shaper = shaper))
        val start = System.nanoTime()
        repeat(10) { app.send(dst(port), "b$it".toByteArray()) }
        repeat(10) { assertNotNull(app.receive()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        // 200 ms up and 200 ms down each; one after another would be 4 s.
        assertTrue(ms < 2_000, "10 datagrams took $ms ms")
        assertEquals(10, got.get())
    }
}
