package com.programmersbox.scrcpyviewer.adb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Paths
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceTrackerTest {
    private val server = ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sockets = Collections.synchronizedList(mutableListOf<Socket>())

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.close()
        sockets.forEach { runCatching { it.close() } }
    }

    private fun frame(s: String) = "%04x".format(s.length) + s

    /** Accepts connections in order; [handlers] get the socket after the request line has been read. */
    private fun serve(vararg handlers: (Socket) -> Unit) = thread(isDaemon = true) {
        for (h in handlers) {
            val s = try { server.accept() } catch (_: IOException) { return@thread }
            sockets += s
            val input = s.getInputStream()
            val len = String(input.readNBytes(4)).toInt(16)
            input.readNBytes(len)
            h(s)
        }
    }

    private fun send(s: Socket, text: String) = s.getOutputStream().apply { write(text.toByteArray()); flush() }

    private open class FakeClient(port: Int) : AdbClient({ Paths.get("adb") }, "127.0.0.1", port) {
        val startServerCalls = AtomicInteger()
        val shellCalls = AtomicInteger()
        override suspend fun startServer() { startServerCalls.incrementAndGet() }
        override suspend fun shell(serial: String, cmd: String): String {
            shellCalls.incrementAndGet()
            return "Pixel 8 Pro\n15\n35\n39121FDJH004AB\n"
        }
    }

    private val one = "39121FDJH004AB device product:husky model:Pixel_8_Pro device:husky transport_id:3"
    private val two = "$one\nZY22H8KLMN unauthorized transport_id:6"

    @Test
    fun `emits each push`() = runBlocking {
        val firstSeen = CountDownLatch(1)
        serve({ s ->
            send(s, "OKAY" + frame(one))
            firstSeen.await(5, TimeUnit.SECONDS)
            send(s, frame(two))
            Thread.sleep(2000)
        })
        val client = FakeClient(server.localPort)
        val tracker = DeviceTracker(client, scope)
        val seen = Collections.synchronizedList(mutableListOf<List<Device>>())
        val job = tracker.devices.onEach { seen += it; if (it.size == 1) firstSeen.countDown() }.launchIn(scope)
        // Read under the list's lock: the collector adds to it from another thread.
        withTimeout(5000) { while (synchronized(seen) { seen.none { it.size == 2 } }) kotlinx.coroutines.delay(10) }
        job.cancel()
        val nonEmpty = synchronized(seen) { seen.toList() }.filter { it.isNotEmpty() }.map { l -> l.map { it.serial } }.fold(listOf<List<String>>()) { acc, l -> if (acc.lastOrNull() == l) acc else acc + listOf(l) }
        assertEquals(listOf(listOf("39121FDJH004AB"), listOf("39121FDJH004AB", "ZY22H8KLMN")), nonEmpty)
        assertTrue(tracker.connected.value)
    }

    @Test
    fun `reconnects after server closes`() = runBlocking {
        serve(
            { s -> Thread.sleep(300); send(s, "OKAY" + frame(one)); Thread.sleep(300); s.close() },
            { s -> send(s, "OKAY" + frame(two)); Thread.sleep(2000) },
        )
        val client = FakeClient(server.localPort)
        val tracker = DeviceTracker(client, scope, initialBackoffMs = 20, maxBackoffMs = 100)
        val seen = Collections.synchronizedList(mutableListOf<Boolean>())
        val job = tracker.connected.onEach { seen += it }.launchIn(scope)
        val devicesWhileDown = Collections.synchronizedList(mutableListOf<List<Device>>())
        val job2 = tracker.connected.onEach { if (!it) devicesWhileDown += tracker.devices.value }.launchIn(scope)
        withTimeout(5000) {
            tracker.devices.first { it.size == 2 }
            while (synchronized(seen) { seen.size < 4 || seen.last() != true }) kotlinx.coroutines.delay(10)
        }
        job.cancel()
        job2.cancel()
        assertTrue(devicesWhileDown.isNotEmpty() && devicesWhileDown.all { it.isEmpty() })
        val collapsed = synchronized(seen) { seen.toList() }.fold(listOf<Boolean>()) { acc, b -> if (acc.lastOrNull() == b) acc else acc + b }
        assertEquals(listOf(false, true, false, true), collapsed)
        assertTrue(client.startServerCalls.get() >= 1)
    }

    @Test
    fun `fetches info once per device`() = runBlocking {
        serve({ s -> send(s, "OKAY" + frame(one) + frame(two)); Thread.sleep(2000) })
        val client = FakeClient(server.localPort)
        val tracker = DeviceTracker(client, scope)
        withTimeout(5000) {
            val withInfo = tracker.devices.first { it.firstOrNull()?.info != null && it.size == 2 }
            assertEquals(DeviceInfo("Pixel 8 Pro", "15", 35, "39121FDJH004AB"), withInfo.first().info)
        }
        Thread.sleep(200)
        assertEquals(1, client.shellCalls.get())
    }

    @Test
    fun `retries a failed info fetch`() = runBlocking {
        serve({ s -> send(s, "OKAY" + frame(one)); Thread.sleep(3000) })
        val client = object : FakeClient(server.localPort) {
            override suspend fun shell(serial: String, cmd: String): String {
                if (shellCalls.incrementAndGet() == 1) throw IOException("device still starting")
                return "Pixel 8 Pro\n15\n35\n39121FDJH004AB\n"
            }
        }
        val tracker = DeviceTracker(client, scope, infoRetryMs = 10)
        withTimeout(2000) { tracker.devices.first { it.firstOrNull()?.info != null } }
        assertEquals(2, client.shellCalls.get())
    }

    /** Streams [payloads] as the device list, with no socket, so a test can run in virtual time. */
    private class ListClient(
        val payloads: kotlinx.coroutines.flow.MutableStateFlow<String>,
        private val failures: Int,
    ) : AdbClient({ Paths.get("adb") }) {
        val shellCalls = AtomicInteger()
        override suspend fun startServer() = Unit
        override fun trackDevices(): kotlinx.coroutines.flow.Flow<String> = payloads
        override suspend fun shell(serial: String, cmd: String): String {
            if (shellCalls.incrementAndGet() <= failures) throw IOException("no answer yet")
            return "Pixel 8 Pro\n15\n35\n39121FDJH004AB\n"
        }
    }

    @Test
    fun `keeps retrying the info fetch with a capped backoff while the device is listed`() = kotlinx.coroutines.test.runTest {
        val client = ListClient(kotlinx.coroutines.flow.MutableStateFlow(one), failures = 10)
        val tracker = DeviceTracker(client, backgroundScope, infoRetryMs = 500, maxInfoRetryMs = 30_000)
        val info = tracker.devices.first { it.firstOrNull()?.info != null }.first().info
        assertEquals("39121FDJH004AB", info?.serialNo)
        assertEquals(11, client.shellCalls.get())
        // 0.5 + 1 + 2 + 4 + 8 + 16 s, then 30 s per retry instead of doubling on.
        assertEquals(31_500L + 4 * 30_000L, currentTime)
    }

    @Test
    fun `stops retrying the info fetch once the device is gone`() = kotlinx.coroutines.test.runTest {
        val payloads = kotlinx.coroutines.flow.MutableStateFlow(one)
        val client = ListClient(payloads, failures = Int.MAX_VALUE)
        val tracker = DeviceTracker(client, backgroundScope, infoRetryMs = 500, maxInfoRetryMs = 30_000)
        advanceTimeBy(10 * 60_000L)
        val whileListed = client.shellCalls.get()
        assertTrue(whileListed > 20, "only $whileListed attempts in 10 minutes")
        payloads.value = ""
        advanceTimeBy(60_000L)
        val afterGone = client.shellCalls.get()
        advanceTimeBy(10 * 60_000L)
        assertEquals(afterGone, client.shellCalls.get())
        assertTrue(tracker.devices.value.isEmpty())
    }

    @Test
    fun `restart reconnects and drops the old stream`() = runBlocking {
        serve(
            { s -> send(s, "OKAY" + frame(one)); Thread.sleep(3000) },
            { s -> send(s, "OKAY" + frame(two)); Thread.sleep(3000) },
        )
        val client = FakeClient(server.localPort)
        val tracker = DeviceTracker(client, scope)
        withTimeout(5000) { tracker.devices.first { it.size == 1 } }
        tracker.restart()
        withTimeout(5000) { tracker.devices.first { it.size == 2 } }
        assertTrue(tracker.connected.value)
        assertEquals(0, client.startServerCalls.get(), "restart is not a failure reconnect")
    }

    @Test
    fun trackerAttachesRemoteInfo(): Unit = runBlocking {
        serve({ s -> send(s, "OKAY" + frame("127.0.0.1:41000 device product:shiba model:Pixel_8 device:shiba transport_id:9")); Thread.sleep(2000) })
        val info = remoteInfo("3A28")
        val remotes = kotlinx.coroutines.flow.MutableStateFlow(mapOf("127.0.0.1:41000" to info))
        val tracker = DeviceTracker(FakeClient(server.localPort), scope, remotes = remotes)
        val d = withTimeout(5000) { tracker.devices.first { it.isNotEmpty() } }.single()
        assertEquals(info, d.remote)
        assertEquals("remote:3A28", d.optionsKey())
    }

    @Test
    fun trackerListsUnreachableRemote(): Unit = runBlocking {
        serve({ s -> send(s, "OKAY" + frame(one)); Thread.sleep(2000) })
        val info = remoteInfo("ZZ99", reachable = false, lastSeen = 1_000)
        val remotes = kotlinx.coroutines.flow.MutableStateFlow(mapOf("127.0.0.1:41001" to info))
        val tracker = DeviceTracker(FakeClient(server.localPort), scope, remotes = remotes)
        val list = withTimeout(5000) { tracker.devices.first { it.size == 2 } }
        val placeholder = list.single { it.serial == "127.0.0.1:41001" }
        assertEquals(DeviceState.Offline, placeholder.state)
        assertEquals("not reachable", placeholder.rawState)
        assertEquals(false, placeholder.remote?.reachable)
        assertTrue(placeholder.isTcp)
        // Removing the record removes the placeholder.
        remotes.value = emptyMap()
        withTimeout(5000) { tracker.devices.first { it.size == 1 } }
    }
}
