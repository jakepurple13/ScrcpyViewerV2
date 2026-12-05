package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineCanvasTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineShownWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer
import com.programmersbox.scrcpyviewer.ui.traces.TraceHeader
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import com.programmersbox.scrcpyviewer.ui.traces.TraceTabDimmed
import com.programmersbox.scrcpyviewer.ui.traces.traceTabCountTag
import com.programmersbox.scrcpyviewer.ui.traces.traceTabTag
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartPlotTag
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/** The Frames tab inside the viewer, on a fake frame timeline (see [FramesDb]), at 360, 520, 700 and 1000 dp. */
class FramesTabSceneTest {
    private val source = FakeTimelineSource()
    private val dbs = mutableListOf<FramesDb>()

    /** 40 frames, three of them janky; the first janky one at 500 ms, 48 ms long. */
    private val frames = (0 until 40).map { i -> FakeFrame(i * 20 * MS, 9 * MS) }.map { f ->
        when (f.ts) {
            500 * MS -> f.copy(dur = 48 * MS, jankType = "App Deadline Missed")
            600 * MS -> f.copy(dur = 30 * MS, jankType = "Display HAL", layer = null)
            700 * MS -> f.copy(dur = 25 * MS, jankType = "Dropped Frame")
            else -> f
        }
    }

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun viewer(
        width: Int,
        db: FramesDb = FramesDb(frames, List(40) { 11_111_111L }),
        onRecordAgain: ((TraceSource) -> Unit)? = null,
        height: Int = 800,
        block: SceneDriver.() -> Unit,
    ) {
        dbs += db
        val trace = LoadedTrace(
            db, TraceTimeline(db::query), source.bounds, source.cpuList, source.trackList, hasJank = true,
            TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
        )
        tabScene(width, height = height, content = {
            ReadyViewer(trace, TraceKey.File(Path.of("/tmp/a15.perfetto-trace")), TraceHeader("a15", "meta"), {}, true, onRecordAgain)
        }, block = block)
    }

    private fun SceneDriver.openFrames() {
        click(TraceTab.Frames.label)
        frames(60)
    }

    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.1f && abs(a.green - b.green) < 0.1f && abs(a.blue - b.blue) < 0.1f

    @Test
    fun tabLabelShowsRedJankCount() {
        for (w in TabWidths) {
            val db = FramesDb(frames)
            viewer(w, db) {
                val count = tagged(traceTabCountTag(TraceTab.Frames))
                assertEquals(listOf("3"), count.flatMap { it.texts() }, "$w: the janky frames before the tab opens")
                assertTrue(tagged(traceTabTag(TraceTab.Overview)).isNotEmpty(), "$w: still on Overview")
                assertTrue(db.asked.none { "OFFSET" in it || "GROUP BY bar" in it }, "$w: only the count asked before Frames opens")
            }
        }
        // Drawn in the error color.
        var error = Color.Unspecified
        tabScene(1000, content = {
            error = MaterialTheme.colorScheme.error
        }) {}
        viewer(1000) {
            val b = tagged(traceTabCountTag(TraceTab.Frames)).single().bounds()
            val px = snapshot()
            val red = (b.left.roundToInt() until b.right.roundToInt()).any { x ->
                (b.top.roundToInt() until b.bottom.roundToInt()).any { y -> near(px[x, y], error) }
            }
            assertTrue(red, "count drawn red in $b")
        }
    }

    @Test
    fun noJankNoCount() {
        val calm = (0 until 10).map { FakeFrame(it * 50 * MS, 8 * MS) }
        viewer(1000, FramesDb(calm)) {
            assertTrue(tagged(traceTabCountTag(TraceTab.Frames)).isEmpty(), "no count without janky frames")
            openFrames()
            assertTrue(text(NoJankyFramesText).isNotEmpty(), "says so")
        }
    }

    @Test
    fun rowClickJumpsToTimeline() {
        viewer(1000) {
            openFrames()
            assertTrue(tagged(traceTabTag(TraceTab.Frames)).isNotEmpty(), "Frames open")
            click(formatSeconds(500 * MS))
            frames(90)
            assertTrue(tagged(traceTabTag(TraceTab.Timeline)).isNotEmpty(), "Timeline open")
            val shown = tagged(TimelineCanvasTag).single().config[TimelineShownWindow]
            assertEquals(250.0 * MS, shown.first, MS.toDouble(), "starts 250 ms before")
            assertEquals(750.0 * MS, shown.second, MS.toDouble(), "ends 250 ms after")
        }
    }

    /**
     * The trace window's minimum, 360 × 400: the short janky table (three rows) is as tall as its rows, so scrolled to
     * the bottom the page ends under its last row (no page-tall blank block), and the wheel over it scrolls the page.
     */
    @Test
    fun shortTableAtMinimumWindow() {
        viewer(360, height = 400) {
            openFrames()
            fun wheel(at: Offset, dy: Float) {
                scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, dy), type = PointerType.Mouse)
                frames(5)
            }
            // To the bottom of the page.
            repeat(30) { wheel(Offset(180f, 200f), 10f) }
            frames(30)
            val last = text("Dropped Frame").single().bounds()
            assertTrue(last.top >= 0f && last.bottom <= 400.5f && last.left >= 0f, "the last row inside the window ($last)")
            assertTrue(last.bottom > 400f - 48f, "no blank block under the short table ($last)")
            // The wheel over the table scrolls the page (its rows all fit, so the table has nothing to scroll).
            val title = text(JankyFramesTitle).single().bounds().top
            wheel(last.center, -3f)
            frames(30)
            assertTrue(text(JankyFramesTitle).single().bounds().top > title + 1f, "the page scrolled back up (title was at $title)")
        }
    }

    @Test
    fun noDataShowsCard() {
        for (w in TabWidths) {
            val asked = mutableListOf<TraceSource>()
            viewer(w, FramesDb(null), onRecordAgain = { asked += it }) {
                val tab = nodes().single { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Tab &&
                        TraceTab.Frames.label in n.texts() + n.children.flatMap { it.texts() }
                }
                assertEquals(true, tab.config.getOrNull(TraceTabDimmed), "$w: Frames dimmed")
                assertTrue(tagged(traceTabCountTag(TraceTab.Frames)).isEmpty(), "$w: no count")
                openFrames()
                assertTrue(text(noDataText(FrameTimelineMissing)).isNotEmpty(), "$w: the card")
                assertTrue(text("${recordsText(TraceSource.FrameTimeline)}.").isNotEmpty(), "$w: which presets record it")
                click(recordAgainText(TraceSource.FrameTimeline))
                frames(5)
                assertEquals(listOf(TraceSource.FrameTimeline), asked, "$w: record again with frame timeline")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    @Test
    fun framesAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openFrames()
                for (label in listOf("p50", "p90", "p99")) {
                    val b = text(label).single().bounds()
                    assertTrue(b.left >= 0f && b.right <= w + 0.5f, "$w: $label inside ($b)")
                }
                assertTrue(text(formatMillis(9 * MS)).isNotEmpty(), "$w: the p50 value")
                assertTrue(text("${formatMillis(11_111_111L)} budget").isNotEmpty(), "$w: the budget line's label")
                val plot = tagged(ChartPlotTag).single().bounds()
                assertTrue(plot.width > 0f && plot.right <= w + 0.5f, "$w: histogram inside ($plot)")
                assertTrue(text("App Deadline Missed").isNotEmpty(), "$w: janky table")
                assertTrue(text("Display HAL").isNotEmpty() && text(com.programmersbox.scrcpyviewer.ui.traces.tabs.DisplayLayer).isNotEmpty(), "$w: display frame row")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }
}
