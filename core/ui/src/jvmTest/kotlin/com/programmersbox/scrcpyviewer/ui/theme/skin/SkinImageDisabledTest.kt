package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.dimmedContainer
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinImageDisabledTest {
    private val dir = Files.createTempDirectory("skindis")

    private fun png(name: String, argb: Int) {
        val img = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 4) for (x in 0 until 4) img.setRGB(x, y, argb)
        Files.createDirectories(dir.resolve("images"))
        ImageIO.write(img, "png", dir.resolve("images/$name").toFile())
    }

    private fun image(name: String) = SkinFill.Image("images/$name", base = dir.toString(), stamp = 1)

    /** Renders until the pixel at ([x], [y]) differs from the first frame's (the image has loaded), then settles. */
    private fun settled(d: SceneDriver, x: Int, y: Int): Color {
        val first = d.snapshot()[x, y]
        var c = first
        var tries = 0
        while (c == first && tries++ < 250) { Thread.sleep(20); c = d.snapshot()[x, y] }
        d.frames(3)
        return d.snapshot()[x, y]
    }

    private fun scene(content: @androidx.compose.runtime.Composable () -> Unit) = SceneDriver(
        ImageComposeScene(240, 120, Density(1f)) {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                ScrcpyViewerTheme(customTheme(looksOf(SkinFile(name = "I", components = mapOf(SkinSlot.Button to buttonRecipe))))) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(10.dp)) { content() }
                }
            }
        },
    )

    private var buttonRecipe = Recipe()

    private fun disabledButtonPixel(): Color {
        val d = scene { Button(onClick = {}, enabled = false, modifier = Modifier.size(120.dp, 40.dp)) { Text("Go") } }
        return try { settled(d, 20, 30) } finally { d.scene.close() }
    }

    @Test
    fun `disabled container dims an image fill to 38 percent`() {
        png("r.png", 0xFFFF0000.toInt())
        val look = PartLook(PartFill.Image(dir.resolve("images/r.png"), 1, listOf(0, 0, 0, 0), com.programmersbox.scrcpyviewer.skins.SliceRepeat.Stretch, false), null, null, null, null, emptyList(), DpOffset.Zero, 1f, null as FontFamily?)
        val d = SceneDriver(
            ImageComposeScene(60, 60, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(customTheme(sampleLooks("equalizer"))) {
                        Box(Modifier.size(60.dp).background(Color.White)) {
                            Box(Modifier.size(40.dp).skinPart(dimmedContainer(look), skinShape(0.dp), null))
                        }
                    }
                }
            },
        )
        try {
            val c = settled(d, 20, 20)
            assertEquals(1f, c.red, 0.02f)
            assertEquals(0.62f, c.green, 0.03f)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `disabled button with an image fill and no disabled state is blended toward the background`() {
        png("r.png", 0xFFFF0000.toInt())
        buttonRecipe = Recipe(fill = image("r.png"))
        val c = disabledButtonPixel()
        assertTrue(c.green > 0.5f && c.red > 0.9f, "got $c")
    }

    @Test
    fun `disabled image button is one 38 percent dim, not two stacked`() {
        png("r.png", 0xFFFF0000.toInt())
        buttonRecipe = Recipe(fill = image("r.png"))
        val c = disabledButtonPixel()
        // Red over white at 38%: green and blue stay at 0.62. A second fade on top would leave them near 0.88.
        assertEquals(0.62f, c.green, 0.02f, "got $c")
        assertEquals(1f, c.red, 0.02f)
    }

    @Test
    fun `disabled state image draws at full alpha`() {
        png("r.png", 0xFFFF0000.toInt())
        png("b.png", 0xFF0000FF.toInt())
        buttonRecipe = Recipe(fill = image("r.png"), states = mapOf(SkinState.Disabled to Recipe(fill = image("b.png"))))
        assertEquals(Color.Blue, disabledButtonPixel())
    }
}
