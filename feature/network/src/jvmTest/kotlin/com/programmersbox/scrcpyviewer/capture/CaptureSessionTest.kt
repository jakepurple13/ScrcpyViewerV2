package com.programmersbox.scrcpyviewer.capture

import kotlin.test.assertNotEquals
import com.programmersbox.scrcpyviewer.APP_VERSION
import kotlinx.coroutines.awaitCancellation
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeader
import com.programmersbox.scrcpyviewer.capture.protocol.Destination
import com.programmersbox.scrcpyviewer.capture.protocol.Proto
import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.RelayHeaderV3
import com.programmersbox.scrcpyviewer.capture.protocol.StatusReason
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.capture.protocol.readRelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.readControl
import com.programmersbox.scrcpyviewer.capture.protocol.write
import com.programmersbox.scrcpyviewer.capture.protocol.writeControl
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureSessionTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val scope = CoroutineScope(SupervisorJob())
    private val log = CommandLog()
    private val ca = CertAuthority(Files.createTempDirectory("session-ca"))
    private val exchanges = ConcurrentHashMap<Long, Exchange>()
    private val closers = CopyOnWriteArrayList<AutoCloseable>()

    /** Stands in for the companion's control socket behind `adb forward`. */
    private inner class FakeCompanion(
        /** Connections closed at once before one is served, like `adb forward` with no listener yet. */
        private val dropFirst: Int = 0,
        /** The reply to Start; null sends none. */
        private val onStart: (ControlMessage.Start) -> ControlMessage? =
            { ControlMessage.Status("Watching", it.packages, it.packages.associateWith { 0 }) },
        /** The companion's version in its Hello; the desktop's own by default. */
        private val version: String = APP_VERSION,
    ) {
        val server = ServerSocket(0, 5, loopback).also { closers += it }
        val received = CopyOnWriteArrayList<ControlMessage>()
        val connections = AtomicInteger()

        @Volatile
        var client: Socket? = null

        /** The relay token of the latest Start. */
        val token: String get() = received.filterIsInstance<ControlMessage.Start>().lastOrNull()?.token.orEmpty()

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    closers += s
                    if (connections.incrementAndGet() <= dropFirst) {
                        s.close()
                        continue
                    }
                    client = s
                    thread(isDaemon = true) { serve(s) }
                }
            }
        }

        private fun serve(s: Socket) {
            val input = s.getInputStream()
            while (true) {
                val m = runCatching { readControl(input) }.getOrNull() ?: break
                received += m
                val reply = when (m) {
                    is ControlMessage.Hello -> ControlMessage.Hello(version)
                    is ControlMessage.Start -> onStart(m)
                    is ControlMessage.Update -> ControlMessage.Status("Watching", m.packages, emptyMap())
                    ControlMessage.Stop -> ControlMessage.Status("Idle", emptyList(), emptyMap())
                    is ControlMessage.Heartbeat -> ControlMessage.Heartbeat(m.at)
                    else -> null
                }
                if (reply != null) send(reply)
            }
        }

        fun send(m: ControlMessage) = synchronized(this) { client?.getOutputStream()?.let { writeControl(it, m) } }
    }

    private fun session(
        companion: FakeCompanion,
        startAckMs: Long = 10_000,
        ca: () -> CertAuthority = { this.ca },
        adb: AdbClient = FakeAdb(log) { args ->
            if (args.contains("forward") && args.last().startsWith("localabstract:")) {
                ProcessResult(0, "${companion.server.localPort}\n", "")
            } else {
                null
            }
        },
        adbSetupMs: Long = 10_000,
        blockQuic: () -> Boolean = { true },
        ipv6Upstream: () -> Boolean = { false },
        debounceMs: Long = 500,
        refusalSink: (String) -> Unit = {},
    ): CaptureSession {
        val runner = FakeShell(log) { cmd ->
            when {
                cmd == "getprop ro.build.version.sdk" -> ok("34")
                cmd.startsWith("cmd package list packages -U") -> ok("package:com.android.chrome uid:10243")
                else -> null
            }
        }
        return CaptureSession(
            serial = "R5CX",
            adb = adb,
            setup = PhoneSetup(runner, "R5CX"),
            caProvider = ca,
            scope = scope,
            onExchange = { exchanges[it.id] = it },
            startAckMs = startAckMs,
            adbSetupMs = adbSetupMs,
            blockQuic = blockQuic,
            ipv6Upstream = ipv6Upstream,
            debounceMs = debounceMs,
            refusalSink = refusalSink,
            // The test origins listen on loopback.
            upstreamPolicy = UpstreamPolicy.AllowAll,
        ).also { closers += AutoCloseable { runBlocking { it.stop() } } }
    }

    @AfterTest
    fun tearDown() {
        closers.reversed().forEach { runCatching { it.close() } }
        scope.cancel()
    }

    private fun waitFor(what: String, timeoutMs: Long = 5_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > end) {
                val seen = exchanges.values.sortedBy { it.id }.joinToString("\n") { "#${it.id} ${it.url} timing=${it.timing} error=${it.error}" }
                throw AssertionError("timed out waiting for $what\nexchanges:\n$seen\n$log")
            }
            Thread.sleep(20)
        }
    }

    private fun CaptureSession.awaitState(match: (SessionState) -> Boolean): SessionState =
        runBlocking { withTimeout(5_000) { state.first(match) } }

    private fun indexOf(prefix: String): Int {
        val i = log.lines.indexOfFirst { it.startsWith(prefix) }
        assertTrue(i >= 0, "missing \"$prefix\" in\n$log")
        return i
    }

    @Test
    fun startRunsTheSetupInOrder() = runBlocking {
        val companion = FakeCompanion()
        val session = session(companion)
        session.start(setOf("com.android.chrome"), "Studio Mac", RootAccess.Su(SuStyle.DashC))
        session.awaitState { it is SessionState.Watching }

        val grant = indexOf("shell: appops set com.programmersbox.scrcpyviewer.capture ACTIVATE_VPN allow")
        val rootCa = indexOf("shell: su -c ")
        val reverse = indexOf("adb -s R5CX reverse tcp:8898 tcp:")
        val forward = indexOf("adb -s R5CX forward tcp:0 localabstract:scrcpyvwr_capture_control")
        val launch = indexOf("shell: am start -n com.programmersbox.scrcpyviewer.capture/.StartActivity")
        assertTrue(grant < rootCa && rootCa < reverse && reverse < forward && forward < launch, log.toString())
        // The CA goes where the companion's "Save certificate" reads it.
        indexOf("adb -s R5CX push ")
        assertTrue(log.lines.any { it.endsWith(" /sdcard/Android/data/com.programmersbox.scrcpyviewer.capture/files/scrcpy-vwr-ca.crt") })

        val start = companion.received.filterIsInstance<ControlMessage.Start>().single()
        assertEquals(listOf("com.android.chrome"), start.packages)
        assertEquals("Studio Mac", start.computerName)
        assertEquals(SessionState.Watching(setOf("com.android.chrome")), session.state.value)
        assertEquals(listOf("com.android.chrome"), session.packageUids.value[10243])
    }

    @Test
    fun startCarriesBlockQuicAndIpv6UpstreamFromTheirSources() = runBlocking {
        var quic = false
        var v6 = true
        var v6Reads = 0
        val companion = FakeCompanion()
        val session = session(companion, blockQuic = { quic }, ipv6Upstream = { v6Reads++; v6 })
        session.start(emptySet(), "Mac", RootAccess.None)
        session.awaitState { it is SessionState.Watching }
        val first = companion.received.filterIsInstance<ControlMessage.Start>().last()
        assertEquals(false, first.blockQuic)
        assertEquals(true, first.ipv6Upstream)
        assertEquals(1, v6Reads, "read once per Start")
        quic = true
        v6 = false
        session.start(emptySet(), "Mac", RootAccess.None)
        session.awaitState { it is SessionState.Watching }
        val second = companion.received.filterIsInstance<ControlMessage.Start>().last()
        assertEquals(true, second.blockQuic)
        assertEquals(false, second.ipv6Upstream)
    }

    @Test
    fun noRootSkipsTheRootCa() = runBlocking {
        val session = session(FakeCompanion())
        session.start(setOf("com.android.chrome"), "Mac")
        session.awaitState { it is SessionState.Watching }
        assertTrue(log.lines.none { it.startsWith("shell: su ") || "cacerts" in it }, log.toString())
    }

    @Test
    fun controlConnectRetriesUntilTheCompanionListens() = runBlocking {
        val companion = FakeCompanion(dropFirst = 2)
        val session = session(companion)
        session.start(setOf("com.android.chrome"), "Mac")
        session.awaitState { it is SessionState.Watching }
        assertEquals(3, companion.connections.get())
    }

    @Test
    fun heartbeatsFlowEverySecond() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        waitFor("two heartbeats", 3_500) { companion.received.count { it is ControlMessage.Heartbeat } >= 2 }
    }

    @Test
    fun quickPackageChangesSendOneUpdate() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("a"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        session.setPackages(setOf("a", "b"))
        Thread.sleep(100)
        session.setPackages(setOf("b"))
        Thread.sleep(100)
        session.setPackages(setOf("b", "c"))
        waitFor("an update") { companion.received.any { it is ControlMessage.Update } }
        Thread.sleep(800)
        val updates = companion.received.filterIsInstance<ControlMessage.Update>()
        assertEquals(listOf(ControlMessage.Update(listOf("b", "c"))), updates)
        session.awaitState { it == SessionState.Watching(setOf("b", "c")) }
    }

    @Test
    fun stopSendsStopAndUndoesTheSetup() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac", RootAccess.AdbRoot) }
        session.awaitState { it is SessionState.Watching }
        val controlPort = companion.server.localPort
        runBlocking { session.stop() }
        waitFor("Stop") { ControlMessage.Stop in companion.received }
        assertEquals(SessionState.Off(), session.state.value)
        indexOf("adb -s R5CX reverse --remove tcp:8898")
        assertTrue(log.lines.any { it.startsWith("adb -s R5CX forward --remove tcp:") }, log.toString())
        assertTrue(log.lines.any { it.startsWith("shell: ") && "umount /system/etc/security/cacerts" in it }, log.toString())
        assertTrue(controlPort > 0)
    }

    @Test
    fun noConsentFails() {
        val companion = FakeCompanion(onStart = { ControlMessage.Status("NoConsent", it.packages, emptyMap()) })
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        val failed = session.awaitState { it is SessionState.Failed }
        assertIs<SessionState.Failed>(failed)
        assertTrue("VPN" in failed.message, failed.message)
        waitFor("reverse removed") { log.lines.any { it.startsWith("adb -s R5CX reverse --remove tcp:8898") } }
    }

    @Test
    fun aHungTunnelSaysTheCaptureAppStopped() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        companion.send(
            ControlMessage.Status("Error", listOf("com.android.chrome"), emptyMap(), reason = StatusReason.TUNNEL_STOP_TIMEOUT),
        )
        val failed = assertIs<SessionState.Failed>(session.awaitState { it is SessionState.Failed })
        assertTrue(failed.message.startsWith("The capture app stopped"), failed.message)
    }

    @Test
    fun aTunnelThatWouldNotStartSaysSo() {
        val companion = FakeCompanion(onStart = {
            ControlMessage.Status("Error", it.packages, emptyMap(), reason = StatusReason.TUNNEL_START_TIMEOUT)
        })
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        val failed = assertIs<SessionState.Failed>(session.awaitState { it is SessionState.Failed })
        assertEquals(CaptureSession.TUNNEL_START_TIMEOUT, failed.message)
        assertTrue("didn't start" in failed.message, failed.message)
    }

    @Test
    fun idleWhileWatchingEndsTheSession() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        companion.send(ControlMessage.Status("Idle", emptyList(), emptyMap()))
        assertEquals(SessionState.Off("The phone stopped capture"), session.awaitState { it is SessionState.Off })
        waitFor("reverse removed") { log.lines.any { it.startsWith("adb -s R5CX reverse --remove tcp:8898") } }
    }

    @Test
    fun idleBeforeTheStartIsAnsweredIsIgnored() {
        // A companion reports Idle right after Hello; that may arrive after Start went out.
        val companion = FakeCompanion(onStart = { null })
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        companion.send(ControlMessage.Status("Idle", emptyList(), emptyMap()))
        companion.send(ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap()))
        assertEquals(SessionState.Watching(setOf("com.android.chrome")), session.awaitState { it !is SessionState.Starting })
    }

    @Test
    fun noWatchingStatusInTimeFails() {
        val companion = FakeCompanion(onStart = { null })
        val session = session(companion, startAckMs = 300)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        assertEquals(SessionState.Failed("The capture app didn't respond"), session.awaitState { it is SessionState.Failed })
        waitFor("Stop sent") { ControlMessage.Stop in companion.received }
        waitFor("reverse removed") { log.lines.any { it.startsWith("adb -s R5CX reverse --remove tcp:8898") } }
    }

    @Test
    fun startWithNoAppsWatchesNothing() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(emptySet(), "Mac") }
        assertEquals(SessionState.Watching(emptySet()), session.awaitState { it is SessionState.Watching })
    }

    @Test
    fun stoppedOnPhoneEndsTheSession() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        companion.send(ControlMessage.StoppedOnPhone)
        session.awaitState { it == SessionState.StoppedOnPhone }
        waitFor("reverse removed") { log.lines.any { it.startsWith("adb -s R5CX reverse --remove tcp:8898") } }
    }

    @Test
    fun relayHandsConnectionsToTheProxy() {
        val origin = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) {
            val s = origin.accept()
            closers += s
            val input = s.getInputStream().bufferedReader()
            while (input.readLine().isNotEmpty()) Unit
            s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi".toByteArray())
        }
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        // Watching means the companion read Start, so its token is known here.
        session.awaitState { it is SessionState.Watching }
        val port = assertNotNull(session.relayPort)
        val app = Socket(loopback, port).also { closers += it }
        RelayHeader(uid = 10243, connId = 7, localPort = 40000, token = companion.token).write(app.getOutputStream())
        app.getOutputStream().write("GET http://127.0.0.1:${origin.localPort}/x HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
        waitFor("finished exchange") { exchanges.values.any { it.status == 200 && it.timing.totalMs != null } }
        assertEquals(10243, exchanges.values.single().uid)
        assertEquals(0, session.refused.value)
    }

    @Test
    fun exchangeIdsStayUniqueAcrossRuns() {
        val origin = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) {
            while (!origin.isClosed) {
                val s = runCatching { origin.accept() }.getOrNull() ?: break
                closers += s
                thread(isDaemon = true) {
                    val input = s.getInputStream().bufferedReader()
                    while (input.readLine().isNotEmpty()) Unit
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi".toByteArray())
                }
            }
        }
        val companion = FakeCompanion()
        val session = session(companion)
        repeat(2) { run ->
            runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
            session.awaitState { it is SessionState.Watching }
            val app = Socket(loopback, session.relayPort!!).also { closers += it }
            RelayHeader(uid = 10243, connId = run.toLong(), localPort = 40000, token = companion.token).write(app.getOutputStream())
            app.getOutputStream().write("GET http://127.0.0.1:${origin.localPort}/r$run HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            waitFor("exchange of run $run") { exchanges.values.any { it.url.endsWith("/r$run") && it.status == 200 } }
            runBlocking { session.stop() }
        }
        assertEquals(2, exchanges.size, "one id per exchange: ${exchanges.values.map { it.id to it.url }}")
    }

    @Test
    fun lostControlConnectionInterruptsOpenExchanges() {
        val origin = ServerSocket(0, 5, loopback).also { closers += it }
        thread(isDaemon = true) { origin.accept().also { closers += it }.getInputStream().read() } // never answers
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        val app = Socket(loopback, session.relayPort!!).also { closers += it }
        RelayHeader(uid = 10243, connId = 1, localPort = 40000, token = companion.token).write(app.getOutputStream())
        app.getOutputStream().write("GET http://127.0.0.1:${origin.localPort}/slow HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
        // Connected to the origin and waiting for its answer: the case this test is about.
        waitFor("exchange connected to the origin") { exchanges.values.any { it.timing.connectMs != null } }

        companion.client!!.close() // the phone went away
        val off = session.awaitState { it is SessionState.Off }
        assertIs<SessionState.Off>(off)
        assertNotNull(off.reason)
        waitFor("interrupted exchange") { exchanges.values.any { it.error == "Interrupted" } }
    }
    /** Sends a GET through the relay with [header]; true when the relay closed the connection without an answer. */
    private fun relayDrops(port: Int, header: RelayHeader): Boolean {
        val app = Socket(loopback, port).also { closers += it }
        app.soTimeout = 5_000
        header.write(app.getOutputStream())
        runCatching { app.getOutputStream().write("GET http://127.0.0.1:9/x HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray()) }
        return runCatching { app.getInputStream().read() }.getOrDefault(-1) == -1
    }

    @Test
    fun startSendsAFreshRelayTokenEachRun() {
        val companion = FakeCompanion()
        val session = session(companion)
        val tokens = (1..2).map {
            runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
            session.awaitState { it is SessionState.Watching }
            companion.token
        }
        assertTrue(tokens.all { it.length == 32 }, tokens.toString())
        assertNotEquals(tokens[0], tokens[1])
    }

    @Test
    fun relayConnectionsWithoutTheRunsTokenAreDropped() {
        // Any app on the phone can reach the desktop's relay port (adb reverse listens on the phone's loopback).
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        val port = session.relayPort!!
        assertTrue(relayDrops(port, RelayHeader(uid = 10243, connId = 1, localPort = 40000, token = "0".repeat(32))))
        assertTrue(relayDrops(port, RelayHeader(uid = 10243, connId = 2, localPort = 40000, token = "")))
        Thread.sleep(200)
        assertTrue(exchanges.isEmpty(), exchanges.values.toString())
        waitFor("refused counted") { session.refused.value == 2 }
    }

    @Test
    fun relayConnectionsOfUnwatchedAppsAreDropped() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertTrue(relayDrops(session.relayPort!!, RelayHeader(uid = 10999, connId = 1, localPort = 40000, token = companion.token)))
        Thread.sleep(200)
        assertTrue(exchanges.isEmpty(), exchanges.values.toString())
        waitFor("refused counted") { session.refused.value == 1 }
    }

    @Test
    fun relayConnectionsOfAnUnknownAppAreDroppedEvenWithTheToken() {
        // -1: the phone found no owner under its VPN, so the app isn't one the user picked.
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertTrue(relayDrops(session.relayPort!!, RelayHeader(uid = -1, connId = 1, localPort = 40000, token = companion.token)))
        Thread.sleep(200)
        assertTrue(exchanges.isEmpty(), "never reaches the proxy: ${exchanges.values}")
        waitFor("refused counted") { session.refused.value == 1 }
        assertNull(session.companionMismatch.value)
    }

    @Test
    fun anOldRelayVersionDoesNotFlagTheCompanion() {
        // Any app on the phone can reach the relay and write a version byte: only the companion's Hello (over the
        // adb-only control socket) may raise "Update the companion".
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertNull(session.companionMismatch.value)
        val app = Socket(loopback, session.relayPort!!).also { closers += it }
        app.soTimeout = 5_000
        // Buffered, so the header leaves in one write: the relay closes right after the version byte, and a later
        // write of its own would hit a broken pipe.
        java.io.DataOutputStream(java.io.BufferedOutputStream(app.getOutputStream())).apply {
            write("SVR1".toByteArray(Charsets.US_ASCII))
            writeByte(1) // a companion from before the relay token
            writeInt(10243)
            writeLong(1)
            writeInt(40000)
            flush()
        }
        assertEquals(-1, runCatching { app.getInputStream().read() }.getOrDefault(-1), "closed")
        Thread.sleep(200)
        assertNull(session.companionMismatch.value, "an unauthenticated header can't raise the banner")
        assertTrue(exchanges.isEmpty())
        assertEquals(0, session.refused.value, "an old companion isn't another app")
    }

    @Test
    fun aCompanionOfAnotherVersionAsksToUpdate() {
        val session = session(FakeCompanion(version = "0.0.1"))
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertEquals(CompanionMismatch.Older, session.companionMismatch.value)
    }

    @Test
    fun aNewerCompanionSaysSoInsteadOfAskingToUpdateIt() {
        val session = session(FakeCompanion(version = "999.0.0"))
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertEquals(CompanionMismatch.Newer, session.companionMismatch.value)
    }

    @Test
    fun aCompanionOfThisVersionDoesNot() {
        val session = session(FakeCompanion())
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        assertNull(session.companionMismatch.value)
    }

    @Test
    fun refusalLogsCoalesceToOnePerSecondPerReasonButCountExactly() {
        var now = 0L
        val logged = mutableListOf<String>()
        val log = RefusalLog(clock = { now }, sink = { logged += it })
        repeat(50) { log.refused("unwatched uid 10243") }
        log.refused("a wrong relay token")
        assertEquals(listOf("unwatched uid 10243", "a wrong relay token"), logged, "one line per reason within the second")
        now = 999
        log.refused("unwatched uid 10243")
        assertEquals(2, logged.size)
        now = 1_000
        log.refused("unwatched uid 10243")
        assertEquals("unwatched uid 10243 (and 50 more since the last line)", logged.last())
        now = 2_500
        log.refused("unwatched uid 10243")
        assertEquals("unwatched uid 10243", logged.last(), "nothing held back this time")
    }

    @Test
    fun refusalLogEvictsTheEldestAndKeepsHeldCounts() {
        val now = 0L
        val logged = mutableListOf<String>()
        val log = RefusalLog(clock = { now }, maxReasons = 2, sink = { logged += it })
        log.refused("a")
        repeat(3) { log.refused("a") }
        log.refused("b")
        log.refused("b")
        log.refused("c") // evicts "a", the eldest, logging what it held back
        assertEquals(listOf("a", "b", "a (and 3 more since the last line)", "c"), logged)
        log.refused("b")
        assertEquals(4, logged.size, "b is still coalesced: eviction took only the eldest")
        log.flush()
        assertEquals("b (and 2 more since the last line)", logged.last(), "the run's end logs what was held back")
        assertEquals(5, logged.size)
    }

    @Test
    fun cyclingRelayVersionBytesStaysCoalesced() {
        val lines = CopyOnWriteArrayList<String>()
        val session = session(FakeCompanion(), refusalSink = { lines += it })
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        for (version in 4..60) {
            val app = Socket(loopback, session.relayPort!!).also { closers += it }
            app.soTimeout = 5_000
            java.io.DataOutputStream(app.getOutputStream()).apply {
                write("SVR1".toByteArray(Charsets.US_ASCII))
                writeByte(version)
                flush()
            }
            runCatching { app.getInputStream().read() }
        }
        Thread.sleep(200)
        val versionLines = lines.filter { it.startsWith(CaptureSession.UNSUPPORTED_RELAY_REFUSAL) }
        assertEquals(1, versionLines.size, lines.toString())
        assertTrue(lines.none { "version 4" in it || "version 60" in it }, "no line per version byte: $lines")
    }

    @Test
    fun aRefusalFloodCountsEveryConnection() {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        repeat(20) { assertTrue(relayDrops(session.relayPort!!, RelayHeader(uid = -1, connId = it.toLong(), localPort = 40000, token = companion.token))) }
        waitFor("every refusal counted") { session.refused.value == 20 }
    }

    @Test
    fun companionMismatchComparesReleases() {
        assertEquals(CompanionMismatch.Newer, companionMismatch("1.30.0", "1.29.4"))
        assertEquals(CompanionMismatch.Older, companionMismatch("1.29.0", "1.29.4"))
        assertNull(companionMismatch("1.29.4", "1.29.4"))
        // A version we can't read or order gets the neutral "reinstall to match", not a guess.
        assertEquals(CompanionMismatch.Unknown, companionMismatch("dev", "1.29.4"))
        assertEquals(CompanionMismatch.Unknown, companionMismatch("1.29.4", "dev"))
        assertEquals(CompanionMismatch.Unknown, companionMismatch("01.29.4", "1.29.4"))
    }

    @Test
    fun pickedAppNotInstalledFailsAtOnce() {
        val companion = FakeCompanion(onStart = { ControlMessage.Status("NotInstalled", it.packages, emptyMap()) })
        val session = session(companion)
        val began = System.currentTimeMillis()
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        val failed = session.awaitState { it is SessionState.Failed }
        assertEquals(SessionState.Failed(CaptureSession.NOT_INSTALLED), failed)
        assertTrue(System.currentTimeMillis() - began < 5_000)
    }

    @Test
    fun aHungAdbReverseFailsTheStart() {
        val companion = FakeCompanion()
        val hung = object : AdbClient(adbPath = { error("no adb") }) {
            override suspend fun exec(vararg args: String): ProcessResult {
                log.lines += "adb " + args.joinToString(" ")
                if ("reverse" in args && "--remove" !in args) awaitCancellation()
                return ProcessResult(0, "", "")
            }
        }
        val session = session(companion, adb = hung, adbSetupMs = 300)
        runBlocking { withTimeout(5_000) { session.start(setOf("com.android.chrome"), "Mac") } }
        val failed = assertIs<SessionState.Failed>(session.state.value)
        assertTrue("reverse" in failed.message, failed.message)
    }

    @Test
    fun aCaThatCantLoadFailsTheStartInsteadOfThrowing() {
        val session = session(FakeCompanion(), ca = { throw java.io.IOException("corrupt ca.p12") })
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        val failed = assertIs<SessionState.Failed>(session.state.value)
        assertTrue("corrupt" in failed.message, failed.message)
    }

    // ---- relay header v3 (full tunnel) ----

    private fun v3Header(token: String, uid: Int, port: Int, reason: UidReason = UidReason.Resolved) = RelayHeaderV3(
        uid = uid, connId = 1, token = token, proto = Proto.TCP,
        src = java.net.InetSocketAddress(InetAddress.getByName("198.18.0.1"), 40000),
        dst = Destination(loopback, null, port), reason = reason,
    )

    /** An echo server on loopback; counts its connections. */
    private fun echoServer(): Pair<Int, AtomicInteger> {
        val server = ServerSocket(0, 5, loopback).also { closers += it }
        val accepted = AtomicInteger()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                accepted.incrementAndGet()
                closers += s
                thread(isDaemon = true) { runCatching { s.getInputStream().copyTo(s.getOutputStream(), 1) } }
            }
        }
        return server.localPort to accepted
    }

    /** Sends [header] to the relay; returns the app socket and the ack, or null when closed without one. */
    private fun relayV3(port: Int, header: RelayHeaderV3): Pair<Socket, RelayAck?> {
        val app = Socket(loopback, port).also { closers += it }
        app.soTimeout = 5_000
        header.write(app.getOutputStream())
        return app to runCatching { readRelayAck(app.getInputStream()) }.getOrNull()
    }

    private fun watching(): Pair<FakeCompanion, CaptureSession> {
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        return companion to session
    }

    @Test
    fun v3FlowOfAWatchedAppIsRelayed() {
        val (echo, accepted) = echoServer()
        val (companion, session) = watching()
        val (app, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10243, echo))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(byteArrayOf(1, 2, 3))
        assertEquals(1, app.getInputStream().read())
        app.close()
        waitFor("raw flow") { exchanges.values.any { it.kind == Kind.Tcp && it.timing.totalMs != null } }
        assertEquals(1, accepted.get())
        assertEquals(0, session.refused.value)
    }

    @Test
    fun v3WithAWrongTokenIsRefusedBeforeAnythingElse() {
        val (echo, accepted) = echoServer()
        val (_, session) = watching()
        for (token in listOf("0".repeat(32), "")) {
            val (app, ack) = relayV3(session.relayPort!!, v3Header(token, 10243, echo))
            assertEquals(RelayAck.Refused, ack)
            assertEquals(-1, runCatching { app.getInputStream().read() }.getOrDefault(-1), "closed after the ack")
        }
        Thread.sleep(200)
        assertEquals(0, accepted.get(), "no upstream connection for a wrong token")
        assertTrue(exchanges.isEmpty(), exchanges.values.toString())
        waitFor("refused counted") { session.refused.value == 2 }
    }

    @Test
    fun v3UnknownUidIsKeptWithItsReason() {
        // Inside the tunnel -1 is still one of the watched apps (nothing else reaches it): keep it, tagged.
        val (echo, _) = echoServer()
        val (companion, session) = watching()
        val (app, ack) = relayV3(session.relayPort!!, v3Header(companion.token, -1, echo, UidReason.UnconnectedUdp))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(byteArrayOf(5))
        assertEquals(5, app.getInputStream().read())
        app.close()
        waitFor("kept flow") { exchanges.values.any { it.uid == -1 && it.timing.totalMs != null } }
        assertEquals(UidReason.UnconnectedUdp, exchanges.values.single().uidReason)
        assertEquals(0, session.refused.value)
    }

    @Test
    fun v3FlowOfAnUnwatchedAppIsRefusedInPickedMode() {
        val (echo, accepted) = echoServer()
        val (companion, session) = watching()
        val (_, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10999, echo))
        assertEquals(RelayAck.Refused, ack)
        Thread.sleep(200)
        assertEquals(0, accepted.get())
        assertTrue(exchanges.isEmpty())
        waitFor("refused counted") { session.refused.value == 1 }
    }

    // ---- All apps mode (task 10) ----

    @Test
    fun allModeStartsInAllAndAcceptsAnyUidOnlyOnTheTunnel() {
        val (echo, accepted) = echoServer()
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac", RootAccess.None, CaptureMode.All) }
        session.awaitState { it is SessionState.Watching }
        assertEquals(CaptureMode.All, companion.received.filterIsInstance<ControlMessage.Start>().single().mode)
        // v3: an app nobody picked is served, since every app is watched.
        val (app, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10999, echo))
        assertEquals(RelayAck.Ok, ack)
        app.close()
        waitFor("upstream connection") { accepted.get() == 1 }
        // v2 (proxy relay) keeps phase 1's rules.
        assertTrue(relayDrops(session.relayPort!!, RelayHeader(uid = 10999, connId = 2, localPort = 40000, token = companion.token)))
        waitFor("refused counted") { session.refused.value == 1 }
    }

    @Test
    fun quickModeChangesReestablishOnce() {
        val (echo, _) = echoServer()
        val companion = FakeCompanion()
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        val token = companion.token
        session.setMode(CaptureMode.All)
        Thread.sleep(100)
        session.setMode(CaptureMode.Picked)
        Thread.sleep(100)
        session.setMode(CaptureMode.All)
        waitFor("a second start") { companion.received.filterIsInstance<ControlMessage.Start>().size == 2 }
        Thread.sleep(800)
        val starts = companion.received.filterIsInstance<ControlMessage.Start>()
        assertEquals(listOf(CaptureMode.Picked, CaptureMode.All), starts.map { it.mode })
        assertEquals(token, starts.last().token, "the same run keeps its token")
        assertEquals(listOf("com.android.chrome"), starts.last().packages)
        val (_, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10999, echo))
        assertEquals(RelayAck.Ok, ack, "the desktop follows the new mode")
        // Back to picked apps: one more start; the same mode again sends nothing.
        session.setMode(CaptureMode.Picked)
        waitFor("a third start") { companion.received.filterIsInstance<ControlMessage.Start>().size == 3 }
        session.setMode(CaptureMode.Picked)
        Thread.sleep(800)
        assertEquals(3, companion.received.filterIsInstance<ControlMessage.Start>().size)
        val (_, refused) = relayV3(session.relayPort!!, v3Header(companion.token, 10999, echo))
        assertEquals(RelayAck.Refused, refused)
    }

    @Test
    fun statusTellsWhetherTheTunnelIsAvailable() {
        val (companion, session) = watching()
        assertTrue(session.tunnelAvailable.value)
        companion.send(ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap(), tunnelAvailable = false))
        waitFor("tunnel unavailable") { !session.tunnelAvailable.value }
    }

    @Test
    fun statusCarriesThePrivateDnsMode() {
        val (companion, session) = watching()
        companion.send(ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap(), privateDns = "strict:dns.google"))
        waitFor("strict private dns") { session.privateDns.value == "strict:dns.google" }
        companion.send(ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap(), privateDns = "automatic"))
        waitFor("automatic private dns") { session.privateDns.value == "automatic" }
    }

    @Test
    fun aModeSwitchDuringSetupWaitsForTheFirstStart() {
        val companion = FakeCompanion()
        lateinit var session: CaptureSession
        // The switch lands after the control socket is up but before setup sends its Start; its debounce fires at once.
        session = session(companion, debounceMs = 0, blockQuic = {
            session.setMode(CaptureMode.All)
            Thread.sleep(300)
            false
        })
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        Thread.sleep(300)
        val starts = companion.received.filterIsInstance<ControlMessage.Start>()
        assertEquals(1, starts.size, "one Start: $starts")
        assertEquals(CaptureMode.All, starts.single().mode)
        assertEquals(false, starts.single().blockQuic, "the Start carries this run's settings")
    }

    @Test
    fun anAllAppsStartOnAPhoneWithoutTheTunnelFallsBackToPickedApps() {
        val companion = FakeCompanion(onStart = { s ->
            if (s.mode == CaptureMode.All) {
                ControlMessage.Status("Error", s.packages, emptyMap(), tunnelAvailable = false)
            } else {
                ControlMessage.Status("Watching", s.packages, emptyMap(), tunnelAvailable = false)
            }
        })
        val session = session(companion)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac", RootAccess.None, CaptureMode.All) }
        session.awaitState { it is SessionState.Watching }
        assertFalse(session.tunnelAvailable.value)
        val starts = companion.received.filterIsInstance<ControlMessage.Start>()
        assertEquals(listOf(CaptureMode.All, CaptureMode.Picked), starts.map { it.mode })
        assertEquals(listOf("com.android.chrome"), starts.last().packages)
        assertEquals(starts.first().token, starts.last().token, "the same run keeps its token")
    }

    @Test
    fun aFastPickedAllPickedSwitchKeepsFlowsOfTheAllWindowAnyApp() {
        val (echo, _) = echoServer()
        val startsSeen = AtomicInteger()
        // The phone answers only the first Start by itself; the test plays its later statuses.
        val companion = FakeCompanion(onStart = { s ->
            if (startsSeen.incrementAndGet() == 1) ControlMessage.Status("Watching", s.packages, emptyMap(), mode = s.mode) else null
        })
        val session = session(companion, debounceMs = 50)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac") }
        session.awaitState { it is SessionState.Watching }
        fun starts() = companion.received.filterIsInstance<ControlMessage.Start>()
        fun status(mode: CaptureMode) = ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap(), mode = mode)
        fun flowIsAnyApp(): Boolean {
            val before = exchanges.size
            val (app, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10243, echo))
            assertEquals(RelayAck.Ok, ack)
            app.getOutputStream().write(byteArrayOf(1))
            assertEquals(1, app.getInputStream().read())
            app.close()
            waitFor("flow recorded") { exchanges.size > before }
            return exchanges.values.maxBy { it.id }.anyApp
        }

        session.setMode(CaptureMode.All)
        waitFor("the All start") { starts().size == 2 }
        // A Picked status the phone sent before it applied the All Start.
        companion.send(status(CaptureMode.Picked))
        session.setMode(CaptureMode.Picked)
        waitFor("the Picked start") { starts().size == 3 }
        Thread.sleep(200)
        assertTrue(flowIsAnyApp(), "the phone may still tunnel every app")

        companion.send(status(CaptureMode.All))
        Thread.sleep(200)
        assertTrue(flowIsAnyApp(), "the phone applied the All Start, not yet the Picked one")

        companion.send(status(CaptureMode.Picked))
        Thread.sleep(200)
        assertFalse(flowIsAnyApp(), "the phone applied the Picked Start")
    }

    @Test
    fun repeatedStaleAllStatusesKeepTheSecondAllWindowAnyApp() {
        val (echo, _) = echoServer()
        val startsSeen = AtomicInteger()
        val companion = FakeCompanion(onStart = { s ->
            if (startsSeen.incrementAndGet() == 1) {
                ControlMessage.Status("Watching", s.packages, emptyMap(), mode = s.mode, seq = s.seq)
            } else {
                null
            }
        })
        val session = session(companion, debounceMs = 50)
        runBlocking { session.start(setOf("com.android.chrome"), "Mac", RootAccess.None, CaptureMode.All) }
        session.awaitState { it is SessionState.Watching }
        fun starts() = companion.received.filterIsInstance<ControlMessage.Start>()
        fun status(mode: CaptureMode, seq: Long?) =
            ControlMessage.Status("Watching", listOf("com.android.chrome"), emptyMap(), mode = mode, seq = seq)
        fun flowIsAnyApp(): Boolean {
            val before = exchanges.size
            val (app, ack) = relayV3(session.relayPort!!, v3Header(companion.token, 10243, echo))
            assertEquals(RelayAck.Ok, ack)
            app.getOutputStream().write(byteArrayOf(1))
            assertEquals(1, app.getInputStream().read())
            app.close()
            waitFor("flow recorded") { exchanges.size > before }
            return exchanges.values.maxBy { it.id }.anyApp
        }

        val all1 = starts().single().seq
        assertNotNull(all1)
        session.setMode(CaptureMode.Picked)
        waitFor("Picked#1") { starts().size == 2 }
        session.setMode(CaptureMode.All)
        waitFor("All#2") { starts().size == 3 }
        // Count updates from All#1's window.
        companion.send(status(CaptureMode.All, all1))
        companion.send(status(CaptureMode.All, all1))
        session.setMode(CaptureMode.Picked)
        waitFor("Picked#2") { starts().size == 4 }
        val (_, picked1, all2, picked2) = starts().map { it.seq!! }
        assertTrue(all1 < picked1 && picked1 < all2 && all2 < picked2, "increasing seqs: ${starts().map { it.seq }}")
        companion.send(status(CaptureMode.Picked, picked1))
        Thread.sleep(200)
        assertTrue(flowIsAnyApp(), "All#2 is not applied yet")
        companion.send(status(CaptureMode.All, all2))
        Thread.sleep(200)
        assertTrue(flowIsAnyApp(), "All#2 applied, Picked#2 not yet")
        companion.send(status(CaptureMode.Picked, picked2))
        Thread.sleep(200)
        assertFalse(flowIsAnyApp(), "Picked#2 applied")
    }

    @Test
    fun aNewRunWithinTheWatchdogIsNotConfirmedByTheLastRunsSeq() {
        val (echo, _) = echoServer()
        val startsSeen = AtomicInteger()
        // The phone answers the first Start of each run (Start #1 and #4) with its seq; the test plays the rest.
        val companion = FakeCompanion(onStart = { s ->
            if (startsSeen.incrementAndGet() in setOf(1, 4)) {
                ControlMessage.Status("Watching", s.packages, emptyMap(), mode = s.mode, seq = s.seq)
            } else {
                null
            }
        })
        fun starts() = companion.received.filterIsInstance<ControlMessage.Start>()

        // Run 1 is an earlier desktop launch. The fake plays a phone that still watches under run 1's seq afterwards,
        // as one does for up to 5 s when the run ends without Stop.
        val first = session(companion, debounceMs = 50)
        runBlocking { first.start(setOf("com.android.chrome"), "Mac") }
        first.awaitState { it is SessionState.Watching }
        first.setMode(CaptureMode.All)
        waitFor("run 1's All") { starts().size == 2 }
        first.setMode(CaptureMode.Picked)
        waitFor("run 1's Picked") { starts().size == 3 }
        val oldSeq = starts().last().seq!!
        runBlocking { first.stop() }
        first.awaitState { it is SessionState.Off }

        // Run 2, a new desktop launch, within the watchdog.
        val second = session(companion, debounceMs = 50)
        runBlocking { second.start(setOf("com.android.chrome"), "Mac") }
        second.awaitState { it is SessionState.Watching }
        val runTwo = starts().drop(3)
        assertTrue(runTwo.all { it.seq!! > oldSeq }, "run 2's seqs ${runTwo.map { it.seq }} stay above run 1's $oldSeq")
        second.setMode(CaptureMode.All)
        waitFor("run 2's All") { starts().size == 5 }
        second.setMode(CaptureMode.Picked)
        waitFor("run 2's Picked") { starts().size == 6 }
        // A count change from the old run's Picked window: it must not confirm run 2's Picked.
        companion.send(ControlMessage.Status("Watching", listOf("com.android.chrome"), mapOf("com.android.chrome" to 1), mode = CaptureMode.Picked, seq = oldSeq))
        Thread.sleep(200)
        val before = exchanges.size
        val (app, ack) = relayV3(second.relayPort!!, v3Header(companion.token, 10243, echo))
        assertEquals(RelayAck.Ok, ack)
        app.getOutputStream().write(byteArrayOf(1))
        assertEquals(1, app.getInputStream().read())
        app.close()
        waitFor("flow recorded") { exchanges.size > before }
        assertTrue(exchanges.values.maxBy { it.id }.anyApp, "run 2's All may still be in effect on the phone")
    }
}
