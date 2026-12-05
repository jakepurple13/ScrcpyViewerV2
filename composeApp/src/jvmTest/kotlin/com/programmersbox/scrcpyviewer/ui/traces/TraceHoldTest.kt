package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorStartException
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeStarter
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** One view's hold on one trace: the Traces panel, a trace window and the report all use it. */
class TraceHoldTest {
    private val dir: Path = createTempDirectory("trace-hold")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
    private val ready = ToolState.Ready(dir.resolve("v59.1/trace_processor_shell"), "v59.1", build.bytes)
    private val a = TraceKey.File(dir.resolve("a.pftrace").also { it.writeText("a") }.toAbsolutePath().normalize())
    private val b = TraceKey.File(dir.resolve("b.pftrace").also { it.writeText("b") }.toAbsolutePath().normalize())
    private val closed = Collections.synchronizedList(mutableListOf<AutoCloseable>())
    private val starter = FakeStarter()
    private val sessions = TraceSessions(FakeTraceTool(initial = ready), scope, starter.start) { closed += it }
    private val hold = TraceHold(sessions) { k -> (k as TraceKey.File).path }

    @AfterTest
    fun tearDown() {
        hold.release()
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private suspend fun StateFlow<TraceLoad>.await(what: String, test: (TraceLoad) -> Boolean): TraceLoad =
        try {
            withTimeout(10_000) { first(test) }
        } catch (e: Exception) {
            throw AssertionError("$what; state is $value", e)
        }

    @Test
    fun holdReleasesPreviousFirst() = runBlocking<Unit> {
        hold.hold(a)
        assertEquals(a, hold.key.value)
        assertNotNull(hold.handle.value).state.await("a ready") { it is TraceLoad.Ready }
        hold.hold(b)
        // Released at the call, before b has loaded: a's processor is already closed.
        assertEquals(1, closed.size, "a's processor stopped at once")
        assertEquals(setOf<TraceKey>(b), sessions.loaded.value)
        assertEquals(b, hold.key.value)
        val h = assertNotNull(hold.handle.value)
        assertEquals(b, h.key)
        h.state.await("b ready") { it is TraceLoad.Ready }
    }

    /**
     * A view that moved to another trace while its SQL probe waited still reloads the trace that got stuck, which a
     * trace window keeps showing.
     */
    @Test
    fun reloadFollowsTheStuckTraceAfterSwitching() = runBlocking<Unit> {
        val window = TraceHold(sessions) { k -> (k as TraceKey.File).path }
        try {
            window.hold(a)
            hold.hold(a)
            val stuck = (assertNotNull(hold.handle.value).state.await("a ready") { it is TraceLoad.Ready } as TraceLoad.Ready).trace.queries
            hold.hold(b)
            assertNotNull(hold.handle.value).state.await("b ready") { it is TraceLoad.Ready }
            val starts = starter.starts.size
            hold.reload(stuck)
            assertNotNull(window.handle.value).state.await("a read again") { it is TraceLoad.Ready && it.trace.queries !== stuck }
            assertEquals(starts + 1, starter.starts.size, "a restarted, b untouched")
        } finally {
            window.release()
        }
    }

    @Test
    fun sameKeyIsNoOp() = runBlocking<Unit> {
        hold.hold(a)
        val first = assertNotNull(hold.handle.value)
        first.state.await("ready") { it is TraceLoad.Ready }
        hold.hold(a)
        hold.hold(TraceKey.File(dir.resolve("x/../a.pftrace")))
        assertSame(first, hold.handle.value)
        assertEquals(1, starter.starts.size)
        assertTrue(closed.isEmpty())
    }

    /** The new handle comes before the old one goes, so the shared session never ends; then it loads again. */
    @Test
    fun retryKeepsSessionThenRestarts() = runBlocking<Unit> {
        starter.fail = TraceProcessorStartException("trace processor stopped (exit code 1)")
        hold.hold(a)
        val old = assertNotNull(hold.handle.value)
        old.state.await("failed") { it is TraceLoad.Failed }
        starter.fail = null
        val seen = Collections.synchronizedList(mutableListOf<Set<TraceKey>>())
        val watch = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { sessions.loaded.collect { seen += it } }
        hold.retry()
        val fresh = assertNotNull(hold.handle.value)
        assertTrue(fresh !== old, "a new handle, so the viewer starts over")
        fresh.state.await("ready after retry") { it is TraceLoad.Ready }
        watch.cancel()
        assertEquals(2, starter.starts.size)
        assertTrue(seen.none { it.isEmpty() }, "loaded never empty between: $seen")
        assertEquals(setOf<TraceKey>(a), sessions.loaded.value)
    }

    @Test
    fun releaseIsIdempotent() = runBlocking<Unit> {
        hold.hold(a)
        assertNotNull(hold.handle.value).state.await("ready") { it is TraceLoad.Ready }
        hold.release()
        hold.release()
        assertNull(hold.key.value)
        assertNull(hold.handle.value)
        assertTrue(sessions.loaded.value.isEmpty())
        assertEquals(1, closed.size)
        hold.retry()
        assertEquals(1, starter.starts.size, "a retry with nothing held does nothing")
    }
}
