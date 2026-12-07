package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.ALPN_REMOTE
import com.programmersbox.scrcpyviewer.remote.ControlChannel
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.Edition
import com.programmersbox.scrcpyviewer.remote.InMemoryTransport
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.REMOTE_PROTOCOL_VERSION
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.RemoteControl
import com.programmersbox.scrcpyviewer.remote.RemoteEndpoint
import com.programmersbox.scrcpyviewer.remote.RemoteLink
import com.programmersbox.scrcpyviewer.remote.RemoteTransport
import com.programmersbox.scrcpyviewer.remote.relayOf
import com.programmersbox.scrcpyviewer.remote.SecretIdentity
import com.programmersbox.scrcpyviewer.remote.openControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Real time on InMemoryTransport; a loopback echo server stands in for adbd. */
class RemoteAccessCoreTest {
    private val transport = InMemoryTransport()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir: File = createTempDirectory("remote-core").toFile()
    private val linked = LinkedComputers(dir)
    private val hello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 9")
    private val adbd = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private var adbdUp = true

    init {
        thread(isDaemon = true) {
            while (!adbd.isClosed) {
                val s = runCatching { adbd.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { s.getInputStream().copyTo(s.getOutputStream()) }; s.close() }
            }
        }
    }

    private val recent = RecentSessions(File(dir, "recent"))
    private val prefs = RemotePrefs(dir)

    /** Every relay the device's endpoint was bound with, in order. */
    private val binds = java.util.Collections.synchronizedList(mutableListOf<RelayConfig>())

    /** When set, bind completes [bindEntered] and then waits here before binding (a slow relay). */
    @Volatile private var bindGate: CompletableDeferred<Unit>? = null
    private var bindEntered = CompletableDeferred<Unit>()
    private val recording = object : RemoteTransport by transport {
        override suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint {
            binds += relay
            bindGate?.let { gate -> bindEntered.complete(Unit); gate.await() }
            return transport.bind(identity, relay, alpn)
        }
    }
    private val deviceIdentity = SecretIdentity.generate()
    /** What adbd's network mode is in the device's Hello (5555 listening). */
    @Volatile private var adbOn = true
    private val core = RemoteAccessCore(
        recording, deviceIdentity, linked, { hello.copy(adbReady = adbOn) }, scope, recent = recent,
        helloEvery = 100.milliseconds,
        relay = { relayOf(prefs.relayUrls) }, prefs = prefs,
        adbd = { if (adbdUp) Socket(InetAddress.getLoopbackAddress(), adbd.localPort) else throw ConnectException("refused") },
    )

    @AfterTest fun tearDown() {
        core.stop()
        scope.cancel()
        adbd.close()
        dir.deleteRecursively()
    }

    private class Desktop(val endpoint: RemoteEndpoint, val link: RemoteLink, val control: ControlChannel?)

    private suspend fun deviceId(): PeerId {
        core.start()
        return when (val st = core.state.value) {
            is RemoteState.Online -> st.id
            is RemoteState.InSession -> st.id
            else -> error("not started: $st")
        }
    }

    private suspend fun desktop(name: String, link: Boolean = true, control: Boolean = true): Desktop {
        val ep = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        if (link) linked.add(ep.id, name, LinkVia.Usb)
        val l = ep.connect(deviceId())
        return Desktop(ep, l, if (control) l.openControl(scope) else null)
    }

    private suspend fun until(what: String, cond: () -> Boolean) =
        withTimeout(5.seconds) { while (!cond()) delay(10) }.also { assertTrue(cond(), what) }

    @Test fun unlinkedComputerIsClosed(): Unit = runBlocking {
        val d = desktop("Stranger", link = false, control = false)
        assertEquals("closed by peer: not linked", withTimeout(5.seconds) { d.link.awaitClosed() })
        assertIs<RemoteState.Online>(core.state.value)
    }

    @Test fun linkedComputerGetsHelloAndSession(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        assertEquals(hello, withTimeout(5.seconds) { d.control!!.messages.first() })
        until("in session") { (core.state.value as? RemoteState.InSession)?.computer?.id == d.endpoint.id }
    }

    @Test fun adbTurningOnMidSessionSendsAFreshHello(): Unit = runBlocking {
        adbOn = false
        val d = desktop("Studio MacBook")
        val first = withTimeout(5.seconds) { d.control!!.messages.first() }
        assertEquals(false, assertIs<RemoteControl.Hello>(first).adbReady)
        adbOn = true
        val next = withTimeout(5.seconds) { d.control!!.messages.first { it is RemoteControl.Hello } }
        assertEquals(true, assertIs<RemoteControl.Hello>(next).adbReady)
    }

