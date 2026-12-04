package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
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
import com.programmersbox.scrcpyviewer.ui.traces.traceTabTag
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartPlotTag
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L
private const val MB = 1_000_000L

/**
 * A small fake memory trace over 1 s: two processes (one unnamed) with RSS and their parts, MemAvailable, one GC in
 * com.example.app at 400 ms that freed 6.14 MB and paused 2 ms, and no low-memory kills.
 */
internal fun fakeMemoryDb() = MemoryDb(
    processes = listOf(FakeProcess(1, 4321, "com.example.app"), FakeProcess(2, 777, null)),
    counters = listOf(
        FakeProcCounter(1, "mem.rss", 0, 120.0 * MB), FakeProcCounter(1, "mem.rss", 500 * MS, 150.0 * MB),
        FakeProcCounter(1, "mem.rss", 900 * MS, 140.0 * MB), FakeProcCounter(1, "mem.rss.anon", 900 * MS, 90.0 * MB),
        FakeProcCounter(1, "mem.rss.file", 900 * MS, 45.0 * MB), FakeProcCounter(1, "mem.swap", 900 * MS, 12.0 * MB),
        FakeProcCounter(1, "oom_score_adj", 900 * MS, 0.0),
        FakeProcCounter(2, "mem.rss", 0, 30.0 * MB), FakeProcCounter(2, "mem.rss", 900 * MS, 40.0 * MB),
        FakeProcCounter(2, "oom_score_adj", 900 * MS, 905.0),
    ),
    meminfo = (0..3).map { FakeMeminfo("MemAvailable", it * 300 * MS, (800 - it * 10) * MB.toDouble()) },
    lmkModule = emptyList(),
    gcModule = listOf(FakeGc(400 * MS, 30 * MS, 11, 1, 4321, "com.example.app", "full", 6.14)),
    slices = listOf(
        FakeSlice(1, 400 * MS, 30 * MS, 11, "Background concurrent mark compact GC"),
        FakeSlice(2, 410 * MS, 2 * MS, 11, "MarkingPause", 1),
    ),
    bounds = 0L..1_000 * MS,
)

/** The Memory tab inside the viewer, on a fake trace (see [MemoryDb]), at 360, 520, 700 and 1000 dp. */
class MemoryTabSceneTest {
    private val source = FakeTimelineSource()
    private val dbs = mutableListOf<MemoryDb>()

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun viewer(
        width: Int,
        db: MemoryDb = fakeMemoryDb(),
        onRecordAgain: ((TraceSource) -> Unit)? = null,
        reduce: Boolean = true,
        block: SceneDriver.() -> Unit,
    ) {
        dbs += db
        val trace = LoadedTrace(
            db, TraceTimeline(db::query), source.bounds, source.cpuList, source.trackList, hasJank = false,
            TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
        )
        tabScene(width, height = 800, reduce = reduce, content = {
            ReadyViewer(trace, TraceKey.File(Path.of("/tmp/a15.perfetto-trace")), TraceHeader("a15", "meta"), {}, true, onRecordAgain)
        }, block = block)
    }

    private fun SceneDriver.openMemory() {
        click(TraceTab.Memory.label)
        frames(60)
    }

