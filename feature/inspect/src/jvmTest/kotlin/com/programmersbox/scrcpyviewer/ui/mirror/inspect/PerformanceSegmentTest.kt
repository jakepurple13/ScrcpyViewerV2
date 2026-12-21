package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PerformanceSegmentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    // The phone never answers: tests set the reading by hand.
    private fun state() = InspectState("s", object : TreeSource {
        override suspend fun read(serial: String) = ScreenTree(emptyList())
    }, scope, shell = { kotlinx.coroutines.awaitCancellation() }).also { it.segment.value = InspectTool.Performance }

    private fun on(s: InspectState, reading: PerfReading?) {
        s.setOn(InspectTool.Performance, true)
        s.perf.setReadingForTest(reading)
    }

    private val frames = List(48) { Frame(it.toLong(), if (it % 10 == 0) 30.0 else 9.0, it % 10 == 0) }
    private val reading = PerfReading("com.android.settings", 58, 7.5, 18.4, 182, frames, 16.666666, noFrameData = false)

    private fun scene(s: InspectState, width: Int = 420, motion: Boolean = true) =
        helpScene(width, 1100) {
            CompositionLocalProvider(LocalReduceMotion provides !motion) { Column { InspectTab(s, width.dp, motion = motion, onTap = {}) } }
        }.also { it.frames(3) }

    @Test
    fun offCardShowsPerformanceCosts() {
        val d = scene(state())
        for (line in listOf(
            "Performance overlay is off",
            "Frame rate, janky frames, CPU and memory of the app in front, shown over the mirror.",
            "Reads frame stats and CPU every 500 ms: about 1 to 3% of one core.",
            "Reads memory every 5 s, since dumpsys meminfo is slow.",
            "That small cost shows in the numbers. Record trace gives exact ones.",
            "A few KB a second.",
            "The HUD is drawn over the mirror, so it never lands in screenshots or recordings.",
            "Turn on",
        )) assertNotNull(d.node(line), line)
    }

    @Test
    fun tilesShowTheReading() {
        val s = state()
        on(s, reading)
        val d = scene(s)
        assertNotNull(d.node("On. Reading every 500 ms."))
        assertNotNull(d.node("com.android.settings"))
        for (t in listOf("58", "7.5%", "18%", "182 MB", "FPS", "Janky frames", "CPU", "Memory (PSS)")) assertNotNull(d.node(t), t)
        assertNotNull(d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == PERF_BARS_TAG })
    }

    @Test
    fun noFrameDataShowsDashes() {
        val s = state()
        on(s, reading.copy(fps = null, jankPct = null, noFrameData = true))
        val d = scene(s)
        assertEquals(2, d.nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "—" } == true })
        assertNotNull(d.node("This app doesn't report frames to Android"))
    }

    @Test
    fun nothingInFront() {
        val s = state()
        on(s, PerfReading(null, null, null, null, null, emptyList(), 16.67, false))
        val d = scene(s)
        assertNotNull(d.node("Nothing to measure: open an app on the phone."))
        val button = assertNotNull(d.node("Record trace (10 s)"))
        assertTrue(button.config.contains(SemanticsProperties.Disabled))
    }

    @Test
    fun recordTraceHandsOffTheApp() {
        val s = state()
        var asked: String? = null
        s.onRecordTrace = { asked = it }
        on(s, reading)
        val d = scene(s)
        d.click("Record trace (10 s)")
        assertEquals("com.android.settings", asked)
    }

    @Test
    fun overlayAndCornerControlsSetState() {
        val s = state()
        on(s, reading)
        val d = scene(s, width = 600)
        d.click("Graph")
        assertEquals(HudMode.Graph, s.perf.hud.value)
        d.click("Top left")
        assertEquals(HudCorner.TopLeft, s.perf.corner.value)
        d.click("Off")
        assertEquals(HudMode.Off, s.perf.hud.value)
    }

    @Test
    fun staleSaysNotUpdating() {
        val s = state()
        on(s, reading.copy(stale = true))
        val d = scene(s)
        assertNotNull(d.node("Not updating. Showing the last reading."))
    }

    @Test
    fun nothingInFrontSwitchAnimatesHeight() {
        val s = state()
        on(s, reading)
        val d = scene(s)
        fun height() = d.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == PERF_SEGMENT_TAG }.boundsInRoot.height
        val before = height()
        s.perf.setReadingForTest(PerfReading(null, null, null, null, null, emptyList(), 16.67, false))
        val heights = (1..60).map { d.frames(1); height() }
        val after = heights.last()
        assertTrue(after < before)
        assertTrue(heights.any { it < before - 0.5f && it > after + 0.5f }, "strictly between $before and $after: $heights")
    }

    @Test
    fun intervalLabels() {
        assertEquals("16.7 ms", intervalLabel(16.666))
        assertEquals("8.3 ms", intervalLabel(8.333))
    }

    @Test
    fun firstReadShowsDashes() {
        val s = state()
        on(s, null)
        val d = scene(s)
        assertFalse(d.nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "58" } == true })
        assertEquals(4, d.nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "—" } == true })
    }
}
