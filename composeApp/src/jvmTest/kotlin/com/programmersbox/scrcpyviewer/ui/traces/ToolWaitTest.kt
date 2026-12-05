package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * One view's side of the app-wide trace processor download ([ToolWait]), read through the card it shows
 * ([waitingCardView] for its flags and the tool's state). Ported from the bug report's built-in trace, whose download
 * cases these were.
 */
class ToolWaitTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val build = TraceProcessorManifest.builds.values.first { it.platform.name == "MacArm64" }
    private val ready = ToolState.Ready(Path.of("/tools/v59.1/trace_processor_shell"), "v59.1", build.bytes)
    private val traceBytes = 40_000_000L

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun card(wait: ToolWait, tool: FakeTraceTool): ToolCardView =
        waitingCardView(wait.flags.value, tool.state.value, tool.scanned.value, tool, traceBytes)

    private suspend fun awaitCard(wait: ToolWait, tool: FakeTraceTool, what: String, test: (ToolCardView) -> Boolean): ToolCardView =
        try {
            withTimeout(10_000) {
                combine(wait.flags, tool.state, tool.scanned) { f, s, scanned -> waitingCardView(f, s, scanned, tool, traceBytes) }
                    .first(test)
            }
        } catch (e: Exception) {
            throw AssertionError("$what; card is ${card(wait, tool)}", e)
        }

    /**
     * Waits until the fake's download call has started the download ([FakeTraceTool.download] counts it, then moves
     * the state to Downloading). The pending card shows Downloading before that, so a test that writes the state
     * after only the card would race the fake's own write on a slow runner, and lose its value to it.
     */
    private suspend fun awaitToolDownloading(tool: FakeTraceTool, downloads: Int = 1) {
        withTimeout(10_000) { while (tool.downloads < downloads || tool.state.value !is ToolState.Downloading) delay(5) }
    }

    @Test
    fun checksUntilScannedThenAsks() = runBlocking<Unit> {
        val tool = FakeTraceTool(scanned = false)
        val wait = ToolWait(tool, scope)
        awaitCard(wait, tool, "checking") { it == ToolCardView.Checking }
        tool.scanned.value = true
        val ask = assertIs<ToolCardView.Ask>(awaitCard(wait, tool, "ask") { it is ToolCardView.Ask })
        assertEquals(build.bytes, ask.bytes)
        assertEquals("macOS arm64", ask.platform)
    }

    @Test
    fun downloadFollowsThenReady() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val wait = ToolWait(tool, scope)
        awaitCard(wait, tool, "ask") { it is ToolCardView.Ask }
        wait.download()
        awaitCard(wait, tool, "downloading") { it is ToolCardView.Downloading }
        awaitToolDownloading(tool)
        assertEquals(1, tool.downloads)
        tool.state.value = ToolState.Downloading(build.bytes / 2, build.bytes, 4_000_000)
        val dl = assertIs<ToolCardView.Downloading>(
            awaitCard(wait, tool, "half") { (it as? ToolCardView.Downloading)?.bytes == build.bytes / 2 },
        )
        assertEquals(false, dl.joined, "started here")
        tool.state.value = ToolState.Verifying
        awaitCard(wait, tool, "verifying") { it == ToolCardView.Verifying("v59.1") }
        tool.state.value = ready
        // Ready: the host starts reading at once.
        awaitCard(wait, tool, "reading") { it == ToolCardView.Reading(null, traceBytes) }
        withTimeout(5_000) { wait.flags.first { !it.pending } }
    }

    @Test
    fun anotherViewsDownloadIsJoined() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val first = ToolWait(tool, scope)
        first.download()
        awaitCard(first, tool, "downloading here") { it is ToolCardView.Downloading && !it.joined }
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Downloading(1_000_000, build.bytes, 2_000_000)
        // A view opened while the download runs follows it, started elsewhere.
        val second = ToolWait(tool, scope)
        val dl = assertIs<ToolCardView.Downloading>(awaitCard(second, tool, "joined") { it is ToolCardView.Downloading })
        assertTrue(dl.joined, "started in another view")
        delay(100)
        assertEquals(1, tool.downloads, "no second download")
        tool.state.value = ready
        awaitCard(second, tool, "reading") { it is ToolCardView.Reading }
    }

    @Test
    fun cancelStopsAndSaysNothingWasSaved() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val wait = ToolWait(tool, scope)
        // Subscribed before Cancel: a notice with no collector yet is dropped, as the viewer collects from its start.
        val notice = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(10_000) { wait.notices.first() } }
        wait.download()
        awaitCard(wait, tool, "downloading") { it is ToolCardView.Downloading }
        awaitToolDownloading(tool)
        wait.cancel()
        assertEquals(1, tool.cancels)
        assertEquals(DownloadCanceledText, notice.await())
        awaitCard(wait, tool, "ask again") { it is ToolCardView.Ask }
    }

    @Test
    fun downloadDuringCancelCleanupNeverSaysJoined() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val wait = ToolWait(tool, scope)
        wait.download()
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Downloading(5_000_000, build.bytes, 1_000_000)
        awaitCard(wait, tool, "downloading") { (it as? ToolCardView.Downloading)?.bytes == 5_000_000L }
        wait.cancel()
        awaitCard(wait, tool, "ask") { it is ToolCardView.Ask }
        val seen = Collections.synchronizedList(mutableListOf<ToolCardView>())
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            combine(wait.flags, tool.state, tool.scanned) { f, s, scanned -> waitingCardView(f, s, scanned, tool, traceBytes) }
                .collect { seen += it }
        }
        wait.download()
        tool.cancelDone!!.complete(Unit)
        awaitCard(wait, tool, "downloading again") { it is ToolCardView.Downloading }
        delay(100)
        watcher.cancel()
        val joined = seen.filterIsInstance<ToolCardView.Downloading>().filter { it.joined }
        assertTrue(joined.isEmpty(), "never \"started in another window\": $seen")
    }

    @Test
    fun cancelAsksAtOnceWhileToolStillStops() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val wait = ToolWait(tool, scope)
        wait.download()
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Downloading(5_000_000, build.bytes, 1_000_000)
        awaitCard(wait, tool, "downloading") { (it as? ToolCardView.Downloading)?.bytes == 5_000_000L }
        val seen = Collections.synchronizedList(mutableListOf<ToolCardView>())
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            combine(wait.flags, tool.state, tool.scanned) { f, s, scanned -> waitingCardView(f, s, scanned, tool, traceBytes) }
                .collect { seen += it }
        }
        wait.cancel()
        awaitCard(wait, tool, "ask while the tool still downloads") { it is ToolCardView.Ask }
        assertIs<ToolState.Downloading>(tool.state.value, "the tool hasn't stopped yet")
        // The tool keeps publishing progress until its cleanup runs; the card still asks.
        tool.state.value = ToolState.Downloading(6_000_000, build.bytes, 1_000_000)
        delay(100)
        assertIs<ToolCardView.Ask>(card(wait, tool))
        tool.cancelDone!!.complete(Unit)
        withTimeout(5_000) { tool.state.first { it == ToolState.NotDownloaded } }
        delay(100)
        watcher.cancel()
        assertIs<ToolCardView.Ask>(card(wait, tool))
        // From the first ask on: the watcher subscribes on another thread, so how many download cards it saw first varies.
        val after = seen.dropWhile { it !is ToolCardView.Ask }
        assertTrue(after.isNotEmpty(), "the ask after Cancel: $seen")
        assertTrue(after.none { it is ToolCardView.Downloading }, "never the download after Cancel: $after")
        // Asking again downloads afresh, started here.
        wait.download()
        val again = assertIs<ToolCardView.Downloading>(awaitCard(wait, tool, "downloading again") { it is ToolCardView.Downloading })
        assertEquals(false, again.joined)
    }

    @Test
    fun tryAgainShowsDownloadAtOnce() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ToolState.Failed(ToolFailure.Offline))
        val wait = ToolWait(tool, scope)
        wait.download()
        awaitCard(wait, tool, "downloading") { it is ToolCardView.Downloading }
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        awaitCard(wait, tool, "offline") { it is ToolCardView.DownloadFailed }
        // Try again; the tool hasn't started the download yet (still Failed).
        tool.downloadGate = CompletableDeferred()
        wait.download()
        val pending = awaitCard(wait, tool, "pending download") { it !is ToolCardView.DownloadFailed }
        assertEquals(ToolCardView.Downloading(0, build.bytes, 0, joined = false), pending)
        assertIs<ToolState.Failed>(tool.state.value)
        tool.downloadGate!!.complete(Unit)
        awaitToolDownloading(tool, downloads = 2)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        awaitCard(wait, tool, "offline again") { it is ToolCardView.DownloadFailed }
    }

    @Test
    fun offlineErrorThenBackAsks() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val wait = ToolWait(tool, scope)
        wait.download()
        awaitCard(wait, tool, "downloading") { it is ToolCardView.Downloading }
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Failed(ToolFailure.Offline)
        awaitCard(wait, tool, "offline") { it == ToolCardView.DownloadFailed(ToolFailure.Offline, build.bytes) }
        wait.back()
        awaitCard(wait, tool, "ask") { it is ToolCardView.Ask }
        // Try again from the ask downloads once more.
        wait.download()
        awaitCard(wait, tool, "downloading again") { it is ToolCardView.Downloading }
        withTimeout(5_000) { while (tool.downloads < 2) delay(5) }
        assertEquals(2, tool.downloads)
    }

    @Test
    fun earlierFailureStillAsksFirst() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ToolState.Failed(ToolFailure.ChecksumMismatch))
        awaitCard(ToolWait(tool, scope), tool, "ask") { it is ToolCardView.Ask }
    }

    @Test
    fun noBuildSaysUnsupported() = runBlocking<Unit> {
        val tool = FakeTraceTool(build = null, initial = ToolState.Failed(ToolFailure.Unsupported))
        awaitCard(ToolWait(tool, scope), tool, "unsupported") { it == ToolCardView.DownloadFailed(ToolFailure.Unsupported, 0) }
    }

    @Test
    fun updateOffersKeepInstalled() = runBlocking<Unit> {
        val old = ToolState.Ready(Path.of("/tools/v58.0/trace_processor_shell"), "v58.0", 1)
        val tool = FakeTraceTool(initial = ToolState.UpdateAvailable(old, build))
        awaitCard(ToolWait(tool, scope), tool, "update") { it == ToolCardView.Update("v58.0", "v59.1", build.bytes) }
        assertEquals(0, tool.downloads)
    }

    @Test
    fun staleCancelNeverHidesALaterDownload() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val wait = ToolWait(tool, scope)
        wait.download()
        awaitToolDownloading(tool)
        tool.state.value = ToolState.Downloading(5_000_000, build.bytes, 1_000_000)
        awaitCard(wait, tool, "downloading") { (it as? ToolCardView.Downloading)?.bytes == 5_000_000L }
        wait.cancel()
        tool.cancelDone!!.complete(Unit)
        withTimeout(5_000) { tool.state.first { it == ToolState.NotDownloaded } }
        withTimeout(5_000) { wait.flags.first { !it.canceling } }
        // Another view downloads later: this one follows it, started elsewhere, not the ask of a cancel long done.
        tool.state.value = ToolState.Downloading(1_000_000, build.bytes, 1_000_000)
        val dl = assertIs<ToolCardView.Downloading>(awaitCard(wait, tool, "joined") { it is ToolCardView.Downloading })
        assertTrue(dl.joined)
    }
}
