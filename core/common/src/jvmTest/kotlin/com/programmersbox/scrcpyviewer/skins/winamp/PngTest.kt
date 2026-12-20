package com.programmersbox.scrcpyviewer.skins.winamp

import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import java.io.ByteArrayInputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith

class PngTest {
    private fun sample() = Pixels(3, 2, intArrayOf(
        0xFFFF0000.toInt(), 0x8000FF00.toInt(), 0x000000FF,
        0xFFFFFFFF.toInt(), 0xFF123456.toInt(), 0x40808080,
    ))

    @Test
    fun roundTrip() {
        val p = sample()
        val img = ImageIO.read(ByteArrayInputStream(Png.encode(p)))
        assertEquals(3, img.width)
        assertEquals(2, img.height)
        val back = IntArray(6) { img.getRGB(it % 3, it / 3) }
        // Fully transparent pixels may lose their color; compare alpha and, when visible, color.
        for (i in 0 until 6) {
            assertEquals(p.argb[i] ushr 24, back[i] ushr 24)
            if (p.argb[i] ushr 24 != 0) assertEquals(p.argb[i], back[i])
        }
    }

    @Test
    fun passesSkinImageCheck() {
        val f = Files.createTempFile("pngtest", ".png")
        Files.write(f, Png.encode(sample()))
        assertNull(SkinImageFiles.check(f))
    }

    @Test
    fun scale2xIsNearest() {
        val s = sample().scale2x()
        assertEquals(6, s.width)
        assertEquals(4, s.height)
        for (y in 0 until 4) for (x in 0 until 6) assertEquals(sample()[x / 2, y / 2], s[x, y])
    }

    @Test
    fun averageOfTwoColors() {
        val a = Pixels(2, 1, intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())).average()
        assert(a == 0xFF7F7F7F.toInt() || a == 0xFF808080.toInt()) { a.toString(16) }
    }

    @Test
    fun cropFlipPasteBlank() {
        val p = sample()
        assertContentEquals(intArrayOf(p[1, 0], p[2, 0], p[1, 1], p[2, 1]), p.crop(1, 0, 2, 2).argb)
        assertFailsWith<IllegalArgumentException> { p.crop(2, 0, 2, 1) }
        assertFailsWith<IllegalArgumentException> { p.crop(-1, 0, 1, 1) }
        assertFailsWith<IllegalArgumentException> { p.crop(Int.MAX_VALUE, 0, 2, 1) }
        assertFailsWith<IllegalArgumentException> { Png.encode(Pixels(0, 0, IntArray(0))) }
        val f = p.flipVertical()
        assertEquals(p[0, 1], f[0, 0])
        assertEquals(p[2, 0], f[2, 1])
        val b = Pixels.blank(4, 3, 0xFF000000.toInt())
        b.paste(p.crop(0, 0, 2, 2), 1, 1)
        assertEquals(p[0, 0], b[1, 1])
        assertEquals(p[1, 1], b[2, 2])
        assertEquals(0xFF000000.toInt(), b[0, 0])
        assertFailsWith<IllegalArgumentException> { b.paste(p, 3, 0) }
    }
}
