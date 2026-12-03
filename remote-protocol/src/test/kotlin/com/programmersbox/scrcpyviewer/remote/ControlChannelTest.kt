package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Timers run on a manual [TestCoroutineScheduler] while the readers block on real I/O threads. runTest is not used:
 * it would jump virtual time ahead while a reader thread is still handling a real ping.
 */
class ControlChannelTest {
    private val transport = InMemoryTransport()
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val clock = { scheduler.currentTime }

    @AfterTest fun tearDown() = scope.cancel()

    private class Pair2(val a: ControlChannel, val b: ControlChannel, val linkA: RemoteLink, val linkB: RemoteLink, val streamA: RemoteStream)

    private fun channels(): Pair2 = runBlocking {
        val epA = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val epB = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val linkA = epA.connect(epB.id)
        val linkB = epB.incoming().first()
        val streamA = linkA.openStream()
        val streamB = linkB.acceptStream()!!
        Pair2(
            ControlChannel(linkA, streamA, scope, clock = clock),
            ControlChannel(linkB, streamB, scope, clock = clock),
            linkA, linkB, streamA,
        )
    }

    /** Runs due timers, then waits (real time, up to 5 s) for [cond], running timers that real I/O resumed. */
    private fun settle(cond: () -> Boolean = { true }) {
        val end = System.currentTimeMillis() + 5_000
        scheduler.runCurrent()
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "condition not met at t=${scheduler.currentTime}" }
            Thread.sleep(5)
            scheduler.runCurrent()
        }
    }

    @Test fun pingsKeepLinkAlive() {
        val c = channels()
        settle()
        repeat(60) {
            scheduler.advanceTimeBy(1_000)
            val lastPing = scheduler.currentTime / 5_000 * 5_000
            settle { c.a.lastHeard.value >= lastPing && c.b.lastHeard.value >= lastPing }
        }
        assertTrue(c.a.alive.value)
        assertTrue(c.b.alive.value)
        runBlocking { assertNull(withTimeoutOrNull(200) { c.b.messages.first() }) }
    }

    @Test fun silentPeerIsDeadWithinTwoIntervals() {
        val c = channels()
        transport.cut(c.linkA.peer, c.linkB.peer)
        settle()
        repeat(9) {
            scheduler.advanceTimeBy(1_000)
            settle()
        }
        assertTrue(c.a.alive.value, "still alive at 9 s")
        scheduler.advanceTimeBy(1_001)
        settle { !c.a.alive.value }
        assertFalse(c.a.alive.value)
        assertEquals("heartbeat timeout", runBlocking { withTimeout(5_000) { c.linkA.awaitClosed() } })
    }

    @Test fun clockGoingBackDoesNotStopPings() {
        var offset = 0L
        val shifted = { scheduler.currentTime + offset }
        val c = runBlocking {
            val epA = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
            val epB = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
            val linkA = epA.connect(epB.id)
            val linkB = epB.incoming().first()
            val a = ControlChannel(linkA, linkA.openStream(), scope, clock = shifted)
            val b = ControlChannel(linkB, linkB.acceptStream()!!, scope, clock = shifted)
            a to b
        }
        settle()
        scheduler.advanceTimeBy(2_000)
        settle()
        offset = -3_600_000 // NTP pulls the clock back an hour
        val heard = mutableSetOf<Long>()
        repeat(30) {
            scheduler.advanceTimeBy(1_000)
            settle()
            Thread.sleep(20) // let the reader thread take any ping in flight
            settle()
            heard += c.second.lastHeard.value
        }
        assertTrue(heard.count { it < 0 } >= 4, "pings kept coming on the shifted clock: $heard")
        assertTrue(c.first.alive.value)
        assertTrue(c.second.alive.value)
    }

    @Test fun messageAfterCloseDoesNotCrashTheScope() {
        val errors = mutableListOf<Throwable>()
        val handled = CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(scheduler) + CoroutineExceptionHandler { _, e -> synchronized(errors) { errors += e } },
        )
        val feed = java.io.PipedOutputStream()
        val input = java.io.PipedInputStream(feed)
        // A stream whose close doesn't unblock the read, like a transport that delivers one last buffered line.
        val stream = object : RemoteStream {
            override val input = input
            override val output = java.io.ByteArrayOutputStream()
            override fun close() {}
        }
        val link = runBlocking {
            val epA = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
            val epB = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
            epA.connect(epB.id)
        }
        val ch = ControlChannel(link, stream, handled, clock = clock)
        settle()
        ch.close()
        feed.write("{\"type\":\"Busy\",\"computerName\":\"A\"}\n".toByteArray())
        feed.close()
        Thread.sleep(300)
        settle()
        handled.cancel()
        assertEquals(emptyList(), synchronized(errors) { errors.toList() })
    }

    @Test fun messagesArriveInOrder(): Unit = runBlocking {
        val c = channels()
        val sent = listOf(RemoteControl.Busy("A"), RemoteControl.SessionInfo("LTE", 1), RemoteControl.EndSession("owner"))
        sent.forEach { c.a.send(it) }
        assertEquals(sent, withTimeout(5_000) { c.b.messages.take(3).toList() })
    }

    @Test fun unknownMessageDoesNotKillLink(): Unit = runBlocking {
        val c = channels()
        writeJsonLine(c.streamA.output, "{\"type\":\"Teleport\"}")
        c.a.send(RemoteControl.Busy("A"))
        assertEquals(RemoteControl.Busy("A"), withTimeout(5_000) { c.b.messages.first() })
        assertTrue(c.b.alive.value)
    }

    @Test fun closeEndsBothSides(): Unit = runBlocking {
        val c = channels()
        c.a.close()
        assertEquals("closed by peer: closed", withTimeout(5_000) { c.linkB.awaitClosed() })
        withTimeout(5_000) { while (c.b.alive.value) kotlinx.coroutines.delay(5) }
        assertNull(withTimeout(5_000) { c.b.messages.toList() }.firstOrNull())
    }
}
