package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.InAppTraceUi
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.LaneSizes
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.Lane
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverFrameText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineCanvasTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineShownWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardActions
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineModel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.layoutLanes
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.paletteColor
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.timelinePalette
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The built-in timeline in the Trace section's Ready card, in a report window at 360, 520, 700 and 1000 dp (one scene
 * per width), over a fake trace. Reduce motion is on unless a test turns it off, so zooms land at once.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceTimelineSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 1400
    private val systrace = TraceFile("FS/data/misc/perfetto-traces/bugreport/systrace.pftrace", "systrace.pftrace", 38_400_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val summary = TraceSummary(1_000_000_000, 2, 3, 2)

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private class View(val driver: SceneDriver, val model: TraceTimelineModel, val source: FakeTimelineSource, val palette: List<androidx.compose.ui.graphics.Color>)

    private fun scene(width: Int, reduce: Boolean = true, perfettoCalls: MutableList<String> = mutableListOf(), block: View.() -> Unit) = onEdt {
        val source = FakeTimelineSource()
        val model = source.model(scope)
        var palette = emptyList<androidx.compose.ui.graphics.Color>()
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                palette = timelinePalette(MaterialTheme.colorScheme)
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice, fileName = "bugreport.zip", selected = ReportSection.Trace,
                                onSelect = {}, badges = emptyMap(), counts = emptyMap(), search = "", onSearch = {},
                                onEnter = {}, menu = emptyList(),
                            ) {
                                TraceScreen(
                                    TraceData(listOf(systrace), null), PerfettoOpen.Idle(), onOpen = {}, onReveal = {},
                                    onRevealPath = {}, onOpenSite = {}, onOpenHealth = {},
                                    inApp = InAppTraceUi(
                                        systrace, ToolCardView.Ready("v59.1", summary, downloadedHere = false, timeline = model), {},
                                        ToolCardActions(onOpenInPerfetto = { perfettoCalls += "perfetto" }),
                                        scrollPending = false,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        })
        try {
            d.frames(90)
            View(d, model, source, palette).block()
        } finally {
            d.scene.close()
        }
    }

    private fun View.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun View.canvas() = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == TimelineCanvasTag }.bounds()
    private fun View.text(label: String) = nodes().filter { label in it.texts() }

    /** Clicks the button labelled or described [label]. */
    private fun View.press(label: String, frames: Int = 10) {
        // The last match: the trace card above has its own Open in Perfetto UI.
        val target = nodes().last { label in it.texts() || label in it.described() }.bounds()
        nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center) }
            .minBy { it.bounds().width * it.bounds().height }
            .config[SemanticsActions.OnClick].action?.invoke()
        driver.frames(frames)
    }

    private fun View.shown() = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == TimelineCanvasTag }
        .config[TimelineShownWindow]

    private fun View.clickAt(at: Offset) {
        driver.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        driver.scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary)
        driver.frame()
        driver.scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
        driver.frames(10)
    }

    /** Where the tracks are drawn: after the 150 px label column (none under 520), 8 px short of the right edge. */
    private fun View.trackLeft(width: Int) = canvas().left + if (width >= 520) 150f else 0f
    private fun View.trackWidth(width: Int) = canvas().right - 8f - trackLeft(width)

    /** The canvas y of row [depth] of thread [utid] (ruler 22 + jank 18 above the lanes). */
    private fun View.rowY(utid: Long, depth: Int): Float {
        val (lanes, _) = layoutLanes(source.cpuList, source.trackList, LaneSizes(16f, 18f, 18f, 8f))
        val lane = lanes.filterIsInstance<Lane.Thread>().single { it.track.utid == utid }
        return canvas().top + 22f + 18f + lane.top + depth * 18f + 8f
    }

    private fun View.cpuY(cpu: Int): Float {
        val (lanes, _) = layoutLanes(source.cpuList, source.trackList, LaneSizes(16f, 18f, 18f, 8f))
        return canvas().top + 40f + lanes.filterIsInstance<Lane.Cpu>().single { it.cpu == cpu }.top + 8f
    }

    private fun View.xOf(ns: Long, width: Int): Float {
        val w = model.window.value
        return trackLeft(width) + (ns - w.start).toFloat() / w.span * trackWidth(width)
    }

    @Test
    fun tracksAndSlicesDrawAtEveryWidth() {
        for (w in widths) scene(w) {
            val c = canvas()
            assertTrue(c.left >= 0f && c.right <= w + 0.5f && c.height > 100f, "$w: canvas inside the window ($c)")
            val open = text("Open in Perfetto UI").last().bounds()
            assertTrue(open.left >= 0f && open.right <= w + 0.5f, "$w: Open in Perfetto UI inside ($open)")
            // One pixel's duration, from the drawn track width.
            val minDur = source.calls.last { it.startsWith("sched") }.split(' ')[3].toLong()
            val px = trackWidth(w)
            assertTrue(minDur in (1_000_000_000L / (px + 40).toLong())..(1_000_000_000L / (px - 40).toLong()), "$w: minDur $minDur for $px px")
            // doFrame's color fills the slice's middle.
            val pixels = driver.snapshot()
            val x = xOf(415_000_000, w).toInt()
            val y = rowY(1, 0).toInt()
            assertEquals(paletteColor(palette, "doFrame").toArgb(), pixels[x, y].toArgb(), "$w: doFrame drawn at $x,$y")
        }
    }

    @Test
    fun zoomButtonsAndFitChangeTheWindow() {
        for (w in listOf(360, 1000)) scene(w) {
            press("Zoom in")
            assertEquals(500_000_000L, model.window.value.span, "$w zoom in")
            press("Zoom in")
            press("Zoom out")
            assertEquals(500_000_000L, model.window.value.span, "$w zoom out")
            press("Fit")
            assertEquals(0L to 1_000_000_000L, model.window.value.start to model.window.value.end, "$w fit")
        }
    }

    @Test
    fun commandScrollZoomsAroundThePointer() {
        scene(1000) {
            val at = Offset(trackLeft(1000) + trackWidth(1000) * 0.3f, rowY(1, 0))
            fun timeAt(): Double {
                val win = model.window.value
                return win.start + (at.x - trackLeft(1000)).toDouble() / trackWidth(1000) * win.span
            }
            val before = timeAt()
            driver.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            driver.scene.sendPointerEvent(
                PointerEventType.Scroll, at, scrollDelta = Offset(0f, -3f), type = PointerType.Mouse,
                keyboardModifiers = PointerKeyboardModifiers(isMetaPressed = true, isCtrlPressed = true),
            )
            driver.frames(10)
            assertTrue(model.window.value.span < 1_000_000_000L, "zoomed in")
            assertEquals(before, timeAt(), 1_000.0, "the time under the pointer stays put")
        }
    }

    @Test
    fun commandScrollInsideAGlideKeepsTheTimeUnderThePointer() {
        scene(1000, reduce = false) {
            press("Zoom in", frames = 3)
            val at = Offset(trackLeft(1000) + trackWidth(1000) * 0.3f, rowY(1, 0))
            fun timeAt(): Double {
                val (s, e) = shown()
                return s + (at.x - trackLeft(1000)).toDouble() / trackWidth(1000) * (e - s)
            }
            val (s0, e0) = shown()
            assertTrue(s0 > 0.0 && s0 < 250_000_000.0, "mid-glide ($s0)")
            val before = timeAt()
            driver.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            repeat(2) {
                driver.scene.sendPointerEvent(
                    PointerEventType.Scroll, at, scrollDelta = Offset(0f, -1f), type = PointerType.Mouse,
                    keyboardModifiers = PointerKeyboardModifiers(isMetaPressed = true, isCtrlPressed = true),
                )
                driver.frames(1)
                val (s, e) = shown()
                val pixel = (e - s) / trackWidth(1000)
                assertEquals(before, timeAt(), pixel, "event ${it + 1}: within a pixel")
            }
            assertTrue(shown().let { (s, e) -> e - s } < e0 - s0, "zoomed in")
        }
    }

    /** Mouse moves of a drag by [steps] (px each) with no frame between them, after one move past the touch slop. */
    private fun View.dragBurst(fromX: Float, y: Float, steps: List<Float>): Long {
        val s = driver.scene
        s.sendPointerEvent(PointerEventType.Move, Offset(fromX, y), type = PointerType.Mouse)
        s.sendPointerEvent(PointerEventType.Press, Offset(fromX, y), type = PointerType.Mouse, button = PointerButton.Primary)
        driver.frame()
        var x = fromX - 40f
        s.sendPointerEvent(PointerEventType.Move, Offset(x, y), type = PointerType.Mouse)
        driver.frame()
        val start = model.window.value.start
        for (dx in steps) {
            x += dx
            s.sendPointerEvent(PointerEventType.Move, Offset(x, y), type = PointerType.Mouse)
        }
        driver.frame()
        val moved = model.window.value.start - start
        s.sendPointerEvent(PointerEventType.Release, Offset(x, y), type = PointerType.Mouse, button = PointerButton.Primary)
        driver.frames(5)
        return moved
    }

    @Test
    fun dragMovesBetweenFramesAddUp() {
        for (reduce in listOf(true, false)) scene(1000, reduce = reduce) {
            press("Zoom in", frames = 60)
            val steps = listOf(-30f, -45f, -25f)
            val moved = dragBurst(trackLeft(1000) + 500f, rowY(3, 0), steps)
            val pixel = 500_000_000.0 / trackWidth(1000)
            assertEquals(100 * pixel, moved.toDouble(), pixel, "reduce=$reduce: all three moves applied")
        }
    }

    @Test
    fun commandScrollsBetweenFramesAddUpAroundThePointer() {
        for (reduce in listOf(true, false)) scene(1000, reduce = reduce) {
            // Mid-glide with motion on (settled under reduce motion).
            press("Zoom in", frames = 3)
            val at = Offset(trackLeft(1000) + trackWidth(1000) * 0.3f, rowY(1, 0))
            val (s0, e0) = shown()
            val before = s0 + 0.3 * (e0 - s0)
            driver.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            repeat(3) {
                driver.scene.sendPointerEvent(
                    PointerEventType.Scroll, at, scrollDelta = Offset(0f, -1f), type = PointerType.Mouse,
                    keyboardModifiers = PointerKeyboardModifiers(isMetaPressed = true, isCtrlPressed = true),
                )
            }
            driver.frames(1)
            val (s, e) = shown()
            val expected = (e0 - s0) / 1.2 / 1.2 / 1.2
            assertEquals(expected, e - s, expected * 0.001, "reduce=$reduce: three zoom steps applied")
            val pixel = (e - s) / trackWidth(1000)
            val after = s + (at.x - trackLeft(1000)).toDouble() / trackWidth(1000) * (e - s)
            assertEquals(before, after, pixel, "reduce=$reduce: the time under the pointer stays within a pixel")
        }
    }

    @Test
    fun dragPans() {
        scene(1000) {
            press("Zoom in")
            val start = model.window.value.start
            val y = rowY(3, 0)
            driver.drag(trackLeft(1000) + 400f, trackLeft(1000) + 200f, y)
            val moved = model.window.value.start - start
            val expected = 200f / trackWidth(1000) * 500_000_000L
            assertEquals(expected.toDouble(), moved.toDouble(), 2_000_000.0, "dragging left moves later in time")
        }
    }

    @Test
    fun clickingASliceShowsItsDetailsWithTheFramePill() {
        scene(1000) {
            clickAt(Offset(xOf(415_000_000, 1000), rowY(1, 0)))
            assertTrue(text("doFrame").isNotEmpty(), "slice name")
            assertTrue(text("30.0 ms").isNotEmpty(), "duration")
            assertTrue(text(OverFrameText).isNotEmpty(), "over a frame")
            assertTrue(text("main 100").isNotEmpty() && text("com.example 100").isNotEmpty(), "thread and process")
            // A short one has no pill.
            clickAt(Offset(xOf(410_000_000, 1000), rowY(1, 1)))
            assertTrue(text("traversal").isNotEmpty())
            assertTrue(text(OverFrameText).isEmpty())
            // A CPU lane: the running thread and its process.
            clickAt(Offset(xOf(350_000_000, 1000), cpuY(1)))
            assertTrue(text("binder:200_1").isNotEmpty() && text("system_server").isNotEmpty() && text("CPU 1").isNotEmpty())
        }
    }

    @Test
    fun openInPerfettoStaysInTheToolbar() {
        val calls = mutableListOf<String>()
        scene(520, perfettoCalls = calls) {
            press("Open in Perfetto UI")
            assertEquals(listOf("perfetto"), calls)
        }
    }

    @Test
    fun aZoomGlidesWithMotionOnAndSnapsUnderReduceMotion() {
        scene(1000, reduce = false) {
            press("Zoom in", frames = 3)
            val (start, end) = shown()
            assertTrue(start > 0.0 && start < 250_000_000.0, "start mid-glide ($start)")
            assertTrue(end < 1_000_000_000.0 && end > 750_000_000.0, "end mid-glide ($end)")
            driver.frames(60)
            assertEquals(250_000_000.0 to 750_000_000.0, shown())
        }
        scene(1000, reduce = true) {
            press("Zoom in", frames = 1)
            assertEquals(250_000_000.0 to 750_000_000.0, shown())
        }
    }
}
