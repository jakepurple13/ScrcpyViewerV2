package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TabLoadsTest {

    @Test
    fun loadsOnceAndKeeps() = runTest {
        val loads = TabLoads(backgroundScope)
        var runs = 0
        val first = loads.load(TraceTab.Info) { ++runs }
        assertEquals(FactsLoad.Loading, first.value, "loading until the block answers")
        runCurrent()
        assertEquals(FactsLoad.Done(1), first.value)
        // Another tab opens and the first one opens again: the answer is kept, the block doesn't run again.
        loads.load(TraceTab.Timeline) { "timeline" }
        runCurrent()
        val again = loads.load(TraceTab.Info) { ++runs }
        runCurrent()
        assertSame(first, again, "the same state")
        assertEquals(FactsLoad.Done(1), again.value)
        assertEquals(1, runs)
    }

    /** Review Focus 4: switching tabs cancels the running query, and a cancelled block never publishes. */
    @Test
    fun switchingTabsCancelsQuery() = runTest {
        val loads = TabLoads(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        // A block that finishes even when cancelled (a processor call that can't be interrupted).
        val overview = loads.load(TraceTab.Overview) {
            runs++
            withContext(NonCancellable) { gate.await() }
            "overview"
        }
        runCurrent()
        loads.load(TraceTab.Info) { "info" }
        gate.complete(Unit)
        runCurrent()
        assertEquals(FactsLoad.Loading, overview.value, "the cancelled block's answer isn't published")
        // Opened again, the tab asks again and gets its answer, in the same state.
        val again = loads.load(TraceTab.Overview) {
            runs++
            "overview"
        }
        runCurrent()
        assertSame(overview, again)
        assertEquals(FactsLoad.Done("overview"), again.value)
        assertEquals(2, runs)

        // Closing the trace cancels every load: nothing is published after it.
        val late = CompletableDeferred<Unit>()
        val info2 = loads.load(TraceTab.Timeline) {
            withContext(NonCancellable) { late.await() }
            "late"
        }
        runCurrent()
        loads.cancelAll()
        late.complete(Unit)
        runCurrent()
        assertEquals(FactsLoad.Loading, info2.value)
    }

    @Test
    fun failureIsShownNotThrown() = runTest {
        val loads = TabLoads(backgroundScope)
        val failed = loads.load<String>(TraceTab.Info) { throw QueryException("no such table: android_logs") }
        runCurrent()
        assertEquals(FactsLoad.Failed("no such table: android_logs"), failed.value)
        // A failure isn't kept: opened again, the tab asks again.
        val again = loads.load(TraceTab.Info) { "ok" }
        runCurrent()
        assertEquals(FactsLoad.Done("ok"), again.value)
    }

    @Test
    fun tabsWithoutTheirSourcesAreDimmed() {
        val sourcesOf = { tab: TraceTab -> if (tab == TraceTab.Info) setOf(DataSource.Logcat, DataSource.JavaHeap) else emptySet() }
        assertEquals(setOf(TraceTab.Info), dimmedTabs(setOf(DataSource.Scheduling), sourcesOf), "none of its sources")
        assertTrue(dimmedTabs(setOf(DataSource.Logcat), sourcesOf).isEmpty(), "one of its sources lights it")
        assertTrue(dimmedTabs(null, sourcesOf).isEmpty(), "nothing dimmed until the sources are known")
        val bare = dimmedTabs(emptySet())
        assertTrue(listOf(TraceTab.Overview, TraceTab.Timeline, TraceTab.Info).none { it in bare }, "Overview, Timeline and Trace info are always lit")
        assertTrue(TraceTab.Frames in bare, "Frames without a frame timeline is dimmed")
        assertTrue(TraceTab.Frames !in dimmedTabs(setOf(DataSource.FrameTimeline)), "and lit with one")
        assertTrue(TraceTab.Memory in bare, "Memory without memory counters is dimmed")
        assertTrue(TraceTab.Memory !in dimmedTabs(emptySet(), lit = setOf(TraceTab.Memory)), "unless lit another way (GC slices)")
        val battery = setOf(DataSource.BatteryCounters)
        assertTrue(TraceTab.Power in dimmedTabs(battery, dark = setOf(TraceTab.Power)), "dark: dimmed though its source is there")
        assertTrue(TraceTab.Power !in dimmedTabs(battery), "lit by its source otherwise")
        assertTrue(dimmedTabs(null, dark = setOf(TraceTab.Power)).isEmpty(), "nothing dimmed until the sources are known")
    }
}
