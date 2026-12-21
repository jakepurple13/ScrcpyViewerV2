package com.programmersbox.scrcpyviewer.ui.theme.skin

import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkinImageAverageTest {
    private val dir = Files.createTempDirectory("skinavg")

    /** 20 × 20: a black 5 px frame around a white middle. */
    private fun framed(): Path {
        val img = BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 20) for (x in 0 until 20) {
            val inside = x in 5..14 && y in 5..14
            img.setRGB(x, y, if (inside) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
        }
        return dir.resolve("f.png").also { ImageIO.write(img, "png", it.toFile()) }
    }

    @Test
    fun middleAverageIgnoresFrame() {
        assertEquals(0xFFFFFFFFL, skinImageMiddleAverage(framed(), listOf(5, 5, 5, 5)))
    }

    @Test
    fun middleAverageWholeImageWhenSliceFillsIt() {
        // 100 white px of 400: 25% white, rest black → grey 64
        val avg = skinImageMiddleAverage(framed(), listOf(10, 10, 10, 10))!!
        val g = ((avg shr 8) and 0xFF).toInt()
        assertEquals(0xFF, (avg shr 24).toInt() and 0xFF)
        assertEquals(63.75, g.toDouble(), 1.0)
    }

    @Test
    fun unreadableFileIsNull() {
        assertNull(skinImageMiddleAverage(dir.resolve("nope.png"), listOf(0, 0, 0, 0)))
        val junk = dir.resolve("j.png").also { Files.writeString(it, "not a png") }
        assertNull(skinImageMiddleAverage(junk, listOf(0, 0, 0, 0)))
    }
}