    @Test fun anUnchangedAdbStateSendsNoMoreHellos(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        assertEquals(hello, withTimeout(5.seconds) { d.control!!.messages.first() })
        // Five checks pass with adb unchanged: nothing more is sent.
        assertEquals(null, withTimeoutOrNull(500.milliseconds) { d.control!!.messages.first { it is RemoteControl.Hello } })
    }

    @Test fun streamsArePipedToAdbd(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        val stream = d.link.openStream()
        val back = withContext(Dispatchers.IO) {
            stream.output.write("ping".toByteArray())
            stream.output.flush()
            ByteArray(4).also { buf -> var n = 0; while (n < 4) n += stream.input.read(buf, n, 4 - n) }
        }
        assertEquals("ping", String(back))
    }

    @Test fun adbdDownClosesStreamOnly(): Unit = runBlocking {
        adbdUp = false
        val d = desktop("Studio MacBook")
        assertEquals(hello, withTimeout(5.seconds) { d.control!!.messages.first() })
        val stream = d.link.openStream()
        // The device may close the stream before our write arrives (write fails) or after (read ends): both are the
        // stream ending, which is the point.
        val r = withContext(Dispatchers.IO) {
            runCatching { stream.output.write(1) }.exceptionOrNull()?.let { Result.failure<Int>(it) }
                ?: withTimeout(5.seconds) { runCatching { stream.input.read() } }
        }
        assertTrue(r.isFailure || r.getOrNull() == -1, "stream ended: $r")
        assertTrue(d.control!!.alive.value)
        assertIs<RemoteState.InSession>(core.state.value)
    }

    @Test fun secondComputerIsBusy(): Unit = runBlocking {
        val a = desktop("Studio MacBook")
        until("a in session") { core.state.value is RemoteState.InSession }
        val b = desktop("Desk PC")
        val messages = mutableListOf<RemoteControl>()
        withTimeout(5.seconds) { b.control!!.messages.collect { messages += it; if (it is RemoteControl.Busy) b.link.close() } }
        assertEquals(RemoteControl.Busy("Studio MacBook"), messages.last())
        assertTrue(a.control!!.alive.value)
        assertEquals(a.endpoint.id, (core.state.value as RemoteState.InSession).computer.id)
    }

    @Test fun sameComputerRedialReplacesOldLink(): Unit = runBlocking {
        val first = desktop("Studio MacBook")
        until("first in session") { core.state.value is RemoteState.InSession }
        val again = first.endpoint.connect(deviceId())
        val control = again.openControl(scope)
        assertEquals(hello, withTimeout(5.seconds) { control.messages.first() })
        assertEquals("closed by peer: replaced", withTimeout(5.seconds) { first.link.awaitClosed() })
        delay(200)
        assertTrue(control.alive.value)
        assertIs<RemoteState.InSession>(core.state.value)
    }

    @Test fun endSessionTellsTheComputer(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        core.endSession()
        val end = withTimeout(5.seconds) { d.control!!.messages.first { it is RemoteControl.EndSession } }
        assertEquals(RemoteControl.EndSession("ended by owner"), end)
        d.link.close()
        until("back online") { core.state.value is RemoteState.Online }
    }

    @Test fun disableEmitsEvent(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        val event = scope.async(start = CoroutineStart.UNDISPATCHED) { core.events.first() } // subscribed before the send
        d.control!!.send(RemoteControl.Disable)
        assertEquals(RemoteEvent.DisableRequested, withTimeout(5.seconds) { event.await() })
    }

    @Test fun forgetRemovesComputer(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        val event = scope.async(start = CoroutineStart.UNDISPATCHED) { core.events.first() } // subscribed before the send
        d.control!!.send(RemoteControl.Forget)
        assertEquals(RemoteEvent.Forgotten(d.endpoint.id), withTimeout(5.seconds) { event.await() })
        assertNull(linked.find(d.endpoint.id))
        withTimeout(5.seconds) { d.link.awaitClosed() }
    }

    @Test fun sessionEndsWhenComputerLeaves(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        d.link.close()
        until("back online") { core.state.value is RemoteState.Online }
    }

    @Test fun sessionEndIsRecorded(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        d.link.close()
        until("recorded") { recent.all.value.isNotEmpty() }
        val past = recent.all.value.single()
        assertEquals("Studio MacBook", past.computer)
        assertTrue(past.end >= past.start)
    }

    @Test fun turnOffEndsTheSessionFirst(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        val end = scope.async(start = CoroutineStart.UNDISPATCHED) {
            d.control!!.messages.first { it is RemoteControl.EndSession }
        }
        core.stop()
        assertEquals(RemoteState.Off, core.state.value)
        assertEquals(RemoteControl.EndSession("remote access off"), withTimeout(5.seconds) { end.await() })
        withTimeout(5.seconds) { d.link.awaitClosed() }
    }

