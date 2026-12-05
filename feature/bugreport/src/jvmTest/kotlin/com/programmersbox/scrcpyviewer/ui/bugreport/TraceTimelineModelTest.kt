package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.bugreport.trace.JankFrame
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_JANK_FRAMES
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_SCHED_SLICES
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_TIMELINE_INSTANTS
import com.programmersbox.scrcpyviewer.bugreport.trace.MAX_TIMELINE_SLICES
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSlice
import com.programmersbox.scrcpyviewer.bugreport.trace.SchedSlice
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MinWindowNs
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimeWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The timeline's window and its queries, on an unconfined scope so every query runs as soon as it is asked for. */
class TraceTimelineModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val source = FakeTimelineSource()

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun aWidthAsksForTheWindowWithOnePixelsMinDur() {
        val model = source.model(scope)
        assertTrue(source.calls.isEmpty(), "nothing until the view has a width")
        model.setWidth(1000)
        // Widths go in 32 px steps (992 px), so one pixel is 1 s / 992.
        val minDur = 1_000_000_000L / 992
        assertEquals(
            listOf("sched 0 1000000000 $minDur", "slices 0 1000000000 $minDur", "instants 0 1000000000", "jank 0 1000000000"),
            source.calls,
        )
        val frame = model.frame.value
        assertEquals(2, frame.sched.size)
        assertEquals(3, frame.slices.size)
        assertEquals(1, frame.jank.size)
        assertFalse(frame.truncated)
        assertFalse(model.loading.value)
    }

    @Test
    fun zoomKeepsTheAnchorAndAsksForTheNewWindowWithAMargin() {
        val model = source.model(scope)
        model.setWidth(1000)
        source.calls.clear()
        model.zoom(0.5, anchor = 0.25)
        assertEquals(TimeWindow(125_000_000, 625_000_000, glide = true), model.window.value)
        // Half a window either side, cut at the trace's start; one pixel is now 0.5 s / 992.
        assertEquals("sched 0 875000000 ${500_000_000L / 992}", source.calls.first())
    }

    @Test
    fun zoomStopsAtTheTraceAndAtOneMicrosecond() {
        val model = source.model(scope)
        model.zoomOut()
        assertEquals(TimeWindow(0, 1_000_000_000, glide = true), model.window.value)
        repeat(40) { model.zoomIn() }
        assertEquals(MinWindowNs, model.window.value.span)
        model.fit()
        assertEquals(TimeWindow(0, 1_000_000_000, glide = true), model.window.value)
    }

    @Test
    fun panMovesByASpanFractionAndStopsAtTheEnds() {
        val model = source.model(scope)
        model.zoomIn()
        val w = model.window.value
        model.pan(0.2)
        assertEquals(w.start + w.span / 5, model.window.value.start)
        model.panBy(-10_000_000_000)
        assertEquals(TimeWindow(0, w.span, glide = false), model.window.value)
        model.panBy(10_000_000_000)
        assertEquals(1_000_000_000L, model.window.value.end)
    }

    @Test
    fun aNewerWindowCancelsTheQueryOfTheOlderOne() {
        val model = source.model(scope)
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        model.setWidth(1000)
        assertEquals(1, source.calls.size, "sched waiting")
        assertTrue(model.loading.value)
        model.zoomIn()
        assertEquals(listOf("sched 0 1000000000"), source.cancelled, "the older query was cancelled")
        // The newer window asks now, one query at a time: its sched waits, nothing else was asked yet.
        assertEquals(2, source.calls.size)
        assertTrue(source.calls[1].startsWith("sched "))
        source.gate = null
        gate.complete(Unit)
        assertEquals(listOf("sched", "sched", "slices", "instants", "jank"), source.calls.map { it.substringBefore(' ') })
        assertFalse(model.loading.value)
        assertEquals(2, model.frame.value.sched.size)
    }

    @Test
    fun aResultAtItsLimitIsMarkedTruncated() {
        source.schedRows = List(MAX_SCHED_SLICES) { SchedSlice(0, it * 1_000L, 10_000_000L, 1, "main", "com.example") }
        val model = source.model(scope)
        model.setWidth(1000)
        assertTrue(model.frame.value.truncated)
    }

    @Test
    fun theLimitNoteClearsOnTheNextFetchWithoutCpus() {
        source.cpuList = emptyList()
        source.sliceRows = List(MAX_TIMELINE_SLICES) { TraceSlice(it.toLong(), 1, it * 1_000L, 10_000_000L, "s", 0) }
        val model = source.model(scope)
        model.setWidth(1000)
        assertTrue(model.frame.value.truncated, "slices at their limit")
        source.sliceRows = listOf(source.doFrame)
        model.zoomIn()
        assertFalse(model.frame.value.truncated, "the note is gone once a fetch fits")
    }

    @Test
    fun instantsAndJankAtTheirLimitsShowTheNote() {
        source.instantRows = List(MAX_TIMELINE_INSTANTS) { TraceSlice(it.toLong(), 1, it * 1_000L, 0L, "i", 0) }
        val model = source.model(scope)
        model.setWidth(1000)
        assertTrue(model.frame.value.truncated, "instants at their limit")
        source.instantRows = emptyList()
        source.jankRows = List(MAX_JANK_FRAMES) { JankFrame(it * 1_000L, 500L, "App Deadline Missed", null) }
        model.zoomIn()
        assertTrue(model.frame.value.truncated, "jank at its limit")
        source.jankRows = emptyList()
        model.zoomOut()
        assertFalse(model.frame.value.truncated)
    }

    @Test
    fun closeStopsAsking() {
        val model = source.model(scope)
        model.setWidth(1000)
        source.calls.clear()
        model.close()
        model.zoomIn()
        assertTrue(source.calls.isEmpty())
    }

    @Test
    fun showRangeEasesToTheRangeAndPicksNothing() {
        val model = source.model(scope)
        model.pick(com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelinePick.Slice(source.doFrame, null))
        model.showRange(250_000_000, 750_000_000)
        assertEquals(TimeWindow(250_000_000, 750_000_000, glide = true), model.window.value)
        assertEquals(null, model.picked.value)
        // Past the trace's start: the same span, moved inside the trace.
        model.showRange(-100_000_000, 400_000_000)
        assertEquals(TimeWindow(0, 500_000_000, glide = true), model.window.value)
        // Longer than the trace: the whole trace.
        model.showRange(-1_000_000_000, 2_000_000_000)
        assertEquals(TimeWindow(0, 1_000_000_000, glide = true), model.window.value)
    }
}
