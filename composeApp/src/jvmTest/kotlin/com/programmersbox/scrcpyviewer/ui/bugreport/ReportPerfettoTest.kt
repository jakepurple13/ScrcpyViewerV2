package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimedOutNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * "Open in Perfetto UI" in a report window's view model, with real one-shot servers on free test ports (never 9001,
 * which a developer's own Perfetto tools may hold) and a fake browser.
 */
class ReportPerfettoTest {
    private val dir: Path = createTempDirectory("report-perfetto")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val entry = "FS/data/misc/perfetto-traces/bugreport/systrace.pftrace"

    @AfterTest
    fun tearDown() = scope.cancel()

    private val zip = writeFixtureZip(
        dir.resolve("r.zip"),
        "main_entry.txt" to "m.txt",
        "m.txt" to "== dumpstate: 2026-12-01 04:06:31\n",
        entry to "fake trace bytes",
    )

    private fun freePort(): Int = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun vm(
        port: Int,
        timeout: Long = 60_000,
        servers: AtomicInteger = AtomicInteger(),
        browser: (String) -> Boolean = { true },
    ) = ReportViewModel(
        zip, dir.resolve("cache"), scope,
        perfettoServer = { servers.incrementAndGet(); PerfettoUiServer(port, timeout) },
        openBrowser = browser,
    )

    private suspend fun ReportViewModel.trace() =
        (section(ReportSection.Trace).first { it !is SectionState.Loading } as SectionState.Ready<*>).data.let { it as TraceData }.traces.single()

    private suspend fun ReportViewModel.awaitState(test: (PerfettoOpen) -> Boolean) =
        withTimeout(30_000) { perfettoState.first(test) }

    /** True once 127.0.0.1:[port] can be bound again. */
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
        val vm = vm(port, browser = { opened += it; true })
        try {
            val trace = vm.trace()
            vm.openInPerfetto(trace)
            assertEquals(trace, vm.perfettoTrace.value)
            val waiting = vm.awaitState { it is PerfettoOpen.Waiting } as PerfettoOpen.Waiting
            assertEquals(listOf(waiting.url), opened)
            assertTrue(waiting.url.startsWith("https://ui.perfetto.dev/#!/?url=http://127.0.0.1:$port/systrace.pftrace"))
            // Perfetto UI's fetch, as the browser makes it.
            val traceUrl = URLDecoder.decode(waiting.url.substringAfter("url=").substringBefore('&'), Charsets.UTF_8)
            val conn = URI(traceUrl).toURL().openConnection() as HttpURLConnection
            assertEquals("fake trace bytes", conn.inputStream.use { String(it.readBytes()) })
            vm.awaitState { it == PerfettoOpen.Opened }
        } finally {
            vm.close()
        }
    }

    @Test
    fun busyPortGivesThePathToDragIn() = runBlocking<Unit> {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { taken ->
            val vm = vm(taken.localPort)
            try {
                vm.openInPerfetto(vm.trace())
                val busy = vm.awaitState { it is PerfettoOpen.PortBusy } as PerfettoOpen.PortBusy
                assertEquals("systrace.pftrace", busy.path.name)
                assertEquals("fake trace bytes", Files.readString(busy.path))
            } finally {
                vm.close()
            }
        }
    }

    @Test
    fun noBrowserKeepsWaitingWithTheUrl() = runBlocking<Unit> {
        val port = freePort()
        val vm = vm(port, browser = { false })
        try {
            vm.openInPerfetto(vm.trace())
            val state = vm.awaitState { it is PerfettoOpen.NoBrowser }
            assertIs<PerfettoOpen.NoBrowser>(state)
            assertTrue(state.url.contains("127.0.0.1:$port"))
            // Still listening for a link opened by hand.
            assertTrue(runCatching { ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).close() }.isFailure)
        } finally {
            vm.close()
        }
    }

    @Test
    fun timeoutGoesBackToIdleWithANote() = runBlocking<Unit> {
        val vm = vm(freePort(), timeout = 200)
        try {
            vm.openInPerfetto(vm.trace())
            vm.awaitState { it == PerfettoOpen.Idle(TimedOutNote) }
        } finally {
            vm.close()
        }
    }

    @Test
    fun aSecondClickWhileWaitingIsIgnored() = runBlocking<Unit> {
        val servers = AtomicInteger()
        val vm = vm(freePort(), servers = servers)
        try {
            val trace = vm.trace()
            vm.openInPerfetto(trace)
            vm.openInPerfetto(trace)
            vm.awaitState { it is PerfettoOpen.Waiting }
            vm.openInPerfetto(trace)
            delay(200)
            assertEquals(1, servers.get(), "one server")
            assertIs<PerfettoOpen.Waiting>(vm.perfettoState.value)
        } finally {
            vm.close()
        }
    }

    @Test
    fun closingTheWindowStopsTheServer() = runBlocking<Unit> {
        val port = freePort()
        val vm = vm(port)
        vm.openInPerfetto(vm.trace())
        vm.awaitState { it is PerfettoOpen.Waiting }
        vm.close()
        awaitFree(port)
    }
}
