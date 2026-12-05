package com.programmersbox.scrcpyviewer.bugreport.trace

import com.programmersbox.scrcpyviewer.ui.bugreport.FakeStarter
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TraceSessionsTest {
    private val dir: Path = createTempDirectory("trace-sessions")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
    private val ready = ToolState.Ready(dir.resolve("v59.1/trace_processor_shell"), "v59.1", build.bytes)
    private val file = dir.resolve("a.pftrace").also { it.writeText("trace") }
    private val key = TraceKey.File(file.toAbsolutePath().normalize())
    private val resolve: suspend () -> Path = { file }
    private val closed = Collections.synchronizedList(mutableListOf<AutoCloseable>())
    private val firstClosed = CompletableDeferred<Unit>()

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private fun sessions(tool: FakeTraceTool, starter: FakeStarter = FakeStarter()) =
        TraceSessions(tool, scope, starter.start) { closed += it; firstClosed.complete(Unit) }

    private suspend fun StateFlow<TraceLoad>.await(what: String, test: (TraceLoad) -> Boolean): TraceLoad =
        try {
            withTimeout(10_000) { first(test) }
        } catch (e: Exception) {
            throw AssertionError("$what; state is $value", e)
        }

    @Test
    fun twoAcquiresShareOneSession() = runBlocking<Unit> {
        val starter = FakeStarter()
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val a = s.acquire(key, resolve)
        val b = s.acquire(key, resolve)
        val ra = assertIs<TraceLoad.Ready>(a.state.await("a ready") { it is TraceLoad.Ready })
        val rb = assertIs<TraceLoad.Ready>(b.state.await("b ready") { it is TraceLoad.Ready })
        assertEquals(1, starter.starts.size)
        assertSame(ra.trace, rb.trace)
        assertEquals(setOf<TraceKey>(key), s.loaded.value)
    }

    @Test
    fun releasingOneKeepsTheOther() = runBlocking<Unit> {
        val s = sessions(FakeTraceTool(initial = ready))
        val a = s.acquire(key, resolve)
        val b = s.acquire(key, resolve)
        a.state.await("ready") { it is TraceLoad.Ready }
        a.release()
        a.release()
        assertTrue(closed.isEmpty(), "still held by the second")
        assertEquals(setOf<TraceKey>(key), s.loaded.value)
        b.release()
        assertEquals(1, closed.size)
        assertTrue(s.loaded.value.isEmpty())
    }

    @Test
    fun acquireAfterLastReleaseStartsFresh() = runBlocking<Unit> {
        val starter = FakeStarter()
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val a = s.acquire(key, resolve)
        a.state.await("ready") { it is TraceLoad.Ready }
        a.release()
        val b = s.acquire(key, resolve)
        b.state.await("ready again") { it is TraceLoad.Ready }
        assertEquals(2, starter.starts.size)
        assertEquals(1, closed.size)
    }

    @Test
    fun releaseWhileReadingCancelsAndClosesStarted() = runBlocking<Unit> {
        val starter = FakeStarter()
        val gate = CompletableDeferred<Unit>()
        starter.gate = gate
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val h = s.acquire(key, resolve)
        withTimeout(10_000) { starter.started.await() }
        h.release()
        assertTrue(s.loaded.value.isEmpty())
        gate.complete(Unit)
        withTimeout(10_000) { firstClosed.await() }
        assertEquals(1, closed.size)
        assertSame(starter.sessions.single(), closed.single())
        assertTrue(s.loaded.value.isEmpty())
    }

    @Test
    fun waitsForToolThenReads() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val starter = FakeStarter(hold = true)
        val s = sessions(tool, starter)
        val h = s.acquire(key, resolve)
        assertEquals(TraceLoad.WaitingForTool, h.state.value)
        tool.state.value = ready
        h.state.await("reading") { it is TraceLoad.Reading }
        starter.hold = false
    }

    @Test
    fun toolTurningReadyEndsInReady() = runBlocking<Unit> {
        val tool = FakeTraceTool(scanned = false)
        val s = sessions(tool)
        val h = s.acquire(key, resolve)
        tool.state.value = ready
        assertEquals(TraceLoad.WaitingForTool, h.state.value, "not scanned yet")
        tool.scanned.value = true
        val r = assertIs<TraceLoad.Ready>(h.state.await("ready") { it is TraceLoad.Ready })
        assertEquals("v59.1", r.trace.version)
        assertEquals(10_000_000_000, r.trace.summary.durationNs)
    }

    @Test
    fun resolveFailureIsFailed() = runBlocking<Unit> {
        val s = sessions(FakeTraceTool(initial = ready))
        val h = s.acquire(key) { throw NoSuchFileException(file.toString()) }
        val f = assertIs<TraceLoad.Failed>(h.state.await("failed") { it is TraceLoad.Failed })
        assertEquals("File not found: a.pftrace", f.message)
    }

    @Test
    fun badTraceIsFailed() = runBlocking<Unit> {
        val starter = FakeStarter(fail = TraceProcessorStartException("trace processor stopped (exit code 1)"))
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val h = s.acquire(key, resolve)
        val f = assertIs<TraceLoad.Failed>(h.state.await("failed") { it is TraceLoad.Failed })
        assertEquals("trace processor stopped (exit code 1)", f.message)
    }

    @Test
    fun retryRestartsAFailedLoadForEveryHolder() = runBlocking<Unit> {
        val starter = FakeStarter(fail = TraceProcessorStartException("trace processor stopped (exit code 1)"))
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val a = s.acquire(key, resolve)
        val b = s.acquire(key, resolve)
        a.state.await("failed") { it is TraceLoad.Failed }
        starter.fail = null
        s.retry(key)
        a.state.await("a ready after retry") { it is TraceLoad.Ready }
        b.state.await("b ready after retry") { it is TraceLoad.Ready }
        assertEquals(2, starter.starts.size)
        s.retry(key)
        assertEquals(2, starter.starts.size, "a retry of a load that didn't fail does nothing")
    }

    /** A stuck session is replaced once for every holder; a request naming a replaced session does nothing. */
    @Test
    fun reloadRestartsAStuckSessionOnce() = runBlocking<Unit> {
        val starter = FakeStarter()
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val a = s.acquire(key, resolve)
        val b = s.acquire(key, resolve)
        val stuck = assertIs<TraceLoad.Ready>(a.state.await("ready") { it is TraceLoad.Ready }).trace.queries
        s.reload(key, stuck)
        s.reload(key, stuck)
        val fresh = assertIs<TraceLoad.Ready>(a.state.await("a ready again") { it is TraceLoad.Ready && it.trace.queries !== stuck })
        b.state.await("b on the new session") { it is TraceLoad.Ready && it.trace.queries === fresh.trace.queries }
        assertEquals(2, starter.starts.size, "restarted once")
        firstClosed.await()
        assertSame(stuck, closed.first(), "the stuck processor closed")
        s.reload(key, stuck)
        assertEquals(2, starter.starts.size, "a stale request does nothing")
    }

    @Test
    fun readingReportsBytes() = runBlocking<Unit> {
        val starter = FakeStarter(progress = listOf("Loading trace: 12.50 MB"), hold = true)
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val h = s.acquire(key, resolve)
        val r = h.state.await("bytes") { it is TraceLoad.Reading && it.loadedBytes != null }
        assertEquals(TraceLoad.Reading(12_500_000), r)
    }

    /**
     * The start is held at the gate while Reading is checked: the state is a StateFlow, so without the gate the load
     * could pass Reading on to Ready before the await looked, and the await would wait for a state already gone.
     */
    @Test
    fun updateAvailableWaitsUntilKeepInstalled() = runBlocking<Unit> {
        val installed = ToolState.Ready(dir.resolve("v50.0/trace_processor_shell"), "v50.0", 1)
        val tool = FakeTraceTool(initial = ToolState.UpdateAvailable(installed, build))
        val starter = FakeStarter(progress = listOf("Loading trace: 1.00 MB"), version = null)
        val gate = CompletableDeferred<Unit>()
        starter.gate = gate
        val s = sessions(tool, starter)
        val h = s.acquire(key, resolve)
        val other = s.acquire(key, resolve)
        // Nothing can leave WaitingForTool before keepInstalled: the tool never turns Ready.
        assertEquals(TraceLoad.WaitingForTool, h.state.value)
        assertTrue(starter.starts.isEmpty())
        h.keepInstalled()
        withTimeout(10_000) { starter.started.await() }
        assertEquals(TraceLoad.Reading(1_000_000), h.state.await("reading") { it == TraceLoad.Reading(1_000_000) })
        assertEquals(installed.path, starter.starts.single().first)
        gate.complete(Unit)
        val r = assertIs<TraceLoad.Ready>(other.state.await("ready for every holder") { it is TraceLoad.Ready })
        assertEquals(1, starter.starts.size)
        assertEquals("v50.0", r.trace.version)
    }

    @Test
    fun keepInstalledIgnoredWhenNotUpdateAvailable() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val starter = FakeStarter()
        val s = sessions(tool, starter)
        val h = s.acquire(key, resolve)
        h.keepInstalled()
        s.keepInstalled(key)
        assertEquals(TraceLoad.WaitingForTool, h.state.value)
        // Once the tool is ready the read starts with it, not with anything keepInstalled left behind.
        tool.state.value = ready
        h.state.await("ready") { it is TraceLoad.Ready }
        assertEquals(ready.path, starter.starts.single().first)
    }

    @Test
    fun releaseWhileWaitingForToolNeverStarts() = runBlocking<Unit> {
        val tool = FakeTraceTool()
        val starter = FakeStarter()
        val s = sessions(tool, starter)
        val first = s.acquire(key, resolve)
        first.release()
        assertTrue(s.loaded.value.isEmpty())
        // A second trace reaching Ready shows the tool did turn ready, and the released one did not start.
        val otherFile = dir.resolve("b.pftrace").also { it.writeText("trace") }
        val second = s.acquire(TraceKey.File(otherFile), { otherFile })
        tool.state.value = ready
        second.state.await("ready") { it is TraceLoad.Ready }
        assertEquals(1, starter.starts.size)
        assertEquals(otherFile.toRealPath(), starter.starts.single().second)
    }

    @Test
    fun releaseDuringSummaryClosesOnce() = runBlocking<Unit> {
        val querying = CompletableDeferred<Unit>()
        val session = object : TraceQueries {
            override val version: String? = "v59.1"
            override suspend fun query(sql: String): QueryRows {
                querying.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }

            override fun close() {}
        }
        val s = TraceSessions(FakeTraceTool(initial = ready), scope, { _, _, _ -> session }) {
            closed += it
            firstClosed.complete(Unit)
        }
        val h = s.acquire(key, resolve)
        withTimeout(10_000) { querying.await() }
        h.release()
        withTimeout(10_000) { firstClosed.await() }
        assertEquals(listOf<AutoCloseable>(session), closed.toList())
        assertTrue(s.loaded.value.isEmpty())
    }

    @Test
    fun equalPathsShareOneSession() = runBlocking<Unit> {
        val starter = FakeStarter()
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val a = s.acquire(key, resolve)
        val b = s.acquire(TraceKey.File(dir.resolve("x/../a.pftrace")), resolve)
        a.state.await("ready") { it is TraceLoad.Ready }
        b.state.await("ready") { it is TraceLoad.Ready }
        assertEquals(1, starter.starts.size)
    }

    /** Review focus 1: one report trace reached by `dir/./r.zip`, `dir/r.zip` and a symlinked folder is one processor. */
    @Test
    fun inReportZipSpellingsShareOneSession() = runBlocking<Unit> {
        val starter = FakeStarter()
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val reports = dir.resolve("reports").createDirectories()
        val zip = reports.resolve("r.zip").also { it.writeText("zip") }
        val link = Files.createSymbolicLink(dir.resolve("linked"), reports)
        val a = s.acquire(TraceKey.InReport(reports.resolve("./r.zip"), "FS/data/misc/perfetto-traces/t.pftrace"), resolve)
        val b = s.acquire(TraceKey.InReport(zip, "FS/data/misc/perfetto-traces/t.pftrace"), resolve)
        val c = s.acquire(TraceKey.InReport(link.resolve("r.zip"), "FS/data/misc/perfetto-traces/t.pftrace"), resolve)
        a.state.await("a ready") { it is TraceLoad.Ready }
        b.state.await("b ready") { it is TraceLoad.Ready }
        c.state.await("c ready") { it is TraceLoad.Ready }
        assertEquals(1, starter.starts.size)
        assertEquals(1, s.loaded.value.size)
        assertEquals(a.key, c.key)
    }

    @Test
    fun readsTheProcessorsProgressLines() {
        assertEquals(12_340_000L, loadedBytes("Loading trace: 12.34 MB"))
        assertEquals(38_400_000L, loadedBytes("Trace loaded: 38.40 MB in 1.2s (32.0 MB/s)"))
        assertNull(loadedBytes("[HTTP] Starting HTTP server on 127.0.0.1:41234"))
    }
}
