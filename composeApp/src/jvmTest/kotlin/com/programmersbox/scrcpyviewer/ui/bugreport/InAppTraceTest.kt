package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorStartException
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    /**
     * Waits until [tool]'s [n]th download call is running (its state is Downloading). The card shows a pending
     * "Downloading" at the click, before the tool is called; a test that moves the state sooner has its write
     * overwritten when the fake download starts.
     */
    private suspend fun awaitDownloadRunning(tool: FakeTraceTool, n: Int = 1) {
        withTimeout(10_000) {
            while (tool.downloads < n) kotlinx.coroutines.delay(5)
            tool.state.first { it is ToolState.Downloading }
        }
    }

    @Test
    fun checksUntilTheToolHasScannedThenAsks() = runBlocking<Unit> {
        val tool = FakeTraceTool(scanned = false)
        val app = app(tool)
        assertNull(app.card.value, "no card before Open here")
        app.openHere(traceA)
        app.awaitCard("checking") { it == ToolCardView.Checking }
        tool.scanned.value = true
        val ask = assertIs<ToolCardView.Ask>(app.awaitCard("ask") { it is ToolCardView.Ask })
        assertEquals(build.bytes, ask.bytes)
        assertEquals("macOS arm64", ask.platform)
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
    fun downloadAndOpenFollowsTheDownloadThenOpens() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val app = app(tool)
        app.openHere(traceA)
        app.awaitCard("ask") { it is ToolCardView.Ask }
        app.download()
        app.awaitCard("downloading") { it is ToolCardView.Downloading }
        awaitDownloadRunning(tool)
        assertEquals(1, tool.downloads)
        tool.state.value = ToolState.Downloading(build.bytes / 2, build.bytes, 4_000_000)
        val dl = assertIs<ToolCardView.Downloading>(app.awaitCard("half") { (it as? ToolCardView.Downloading)?.bytes == build.bytes / 2 })
        assertEquals(false, dl.joined)
        assertEquals(0.5f, withTimeout(5_000) { app.downloadProgress.first { it != null && it > 0f } }!!, 0.01f)
        tool.state.value = ToolState.Verifying
        app.awaitCard("verifying") { it == ToolCardView.Verifying("v59.1") }
        tool.state.value = ready
        val done = assertIs<ToolCardView.Ready>(app.awaitCard("ready") { it is ToolCardView.Ready })
        assertTrue(done.downloadedHere, "this window downloaded it")
        assertNull(app.downloadProgress.value, "no ring once open")
    }

    @Test
    fun anotherWindowsDownloadIsJoined() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ToolState.Downloading(1_000_000, build.bytes, 2_000_000))
        val app = app(tool)
        app.openHere(traceB)
        val dl = assertIs<ToolCardView.Downloading>(app.awaitCard("joined") { it is ToolCardView.Downloading })
        assertTrue(dl.joined, "started in another window")
        assertEquals(0, tool.downloads, "no second download")
        tool.state.value = ready
        val done = assertIs<ToolCardView.Ready>(app.awaitCard("ready") { it is ToolCardView.Ready })
        assertEquals(false, done.downloadedHere)
    }

    @Test
    fun cancelStopsTheDownloadAndSaysNothingWasSaved() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val app = app(tool)
        // Subscribed before Cancel: a notice with no collector yet is dropped, as the window collects from its start.
        val notice = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(10_000) { app.notices.first() } }
        app.openHere(traceA)
        app.download()
        app.awaitCard("downloading") { it is ToolCardView.Downloading }
        awaitDownloadRunning(tool)
        app.cancel()
        assertEquals(1, tool.cancels)
        assertEquals(DownloadCanceledText, notice.await())
        app.awaitCard("ask again") { it is ToolCardView.Ask }
    }

    @Test
    fun downloadDuringACancelCleanupNeverSaysStartedElsewhere() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val app = app(tool)
        app.openHere(traceA)
        app.download()
        awaitDownloadRunning(tool)
        tool.state.value = ToolState.Downloading(5_000_000, build.bytes, 1_000_000)
        app.awaitCard("downloading") { (it as? ToolCardView.Downloading)?.bytes == 5_000_000L }
        app.cancel()
        app.awaitCard("ask") { it is ToolCardView.Ask }
        val seen = java.util.Collections.synchronizedList(mutableListOf<ToolCardView?>())
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { app.card.collect { seen += it } }
        app.download()
        tool.cancelDone!!.complete(Unit)
        app.awaitCard("downloading again") { it is ToolCardView.Downloading }
        kotlinx.coroutines.delay(100)
        watcher.cancel()
        val joined = seen.filterIsInstance<ToolCardView.Downloading>().filter { it.joined }
        assertTrue(joined.isEmpty(), "never \"started in another window\": $seen")
    }

    @Test
    fun cancelAsksAtOnceWhileTheToolStillStops() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val app = app(tool)
        app.openHere(traceA)
        app.download()
        awaitDownloadRunning(tool)
        tool.state.value = ToolState.Downloading(5_000_000, build.bytes, 1_000_000)
        app.awaitCard("downloading") { (it as? ToolCardView.Downloading)?.bytes == 5_000_000L }
        val seen = java.util.Collections.synchronizedList(mutableListOf<ToolCardView?>())
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { app.card.collect { seen += it } }
        app.cancel()
        app.awaitCard("ask while the tool still downloads") { it is ToolCardView.Ask }
        assertIs<ToolState.Downloading>(tool.state.value, "the tool hasn't stopped yet")
        assertNull(withTimeout(5_000) { app.downloadProgress.first { it == null } }, "no ring")
        // The tool keeps publishing progress until its cleanup runs; the card still asks.
        tool.state.value = ToolState.Downloading(6_000_000, build.bytes, 1_000_000)
        kotlinx.coroutines.delay(100)
        assertIs<ToolCardView.Ask>(app.card.value)
        tool.cancelDone!!.complete(Unit)
        withTimeout(5_000) { tool.state.first { it == ToolState.NotDownloaded } }
        kotlinx.coroutines.delay(100)
        watcher.cancel()
        assertIs<ToolCardView.Ask>(app.card.value)
        assertNull(app.downloadProgress.value)
        val after = seen.drop(1)
        assertTrue(after.none { it is ToolCardView.Downloading }, "never the download (let alone \"started in another window\") after Cancel: $after")
        // Asking again downloads afresh, started here.
        app.download()
        val again = assertIs<ToolCardView.Downloading>(app.awaitCard("downloading again") { it is ToolCardView.Downloading })
        assertEquals(false, again.joined)
    }

    @Test
    fun tryAgainShowsTheDownloadAtOnceNotTheOldError() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ToolState.Failed(ToolFailure.Offline))
        val app = app(tool)
        app.openHere(traceA)
        app.download()
        app.awaitCard("downloading") { it is ToolCardView.Downloading }
        awaitDownloadRunning(tool)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        app.awaitCard("offline") { it is ToolCardView.DownloadFailed }
        // Try again; the tool hasn't started the download yet (still Failed).
        tool.downloadGate = CompletableDeferred()
        app.download()
        val pending = assertIs<ToolCardView.Downloading>(app.awaitCard("pending download") { it !is ToolCardView.DownloadFailed })
        assertEquals(ToolCardView.Downloading(0, build.bytes, 0, joined = false), pending)
        assertIs<ToolState.Failed>(tool.state.value)
        tool.downloadGate!!.complete(Unit)
        awaitDownloadRunning(tool, 2)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        app.awaitCard("offline again") { it is ToolCardView.DownloadFailed }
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
    fun offlineShowsItsErrorAndBackAsksAgain() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val app = app(tool)
        app.openHere(traceA)
        app.download()
        app.awaitCard("downloading") { it is ToolCardView.Downloading }
        awaitDownloadRunning(tool)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        app.awaitCard("offline") { it == ToolCardView.DownloadFailed(ToolFailure.Offline, build.bytes) }
        app.back()
        app.awaitCard("ask") { it is ToolCardView.Ask }
        // Try again from the error downloads once more.
        app.download()
        app.awaitCard("downloading again") { it is ToolCardView.Downloading }
        awaitDownloadRunning(tool, 2)
        assertEquals(2, tool.downloads)
    }

    @Test
    fun anEarlierFailureStillAsksFirst() = runBlocking<Unit> {
        val app = app(FakeTraceTool(initial = ToolState.Failed(ToolFailure.ChecksumMismatch)))
        app.openHere(traceA)
        app.awaitCard("ask") { it is ToolCardView.Ask }
    }

    @Test
    fun noBuildForThisComputerSaysSo() = runBlocking<Unit> {
        val app = app(FakeTraceTool(build = null, initial = ToolState.Failed(ToolFailure.Unsupported)))
        app.openHere(traceA)
        app.awaitCard("unsupported") { it == ToolCardView.DownloadFailed(ToolFailure.Unsupported, 0) }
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
        // The phase, not the card: the card is derived on another thread and can still show A's Ready for a moment.
        withTimeout(10_000) { app.phase.first { it is InAppPhase.Ready && it.trace == traceB } }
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
    fun readsTheProcessorsProgressLines() {
        assertEquals(12_340_000L, loadedBytes("Loading trace: 12.34 MB"))
        assertEquals(38_400_000L, loadedBytes("Trace loaded: 38.40 MB in 1.2s (32.0 MB/s)"))
        assertNull(loadedBytes("[HTTP] Starting HTTP server on 127.0.0.1:41234"))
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
