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

/**
 * A small fake power trace over 1 s, as a Galaxy A15 records it: battery level (81 then 80 %) and current (−420 mA
 * to −350 mA), no power rails, and two wakelocks from the stdlib (a sync job's lock of com.example.sync held 300 ms from
 * 400 ms, "AudioMix" of audioserver held 100 ms).
 */
internal fun fakePowerDb(rails: Boolean = false) = PowerDb(
    counters = listOf(
        FakeCounter("batt.capacity_pct", 0, 81.0), FakeCounter("batt.capacity_pct", 500 * MS, 80.0),
        FakeCounter("batt.capacity_pct", 1_000 * MS, 80.0),
        FakeCounter("batt.current_ua", 0, -420_000.0), FakeCounter("batt.current_ua", 500 * MS, -380_000.0),
        FakeCounter("batt.current_ua", 1_000 * MS, -350_000.0),
    ) + if (rails) {
        listOf(
            FakeCounter("power.rails.display", 0, 0.0), FakeCounter("power.rails.display", 1_000 * MS, 640_000.0),
            FakeCounter("power.rails.cpu.big", 0, 0.0), FakeCounter("power.rails.cpu.big", 1_000 * MS, 210_000.0),
        )
    } else {
        emptyList()
    },
    railsModule = if (rails) listOf(FakeRail("power.rails.display", "display", "Display"), FakeRail("power.rails.cpu.big", "cpu.big", "CPU")) else emptyList(),
    wakelockModule = listOf(
        FakeWakelock(400 * MS, 300 * MS, "*job*/sync", 10_123),
        FakeWakelock(100 * MS, 100 * MS, "AudioMix", 1_041),
    ),
    processes = listOf(FakeUidProcess(1, 900, "audioserver", 1_041)),
    packages = listOf("com.example.sync" to 10_123L),
    bounds = 0L..1_000 * MS,
)

/** The Power tab inside the viewer, on a fake trace (see [PowerDb]), at 360, 520, 700 and 1000 dp. */
class PowerTabSceneTest {
    private val source = FakeTimelineSource()
    private val dbs = mutableListOf<PowerDb>()

    @AfterTest
    fun close() = dbs.forEach { it.close() }

