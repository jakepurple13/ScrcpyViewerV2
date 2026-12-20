package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton as MaterialSegmentedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.PrimaryTabRow
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.SegmentedButton
import com.programmersbox.scrcpyviewer.ui.theme.SingleChoiceSegmentedButtonRow
import com.programmersbox.scrcpyviewer.ui.theme.Tab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkinTabSegmentedTest {
    private fun shot(theme: AppTheme, content: @Composable () -> Unit): PixelMap {
        val d = SceneDriver(
            ImageComposeScene(300, 100, Density(1f)) {
                ScrcpyViewerTheme(theme) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Box(Modifier.fillMaxSize().background(Color.White)) { content() }
                    }
                }
            },
        )
        return try {
            d.frames(4)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun skin(components: String) =
        customTheme(looksOf("""{"format":1,"name":"X","components":{$components}}"""))

    @Composable
    private fun Tabs(selected: Int = 0, onBounds: (Int, Rect) -> Unit = { _, _ -> }) {
        PrimaryTabRow(selectedTabIndex = selected) {
            repeat(3) { i ->
                Tab(
                    selected = i == selected, onClick = {},
                    modifier = Modifier.onGloballyPositioned { onBounds(i, it.boundsInRoot()) },
                    text = { Text("Tab $i") },
                )
            }
        }
    }

    @Test
    fun `selected tab draws selected recipe and hides indicator`() {
        val bounds = mutableMapOf<Int, Rect>()
        var primary = Color.Unspecified
        val p = shot(skin(""""tab":{"states":{"selected":{"fill":"#ff0000"}}}""")) {
            primary = MaterialTheme.colorScheme.primary
            Tabs { i, r -> bounds[i] = r }
        }
        val t0 = bounds.getValue(0)
        val t1 = bounds.getValue(1)
        assertEquals(Color(0xFFFF0000), p[t0.left.toInt() + 2, t0.top.toInt() + 2])
        assertTrue(p[t1.left.toInt() + 2, t1.top.toInt() + 2] != Color(0xFFFF0000))
        for (x in t0.left.toInt() until t0.right.toInt()) for (y in (t0.bottom.toInt() - 3) until t0.bottom.toInt()) {
            assertTrue(p[x, y] != primary, "no indicator pixel at $x,$y")
        }
    }

    @Test
    fun `tab without selected fill keeps the indicator`() {
        val bounds = mutableMapOf<Int, Rect>()
        var primary = Color.Unspecified
        val p = shot(skin(""""tab":{"text":"#00ff00"}""")) {
            primary = MaterialTheme.colorScheme.primary
            Tabs { i, r -> bounds[i] = r }
        }
        val t0 = bounds.getValue(0)
        var found = false
        for (x in t0.left.toInt() until t0.right.toInt()) for (y in (t0.bottom.toInt() - 4) until t0.bottom.toInt()) {
            if (p[x, y] == primary) found = true
        }
        assertTrue(found, "indicator drawn")
    }

    @Composable
    private fun Segments(selected: Int = 0, onBounds: (Int, Rect) -> Unit = { _, _ -> }, onLabel: (Int, Color) -> Unit = { _, _ -> }) {
        SingleChoiceSegmentedButtonRow {
            repeat(3) { i ->
                SegmentedButton(
                    selected = i == selected, onClick = {},
                    shape = SegmentedButtonDefaults.itemShape(i, 3),
                    modifier = Modifier.onGloballyPositioned { onBounds(i, it.boundsInRoot()) },
                ) {
                    onLabel(i, LocalContentColor.current)
                    Text("S$i")
                }
            }
        }
    }

    @Test
    fun `segments keep position shapes`() {
        val bounds = mutableMapOf<Int, Rect>()
        val p = shot(skin(""""segmented":{"fill":"#0000ff"}""")) { Segments(onBounds = { i, r -> bounds[i] = r }) }
        val s0 = bounds.getValue(0)
        assertEquals(Color.White, p[s0.left.toInt() + 1, s0.top.toInt() + 1], "rounded start corner")
        assertEquals(Color(0xFF0000FF), p[s0.right.toInt() - 4, s0.top.toInt() + 1], "square inner corner")

        val q = shot(skin(""""segmented":{"fill":"#0000ff","corner":0}""")) { Segments(onBounds = { i, r -> bounds[i] = r }) }
        val a = bounds.getValue(0)
        val c = bounds.getValue(2)
        assertEquals(Color(0xFF0000FF), q[a.left.toInt() + 1, a.top.toInt() + 1])
        assertEquals(Color(0xFF0000FF), q[c.right.toInt() - 2, c.top.toInt() + 1])
    }

    @Test
    fun `segmented selected label color`() {
        val colors = mutableMapOf<Int, Color>()
        shot(skin(""""segmented":{"fill":"#0000ff","states":{"selected":{"text":"#ff00ff"}}}""")) {
            Segments(onLabel = { i, c -> colors[i] = c })
        }
        assertEquals(Color(0xFFFF00FF), colors[0])
        assertFalse(colors[1] == Color(0xFFFF00FF))
    }

    @Test
    fun `disabled tab without a disabled state dims container and content once`() {
        val bounds = mutableMapOf<Int, Rect>()
        var ink = Color.Unspecified
        var surface = Color.Unspecified
        val p = shot(skin(""""tab":{"fill":"#ff0000","text":"#000000"}""")) {
            surface = MaterialTheme.colorScheme.surface
            PrimaryTabRow(selectedTabIndex = 1) {
                Tab(selected = false, onClick = {}, enabled = false, modifier = Modifier.onGloballyPositioned { bounds[0] = it.boundsInRoot() }, text = { Text("d") })
                Tab(selected = true, onClick = {}, text = { Text("x") })
            }
        }
        // text overload: capture the content colour through a text slot
        shot(skin(""""tab":{"fill":"#ff0000","text":"#000000"}""")) {
            PrimaryTabRow(selectedTabIndex = 1) {
                Tab(selected = false, onClick = {}, enabled = false, text = { ink = LocalContentColor.current })
                Tab(selected = true, onClick = {}, text = { Text("x") })
            }
        }
        val t = bounds.getValue(0)
        val c = p[t.left.toInt() + 2, t.top.toInt() + 2]
        // red at 0.12 over the row's surface container
        assertEquals(surface.red * 0.88f + 0.12f, c.red, 0.02f)
        assertEquals(surface.green * 0.88f, c.green, 0.02f)
        assertEquals(0.38f, ink.alpha, 0.01f)
    }

    @Test
    fun `disabled segment without a disabled state dims container and content once`() {
        val bounds = mutableMapOf<Int, Rect>()
        val colors = mutableMapOf<Int, Color>()
        val p = shot(skin(""""segmented":{"fill":"#ff0000","corner":0,"text":"#000000"}""")) {
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(
                    selected = false, onClick = {}, enabled = false, shape = SegmentedButtonDefaults.itemShape(0, 1),
                    modifier = Modifier.onGloballyPositioned { bounds[0] = it.boundsInRoot() },
                ) { colors[0] = LocalContentColor.current; Text("S") }
            }
        }
        val s = bounds.getValue(0)
        val c = p[s.left.toInt() + 2, s.top.toInt() + 2]
        assertEquals(1f, c.red, 0.01f)
        assertEquals(0.88f, c.green, 0.02f)
        assertEquals(0.38f, colors.getValue(0).alpha, 0.01f)
    }

    @Test
    fun `custom skin without tab or segmented recipe draws Material`() {
        val theme = skin(""""button":{"fill":"#336699"}""")
        val ours = shot(theme) {
            Box(Modifier.fillMaxSize()) {
                Tabs()
                Box(Modifier.padding(top = 60.dp)) { Segments() }
            }
        }
        // The raw Material controls in the same Custom theme (Custom's typography differs from the Material style's).
        val raw = shot(theme) {
            Box(Modifier.fillMaxSize()) {
                androidx.compose.material3.PrimaryTabRow(selectedTabIndex = 0) {
                    repeat(3) { i -> androidx.compose.material3.Tab(selected = i == 0, onClick = {}, text = { Text("Tab $i") }) }
                }
                Box(Modifier.padding(top = 60.dp)) {
                    androidx.compose.material3.SingleChoiceSegmentedButtonRow {
                        repeat(3) { i ->
                            MaterialSegmentedButton(
                                selected = i == 0, onClick = {}, shape = SegmentedButtonDefaults.itemShape(i, 3),
                            ) { Text("S$i") }
                        }
                    }
                }
            }
        }
        val diffs = (0 until raw.width).flatMap { x -> (0 until raw.height).map { y -> x to y } }
            .filter { (x, y) -> raw[x, y] != ours[x, y] }
        assertTrue(diffs.isEmpty(), "${diffs.size} differing pixels, first ${diffs.take(5)}")
    }

    @Test
    fun `check icon hides only with a selected state`() {
        fun labelLeft(components: String): Float {
            val b = mutableMapOf<Int, Rect>()
            shot(skin(components)) {
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(selected = true, onClick = {}, shape = SegmentedButtonDefaults.itemShape(0, 1)) {
                        Text("S", Modifier.onGloballyPositioned { b[0] = it.boundsInRoot() })
                    }
                }
            }
            return b.getValue(0).left
        }
        val withCheck = labelLeft(""""segmented":{"fill":"#0000ff"}""")
        val without = labelLeft(""""segmented":{"fill":"#0000ff","states":{"selected":{"fill":"#00ff00"}}}""")
        assertTrue(withCheck - without > 10f, "check icon takes room only without a selected look ($withCheck vs $without)")
    }
}
