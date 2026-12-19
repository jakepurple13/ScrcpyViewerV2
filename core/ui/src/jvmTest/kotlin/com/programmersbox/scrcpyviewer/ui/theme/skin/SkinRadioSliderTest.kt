package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SkinRadioSliderTest {
    private fun scene(theme: AppTheme, w: Int, content: @Composable () -> Unit): SceneDriver = SceneDriver(
        ImageComposeScene(w, 80, Density(1f)) {
            ScrcpyViewerTheme(theme) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(Color.White)) { content() }
                }
            }
        },
    )

    private fun shot(theme: AppTheme, w: Int = 120, content: @Composable () -> Unit): PixelMap {
        val d = scene(theme, w, content)
        return try {
            d.frames(4)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun skin(components: String) =
        customTheme(looksOf("""{"format":1,"name":"X","components":{$components}}"""))

    private val radioRecipe =
        """"radio":{"fill":"#ffffff","border":{"kind":"outline","color":"#000000","width":2},"text":"#ff0000"}"""

    @Test
    fun `radio ring draws recipe and dot`() {
        // Ring box is 20 dp in a 40 dp box: spans 10..30.
        val on = shot(skin(radioRecipe)) { RadioButton(selected = true, onClick = {}) }
        assertEquals(Color(0xFF000000), on[11, 20])
        assertEquals(Color(0xFFFF0000), on[20, 20])
        val off = shot(skin(radioRecipe)) { RadioButton(selected = false, onClick = {}) }
        assertEquals(Color(0xFFFFFFFF), off[20, 20])
    }

    @Test
    fun `radio without recipe is Material`() {
        val content: @Composable () -> Unit = { RadioButton(selected = true, onClick = {}) }
        val skinned = shot(skin(""""button":{"fill":"#336699"}"""), content = content)
        val material = shot(AppTheme(mode = ThemeMode.Light), content = content)
        for (x in 0 until material.width) for (y in 0 until material.height) {
            assertEquals(material[x, y], skinned[x, y], "pixel $x,$y")
        }
    }

    private val sliderRecipe = """"slider":{"fill":"#00ff00","corner":0,"text":"#0000ff"}"""

    private val sliderContent: @Composable (MutableInteractionSource?) -> Unit = { src ->
        Box(Modifier.padding(top = 20.dp)) {
            Slider(
                value = 0.5f, onValueChange = {}, modifier = Modifier.width(200.dp),
                interactionSource = src ?: MutableInteractionSource(),
            )
        }
    }

    @Test
    fun `slider thumb and track`() {
        val p = shot(skin(sliderRecipe), w = 200) { sliderContent(null) }
        // Row center: slider is 48 dp tall? find the track row by scanning column at 25 % for blue.
        val x = 50
        val blue = (0 until p.height).filter { p[x, it] == Color(0xFF0000FF) }
        assertNotEquals(true, blue.isEmpty(), "active track is blue at 25 %")
        val y = (blue.first() + blue.last()) / 2
        assertEquals(Color(0xFF00FF00), p[100, y])
        // Square thumb: corner pixel of the 20 dp thumb (centered at x=100) is filled.
        assertEquals(Color(0xFF00FF00), p[91, y - 9])
    }

    @Test
    fun `slider drag uses pressed`() {
        val src = MutableInteractionSource()
        val d = scene(
            skin(""""slider":{"fill":"#00ff00","corner":0,"states":{"pressed":{"fill":"#ff00ff"}}}"""), 200,
        ) { sliderContent(src) }
        try {
            d.frames(3)
            val before = d.snapshot()
            val y = (0 until before.height).first { before[100, it] == Color(0xFF00FF00) }
            kotlinx.coroutines.runBlocking { src.emit(DragInteraction.Start()) }
            d.frames(3)
            assertEquals(Color(0xFFFF00FF), d.snapshot()[100, y])
        } finally {
            d.scene.close()
        }
    }
}