    @Test
    fun noDataShowsCard() {
        for (w in TabWidths) {
            val asked = mutableListOf<TraceSource>()
            viewer(w, MemoryDb(), onRecordAgain = { asked += it }) {
                val tab = nodes().single { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
                        TraceTab.Memory.label in n.texts() + n.children.flatMap { it.texts() }
                }
                assertEquals(true, tab.config.getOrNull(TraceTabDimmed), "$w: Memory dimmed")
                openMemory()
                assertTrue(text(noDataText(MemoryMissing)).isNotEmpty(), "$w: the card")
                assertTrue(text("${recordsText(TraceSource.MemoryCounters)}.").isNotEmpty(), "$w: which presets record it")
                assertTrue("“Memory”" in recordsText(TraceSource.MemoryCounters), "names the Memory preset")
                click(recordAgainText(TraceSource.MemoryCounters))
                frames(5)
                assertEquals(listOf(TraceSource.MemoryCounters), asked, "$w: record again with memory counters")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The charts at the top: RSS per process (legend by name, unnamed by pid) and the system's available memory. */
    @Test
    fun chartsAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openMemory()
                assertTrue(text(RssTitle).isNotEmpty(), "$w: RSS title")
                assertTrue(text("com.example.app").isNotEmpty(), "$w: legend")
                assertTrue(text("<unknown> (pid 777)").isNotEmpty(), "$w: unnamed process by pid")
                assertTrue(text(formatMb(150.0 * MB)).isNotEmpty(), "$w: the top of the RSS axis in MB")
                val plots = tagged(ChartPlotTag)
                assertTrue(plots.isNotEmpty() && plots.all { it.bounds().left >= 0f && it.bounds().right <= w + 0.5f }, "$w: plots inside")
                scrollTo(SystemTitle)
                assertTrue(text(SystemAvailableLabel).isNotEmpty(), "$w: says which meminfo counter")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The lower sections: no kills (an inline note, not the card), the GC with freed and paused, then the at-end table. */
    @Test
    fun tablesAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openMemory()
                scrollTo(GcTitle)
                assertTrue(text(NoLmksText).isNotEmpty(), "$w: inline note for no kills")
                assertTrue(text(noDataText(MemoryMissing)).isEmpty(), "$w: no card")
                assertTrue(text("6.1 MB").isNotEmpty(), "$w: freed")
                assertTrue(text(formatMillis(2 * MS)).isNotEmpty(), "$w: paused")
                assertTextsFit(w, 800, inside = false)
            }
            viewer(w) {
                openMemory()
                scrollTo(AtEndTitle)
                assertTrue(text(formatMb(140.0 * MB)).isNotEmpty(), "$w: RSS at the end")
                assertTrue(text(formatMb(90.0 * MB)).isNotEmpty(), "$w: anon")
                assertTrue(text("905").isNotEmpty(), "$w: oom_adj")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    @Test
    fun gcRowJumpsToTimeline() {
        viewer(1000) {
            openMemory()
            scrollTo(GcTitle)
            click(formatSeconds(400 * MS))
            frames(90)
            assertTrue(tagged(traceTabTag(TraceTab.Timeline)).isNotEmpty(), "Timeline open")
            val shown = tagged(TimelineCanvasTag).single().config[TimelineShownWindow]
            assertEquals(150.0 * MS, shown.first, MS.toDouble(), "starts 250 ms before")
            assertEquals(650.0 * MS, shown.second, MS.toDouble(), "ends 250 ms after")
        }
    }

    private fun SceneDriver.memoryDimmed(): Boolean? = nodes().single { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
            TraceTab.Memory.label in n.texts() + n.children.flatMap { it.texts() }
    }.config.getOrNull(TraceTabDimmed)

    /** System meminfo without process stats: the tab is lit and shows the system line. */
    @Test
    fun meminfoOnlyIsLit() {
        val db = MemoryDb(meminfo = listOf(FakeMeminfo("MemAvailable", 0, 800.0 * MB), FakeMeminfo("MemAvailable", 500 * MS, 790.0 * MB)), bounds = 0L..1_000 * MS)
        viewer(700, db) {
            assertEquals(false, memoryDimmed(), "Memory lit")
            openMemory()
            scrollTo(SystemTitle)
            assertTrue(text(SystemAvailableLabel).isNotEmpty(), "the system line")
        }
    }

    /** ART GC slices without memory counters: the tab is lit and lists the GC. */
    @Test
    fun gcOnlyIsLit() {
        val db = MemoryDb(
            processes = listOf(FakeProcess(4, 4444, "com.example")),
            slices = listOf(FakeSlice(1, 300 * MS, 30 * MS, 21, "Background concurrent copying GC")),
            threads = listOf(FakeThread(21, 4450, "HeapTaskDaemon", 4)),
            bounds = 0L..1_000 * MS,
        )
        viewer(700, db) {
            assertEquals(false, memoryDimmed(), "Memory lit")
            openMemory()
            scrollTo(GcTitle)
            assertTrue(text("Background concurrent copying GC").isNotEmpty(), "the GC row")
        }
        // Neither: still dimmed (the no-data case is covered by noDataShowsCard).
        viewer(700, MemoryDb(slices = listOf(FakeSlice(1, 0, 1, 21, "not a gc")))) {
            assertEquals(true, memoryDimmed(), "Memory dimmed")
        }
    }

    /** Only RSS: the other sections say so inline, and the page still shows. */
    @Test
    fun partialDataShowsNotes() {
        val db = MemoryDb(
            processes = listOf(FakeProcess(1, 10, "solo")),
            counters = listOf(FakeProcCounter(1, "mem.rss", 0, 50.0 * MB)),
            bounds = 0L..1_000 * MS,
        )
        viewer(700, db) {
            openMemory()
            assertTrue(text(RssTitle).isNotEmpty())
            scrollTo(NoSystemText)
            assertTrue(text(NoSystemText).isNotEmpty(), "system note")
            scrollTo(NoGcsText)
            assertTrue(text(NoGcsText).isNotEmpty(), "GC note")
            assertTrue(text(noDataText(MemoryMissing)).isEmpty(), "no card")
        }
    }

    /** Without reduce motion the page settles with its sections shown. */
    @Test
    fun settlesWithMotion() {
        viewer(700, reduce = false) {
            openMemory()
            frames(120)
            assertTrue(text(RssTitle).isNotEmpty() && text("com.example.app").isNotEmpty())
        }
    }
}

/** Scrolls the page (the wheel over its top) until [label] is on screen. */
private fun SceneDriver.scrollTo(label: String) {
    repeat(60) {
        val shown = text(label).firstOrNull()?.bounds()
        if (shown != null && shown.top >= 0f && shown.bottom <= 700f) return
        scene.sendPointerEvent(PointerEventType.Scroll, Offset(20f, 120f), scrollDelta = Offset(0f, 5f), type = PointerType.Mouse)
        frames(5)
    }
}
