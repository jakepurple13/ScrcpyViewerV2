package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessionStarter
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A report window's trace, held through the shared sessions: one at a time, auto-held first, shared with other views. */
class ReportTraceTest {
    private val dir: Path = createTempDirectory("report-trace")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
    private val ready = ToolState.Ready(dir.resolve("v59.1/trace_processor_shell"), "v59.1", build.bytes)
    private val zip: Path = dir.resolve("r.zip").also { it.writeText("zip") }
    private val traceA = TraceFile("FS/data/misc/perfetto-traces/a.pftrace", "a.pftrace", 10)
    private val traceB = TraceFile("FS/data/misc/perfetto-traces/b.pftrace", "b.pftrace", 20)
    private val traceC = TraceFile("FS/data/misc/perfetto-traces/c.pftrace", "c.pftrace", 30)
    private val data = TraceData(listOf(traceA, traceB, traceC), null)
    private val closed = Collections.synchronizedList(mutableListOf<AutoCloseable>())

    /** Each entry's file on disk, as `TraceLibrary.resolve` would give it. */
    private val resolve: suspend (TraceKey) -> Path = { k ->
        val name = (k as TraceKey.InReport).entry.substringAfterLast('/')
        dir.resolve(name).also { it.writeText(name) }
    }

    private val made = mutableListOf<ReportTrace>()

    private fun reportTrace(tool: FakeTraceTool, sessions: TraceSessions) =
        ReportTrace(zip, sessions, tool, resolve, scope).also { made += it }

    private fun sessions(tool: FakeTraceTool, start: TraceSessionStarter = FakeStarter().start) =
        TraceSessions(tool, scope, start) { closed += it }

    @AfterTest
    fun tearDown() {
        made.forEach { it.close() }
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private suspend fun <T> StateFlow<T>.await(what: String, test: (T) -> Boolean): T =
        try {
            withTimeout(10_000) { first(test) }
        } catch (e: Exception) {
            throw AssertionError("$what; value is $value", e)
        }

    @Test
    fun showFirstHoldsTheFirstTrace() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        t.showFirst(data)
        assertEquals(traceA, t.selected.value)
        val h = assertNotNull(t.handle.value)
        assertEquals(t.key(traceA), h.key)
        h.state.await("ready") { it is TraceLoad.Ready }
        assertEquals(setOf<TraceKey>(t.key(traceA)), sessions.loaded.value)
        // Already holding: a second showFirst (the section shown again) changes nothing.
        t.show(traceB)
        t.showFirst(data)
        assertEquals(traceB, t.selected.value)
        // No traces: nothing to hold.
        val empty = reportTrace(tool, sessions)
        empty.showFirst(TraceData(emptyList(), null))
        assertNull(empty.handle.value)
        assertNull(empty.selected.value)
    }

