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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuProcess
import com.programmersbox.scrcpyviewer.bugreport.sections.Pressure
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CpuScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.cpuSub
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The CPU section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching window
 * size), read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class CpuSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    // The NUU report's numbers.
    private val nuu = CpuData(
        load = Triple(11.32, 12.14, 12.82),
        cores = 8,
        window = "04:05:01 to 04:06:21",
        top = listOf(
            CpuProcess("com.gabb.child", 9273, 4.8, 3.3, 1.5),
            CpuProcess("system_server", 1202, 2.0, 0.9, 1.0),
            CpuProcess("com.android.systemui", 1399, 0.6, 0.5, 0.1),
            CpuProcess("android.hardware.graphics.composer@2.1-service", 473, 0.2, 0.0, 0.1),
        ),
        cpu = Pressure(7.28, 2.65, 2.63),
        memory = Pressure(0.59, 0.28, 0.09),
        io = Pressure(0.99, 0.39, 0.19),
    )

    private var primary = Color.Unspecified
    private var warn = Color.Unspecified

    private fun scene(width: Int, data: CpuData?, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                primary = MaterialTheme.colorScheme.primary
                warn = warnColor()
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Cpu,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { CpuScreen(data) }
                        }
                    }
                }
            }
        })
        try {
            d.frames(120)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    private fun Color.near(o: Color) = abs(red - o.red) < 0.08f && abs(green - o.green) < 0.08f && abs(blue - o.blue) < 0.08f

    /** Whether any pixel across the window, level with [value]'s text (where its bar sits), is near [color]. */
    private fun SceneDriver.barDrawnIn(value: String, w: Int, color: Color): Boolean {
        val b = text(value).single().bounds()
        val pixels = snapshot()
        return (0 until w).any { x -> (b.top.toInt() until b.bottom.toInt()).any { y -> pixels[x, y].near(color) } }
    }

    @Test
    fun factsAndCardsAt360To1000() {
        for (w in widths) scene(w, nuu) {
            for (label in listOf(
                "Load average 11.32 / 12.14 / 12.82 (1, 5, 15 min) on 8 cores.",
                "Busiest processes", "04:05:01 to 04:06:21", "com.gabb.child", "4.8%", "2.0%",
                "Time stalled waiting (last 10 s)", "CPU", "Memory", "Disk I/O", "7.28%", "0.59%", "0.99%",
            )) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun stallAtOrAboveFivePercentUsesWarnColor() {
        for (w in widths) scene(w, nuu) {
            assertTrue(barDrawnIn("7.28%", w, warn), "$w: CPU stall 7.28% in the warn color")
            assertFalse(barDrawnIn("0.59%", w, warn), "$w: memory stall 0.59% not in the warn color")
            assertTrue(barDrawnIn("0.59%", w, primary), "$w: memory stall 0.59% in the primary color")
        }
    }

    @Test
    fun missingPressureHidesItsCard() {
        val noPsi = nuu.copy(cpu = null, memory = null, io = null)
        for (w in widths) scene(w, noPsi) {
            assertTrue(text("Busiest processes").isNotEmpty(), "$w: busiest still shown")
            assertTrue(text("Time stalled waiting (last 10 s)").isEmpty(), "$w: stall card hidden")
        }
        scene(520, nuu.copy(memory = null)) {
            assertTrue(text("0.59%").isEmpty(), "a missing pressure row is left out")
            assertTrue(text("Disk I/O").isNotEmpty())
        }
    }

    @Test
    fun missingProcessesHidesTheirCard() {
        scene(520, nuu.copy(top = emptyList(), window = null)) {
            assertTrue(text("Busiest processes").isEmpty())
            assertTrue(text("Time stalled waiting (last 10 s)").isNotEmpty())
        }
    }

    @Test
    fun notInReport() {
        scene(520, null) { assertTrue(text("Not in this report").isNotEmpty()) }
    }

    @Test
    fun subLine() {
        assertEquals("Load average 24.45 / 24.7 / 25.2 (1, 5, 15 min) on 8 cores.", cpuSub(nuu.copy(load = Triple(24.45, 24.7, 25.2))))
        assertEquals("Load average 11.32 / 12.14 / 12.82 (1, 5, 15 min).", cpuSub(nuu.copy(cores = null)))
        assertEquals("Load average 1 / 1.5 / 2 (1, 5, 15 min) on 1 core.", cpuSub(nuu.copy(load = Triple(1.0, 1.5, 2.0), cores = 1)))
        assertEquals("8 cores.", cpuSub(nuu.copy(load = null)))
        assertEquals(null, cpuSub(nuu.copy(load = null, cores = null)))
    }
}
