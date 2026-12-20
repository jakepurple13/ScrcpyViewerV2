package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinMenuTooltipTest {
    private fun scene(theme: () -> AppTheme, content: @Composable () -> Unit) = SceneDriver(
        ImageComposeScene(300, 300, Density(1f)) {
            ScrcpyViewerTheme(theme()) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(Color.White)) { content() }
                }
            }
        },
    )

    private fun shot(theme: AppTheme, content: @Composable () -> Unit): PixelMap {
        val d = scene({ theme }, content)
        return try {
            d.frames(40)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun skin(components: String) =
        customTheme(looksOf("""{"format":1,"name":"X","components":{$components}}"""))

    @Composable
    private fun Menu(onBounds: (Rect) -> Unit = {}) {
        Box(Modifier.size(20.dp)) {
            DropdownMenu(expanded = true, onDismissRequest = {}, modifier = Modifier.onGloballyPositioned { onBounds(it.boundsInRoot()) }) {
                DropdownMenuItem(text = { Text("One") }, onClick = {})
                DropdownMenuItem(text = { Text("Two") }, onClick = {})
            }
        }
    }

    @Test
    fun `menu draws recipe without Material surface`() {
        var b = Rect.Zero
        val p = shot(skin(""""menu":{"fill":"#ff0000","corner":0}""")) { Menu { b = it } }
        val x = b.left.toInt()
        val y = b.top.toInt()
        assertEquals(Color(0xFFFF0000), p[x, y], "square corner is red")
        assertEquals(Color(0xFFFF0000), p[b.right.toInt() - 1, b.bottom.toInt() - 1], "far corner is red")
        for ((dx, dy) in listOf(-1 to 5, -3 to 5, 5 to -1, 5 to -3, b.width.toInt() + 1 to 5, b.width.toInt() + 3 to 5, 5 to b.height.toInt() + 1, 5 to b.height.toInt() + 4)) {
            assertEquals(Color.White, p[x + dx, y + dy], "no shadow at $dx,$dy")
        }
    }

    /**
     * Material's popup surface clips to its bounds, so the menu pads its content by the recipe's outer shadow: the shadow
     * then shows just outside the body, inside the (transparent) surface, and the body still draws.
     */
    @Test
    fun `menu recipe shadow shows just outside the body`() {
        var b = Rect.Zero
        val p = shot(skin(""""menu":{"fill":"#ff0000","corner":0,"shadow":{"blur":10,"color":"#0000ff"}}""")) { Menu { b = it } }
        val x = b.left.toInt()
        val y = b.top.toInt()
        assertEquals(Color(0xFFFF0000), p[x + 5, y + 5], "body red")
        assertEquals(Color(0xFFFF0000), p[x + b.width.toInt() - 2, y + b.height.toInt() - 2], "far corner red")
        val out = p[x - 3, y + b.height.toInt() / 2]
        assertTrue(out.blue > out.red && out != Color.White, "shadow left of the body, was $out")
        val below = p[x + b.width.toInt() / 2, y + b.height.toInt() + 3]
        assertTrue(below.blue > below.red && below != Color.White, "shadow below the body, was $below")
    }

    @Test
    fun `menu item hover`() {
        val source = MutableInteractionSource()
        var item = Rect.Zero
        val d = scene({ skin(""""menuItem":{"states":{"hover":{"fill":"#0000ff"}}}""") }) {
            Box(Modifier.size(20.dp)) {
                DropdownMenu(expanded = true, onDismissRequest = {}) {
                    DropdownMenuItem(
                        text = { Text("One") }, onClick = {},
                        modifier = Modifier.onGloballyPositioned { item = it.boundsInRoot() },
                        interactionSource = source,
                    )
                }
            }
        }
        try {
            d.frames(40)
            val cx = item.left.toInt() + 3
            val cy = item.center.y.toInt()
            assertTrue(d.pixel(cx, cy) != Color(0xFF0000FF), "not hovered")
            kotlinx.coroutines.runBlocking { source.emit(HoverInteraction.Enter()) }
            d.frames(40)
            // Material's hover ripple tints the fill a few percent.
            val c = d.pixel(cx, cy)
            assertTrue(c.blue > 0.85f && c.red < 0.1f && c.green < 0.1f, "hover fill, was $c")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `disabled menu item without a disabled state dims once`() {
        var item = Rect.Zero
        var ink = Color.Unspecified
        var container = Color.Unspecified
        val p = shot(skin(""""menuItem":{"fill":"#ff0000","text":"#000000"}""")) {
            container = MaterialTheme.colorScheme.surfaceContainer
            Box(Modifier.size(20.dp)) {
                DropdownMenu(expanded = true, onDismissRequest = {}) {
                    DropdownMenuItem(
                        text = { ink = androidx.compose.material3.LocalContentColor.current; Text("One") }, onClick = {}, enabled = false,
                        modifier = Modifier.onGloballyPositioned { item = it.boundsInRoot() },
                    )
                }
            }
        }
        val c = p[item.left.toInt() + 3, item.top.toInt() + 3]
        // red at 0.12 over the menu's surface container
        assertEquals(container.red * 0.88f + 0.12f, c.red, 0.02f)
        assertEquals(container.green * 0.88f, c.green, 0.02f)
        assertEquals(0.38f, ink.alpha, 0.01f)
    }

    @Test
    fun `menu without recipe is Material`() {
        val theme = skin(""""button":{"fill":"#336699"}""")
        val ours = shot(theme) { Menu() }
        val raw = shot(theme) {
            Box(Modifier.size(20.dp)) {
                androidx.compose.material3.DropdownMenu(expanded = true, onDismissRequest = {}) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("One") }, onClick = {})
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Two") }, onClick = {})
                }
            }
        }
        val diffs = (0 until raw.width).flatMap { x -> (0 until raw.height).map { y -> x to y } }
            .filter { (x, y) -> raw[x, y] != ours[x, y] }
        assertTrue(diffs.isEmpty(), "${diffs.size} differing pixels, first ${diffs.take(5)}")
        assertTrue((0 until raw.width).any { x -> (0 until raw.height).any { y -> raw[x, y] != Color.White } }, "menu was drawn")
    }

    @Test
    fun `tooltip draws recipe`() {
        val p = shot(skin(""""tooltip":{"fill":"#00ff00","text":"#000000","corner":0}""")) { LabelTooltip("Hi") }
        var dark = false
        var sawGreen = false
        for (x in 0 until p.width) for (y in 0 until p.height) {
            val c = p[x, y]
            // Black text on the green fill: antialiased glyph pixels pull green down. Linux's grayscale antialiasing
            // never reaches pure black at this size, so look for green clearly below the fill's.
            if (c.red < 0.1f && c.green < 0.4f && c.blue < 0.1f) dark = true
            if (c == Color(0xFF00FF00)) sawGreen = true
        }
        assertTrue(sawGreen, "recipe fill drawn")
        assertTrue(dark, "label drawn black")
        assertEquals(Color(0xFF00FF00), p[2, 2])
    }

    @Test
    fun `tooltip follows a skin swap`() {
        var theme by mutableStateOf(skin(""""tooltip":{"fill":"#00ff00","corner":0}"""))
        var inverse = Color.Unspecified
        val d = scene({ theme }) {
            inverse = MaterialTheme.colorScheme.inverseSurface
            LabelTooltip("Hi", androidx.compose.ui.graphics.RectangleShape)
        }
        try {
            d.frames(3)
            assertEquals(Color(0xFF00FF00), d.pixel(2, 2))
            theme = skin(""""button":{"fill":"#336699"}""")
            d.frames(3)
            assertEquals(inverse, d.pixel(2, 2))
        } finally {
            d.scene.close()
        }
    }
}
