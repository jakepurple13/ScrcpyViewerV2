package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.Flaky
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorStartException
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Flaky(
    reason = "Each test waits on cards driven by coroutines on Dispatchers.Default; on the 2-core CI runners a random one " +
        "times out (offline, session switch, try again). Failed on ubuntu-latest and macos-15, runs 47145159450 and " +
        "47150442410 (PR #131).",
    retries = 2,
)
class InAppTraceTest {
    private val dir: Path = createTempDirectory("in-app-trace")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val traceA = TraceFile("FS/data/misc/perfetto-traces/bugreport/a.pftrace", "a.pftrace", 40_000_000)
    private val traceB = TraceFile("FS/data/misc/perfetto-traces/b.perfetto-trace", "b.perfetto-trace", 2_000_000)
    private val build = TraceProcessorManifest.builds.values.first { it.platform.name == "MacArm64" }
    private val binary: Path = dir.resolve("v59.1/trace_processor_shell")
    private val ready = ToolState.Ready(binary, "v59.1", build.bytes)

    /** Copies out to `dir/<name>` (a real file, so its real path can be taken). */
    private val extract: suspend (String) -> Path = { entry ->
        dir.resolve(entry.substringAfterLast('/')).also { if (!Files.exists(it)) it.writeText("trace") }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private fun app(tool: FakeTraceTool, starter: FakeStarter = FakeStarter()) = InAppTrace(tool, scope, extract, starter.start)

    private suspend fun InAppTrace.awaitCard(what: String, test: (ToolCardView?) -> Boolean): ToolCardView? =
        try {
            withTimeout(10_000) { card.first(test) }
        } catch (e: Exception) {
            throw AssertionError("$what; card is ${card.value}", e)
        }

    @Test
    fun aScanThatFindsTheToolOpensWithoutAsking() = runBlocking<Unit> {
        val tool = FakeTraceTool(scanned = false)
        val starter = FakeStarter()
        val app = app(tool, starter)
        app.openHere(traceA)
        app.awaitCard("checking") { it == ToolCardView.Checking }
        tool.state.value = ready
        tool.scanned.value = true
        app.awaitCard("ready") { it is ToolCardView.Ready }
        assertEquals(0, tool.downloads)
    }

    @Test
    fun aReadyToolGoesStraightToReadingTheTrace() = runBlocking<Unit> {
        val starter = FakeStarter(progress = listOf("Loading trace: 12.50 MB"))
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        val card = assertIs<ToolCardView.Ready>(app.awaitCard("ready") { it is ToolCardView.Ready })
        assertEquals(TraceSummary(durationNs = 10_000_000_000, cpus = 2, threads = 3, processes = 2), card.summary)
        assertEquals("v59.1", card.version)
        assertEquals(false, card.downloadedHere)
        val (bin, trace) = starter.starts.single()
        assertEquals(binary, bin)
        // The real path: /var and /private/var are the same folder on macOS, and the processor must name it once.
        assertEquals(dir.resolve("a.pftrace").toRealPath(), trace)
    }

    @Test
    fun progressLinesMoveTheReadingBar() = runBlocking<Unit> {
        val starter = FakeStarter(progress = listOf("Loading trace: 12.50 MB"), hold = true)
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        val reading = app.awaitCard("reading with bytes") { it is ToolCardView.Reading && it.loadedBytes != null }
        assertEquals(ToolCardView.Reading(12_500_000, traceA.bytes), reading)
    }

    @Test
    fun theReadyCardNamesTheVersionThatRan() = runBlocking<Unit> {
        val old = dir.resolve("v58.0/trace_processor_shell")
        val tool = FakeTraceTool(initial = ToolState.UpdateAvailable(ToolState.Ready(old, "v58.0", 1), build))
        val app = app(tool, FakeStarter(version = null))
        app.openHere(traceA)
        app.awaitCard("update") { it is ToolCardView.Update }
        app.keepInstalled()
        val ready = assertIs<ToolCardView.Ready>(app.awaitCard("ready") { it is ToolCardView.Ready })
        assertEquals("v58.0", ready.version, "the installed version, not the pinned build's")
    }

    @Test
    fun openHereAsksForOneScroll() = runBlocking<Unit> {
        val app = app(FakeTraceTool())
        assertEquals(false, app.scrollPending.value)
        app.openHere(traceA)
        assertEquals(true, app.scrollPending.value)
        app.scrolled()
        assertEquals(false, app.scrollPending.value)
    }

    @Test
    fun anUpdateAsksAndCanOpenWithTheInstalledVersion() = runBlocking<Unit> {
        val old = dir.resolve("v58.0/trace_processor_shell")
        val tool = FakeTraceTool(initial = ToolState.UpdateAvailable(ToolState.Ready(old, "v58.0", 1), build))
        val starter = FakeStarter()
        val app = app(tool, starter)
        app.openHere(traceA)
        app.awaitCard("update") { it == ToolCardView.Update("v58.0", "v59.1", build.bytes) }
        app.keepInstalled()
        app.awaitCard("ready") { it is ToolCardView.Ready }
        assertEquals(old, starter.starts.single().first)
        assertEquals(0, tool.downloads)
    }

    @Test
    fun openingAnotherTraceClosesThePreviousSession() = runBlocking<Unit> {
        val starter = FakeStarter()
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        app.awaitCard("A ready") { it is ToolCardView.Ready }
        app.openHere(traceB)
        withTimeout(10_000) { starter.sessions.first().closed.await() }
        app.awaitCard("B ready") { it is ToolCardView.Ready && app.phase.value.trace == traceB }
        assertEquals(2, starter.starts.size)
        assertTrue(!starter.sessions[1].closed.isCompleted, "B's session stays open")
    }

    @Test
    fun aTraceThatWontLoadShowsWhyAndCanBeRetried() = runBlocking<Unit> {
        val starter = FakeStarter(fail = TraceProcessorStartException("trace processor stopped (exit code 1)"))
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        app.awaitCard("failed") { it == ToolCardView.ReadFailed("trace processor stopped (exit code 1)") }
        // Back closes the card; Open here tries again.
        app.back()
        app.awaitCard("closed") { it == null }
        app.openHere(traceA)
        app.awaitCard("failed again") { it is ToolCardView.ReadFailed }
        starter.fail = null
        app.retryRead()
        app.awaitCard("ready") { it is ToolCardView.Ready }
        assertEquals(3, starter.starts.size)
    }

    @Test
    fun closeCancelsASessionStillStarting() = runBlocking<Unit> {
        val starter = FakeStarter(hold = true)
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        withTimeout(10_000) { starter.started.await() }
        app.close()
        withTimeout(10_000) { starter.cancelled.await() }
    }

    @Test
    fun aStartThatFinishesAfterCloseIsStopped() = runBlocking<Unit> {
        val starter = FakeStarter().apply { gate = CompletableDeferred() }
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        withTimeout(10_000) { starter.started.await() }
        app.close()
        starter.gate!!.complete(Unit)
        withTimeout(10_000) { while (starter.sessions.isEmpty()) kotlinx.coroutines.delay(5) }
        withTimeout(10_000) { starter.sessions.single().closed.await() }
    }

    @Test
    fun closeStopsTheRunningSessionOffTheCallersThread() = runBlocking<Unit> {
        val starter = FakeStarter()
        val app = app(FakeTraceTool(initial = ready), starter)
        app.openHere(traceA)
        app.awaitCard("ready") { it is ToolCardView.Ready }
        app.close()
        val thread = withTimeout(10_000) { starter.sessions.single().closed.await() }
        assertNotEquals(Thread.currentThread().name, thread)
    }

    @Test
    fun summaryQueriesThatNeverAnswerEndInReadFailed() = kotlinx.coroutines.test.runTest {
        val silent = object : com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries {
            override val version: String? = "v59.1"
            val closed = CompletableDeferred<Unit>()
            override suspend fun query(sql: String): com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows = kotlinx.coroutines.awaitCancellation()
            override fun close() { closed.complete(Unit) }
        }
        val app = InAppTrace(
            FakeTraceTool(initial = ready), backgroundScope, extract, { _, _, _ -> silent },
            closeOffThread = { it.close() },
        )
        app.openHere(traceA)
        testScheduler.advanceTimeBy(59_000)
        testScheduler.runCurrent()
        assertIs<ToolCardView.Reading>(app.card.value)
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        assertIs<ToolCardView.ReadFailed>(app.card.value)
        assertTrue(silent.closed.isCompleted, "the wedged processor is stopped")
    }
}
