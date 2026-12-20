package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SkinImagesTest {
    private val dir = Files.createTempDirectory("skinimg")

    private fun png(name: String, w: Int, h: Int, argb: Int = 0xFFFF0000.toInt()): Path {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, argb)
        return dir.resolve(name).also { ImageIO.write(img, "png", it.toFile()) }
    }

    @Test
    fun loadsHiDpiSibling() = runBlocking {
        val a = png("a.png", 10, 10)
        png("a@2x.png", 20, 20)
        val hi = assertNotNull(SkinImageCache.load(a, 0, hiDpi = true))
        assertEquals(2, hi.scale)
        assertEquals(20, hi.image.width)
        val lo = assertNotNull(SkinImageCache.load(a, 0, hiDpi = false))
        assertEquals(1, lo.scale)
        assertEquals(10, lo.image.width)
    }

    @Test
    fun hiDpiWithoutSiblingFallsBack() = runBlocking {
        val a = png("solo.png", 10, 10)
        assertEquals(1, assertNotNull(SkinImageCache.load(a, 0, hiDpi = true)).scale)
    }

    @Test
    fun cacheKeyedByStamp() = runBlocking {
        val p = png("k.png", 10, 10)
        assertEquals(10, assertNotNull(SkinImageCache.load(p, 1, false)).image.width)
        png("k.png", 12, 12)
        assertEquals(10, assertNotNull(SkinImageCache.load(p, 1, false)).image.width)
        assertEquals(12, assertNotNull(SkinImageCache.load(p, 2, false)).image.width)
    }

    @Test
    fun oversizedRefusedBeforeDecode() = runBlocking {
        assertNull(SkinImageCache.load(png("big.png", 4097, 1), 0, false))
    }

    @Test
    fun missingFileIsNull() = runBlocking {
        assertNull(SkinImageCache.load(dir.resolve("nope.png"), 0, false))
    }

    @Test
    fun skinPartDrawsImage() {
        val file = png("red.png", 4, 4)
        val fill = PartFill.Image(file, 7, listOf(0, 0, 0, 0), SliceRepeat.Stretch, false)
        val look = PartLook(fill, null, null, null, null, emptyList(), androidx.compose.ui.unit.DpOffset.Zero, 1f, null as FontFamily?)
        // The decode is held open until the first frame is read, so "loading" can't race the load.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        SkinImageCache.beforeDecode = { if (it == file) gate.await() }
        val driver = SceneDriver(
            ImageComposeScene(120, 80, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(customTheme(sampleLooks("equalizer"))) {
                        Box(Modifier.size(120.dp, 80.dp)) {
                            Box(Modifier.size(100.dp, 60.dp).skinPart(look, skinShape(0.dp), defaultFill = Color.Green))
                        }
                    }
                }
            },
        )
        try {
            assertEquals(Color.Green, driver.snapshot()[50, 30], "default fill while loading")
            gate.complete(Unit)
            var px = driver.snapshot()[50, 30]
            var tries = 0
            while (px != Color.Red && tries++ < 200) { Thread.sleep(20); px = driver.snapshot()[50, 30] }
            assertEquals(Color.Red, px)
            assertNotEquals(Color.Red, driver.snapshot()[110, 70], "nothing outside the part")
        } finally {
            SkinImageCache.beforeDecode = null
            gate.complete(Unit)
            driver.scene.close()
        }
    }
}
