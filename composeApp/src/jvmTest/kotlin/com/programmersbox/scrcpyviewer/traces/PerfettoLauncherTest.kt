package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** [PerfettoLauncher] with real one-shot servers on free test ports (never 9001) and a fake browser. */
class PerfettoLauncherTest {
    private val dir: Path = createTempDirectory("perfetto-launcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val trace: Path = dir.resolve("my.pftrace").also { Files.writeString(it, "fake trace bytes") }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private fun freePort(): Int = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun launcher(
        port: Int,
        servers: AtomicInteger = AtomicInteger(),
        browser: (String) -> Boolean = { true },
    ) = PerfettoLauncher(scope, { servers.incrementAndGet(); PerfettoUiServer(port, 60_000) }, browser)

    private suspend fun PerfettoLauncher.awaitState(test: (PerfettoOpen) -> Boolean) =
        withTimeout(30_000) { state.first(test) }

    private fun fetch(waiting: PerfettoOpen.Waiting): String {
        val traceUrl = URLDecoder.decode(waiting.url.substringAfter("url=").substringBefore('&'), Charsets.UTF_8)
        val request = HttpRequest.newBuilder(URI(traceUrl)).header("Origin", "https://ui.perfetto.dev").build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body()
    }

    private suspend fun awaitFree(port: Int) = withTimeout(10_000) {
        while (true) {
            try {
                ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).close()
                return@withTimeout
            } catch (_: BindException) {
                delay(20)
            }
        }
    }

    @Test
    fun servedTraceEndsOpened() = runBlocking<Unit> {
        val port = freePort()
        val opened = mutableListOf<String>()
        val l = launcher(port, browser = { opened += it; true })
        try {
            assertTrue(l.open(trace))
            val waiting = l.awaitState { it is PerfettoOpen.Waiting } as PerfettoOpen.Waiting
            assertEquals(listOf(waiting.url), opened)
            assertTrue(waiting.url.startsWith("https://ui.perfetto.dev/#!/?url=http://127.0.0.1:$port/my.pftrace"))
            assertEquals("fake trace bytes", fetch(waiting))
            l.awaitState { it == PerfettoOpen.Opened }
        } finally {
            l.close()
        }
    }

    @Test
    fun busyPortGivesThePathToDragIn() = runBlocking<Unit> {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { taken ->
            val l = launcher(taken.localPort)
            try {
                l.open(trace)
                val busy = l.awaitState { it is PerfettoOpen.PortBusy } as PerfettoOpen.PortBusy
                assertEquals(trace, busy.path)
            } finally {
                l.close()
            }
        }
    }

    @Test
    fun aSecondOpenWhileWaitingIsIgnored() = runBlocking<Unit> {
        val servers = AtomicInteger()
        val l = launcher(freePort(), servers)
        try {
            assertTrue(l.open(trace))
            assertFalse(l.open(trace))
            l.awaitState { it is PerfettoOpen.Waiting }
            assertFalse(l.open(trace))
            delay(200)
            assertEquals(1, servers.get(), "one server")
            assertIs<PerfettoOpen.Waiting>(l.state.value)
        } finally {
            l.close()
        }
    }

    /** A trace copied out first: Starting while it copies (a second open ignored), then why the copy failed. */
    @Test
    fun openWithResolveShowsStartingThenFailed() = runBlocking<Unit> {
        val servers = AtomicInteger()
        val l = launcher(freePort(), servers)
        val copying = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        try {
            assertTrue(l.open("big.pftrace") { copying.complete(Unit); gate.await(); throw java.io.IOException("disk full") })
            withTimeout(10_000) { copying.await() }
            assertEquals(PerfettoOpen.Starting, l.state.value)
            assertFalse(l.open(trace), "busy while it copies")
            gate.complete(Unit)
            val failed = l.awaitState { it is PerfettoOpen.Failed }
            assertEquals(PerfettoOpen.Failed("Couldn't copy big.pftrace out of the report: disk full"), failed)
            assertEquals(0, servers.get(), "no server without the file")
            // Resolved: served like a path. The job ends just after it sets Failed; retry until a click lands.
            withTimeout(5_000) { while (!l.open("my.pftrace") { trace }) delay(20) }
            assertEquals("fake trace bytes", fetch(l.awaitState { it is PerfettoOpen.Waiting } as PerfettoOpen.Waiting))
        } finally {
            l.close()
        }
    }

    @Test
    fun closeFreesThePort() = runBlocking<Unit> {
        val port = freePort()
        val l = launcher(port)
        l.open(trace)
        l.awaitState { it is PerfettoOpen.Waiting }
        l.close()
        awaitFree(port)
    }
}