    @Test fun removingTheConnectedComputerEndsItsSession(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        core.endSessionWith(PeerId("c".repeat(64))) // another id: nothing to end
        delay(300)
        assertIs<RemoteState.InSession>(core.state.value)
        val end = scope.async(start = CoroutineStart.UNDISPATCHED) {
            d.control!!.messages.first { it is RemoteControl.EndSession }
        }
        core.endSessionWith(d.endpoint.id)
        assertEquals(RemoteControl.EndSession("ended by owner"), withTimeout(5.seconds) { end.await() })
    }

    @Test fun endSessionWithReturnsOnlyAfterTheEndIsSent(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        var received = false
        val watcher = scope.async(start = CoroutineStart.UNDISPATCHED) {
            d.control!!.messages.first { it is RemoteControl.EndSession }
            received = true
            d.link.close()
        }
        core.endSessionWith(d.endpoint.id)
        assertTrue(received, "EndSession sent before endSessionWith returns (so before linked.remove)")
        watcher.await()
    }

    @Test fun setRelayFromComputerSavesAndRestarts(): Unit = runBlocking {
        // What the service does on RelayChanged.
        val service = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            core.events.collect { if (it == RemoteEvent.RelayChanged) core.restart() }
        }
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        assertEquals(listOf<RelayConfig>(RelayConfig.Public), binds.toList())
        val seen = java.util.Collections.synchronizedList(mutableListOf<RemoteControl>())
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) { d.control!!.messages.collect { seen += it } }
        d.control!!.send(RemoteControl.SetRelay(listOf("https://r.example")))
        until("bound again") { binds.size == 2 }
        assertEquals(RelayConfig.Custom(listOf("https://r.example")), binds[1])
        assertEquals(listOf("https://r.example"), prefs.relayUrls)
        assertEquals("Studio MacBook", prefs.relaySetBy)
        // A plain link drop, not EndSession: the computer redials instead of parking the device.
        assertEquals("closed by peer: relay changed", withTimeout(5.seconds) { d.link.awaitClosed() })
        until("online again") { core.state.value is RemoteState.Online }
        delay(200)
        assertTrue(seen.none { it is RemoteControl.EndSession }, "no EndSession on a relay change: $seen")
        watcher.cancel()
        service.cancel()
    }

    @Test fun sameRelayDoesNotRestart(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        val event = scope.async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(1.seconds) { core.events.first() } }
        d.control!!.send(RemoteControl.SetRelay(emptyList()))
        assertNull(event.await())
        assertEquals("Studio MacBook", prefs.relaySetBy)
        assertIs<RemoteState.InSession>(core.state.value)
    }

    @Test fun restartKeepsLinkedComputers(): Unit = runBlocking {
        val d = desktop("Studio MacBook")
        until("in session") { core.state.value is RemoteState.InSession }
        core.restart()
        assertEquals("closed by peer: relay changed", withTimeout(5.seconds) { d.link.awaitClosed() })
        assertEquals(2, binds.size)
        assertEquals("Studio MacBook", linked.find(d.endpoint.id)?.name)
        // The computer redials and gets a session on the new endpoint.
        val again = d.endpoint.connect(deviceId())
        val control = again.openControl(scope)
        assertEquals(hello, withTimeout(5.seconds) { control.messages.first() })
        until("in session again") { (core.state.value as? RemoteState.InSession)?.computer?.id == d.endpoint.id }
    }

    @Test fun restartWhileOffStaysOff(): Unit = runBlocking {
        core.restart()
        assertEquals(RemoteState.Off, core.state.value)
        assertEquals(emptyList(), binds.toList())
    }

    /** True once nothing answers on the device's id: its endpoint is closed. */
    private suspend fun deviceEndpointClosed(): Boolean {
        val probe = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        return try {
            runCatching { probe.connect(transport.peerIdOf(deviceIdentity)).close() }.isFailure
        } finally {
            probe.close()
        }
    }

    @Test fun stopDuringStartBindStaysOff(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>().also { bindGate = it }
        val starting = scope.async { runCatching { core.start() } }
        withTimeout(5.seconds) { bindEntered.await() }
        core.stop()
        gate.complete(Unit)
        starting.await()
        withTimeout(5.seconds) { while (!deviceEndpointClosed()) delay(10) }
        delay(200)
        assertEquals(RemoteState.Off, core.state.value)
    }

    @Test fun stopDuringRestartBindStaysOff(): Unit = runBlocking {
        deviceId()
        val gate = CompletableDeferred<Unit>().also { bindGate = it }
        val restarting = scope.async { runCatching { core.restart() } }
        withTimeout(5.seconds) { bindEntered.await() }
        core.stop()
        gate.complete(Unit)
        restarting.await()
        withTimeout(5.seconds) { while (!deviceEndpointClosed()) delay(10) }
        delay(200)
        assertEquals(RemoteState.Off, core.state.value)
    }
}