    @Test
    fun closeTraceStopsAutoHold() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        t.showFirst(data)
        assertNotNull(t.handle.value).state.await("ready") { it is TraceLoad.Ready }
        t.closeTrace()
        assertTrue(t.closedByUser.value)
        assertNull(t.handle.value)
        assertNull(t.selected.value)
        assertTrue(sessions.loaded.value.isEmpty(), "released")
        // The section shown again: still closed.
        t.showFirst(data)
        assertNull(t.handle.value)
        // Open here picks a trace again, and auto-hold is back on.
        t.show(traceB)
        assertFalse(t.closedByUser.value)
        assertEquals(traceB, t.selected.value)
        assertEquals(setOf<TraceKey>(t.key(traceB)), sessions.loaded.value)
    }

    @Test
    fun pickingAnotherReleasesThePrevious() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        t.show(traceA)
        assertNotNull(t.handle.value).state.await("a ready") { it is TraceLoad.Ready }
        t.show(traceB)
        assertEquals(1, closed.size, "a's processor stopped at the call")
        assertEquals(setOf<TraceKey>(t.key(traceB)), sessions.loaded.value)
        assertEquals(traceB, t.selected.value)
        assertNotNull(t.handle.value).state.await("b ready") { it is TraceLoad.Ready }
    }

    /** A late call after the window closed (an effect or a viewer callback racing disposal) holds nothing. */
    @Test
    fun noHoldAfterClose() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val starter = FakeStarter()
        val sessions = sessions(tool, starter.start)
        val t = reportTrace(tool, sessions)
        t.close()
        t.show(traceA)
        t.showFirst(data)
        t.retry()
        assertNull(t.handle.value)
        assertNull(t.selected.value)
        delay(100)
        assertTrue(sessions.loaded.value.isEmpty(), "nothing acquired")
        assertTrue(starter.starts.isEmpty(), "no processor started")
    }

    /** RF3: Open here on several cards while the first still loads: only the last card's processor stays. */
    @Test
    fun fastCardSwitchKeepsOnlyTheLast() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val running = AtomicInteger()
        // The wait loop below reads it while starts on Dispatchers.Default add to it: iterating a synchronizedList
        // there without its lock threw ConcurrentModificationException (macOS CI, PR #158).
        val starts = CopyOnWriteArrayList<Path>()
        val firstStarted = CompletableDeferred<Unit>()
        val holding: TraceSessionStarter = { _, trace, _ ->
            starts.add(trace)
            running.incrementAndGet()
            firstStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                running.decrementAndGet()
            }
        }
        val sessions = sessions(tool, holding)
        val t = reportTrace(tool, sessions)
        t.show(traceA)
        withTimeout(10_000) { firstStarted.await() }
        t.show(traceB)
        t.show(traceC)
        assertEquals(setOf<TraceKey>(t.key(traceC)), sessions.loaded.value)
        assertEquals(traceC, t.selected.value)
        // The last start runs; every earlier one was cancelled.
        withTimeout(10_000) { while (starts.none { it.fileName.toString() == "c.pftrace" } || running.get() != 1) delay(10) }
        delay(100)
        assertEquals(1, running.get(), "only c's start is running: $starts")
    }

    @Test
    fun reportAndPanelShareOneSession() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ready)
        val starter = FakeStarter()
        val sessions = sessions(tool, starter.start)
        val t = reportTrace(tool, sessions)
        t.show(traceA)
        // The Traces panel (or a trace window) holds the same trace.
        val other = sessions.acquire(t.key(traceA)) { resolve(t.key(traceA)) }
        other.state.await("ready") { it is TraceLoad.Ready }
        assertNotNull(t.handle.value).state.await("ready here too") { it is TraceLoad.Ready }
        assertEquals(1, starter.starts.size, "one processor")
        t.close()
        assertEquals(setOf<TraceKey>(t.key(traceA)), sessions.loaded.value, "still held by the other view")
        assertTrue(closed.isEmpty())
        other.release()
        assertTrue(sessions.loaded.value.isEmpty())
        assertEquals(1, closed.size)
    }

    /** RF5: the ring follows the download while the trace waits, stops at once on Cancel, and clears once open. */
    @Test
    fun ringStopsAfterCancel() = runBlocking<Unit> {
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        assertNull(t.downloadRing.value, "nothing held")
        t.show(traceA)
        t.wait.download()
        // Wait for the fake's own 0 progress write, or it can land after the half below and the ring stays at 0.
        tool.state.await("download started") { it is ToolState.Downloading }
        tool.state.value = ToolState.Downloading(build.bytes / 2, build.bytes, 1_000_000)
        assertEquals(0.5f, t.downloadRing.await("half") { it != null && it > 0f }!!, 0.01f)
        t.wait.cancel()
        // At once, while the tool still stops.
        t.downloadRing.await("no ring after cancel") { it == null }
        assertIs<ToolState.Downloading>(tool.state.value, "the tool hasn't stopped yet")
        tool.state.value = ToolState.Downloading(build.bytes * 3 / 4, build.bytes, 1_000_000)
        delay(100)
        assertNull(t.downloadRing.value, "still no ring while the tool cleans up")
        tool.cancelDone!!.complete(Unit)
        tool.state.await("stopped") { it == ToolState.NotDownloaded }
        delay(50)
        assertNull(t.downloadRing.value)
    }

    @Test
    fun ringFollowsTheDownloadThenClearsOnceOpen() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        t.show(traceA)
        t.wait.download()
        // The fake's download starts on the scope's thread and writes its own 0 progress: wait for it, or that write
        // can land after the quarter below and the ring stays at 0.
        tool.state.await("download started") { it is ToolState.Downloading }
        tool.state.value = ToolState.Downloading(build.bytes / 4, build.bytes, 1_000_000)
        assertEquals(0.25f, t.downloadRing.await("quarter") { it != null && it > 0f }!!, 0.01f)
        tool.state.value = ToolState.Verifying
        t.downloadRing.await("verifying") { it == 1f }
        tool.state.value = ready
        assertNotNull(t.handle.value).state.await("ready") { it is TraceLoad.Ready }
        t.downloadRing.await("no ring once open") { it == null }
    }

    /** A download another view started (the Traces panel) shows the ring too: this window follows it. */
    @Test
    fun ringFollowsAJoinedDownload() = runBlocking<Unit> {
        val tool = FakeTraceTool(initial = ToolState.Downloading(build.bytes / 2, build.bytes, 1_000_000))
        val sessions = sessions(tool)
        val t = reportTrace(tool, sessions)
        t.show(traceA)
        assertEquals(0.5f, t.downloadRing.await("joined") { it != null }!!, 0.01f)
        // Canceled in the other view: the tool stops, and so does the ring.
        tool.state.value = ToolState.NotDownloaded
        t.downloadRing.await("stopped") { it == null }
    }
}
