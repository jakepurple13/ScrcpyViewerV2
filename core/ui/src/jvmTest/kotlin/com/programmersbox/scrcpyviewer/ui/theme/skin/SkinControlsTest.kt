package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinControlsTest {
    private fun scene(theme: AppTheme, content: @Composable () -> Unit): SceneDriver = SceneDriver(
        ImageComposeScene(240, 120, Density(1f)) {
            ScrcpyViewerTheme(theme) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { content() }
                }
            }
        },
    )

    private fun shot(theme: AppTheme, content: @Composable () -> Unit): PixelMap {
        val d = scene(theme, content)
        return try {
            d.frames(4)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private val equalizer = customTheme(sampleLooks("equalizer"))

    private fun near(a: Color, b: Color, tol: Float = 0.08f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    @Test
    fun `button draws its recipe`() {
        var text = Color.Unspecified
        val p = shot(equalizer) {
            Button(onClick = {}, Modifier.size(120.dp, 40.dp)) { text = LocalContentColor.current; Text("Go") }
        }
        assertEquals(Color(0xFFEEF1F6), text)
        // Middle of the #626a7e -> #3a3f4b gradient, away from the label.
        val mid = p[20, 30]
        assertTrue(near(mid, Color(0xFF4E5564), 0.06f), "got $mid")
    }

    @Test
    fun `pressed button offsets without moving layout`() {
        val source = MutableInteractionSource()
        var bounds = Rect.Zero
        val d = scene(equalizer) {
            Button(onClick = {}, Modifier.size(120.dp, 40.dp).onGloballyPositioned { bounds = it.boundsInRoot() }, interactionSource = source) {
                Text("Go")
            }
        }
        try {
            d.frames(3)
            val before = bounds
            val edgeBefore = d.pixel(10, 10)
            d.scene.render(0).close()
            kotlinx.coroutines.runBlocking { source.emit(PressInteraction.Press(Offset(5f, 5f))) }
            d.frames(3)
            assertEquals(before, bounds)
            // The 1 dp press offset moves the bevel: the top-left corner pixel changes.
            assertTrue(d.pixel(10, 10) != edgeBefore || d.pixel(11, 11) != edgeBefore)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `disabled without a disabled state dims`() {
        val looks: SkinLooks = looksOf("""{"format":1,"name":"X","components":{"button":{"fill":"#336699","text":"#ffffff"}}}""")
        var text = Color.Unspecified
        shot(customTheme(looks)) {
            Button(onClick = {}, enabled = false) { text = LocalContentColor.current; Text("Go") }
        }
        assertEquals(0.38f, text.alpha, 0.01f)
    }

    @Test
    fun `slot without a recipe draws Material`() {
        val looks = looksOf("""{"format":1,"name":"X","components":{"button":{"fill":"#336699"}}}""")
        val content: @Composable () -> Unit = { Checkbox(checked = true, onCheckedChange = {}) }
        val skinned = shot(customTheme(looks), content)
        val material = shot(AppTheme(mode = ThemeMode.Light), content)
        // Custom drops Material's 48 dp minimum like the other styles, so the box moves; it draws the same.
        fun primaryPixels(p: PixelMap): Int {
            var n = 0
            for (x in 0 until p.width) for (y in 0 until p.height) if (p[x, y] == Color(0xFF006A6A)) n++
            return n
        }
        assertTrue(primaryPixels(material) > 50)
        assertEquals(primaryPixels(material), primaryPixels(skinned))
    }

    @Test
    fun `switch checked uses switchThumb checked`() {
        val p = shot(equalizer) { Switch(checked = true, onCheckedChange = {}) }
        // The checked thumb is a #8dffa8 -> #1f9a3c gradient on the right half of the 52 x 32 track.
        val thumb = p[10 + 52 - 16, 10 + 16]
        assertTrue(thumb.green > thumb.red + 0.2f && thumb.green > thumb.blue + 0.2f, "got $thumb")
    }
}
