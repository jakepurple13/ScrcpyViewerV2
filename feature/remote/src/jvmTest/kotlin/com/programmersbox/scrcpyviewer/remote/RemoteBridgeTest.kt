package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class RemoteBridgeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transport = InMemoryTransport()
    private val closeables = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        scope.cancel()
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    /** A device that answers Hello, then runs [after] on its control channel, and echoes every stream. */
    private inner class FakeDevice(
        val sendHello: Boolean = true,
        val adbReady: Boolean = true,
        val after: suspend (RemoteLink, ControlChannel) -> Unit = { _, _ -> },
    ) {
        val identity = SecretIdentity.generate()
        val id = transport.peerIdOf(identity)
        val dials = AtomicInteger()
        val received = Channel<RemoteControl>(Channel.UNLIMITED)
        val links = Channel<RemoteLink>(Channel.UNLIMITED)

        suspend fun start(): FakeDevice {
            val ep = transport.bind(identity, RelayConfig.Public, ALPN_REMOTE).also { closeables += it }
            scope.launch {
                ep.incoming().collect { link ->
                    dials.incrementAndGet()
                    links.trySend(link)
                    launch {
                        val control = link.acceptControl(this, pingEvery = 1.seconds) ?: return@launch
                        if (sendHello) control.send(RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel", adbReady = adbReady))
                        launch { control.messages.collect { received.send(it) } }
                        launch {
                            while (true) {
                                val s = link.acceptStream() ?: break
                                launch(Dispatchers.IO) {
                                    runCatching { s.input.copyTo(s.output); s.output.close() }
                                }
                            }
                        }
                        after(link, control)
                    }
                }
            }
            return this
        }

        /** The next control message other than SetRelay (every session starts with one). */
        suspend fun nextNonRelay(): RemoteControl =
            withTimeout(5.seconds) { while (true) { val m = received.receive(); if (m !is RemoteControl.SetRelay) return@withTimeout m }; error("unreachable") }

        /** Waits until [m] arrives, skipping anything else. */
        suspend fun awaitReceived(m: RemoteControl) = withTimeout(10.seconds) { while (received.receive() != m) Unit }

        fun record(port: Int = freePort(), enabled: Boolean = true) = RemoteDeviceRecord(
            id, "Pixel", "SER-${id.short()}", DeviceKind.Phone, Edition.Phone, port, enabled, linkedAt = 0,
        )
    }

    private fun bridge(
        backoff: List<kotlin.time.Duration> = listOf(1.seconds, 2.seconds),
        transport: RemoteTransport = this.transport,
        relay: RelayConfig = RelayConfig.Public,
        oldEndpointCloseWait: kotlin.time.Duration = 10.seconds,
    ) = RemoteBridge(
        transport, SecretIdentity.generate(), scope, relay = { relay }, backoff = backoff, helloTimeout = 2.seconds,
        pingEvery = 1.seconds, oldEndpointCloseWait = oldEndpointCloseWait,
    ).also { b -> closeables += AutoCloseable { b.close() } }

    /** [transport], recording the relay of every bind. */
    private inner class RecordingTransport : RemoteTransport by transport {
        val binds: MutableList<RelayConfig> = java.util.Collections.synchronizedList(ArrayList())
        override suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint {
            binds += relay
            return transport.bind(identity, relay, alpn)
        }
    }

    private suspend fun RemoteBridge.awaitStatus(id: PeerId, test: (BridgeStatus?) -> Boolean): BridgeStatus? =
        withTimeout(10.seconds) { status.first { test(it[id]) } }[id]

    @Test
    fun pipesBytesBothWays(): Unit = runBlocking {
        val device = FakeDevice().start()
        val record = device.record()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(record)))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        val payload = Random.nextBytes(64 * 1024)
        val echoed = withContext(Dispatchers.IO) {
            Socket("127.0.0.1", record.port).use { s ->
                val writer = launch(Dispatchers.IO) { s.getOutputStream().write(payload); s.shutdownOutput() }
                val back = s.getInputStream().readAllBytes()
                writer.join()
                back
            }
        }
        assertContentEquals(payload, echoed)
    }

    @Test
    fun statusGoesUpAfterHello(): Unit = runBlocking {
        val silent = FakeDevice(sendHello = false).start()
        val talking = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(silent.record(), talking.record())))
        val up = assertIs<BridgeStatus.Up>(b.awaitStatus(talking.id) { it is BridgeStatus.Up })
        assertEquals(LinkPath.Direct, up.path)
        val down = assertIs<BridgeStatus.Down>(b.awaitStatus(silent.id) { it is BridgeStatus.Down })
        assertTrue("answer" in down.reason, down.reason)
    }

    @Test
    fun linkDropClosesSocketsAndBacksOff(): Unit = runBlocking {
        val device = FakeDevice().start()
        val record = device.record()
        val b = bridge(backoff = listOf(1.seconds, 2.seconds))
        b.follow(MutableStateFlow(listOf(record)))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        val link = device.links.receive()
        val socket = withContext(Dispatchers.IO) { Socket("127.0.0.1", record.port) }.also { closeables += it }
        socket.getOutputStream().write(1)
        delay(200)
        val dialsBefore = device.dials.get()
        link.close("phone went away")
        val ended = withContext(Dispatchers.IO) {
            socket.soTimeout = 3_000
            // The echo of the byte written above may come first; then the end.
            runCatching { socket.getInputStream().readAllBytes() }.fold({ true }, { it is IOException && it !is java.net.SocketTimeoutException })
        }
        assertTrue(ended, "the local socket ends with the link")
        b.awaitStatus(device.id) { it is BridgeStatus.Down || it is BridgeStatus.Connecting }
        delay(1_500)
        assertTrue(device.dials.get() - dialsBefore <= 1, "one redial in the first 1.5 s, got ${device.dials.get() - dialsBefore}")
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
    }

    @Test
    fun busyIsReported(): Unit = runBlocking {
        val device = FakeDevice(after = { _, c -> c.send(RemoteControl.Busy("Studio MacBook")) }).start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(device.record())))
        assertEquals(BridgeStatus.Busy("Studio MacBook"), b.awaitStatus(device.id) { it is BridgeStatus.Busy })
    }

    @Test
    fun portInUseIsDownNotFatal(): Unit = runBlocking {
        val taken = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { closeables += it }
        val a = FakeDevice().start()
        val other = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(a.record(port = taken.localPort), other.record())))
        val down = assertIs<BridgeStatus.Down>(b.awaitStatus(a.id) { it is BridgeStatus.Down })
        assertTrue("in use" in down.reason, down.reason)
        b.awaitStatus(other.id) { it is BridgeStatus.Up }
    }

    @Test
    fun disabledRecordStopsWorker(): Unit = runBlocking {
        val device = FakeDevice().start()
        val record = device.record()
        val list = MutableStateFlow(listOf(record))
        val b = bridge()
        b.follow(list)
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        list.value = listOf(record.copy(enabled = false))
        b.awaitStatus(device.id) { it == BridgeStatus.Off }
        withTimeout(5.seconds) { while (!localPortFree(record.port)) delay(50) }
    }

    @Test
    fun sendDisableReachesDevice(): Unit = runBlocking {
        val device = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(device.record())))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertTrue(b.sendDisable(device.id))
        assertEquals(RemoteControl.Disable, device.nextNonRelay())
    }

    @Test
    fun aLaterHelloUpdatesAdbReadyAndKeepsTheSession(): Unit = runBlocking {
        // Remote debugging turned on while linked: the device says so in a fresh Hello on the same link.
        val device = FakeDevice(adbReady = false, after = { _, control ->
            delay(300)
            control.send(RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel", adbReady = true))
        }).start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(device.record())))
        val off = assertIs<BridgeStatus.Up>(b.awaitStatus(device.id) { it is BridgeStatus.Up })
        assertEquals(false, off.adbReady)
        val on = assertIs<BridgeStatus.Up>(b.awaitStatus(device.id) { (it as? BridgeStatus.Up)?.adbReady == true })
        assertEquals(off.since, on.since)
        assertEquals(1, device.dials.get())
    }

    @Test
    fun bridgeKeepsAdbReadyFromHello(): Unit = runBlocking {
        val off = FakeDevice(adbReady = false).start()
        val on = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(off.record(), on.record())))
        assertEquals(false, assertIs<BridgeStatus.Up>(b.awaitStatus(off.id) { it is BridgeStatus.Up }).adbReady)
        assertEquals(true, assertIs<BridgeStatus.Up>(b.awaitStatus(on.id) { it is BridgeStatus.Up }).adbReady)
    }

    @Test
    fun parkedRecordIsNeverDialed(): Unit = runBlocking {
        val device = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(device.record().copy(parked = Parked(ParkReason.Disconnected, 1)))))
        b.awaitStatus(device.id) { it == BridgeStatus.Off }
        delay(1_000)
        assertEquals(0, device.dials.get())
        assertEquals(BridgeStatus.Off, b.status.value[device.id])
    }

    /** Follows [record] with an onPark that records every park and leaves the store as it is. */
    private fun RemoteBridge.followRecordingParks(record: RemoteDeviceRecord): Channel<Pair<PeerId, Parked>> {
        val parks = Channel<Pair<PeerId, Parked>>(Channel.UNLIMITED)
        follow(MutableStateFlow(listOf(record))) { id, p -> parks.trySend(id to p) }
        return parks
    }

    @Test
    fun endSessionFromDeviceParks(): Unit = runBlocking {
        val device = FakeDevice(after = { _, c -> delay(300); c.send(RemoteControl.EndSession("remote access off")) }).start()
        val b = bridge()
        val parks = b.followRecordingParks(device.record())
        val (id, parked) = withTimeout(10.seconds) { parks.receive() }
        assertEquals(device.id, id)
        assertEquals(ParkReason.TurnedOffOnPhone, parked.reason)
        assertFalse(parked.failed)
        val dials = device.dials.get()
        delay(1_000)
        assertEquals(dials, device.dials.get(), "no redial after EndSession, even before the store parks")
        assertTrue(parks.tryReceive().isFailure, "parked once")
    }

    @Test
    fun endSessionOtherReasonParksAsEnded(): Unit = runBlocking {
        val device = FakeDevice(after = { _, c -> delay(300); c.send(RemoteControl.EndSession("ended by owner")) }).start()
        val b = bridge()
        val parks = b.followRecordingParks(device.record())
        assertEquals(ParkReason.EndedOnPhone, withTimeout(10.seconds) { parks.receive() }.second.reason)
    }

    @Test
    fun parkReasonOfMapsTheDeviceReason() {
        assertEquals(ParkReason.TurnedOffOnPhone, parkReasonOf("remote access off"))
        assertEquals(ParkReason.EndedOnPhone, parkReasonOf("ended by owner"))
        assertEquals(ParkReason.EndedOnPhone, parkReasonOf(""))
    }

    @Test
    fun dialOnceFailureParksAgain(): Unit = runBlocking {
        // Never answers Hello: the one dial reaches the device (so it is counted) but never comes up.
        val device = FakeDevice(sendHello = false).start()
        val record = device.record()
        val list = MutableStateFlow(listOf(record.copy(parked = Parked(ParkReason.Disconnected, 1))))
        val parks = Channel<Pair<PeerId, Parked>>(Channel.UNLIMITED)
        val b = bridge()
        b.follow(list) { id, p -> parks.trySend(id to p) }
        b.awaitStatus(device.id) { it == BridgeStatus.Off }
        b.dialOnce(device.id, Parked(ParkReason.Disconnected, 1))
        list.value = listOf(record.copy(parked = null))
        val (id, parked) = withTimeout(10.seconds) { parks.receive() }
        assertEquals(device.id, id)
        assertEquals(ParkReason.Disconnected, parked.reason)
        assertTrue(parked.failed)
        assertTrue(parked.since > 1, "since is when the Connect failed")
        delay(1_000)
        assertEquals(1, device.dials.get(), "no second dial")
        assertTrue(parks.tryReceive().isFailure, "parked once")
    }

    @Test
    fun dialOnceThatComesUpKeepsDialing(): Unit = runBlocking {
        val device = FakeDevice().start()
        val record = device.record()
        val list = MutableStateFlow(listOf(record.copy(parked = Parked(ParkReason.EndedOnPhone, 1))))
        val parks = Channel<Pair<PeerId, Parked>>(Channel.UNLIMITED)
        val b = bridge()
        b.follow(list) { id, p -> parks.trySend(id to p) }
        b.awaitStatus(device.id) { it == BridgeStatus.Off }
        b.dialOnce(device.id, Parked(ParkReason.EndedOnPhone, 1))
        list.value = listOf(record.copy(parked = null))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        device.links.receive().close("phone went away")
        b.awaitStatus(device.id) { it is BridgeStatus.Down }
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertTrue(parks.tryReceive().isFailure, "a Connect that came up never parks")
    }

    @Test
    fun linkDropStillRedials(): Unit = runBlocking {
        val device = FakeDevice().start()
        val b = bridge()
        val parks = b.followRecordingParks(device.record())
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        device.links.receive().close("phone went away")
        b.awaitStatus(device.id) { it is BridgeStatus.Down }
        withTimeout(10.seconds) { while (device.dials.get() < 2) delay(50) }
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertTrue(parks.tryReceive().isFailure, "a dropped link never parks")
    }

    @Test
    fun relayChangeSendsThenRebindsAndRedials(): Unit = runBlocking {
        val device = FakeDevice().start()
        val recording = RecordingTransport()
        val b = bridge(transport = recording)
        val parks = b.followRecordingParks(device.record())
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        val first = device.links.receive()
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        withTimeout(10.seconds) { b.setRelay(custom) }
        device.awaitReceived(RemoteControl.SetRelay(custom.urls))
        withTimeout(5.seconds) { first.awaitClosed() }
        withTimeout(10.seconds) { while (device.dials.get() < 2) delay(50) }
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertEquals(listOf(RelayConfig.Public, custom), recording.binds.toList())
        assertTrue(parks.tryReceive().isFailure, "a relay change never parks")
    }

    @Test
    fun relayChangeWithNoDeviceBindsLazily(): Unit = runBlocking {
        val recording = RecordingTransport()
        val b = bridge(transport = recording)
        b.follow(MutableStateFlow(emptyList()))
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        b.setRelay(custom)
        assertEquals(emptyList(), recording.binds.toList(), "no linked device: iroh never starts")
        b.endpoint()
        assertEquals(listOf<RelayConfig>(custom), recording.binds.toList())
    }

    @Test
    fun relayChangeAfterBindClosesTheOldEndpoint(): Unit = runBlocking {
        val recording = RecordingTransport()
        val b = bridge(transport = recording)
        b.follow(MutableStateFlow(emptyList()))
        b.endpoint()
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        b.setRelay(custom)
        // The in-memory transport refuses a second bind of the same id while the first is open.
        withTimeout(5.seconds) { b.endpoint() }
        assertEquals(listOf(RelayConfig.Public, custom), recording.binds.toList())
    }

    /** The first bind returns an endpoint whose close() never returns (until [release]); later binds use [transport]. */
    private inner class HangingCloseTransport : RemoteTransport by transport {
        val binds: MutableList<RelayConfig> = java.util.Collections.synchronizedList(ArrayList())
        val closeCalled = java.util.concurrent.CountDownLatch(1)
        private val release = java.util.concurrent.CountDownLatch(1)

        fun release() = release.countDown()

        override suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint {
            binds += relay
            if (binds.size > 1) return transport.bind(identity, relay, alpn)
            val id = transport.peerIdOf(identity)
            return object : RemoteEndpoint {
                override val id = id
                override fun addressHints() = emptyList<String>()
                override suspend fun connect(peer: PeerId, hints: List<String>, alpn: String?): RemoteLink =
                    throw IOException("hanging endpoint")
                override fun incoming() = kotlinx.coroutines.flow.emptyFlow<RemoteLink>()
                override fun close() {
                    closeCalled.countDown()
                    release.await()
                }
            }
        }
    }

    @Test
    fun oldEndpointCloseHangsStillRebinds(): Unit = runBlocking {
        val hanging = HangingCloseTransport()
        closeables += AutoCloseable { hanging.release() }
        val b = bridge(transport = hanging, oldEndpointCloseWait = 300.milliseconds)
        b.follow(MutableStateFlow(emptyList()))
        b.endpoint()
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        b.setRelay(custom)
        val started = System.nanoTime()
        withTimeout(5.seconds) { b.endpoint() }
        assertTrue(hanging.closeCalled.count == 0L, "the old endpoint was asked to close")
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 250, "waited for the close up to the cap")
        assertEquals(listOf(RelayConfig.Public, custom), hanging.binds.toList())
    }

    @Test
    fun sendForgetReachesDevice(): Unit = runBlocking {
        val device = FakeDevice().start()
        val b = bridge()
        b.follow(MutableStateFlow(listOf(device.record())))
        assertFalse(b.sendForget(PeerId("f".repeat(64))))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertTrue(b.sendForget(device.id))
        assertEquals(RemoteControl.Forget, device.nextNonRelay())
    }

    @Test
    fun sessionSendsRelayAfterHello(): Unit = runBlocking {
        val device = FakeDevice().start()
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        val b = bridge(relay = custom)
        b.follow(MutableStateFlow(listOf(device.record())))
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        assertEquals(RemoteControl.SetRelay(custom.urls), withTimeout(5.seconds) { device.received.receive() })
    }

    @Test
    fun offlineDeviceGetsRelayOnNextConnect(): Unit = runBlocking {
        val device = FakeDevice()
        val b = bridge()
        val parks = b.followRecordingParks(device.record())
        b.awaitStatus(device.id) { it is BridgeStatus.Down }
        val custom = RelayConfig.Custom(listOf("https://relay.example.com"))
        withTimeout(10.seconds) { b.setRelay(custom) }
        device.start()
        b.awaitStatus(device.id) { it is BridgeStatus.Up }
        device.awaitReceived(RemoteControl.SetRelay(custom.urls))
        assertTrue(parks.tryReceive().isFailure, "never parked")
    }

    @Test
    fun relayChangeFailureKeepsFollowing(): Unit = runBlocking {
        val relays = MutableStateFlow<RelayConfig>(RelayConfig.Public)
        val applied = Channel<RelayConfig>(Channel.UNLIMITED)
        val errors = Channel<Throwable>(Channel.UNLIMITED)
        val a = RelayConfig.Custom(listOf("https://a.example.com"))
        val c = RelayConfig.Custom(listOf("https://c.example.com"))
        val job = scope.launch {
            followRelayChanges(relays, apply = { r -> if (r == a) throw IOException("boom"); applied.send(r) }, onError = { errors.trySend(it) })
        }
        delay(200)
        relays.value = a
        assertIs<IOException>(withTimeout(5.seconds) { errors.receive() })
        relays.value = c
        assertEquals(c, withTimeout(5.seconds) { applied.receive() })
        assertTrue(job.isActive)
        job.cancel()
    }
}
