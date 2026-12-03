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
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private fun sessions(tool: FakeTraceTool, starter: FakeStarter = FakeStarter()) =
        TraceSessions(tool, scope, starter.start) { closed += it }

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
        starter.started.await()
        h.release()
        assertTrue(s.loaded.value.isEmpty())
        gate.complete(Unit)
        withTimeout(10_000) { while (closed.isEmpty()) kotlinx.coroutines.yield() }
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
    fun readingReportsBytes() = runBlocking<Unit> {
        val starter = FakeStarter(progress = listOf("Loading trace: 12.50 MB"), hold = true)
        val s = sessions(FakeTraceTool(initial = ready), starter)
        val h = s.acquire(key, resolve)
        val r = h.state.await("bytes") { it is TraceLoad.Reading && it.loadedBytes != null }
        assertEquals(TraceLoad.Reading(12_500_000), r)
    }
}
