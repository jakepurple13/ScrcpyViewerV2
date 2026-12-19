package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.colorSchemeFor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The final review's Important findings, each pinned. */
class SkinReviewFixesTest {
    private fun driver(theme: AppTheme, w: Int = 300, h: Int = 160, reduce: Boolean = true, content: @Composable () -> Unit) = SceneDriver(
        ImageComposeScene(w, h, Density(1f)) {
            ScrcpyViewerTheme(theme) {
                CompositionLocalProvider(LocalReduceMotion provides reduce) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { content() }
                }
            }
        },
    )

    private fun close(a: Color, b: Color, tol: Float = 0.03f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    @Test
    fun `skinned field paints only the outlined box, not its supporting text`() {
        val looks = looksOf("""{"format":1,"name":"X","components":{"field":{"fill":"#123456"}}}""")
        val d = driver(customTheme(looks)) {
            OutlinedTextField("hi", {}, Modifier.width(200.dp), supportingText = { Text("help") })
        }
        try {
            d.frames(3)
            val p = d.snapshot()
            // Inside the 56 dp box: the skin fill.
            assertTrue(close(p[100, 40], Color(0xFF123456)), "box ${p[100, 40]}")
            // Below the box, beside the short helper text: the white backdrop, not the fill.
            assertTrue(close(p[180, 76], Color.White), "supporting ${p[180, 76]}")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `translucent title bar fill is composited over the background`() {
        val looks = looksOf("""{"format":1,"name":"X","colors":{"primary":"#ff0000","background":"#ffffff"},"components":{"titleBar":{"fill":"${'$'}primary/15"}}}""")
        val skin = ResolvedSkin(looks.light) { false }
        val scheme = colorSchemeFor(AppTheme(), false).fromSkin(skin.spec)
        val t = skinTokens(skin, scheme, false)
        val expected = Color(0xFFFF0000).copy(alpha = 0.15f).compositeOver(scheme.background)
        assertTrue(close(t.titleStart, expected), "got ${t.titleStart}, want $expected")
        assertEquals(1f, t.titleStart.alpha)
    }

    @Test
    fun `focused checkbox without a focus state shows a ring`() {
        val looks = looksOf("""{"format":1,"name":"X","colors":{"primary":"#ff0000"},"components":{"checkbox":{"fill":"#ffffff","border":{"kind":"none"}}}}""")
        val source = MutableInteractionSource()
        val d = driver(customTheme(looks)) { Checkbox(checked = false, onCheckedChange = {}, interactionSource = source) }
        try {
            d.frames(2)
            val before = d.snapshot()
            kotlinx.coroutines.runBlocking { source.emit(FocusInteraction.Focus()) }
            d.frames(3)
            val after = d.snapshot()
            var red = 0
            for (x in 0 until 60) for (y in 0 until 60) {
                val c = after[x, y]
                if (c.red > 0.8f && c.green < 0.3f && c.blue < 0.3f && before[x, y] != c) red++
            }
            assertTrue(red > 20, "focus ring pixels: $red")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `switch track fill animates between states`() {
        val looks = looksOf(
            """{"format":1,"name":"X","components":{"switchTrack":{"fill":"#000000","border":{"kind":"none"},"states":{"checked":{"fill":"#ffffff"}}},"switchThumb":{"fill":"#ff0000"}}}""",
        )
        var checked by mutableStateOf(false)
        val d = driver(customTheme(looks), reduce = false) { Switch(checked = checked, onCheckedChange = null) }
        try {
            d.frames(3)
            // The track's left end, clear of the thumb in either position.
            val x = 10 + 3
            val y = 10 + 16
            assertTrue(close(d.pixel(x, y), Color.Black), "start ${d.pixel(x, y)}")
            checked = true
            // About 100 ms into the 200 ms tween.
            d.frames(6)
            val mid = d.pixel(x, y)
            assertTrue(mid.red > 0.05f && mid.red < 0.95f, "mid $mid")
            d.frames(40)
            assertTrue(close(d.pixel(x, y), Color.White), "end ${d.pixel(x, y)}")
        } finally {
            d.scene.close()
        }
    }
}
