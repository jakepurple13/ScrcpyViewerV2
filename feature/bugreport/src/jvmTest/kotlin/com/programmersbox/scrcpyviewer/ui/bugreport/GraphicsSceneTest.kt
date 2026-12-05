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
import com.programmersbox.scrcpyviewer.bugreport.sections.AppJank
import com.programmersbox.scrcpyviewer.bugreport.sections.DisplayInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.GraphicsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.jankValue
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.refreshRates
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
 * The Graphics section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching window
 * size), read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class GraphicsSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    // The NUU report's numbers, plus two apps with few frames.
    private val nuu = GraphicsData(
        apps = listOf(
            AppJank("com.gabb.launcherphone", 2272, 1100, 139, 12.64),
            AppJank("com.gabb.services", 11960, 216, 78, 36.11),
            AppJank("com.programmersbox.animeworld", 11629, 8859, 124, 1.40),
            AppJank("com.android.settings", 22120, 18, 8, 44.44),
            AppJank("com.android.inputmethod.latin", 2133, 0, 0, 0.0),
        ),
        displays = listOf(DisplayInfo("Built-in Screen", 720, 1560, listOf(60.0))),
    )

    private var primary = Color.Unspecified
    private var warn = Color.Unspecified
    private var error = Color.Unspecified

    private fun scene(width: Int, data: GraphicsData?, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                primary = MaterialTheme.colorScheme.primary
                warn = warnColor()
                error = MaterialTheme.colorScheme.error
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Graphics,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { GraphicsScreen(data) }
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

    private val few = "Few frames: com.android.settings (18), com.android.inputmethod.latin (0)"

    @Test
    fun cardsAndFactsAt360To1000() {
        for (w in widths) scene(w, nuu) {
            for (label in listOf(
                "Frames that missed their deadline, per app.", "Janky frames",
                "com.gabb.services", "78 · 36.1%", "com.gabb.launcherphone", "139 · 12.6%",
                "com.programmersbox.animeworld", "124 · 1.4%", few,
                "Display", "Built-in Screen · 720 × 1560", "Refresh rate", "60 Hz only",
            )) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun barsRankedByShare() {
        scene(1000, nuu) {
            val tops = listOf("78 · 36.1%", "139 · 12.6%", "124 · 1.4%").map { text(it).single().bounds().top }
            assertEquals(tops.sorted(), tops, "highest share first")
        }
    }

    @Test
    fun colorThresholds() {
        for (w in widths) scene(w, nuu) {
            assertTrue(barDrawnIn("78 · 36.1%", w, error), "$w: 36.1% in the error color")
            assertTrue(barDrawnIn("139 · 12.6%", w, warn), "$w: 12.6% in the warn color")
            assertFalse(barDrawnIn("139 · 12.6%", w, error), "$w: 12.6% not in the error color")
            assertTrue(barDrawnIn("124 · 1.4%", w, primary), "$w: 1.4% in the primary color")
            assertFalse(barDrawnIn("124 · 1.4%", w, warn), "$w: 1.4% not in the warn color")
        }
    }

    @Test
    fun fewFramesAppsAreListedNotRanked() {
        scene(520, nuu) {
            assertTrue(text(few).isNotEmpty())
            assertTrue(text("com.android.settings").isEmpty(), "no bar for an app with 18 frames")
            assertTrue(text("8 · 44.4%").isEmpty())
        }
        scene(520, nuu.copy(apps = nuu.apps.filter { it.frames >= 30 })) {
            assertTrue(text(few).isEmpty())
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Few frames") } }, "no note without few-frame apps")
        }
    }

    @Test
    fun missingPartsHideTheirCards() {
        scene(520, nuu.copy(displays = emptyList())) {
            assertTrue(text("Janky frames").isNotEmpty())
            assertTrue(text("Refresh rate").isEmpty(), "display facts hidden")
        }
        scene(520, nuu.copy(apps = emptyList())) {
            assertTrue(text("Janky frames").isEmpty(), "jank card hidden")
            assertTrue(text("60 Hz only").isNotEmpty())
        }
    }

    @Test
    fun notInReport() {
        scene(520, null) { assertTrue(text("Not in this report").isNotEmpty()) }
    }

    @Test
    fun valueAndRateText() {
        assertEquals("2026 · 2.3%", jankValue(AppJank("a", 1, 87923, 2026, 2.30)))
        assertEquals("60 Hz only", refreshRates(listOf(60.0)))
        assertEquals("60, 90, 120 Hz", refreshRates(listOf(60.0, 90.0, 120.0)))
        assertEquals("59.94, 60 Hz", refreshRates(listOf(59.94, 60.0)))
        assertEquals(null, refreshRates(emptyList()))
    }
}