    private fun viewer(
        width: Int,
        db: PowerDb = fakePowerDb(),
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

    /** Brings the Power tab into view in the tab row (it scrolls sideways when narrow), then opens it. */
    private fun SceneDriver.openPower(width: Int) {
        repeat(40) {
            val tab = text(TraceTab.Power.label).firstOrNull() ?: return@repeat
            val b = tab.bounds()
            if (b.left >= 0f && b.right <= width) return@repeat
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, b.center.y), scrollDelta = Offset(5f, 0f), type = PointerType.Mouse)
            frames(5)
        }
        click(TraceTab.Power.label)
        frames(60)
    }

    private fun SceneDriver.powerDimmed(): Boolean? = nodes().single { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
            TraceTab.Power.label in n.texts() + n.children.flatMap { it.texts() }
    }.config.getOrNull(TraceTabDimmed)

    @Test
    fun noDataShowsCard() {
        for (w in TabWidths) {
            val asked = mutableListOf<TraceSource>()
            viewer(w, PowerDb(), onRecordAgain = { asked += it }) {
                assertEquals(true, powerDimmed(), "$w: Power dimmed")
                openPower(w)
                assertTrue(text(noDataText(PowerMissing)).isNotEmpty(), "$w: the card")
                assertTrue(text("${recordsText(TraceSource.BatteryCounters)}.").isNotEmpty(), "$w: which preset records it")
                assertTrue("“Battery and power”" in recordsText(TraceSource.BatteryCounters), "names the Battery preset")
                click(recordAgainText(TraceSource.BatteryCounters))
                frames(5)
                assertEquals(listOf(TraceSource.BatteryCounters), asked, "$w: record again with battery counters")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The battery charts at the top: level in percent, current in mA, both inside the window. */
    @Test
    fun chartsAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openPower(w)
                assertEquals(false, powerDimmed(), "$w: Power lit")
                assertTrue(text(LevelTitle).isNotEmpty(), "$w: level title")
                assertTrue(text(formatPercent(81.0)).isNotEmpty(), "$w: the top of the level axis in %")
                val plots = tagged(ChartPlotTag)
                assertTrue(plots.size >= 2 && plots.all { it.bounds().left >= 0f && it.bounds().right <= w + 0.5f }, "$w: plots inside")
                scrollTo(CurrentTitle)
                assertTrue(text(formatCurrent(-420.0)).isNotEmpty(), "$w: the current axis in mA")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** A phone without rails: the rails section says the phone doesn't expose them, not the no-data card. */
    @Test
    fun railsEmptyShowsHint() {
        for (w in TabWidths) {
            viewer(w) {
                openPower(w)
                scrollTo(NoRailsText)
                assertTrue(text(NoRailsText).isNotEmpty(), "$w: the hint")
                assertTrue(text(noDataText(PowerMissing)).isEmpty(), "$w: no card")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** With rails: biggest energy first, its subsystem, energy and average power. */
    @Test
    fun railsTableAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w, fakePowerDb(rails = true)) {
                openPower(w)
                scrollTo(RailsTitle)
                val display = text("display").firstOrNull()
                val cpu = text("cpu.big").firstOrNull()
                assertTrue(display != null && cpu != null && display.bounds().top < cpu.bounds().top, "$w: biggest first")
                assertTrue(text(formatEnergy(640_000.0)).isNotEmpty(), "$w: energy")
                assertTrue(text(formatPower(640.0)).isNotEmpty(), "$w: average power")
                assertTrue(text(NoRailsText).isEmpty(), "$w: no hint")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    /** The wakelocks table: tag, owner (package or process), count and total held time. */
    @Test
    fun wakelocksAtEveryWidth() {
        for (w in TabWidths) {
            viewer(w) {
                openPower(w)
                scrollTo(WakelocksTitle)
                scrollTo("com.example.sync")
                assertTrue(text("*job*/sync").isNotEmpty(), "$w: tag")
                assertTrue(text("com.example.sync").isNotEmpty(), "$w: owner package")
                assertTrue(text("audioserver").isNotEmpty(), "$w: owner process")
                assertTrue(text(formatMillis(300 * MS)).isNotEmpty(), "$w: held")
                assertTextsFit(w, 800, inside = false)
            }
        }
    }

    @Test
    fun wakelockRowJumpsToTimeline() {
        viewer(1000) {
            openPower(1000)
            scrollTo("com.example.sync")
            click("com.example.sync")
            frames(90)
            assertTrue(tagged(traceTabTag(TraceTab.Timeline)).isNotEmpty(), "Timeline open")
            val shown = tagged(TimelineCanvasTag).single().config[TimelineShownWindow]
            assertEquals(150.0 * MS, shown.first, MS.toDouble(), "starts 250 ms before the first hold")
            assertEquals(650.0 * MS, shown.second, MS.toDouble(), "ends 250 ms after")
        }
    }

    /** Only kernel wakelock slices (no battery counters, no rails): the tab is lit, and the missing sections say so. */
    @Test
    fun wakelocksOnlyIsLit() {
        val db = PowerDb(slices = listOf(FakeProcSlice(200 * MS, 30 * MS, 1, "Wakelock(eventpoll)")), bounds = 0L..1_000 * MS)
        viewer(700, db) {
            assertEquals(false, powerDimmed(), "Power lit")
            openPower(700)
            assertTrue(text(NoLevelText).isNotEmpty(), "level note")
            scrollTo(WakelocksTitle)
            scrollTo("eventpoll")
            assertTrue(text("eventpoll").isNotEmpty() && text(KernelOwner).isNotEmpty(), "the kernel wakelock row")
        }
        // An app section named "WakeLock" is not a wakelock.
        viewer(700, PowerDb(slices = listOf(FakeProcSlice(0, 1, 1, "WakeLock"), FakeProcSlice(0, 1, 1, "not a wakelock")))) {
            assertEquals(true, powerDimmed(), "Power dimmed")
        }
    }

    /**
     * Battery counters the tab doesn't read (charge, voltage): the trace's sources include battery counters, but the
     * tab's own checks find nothing, so it stays dimmed and shows the no-data card.
     */
    @Test
    fun otherBatteryCountersStayDimmed() {
        val db = PowerDb(listOf(FakeCounter("batt.charge_uah", 0, 3_000_000.0), FakeCounter("batt.voltage_uv", 0, 4_200_000.0)))
        viewer(700, db) {
            assertEquals(true, powerDimmed(), "Power dimmed")
            openPower(700)
            assertTrue(text(noDataText(PowerMissing)).isNotEmpty(), "the card")
        }
    }

    /** Without reduce motion the page settles with its sections shown. */
    @Test
    fun settlesWithMotion() {
        viewer(700, reduce = false) {
            openPower(700)
            frames(120)
            assertTrue(text(LevelTitle).isNotEmpty() && text(BatteryLevelLabel).isNotEmpty())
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
