package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer
import com.programmersbox.scrcpyviewer.ui.traces.TraceHeader
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import com.programmersbox.scrcpyviewer.ui.traces.TraceTabDimmed
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/** A small fake CPU trace: four CPUs in two clusters, two processes (one unnamed), three threads with thread states. */
internal fun fakeCpuDb() = CpuDb(
    sched = listOf(
        FakeSched(0, 600 * MS, 0, 1), FakeSched(600 * MS, 400 * MS, 0, 0),
        FakeSched(0, 300 * MS, 1, 2), FakeSched(300 * MS, 700 * MS, 1, 0),
        FakeSched(0, 900 * MS, 2, 3),
        FakeSched(0, 1_000 * MS, 3, 0),
    ),
    processes = listOf(FakeProcess(1, 4321, "com.example.app"), FakeProcess(2, 777, null)),
    threads = listOf(FakeThread(1, 4321, "main", 1), FakeThread(2, 4330, "RenderThread", 1), FakeThread(3, 777, "kworker", 2)),
    states = listOf(FakeState(600 * MS, 120 * MS, 1, "R"), FakeState(300 * MS, 40 * MS, 2, "R+")),
    freqs = listOf(
        FakeFreq(0, 0, 600_000), FakeFreq(500 * MS, 0, 1_800_000),
        FakeFreq(0, 1, 600_000), FakeFreq(500 * MS, 1, 1_800_000),
        FakeFreq(0, 2, 1_000_000), FakeFreq(200 * MS, 2, 2_400_000),
        FakeFreq(0, 3, 1_000_000), FakeFreq(200 * MS, 3, 2_400_000),
    ),
)

/** The CPU tab inside the viewer, on a fake trace (see [CpuDb]), at 360, 520, 700 and 1000 dp. */
class CpuTabSceneTest {
    private val source = FakeTimelineSource()
    private val dbs = mutableListOf<CpuDb>()

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun viewer(
        width: Int,
        db: CpuDb = fakeCpuDb(),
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

    private fun SceneDriver.openCpu() {
        click(TraceTab.Cpu.label)
        frames(60)
    }

    @Test
    fun noDataShowsCard() {
        for (w in TabWidths) {
            val asked = mutableListOf<TraceSource>()
            viewer(w, CpuDb(null), onRecordAgain = { asked += it }) {
                val tab = nodes().single { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
                        TraceTab.Cpu.label in n.texts() + n.children.flatMap { it.texts() }
                }
                assertEquals(true, tab.config.getOrNull(TraceTabDimmed), "$w: CPU dimmed")
                openCpu()
                assertTrue(text(noDataText(CpuSchedMissing)).isNotEmpty(), "$w: the card")
                assertTrue(text("${recordsText(TraceSource.Scheduling)}.").isNotEmpty(), "$w: which presets record it")
                click(recordAgainText(TraceSource.Scheduling))
                frames(5)
                assertEquals(listOf(TraceSource.Scheduling), asked, "$w: record again with scheduling")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    @Test
    fun cpuAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openCpu()
                assertTrue(text(PerCoreTitle).isNotEmpty(), "$w: per core")
                for (cpu in 0..3) {
                    val b = text("CPU $cpu").single().bounds()
                    assertTrue(b.left >= 0f && b.right <= w + 0.5f, "$w: CPU $cpu bar inside ($b)")
                }
                assertTrue(text(formatShare(0.6)).isNotEmpty(), "$w: CPU 0 at 60 %")
                assertTrue(text(ByProcessTitle).isNotEmpty(), "$w: by process")
                assertTrue(text("com.example.app").isNotEmpty(), "$w: named process row")
                assertTrue(text("<unknown> (pid 777)").isNotEmpty(), "$w: unnamed process row")
            }
        }
    }

    /** The lower sections, scrolled into view: each cluster's frequencies and the top threads with runnable time. */
    @Test
    fun freqAndThreadsAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openCpu()
                scrollTo(TopThreadsTitle)
                assertTrue(text("CPU 0–1").isNotEmpty() || text(FreqTitle).isNotEmpty(), "$w: frequency section")
                assertTrue(text("RenderThread").isNotEmpty(), "$w: thread row")
                assertTrue(text(formatMillis(120 * MS)).isNotEmpty(), "$w: main's runnable time")
                assertTextsFit(w, 800, inside = false)
            }
            viewer(w) {
                openCpu()
                scrollTo(FreqTitle)
                for (label in listOf("CPU 0–1", "CPU 2–3", formatFreq(1_800_000), formatFreq(2_400_000))) {
                    assertTrue(text(label).isNotEmpty(), "$w: $label")
                }
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** Without reduce motion the bars grow in and the page still settles with every section shown. */
    @Test
    fun settlesWithMotion() {
        viewer(700, reduce = false) {
            openCpu()
            frames(120)
            assertTrue(text("CPU 0").isNotEmpty() && text(formatShare(0.6)).isNotEmpty())
        }
    }
}

/** Scrolls the page (the wheel over its top) until [label] is on screen. */
private fun SceneDriver.scrollTo(label: String) {
    repeat(60) {
        val shown = text(label).firstOrNull()?.bounds()
        if (shown != null && shown.top >= 0f && shown.bottom <= 700f) return
        scene.sendPointerEvent(
            androidx.compose.ui.input.pointer.PointerEventType.Scroll, androidx.compose.ui.geometry.Offset(20f, 120f),
            scrollDelta = androidx.compose.ui.geometry.Offset(0f, 5f), type = androidx.compose.ui.input.pointer.PointerType.Mouse,
        )
        frames(5)
    }
}
