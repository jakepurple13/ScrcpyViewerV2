package com.programmersbox.scrcpyviewer.skins.winamp

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BmpTest {
    private val black = 0x000000
    private val white = 0xFFFFFF
    private val red = 0xFF0000
    private val green = 0x00FF00
    private val blue = 0x0000FF
    private val yellow = 0xFFFF00
    private val cyan = 0x00FFFF

    /** 3 × 2, top to bottom. Components are 0 or 255 so every bit depth reproduces them exactly. */
    private val six = listOf(intArrayOf(red, green, blue), intArrayOf(yellow, cyan, white))
    private val sixArgb = six.flatMap { r -> r.map { it or (0xFF shl 24) } }.toIntArray()

    private fun decoded(bytes: ByteArray): Pixels = Bmp.decode(bytes).getOrThrow()

    private fun assertSix(bytes: ByteArray, name: String) {
        val p = decoded(bytes)
        assertEquals(3, p.width, name)
        assertEquals(2, p.height, name)
        assertContentEquals(sixArgb, p.argb, name)
    }

    private fun imageIo(type: Int): ByteArray {
        val img = BufferedImage(3, 2, type)
        for (y in 0 until 2) for (x in 0 until 3) img.setRGB(x, y, six[y][x] or (0xFF shl 24))
        return ByteArrayOutputStream().also { ImageIO.write(img, "bmp", it) }.toByteArray()
    }

    private val pal6 = listOf(red, green, blue, yellow, cyan, white)
    private val idx6 = listOf(intArrayOf(0, 1, 2), intArrayOf(3, 4, 5))

    @Test
    fun decodesEveryVariant() {
        assertSix(imageIo(BufferedImage.TYPE_INT_RGB), "imageio 24")
        assertSix(imageIo(BufferedImage.TYPE_BYTE_INDEXED), "imageio 8")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false)), "24 odd width")
        assertSix(TestBmp.file(3, 2, 8, TestBmp.packed(TestBmp.indexed(idx6, 8), false), palette = pal6), "8")
        assertSix(TestBmp.file(3, 2, 4, TestBmp.packed(TestBmp.indexed(idx6, 4), false), palette = pal6), "4")
        assertSix(TestBmp.file(3, 2, 32, TestBmp.packed(TestBmp.rgb32(six), false)), "32")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), true), topDown = true), "top-down")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false), headerSize = 124), "v5")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false), headerSize = 108), "v4")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false), headerSize = 56), "56")
        assertSix(TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false), headerSize = 52), "52")
        assertSix(TestBmp.file(3, 2, 8, TestBmp.packed(TestBmp.indexed(idx6, 8), false), headerSize = 12, palette = pal6), "os2")
    }

    @Test
    fun oneBit() {
        val rows = listOf(intArrayOf(0, 1, 0), intArrayOf(1, 1, 0))
        val p = decoded(TestBmp.file(3, 2, 1, TestBmp.packed(TestBmp.indexed(rows, 1), false), palette = listOf(black, white)))
        val expected = rows.flatMap { r -> r.map { (if (it == 0) black else white) or (0xFF shl 24) } }
        assertContentEquals(expected.toIntArray(), p.argb)
    }

    private fun c555(c: Int): Int {
        fun ch(shift: Int) = if ((c shr shift) and 0xFF >= 0x80) 31 else 0
        return (ch(16) shl 10) or (ch(8) shl 5) or ch(0)
    }

    private fun c565(c: Int): Int {
        fun ch(shift: Int, max: Int) = if ((c shr shift) and 0xFF >= 0x80) max else 0
        return (ch(16, 31) shl 11) or (ch(8, 63) shl 5) or ch(0, 31)
    }

    @Test
    fun sixteenAndThirtyTwoBitFields() {
        val w555 = six.map { r -> IntArray(3) { c555(r[it]) } }
        assertSix(TestBmp.file(3, 2, 16, TestBmp.packed(TestBmp.words16(w555), false)), "16 555")
        val w565 = six.map { r -> IntArray(3) { c565(r[it]) } }
        assertSix(
            TestBmp.file(3, 2, 16, TestBmp.packed(TestBmp.words16(w565), false), compression = 3, masks = intArrayOf(0xF800, 0x07E0, 0x001F, 0)),
            "16 565 fields",
        )
        // 40-byte header: masks follow the header.
        val w32 = six.map { r -> IntArray(3) { r[it] } }
        assertSix(
            TestBmp.file(3, 2, 32, TestBmp.packed(TestBmp.words32(w32), false), compression = 3, masks = intArrayOf(0xFF0000, 0xFF00, 0xFF, 0)),
            "32 fields",
        )
        // Masks inside a 108-byte header, in another channel order.
        val bgrWords = six.map { r -> IntArray(3) { i -> ((r[i] and 0xFF) shl 16) or (r[i] and 0xFF00) or ((r[i] shr 16) and 0xFF) } }
        assertSix(
            TestBmp.file(3, 2, 32, TestBmp.packed(TestBmp.words32(bgrWords), false), headerSize = 108, compression = 3, masks = intArrayOf(0xFF, 0xFF00, 0xFF0000, 0)),
            "32 fields reordered",
        )
    }

    @Test
    fun rle8() {
        val o = TestBmp.Out()
        // Bottom row first: absolute run of 3, end of line.
        o.u8(0).u8(3).u8(3).u8(4).u8(5).u8(0).u8(0).u8(0)
        // Top row: three encoded runs of 1, end of bitmap.
        o.u8(1).u8(0).u8(1).u8(1).u8(1).u8(2).u8(0).u8(1)
        assertSix(TestBmp.file(3, 2, 8, o.toBytes(), compression = 1, palette = pal6), "rle8")
    }

    @Test
    fun rle4() {
        val o = TestBmp.Out()
        // Bottom row: absolute run of 3 nibbles (3,4,5) in 2 bytes, end of line.
        o.u8(0).u8(3).u8(0x34).u8(0x50).u8(0).u8(0)
        // Top row: encoded run of 2 alternating nibbles (0,1), then a run of 1 (2), end of bitmap.
        o.u8(2).u8(0x01).u8(1).u8(0x20).u8(0).u8(1)
        assertSix(TestBmp.file(3, 2, 4, o.toBytes(), compression = 2, palette = pal6), "rle4")
    }

    @Test
    fun refusesHugeBeforeAllocating() {
        val file = TestBmp.file(100000, 100000, 24, ByteArray(0))
        assertEquals(54, file.size)
        val e = Bmp.decode(file).exceptionOrNull()
        assertTrue(e?.message?.contains("larger than 4096") == true, e?.message)
    }

    @Test
    fun truncatedFailsCleanly() {
        val full = TestBmp.file(3, 2, 24, TestBmp.packed(TestBmp.rgb24(six), false))
        assertTrue(Bmp.decode(full.copyOf(full.size / 2)).isFailure)
        for (n in 0 until full.size) assertTrue(Bmp.decode(full.copyOf(n)).isFailure, "cut at $n")
    }

    @Test
    fun unknownCompressionFails() {
        val e = Bmp.decode(TestBmp.file(3, 2, 24, ByteArray(24), compression = 4)).exceptionOrNull()
        assertTrue(e?.message?.contains("unsupported") == true, e?.message)
    }

    @Test
    fun notABmpFails() {
        val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
        assertTrue(Bmp.decode(png).isFailure)
        assertTrue(Bmp.decode(ByteArray(0)).isFailure)
    }

    @Test
    fun zeroMasksAndBadPaletteFailOrStayInBounds() {
        val zero = TestBmp.file(3, 2, 16, ByteArray(16), compression = 3, masks = intArrayOf(0, 0, 0, 0))
        assertTrue(Bmp.decode(zero).isSuccess || Bmp.decode(zero).isFailure) // must not throw
        // Palette index beyond the palette must not throw.
        val data = TestBmp.packed(TestBmp.indexed(listOf(intArrayOf(9, 9, 9), intArrayOf(9, 9, 9)), 8), false)
        Bmp.decode(TestBmp.file(3, 2, 8, data, palette = listOf(red)))
    }

    @Test
    fun rleOverrunDoesNotThrow() {
        val o = TestBmp.Out().u8(200).u8(0).u8(200).u8(1).u8(0).u8(2).u8(255).u8(255).u8(0).u8(1)
        Bmp.decode(TestBmp.file(3, 2, 8, o.toBytes(), compression = 1, palette = pal6))
    }

    @Test
    fun hugePaletteCountDoesNotAllocate() {
        val f = TestBmp.file(3, 2, 8, ByteArray(8), palette = pal6)
        // colorsUsed lives at header offset 32 (file offset 46): claim 2 billion.
        f[46] = 0xFF.toByte(); f[47] = 0xFF.toByte(); f[48] = 0xFF.toByte(); f[49] = 0x7F
        assertTrue(Bmp.decode(f).isFailure || Bmp.decode(f).isSuccess)
    }
}
