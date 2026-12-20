package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.PatternKind
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SkinDrawTest {
    private fun look(
        fill: PartFill? = null,
        border: SkinBorder? = null,
        borderColor: Color? = null,
        offset: DpOffset = DpOffset.Zero,
    ) = PartLook(fill, null, border, borderColor, null, emptyList(), offset, 1f, null as FontFamily?)

    /** [look] drawn on a [w]×[h] box at (0,0) on white, inside Custom Equalizer (for the bevel tones). */
    private fun render(look: PartLook, w: Dp = 100.dp, h: Dp = 40.dp, corner: Dp = 0.dp, sw: Int = 320, sh: Int = 220): PixelMap {
        val driver = SceneDriver(
            ImageComposeScene(sw, sh, Density(1f)) {
                ScrcpyViewerTheme(customTheme(sampleLooks("equalizer"))) {
                    Box(Modifier.size(sw.dp, sh.dp).background(Color.White)) {
                        Box(Modifier.size(w, h).skinPart(look, skinShape(corner), defaultFill = null))
                    }
                }
            },
        )
        return try {
            driver.frames(3)
            driver.snapshot()
        } finally {
            driver.scene.close()
        }
    }

    @Test
    fun `fill, gradient and pattern paint`() {
        assertEquals(Color.Red, render(look(PartFill.Solid(Color.Red)))[50, 20])
        val g = render(look(PartFill.Gradient(listOf(Color.Black, Color.White), 180f)))
        assertTrue(g[50, 2].red < g[50, 37].red, "top ${g[50, 2]} bottom ${g[50, 37]}")
        val d = render(look(PartFill.Pattern(PatternKind.Dither, Color.Black, Color.White, 2.dp)))
        assertNotEquals(d[10, 10], d[11, 10])
    }

    @Test
    fun `soft border lift sits under the fill`() {
        val p = render(look(PartFill.Solid(Color.Red), SkinBorder(BorderKind.Soft)), corner = 8.dp, sw = 160, sh = 100)
        // The lift's shadows must not paint over the fill.
        assertEquals(Color.Red, p[50, 20])
    }

    @Test
    fun `pill stays a stadium`() {
        val small = render(look(PartFill.Solid(Color.Red)), 100.dp, 24.dp, 999.dp)
        assertEquals(Color.White, small[0, 0])
        assertEquals(Color.Red, small[12, 12])
        assertEquals(Color.Red, small[50, 1])
        val big = render(look(PartFill.Solid(Color.Red)), 300.dp, 200.dp, 999.dp)
        assertEquals(Color.White, big[0, 0])
        assertEquals(Color.Red, big[150, 100])
    }

    @Test
    fun `outline width and color`() {
        val p = render(
            look(PartFill.Solid(Color.Red), SkinBorder(BorderKind.Outline, widthDp = 2f), borderColor = Color.Blue),
        )
        assertEquals(Color.Blue, p[0, 20])
        assertEquals(Color.Blue, p[1, 20])
        assertEquals(Color.Red, p[3, 20])
    }

    @Test
    fun `bevel reads the skin tones`() {
        // Equalizer: bevelLight #4a4f5c outer top-left, bevelDark #000000 outer bottom-right.
        val raised = render(look(PartFill.Solid(Color.Red), SkinBorder(BorderKind.Bevel)))
        assertEquals(Color(0xFF4A4F5C), raised[10, 0])
        assertEquals(Color(0xFF000000), raised[10, 39])
        val sunken = render(look(PartFill.Solid(Color.Red), SkinBorder(BorderKind.BevelIn)))
        assertEquals(Color(0xFF15161B), sunken[10, 0])
        assertEquals(Color(0xFF7A8193), sunken[10, 39])
    }

    @Test
    fun `offset and brightness never move layout`() {
        fun siblingBounds(offset: DpOffset): Rect {
            var bounds = Rect.Zero
            val driver = SceneDriver(
                ImageComposeScene(200, 60, Density(1f)) {
                    ScrcpyViewerTheme(customTheme(sampleLooks("equalizer"))) {
                        Row {
                            Box(Modifier.size(40.dp).skinPart(look(PartFill.Solid(Color.Red), offset = offset), skinShape(0.dp), null))
                            Box(Modifier.size(40.dp).onGloballyPositioned { bounds = it.boundsInRoot() })
                        }
                    }
                },
            )
            try {
                driver.frames(2)
            } finally {
                driver.scene.close()
            }
            return bounds
        }
        assertEquals(siblingBounds(DpOffset.Zero), siblingBounds(DpOffset(5.dp, 5.dp)))
    }

    @Test
    fun `offset moves the drawing`() {
        val p = render(look(PartFill.Solid(Color.Red), offset = DpOffset(5.dp, 5.dp)))
        assertEquals(Color.White, p[2, 2])
        assertEquals(Color.Red, p[102, 42])
    }

    @Test
    fun skinStates() {
        assertEquals(
            setOf(SkinState.Disabled),
            skinStates(enabled = false, hovered = true, pressed = true, focused = false),
        )
        assertEquals(
            setOf(SkinState.Hover, SkinState.Selected),
            skinStates(enabled = true, hovered = true, pressed = false, focused = false, selected = true),
        )
        assertEquals(emptySet(), skinStates(enabled = true, hovered = false, pressed = false, focused = false))
    }

}
