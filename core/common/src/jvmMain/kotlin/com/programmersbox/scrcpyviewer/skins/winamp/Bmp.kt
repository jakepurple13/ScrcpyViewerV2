package com.programmersbox.scrcpyviewer.skins.winamp

/**
 * A BMP decoder without ImageIO. It reads untrusted files: every read is bounds-checked, the size is checked before
 * any pixel buffer exists, and a damaged file gives a failure, never an exception.
 *
 * Handles BI_RGB at 1, 4, 8, 16 (555), 24 and 32 bits, BI_BITFIELDS at 16 and 32 bits, RLE8 and RLE4, bottom-up and
 * top-down, with info headers of 12, 40, 52, 56, 108 or 124 bytes. Alpha is ignored: every pixel is opaque.
 */
object Bmp {
    const val MAX_SIDE = 1024

    private const val DAMAGED = "The BMP is damaged."
    private const val OPAQUE = 0xFF shl 24

    private class Fail(message: String) : Exception(message)

    fun decode(bytes: ByteArray): Result<Pixels> = try {
        Result.success(read(bytes))
    } catch (e: Fail) {
        Result.failure(IllegalArgumentException(e.message))
    } catch (e: RuntimeException) {
        Result.failure(IllegalArgumentException(DAMAGED))
    }

    private class Reader(val b: ByteArray) {
        fun u8(i: Int): Int = if (i in b.indices) b[i].toInt() and 0xFF else throw Fail(DAMAGED)
        fun u16(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
        fun s32(i: Int): Int = u16(i) or (u16(i + 2) shl 16)
    }

    private fun read(bytes: ByteArray): Pixels {
        val r = Reader(bytes)
        if (bytes.size < 14 || bytes[0] != 'B'.code.toByte() || bytes[1] != 'M'.code.toByte()) throw Fail("This isn't a BMP file.")
        val dataOffset = r.s32(10)
        val hs = r.s32(14)
        if (hs !in HEADER_SIZES) throw Fail("This BMP header is unsupported.")
        val core = hs == 12
        val width: Int
        val signedHeight: Int
        val bpp: Int
        var compression = 0
        var colorsUsed = 0
        if (core) {
            width = r.u16(18)
            signedHeight = r.u16(20)
            bpp = r.u16(24)
        } else {
            width = r.s32(18)
            signedHeight = r.s32(22)
            bpp = r.u16(28)
            compression = r.s32(30)
            colorsUsed = r.s32(46)
        }
        val topDown = signedHeight < 0
        val height = if (topDown) -signedHeight.toLong() else signedHeight.toLong()
        if (width <= 0 || height <= 0) throw Fail(DAMAGED)
        if (width > Bmp.MAX_SIDE || height > Bmp.MAX_SIDE) {
            throw Fail("The BMP is larger than $MAX_SIDE × $MAX_SIDE px.")
        }
        val h = height.toInt()

        val rle = compression == 1 || compression == 2
        val fields = compression == 3
        val supported = when {
            compression == 0 -> bpp in intArrayOf(1, 4, 8, 16, 24, 32)
            compression == 1 -> bpp == 8
            compression == 2 -> bpp == 4
            fields -> !core && bpp in intArrayOf(16, 32)
            else -> false
        }
        if (!supported) throw Fail("This BMP's format is unsupported (compression $compression, $bpp bits).")

        // Channel masks (R, G, B) for 16 and 32 bits.
        var masks = intArrayOf(0, 0, 0)
        var afterHeader = 14 + hs
        if (fields) {
            if (hs == 40) {
                masks = intArrayOf(r.s32(afterHeader), r.s32(afterHeader + 4), r.s32(afterHeader + 8))
                afterHeader += 12
            } else {
                masks = intArrayOf(r.s32(54), r.s32(58), r.s32(62))
            }
            if (masks.all { it == 0 }) throw Fail(DAMAGED)
        } else if (bpp == 16) {
            masks = intArrayOf(0x7C00, 0x03E0, 0x001F)
        } else if (bpp == 32) {
            masks = intArrayOf(0xFF0000, 0xFF00, 0xFF)
        }

        var palette = IntArray(0)
        if (bpp <= 8) {
            val max = 1 shl bpp
            val entry = if (core) 3 else 4
            // Only the entries that fit before the pixels exist, so a lying count reads nothing extra.
            val fit = ((dataOffset.toLong() - afterHeader) / entry).coerceIn(0, max.toLong()).toInt()
            val count = if (colorsUsed in 1..max) minOf(colorsUsed, fit) else fit
            palette = IntArray(count) { i ->
                val p = afterHeader + i * entry
                OPAQUE or (r.u8(p + 2) shl 16) or (r.u8(p + 1) shl 8) or r.u8(p)
            }
        }

        if (dataOffset < afterHeader || dataOffset > bytes.size) throw Fail(DAMAGED)
        if (!rle) {
            // The pixel data must fit in the file before any buffer is allocated.
            val stride = (((width.toLong() * bpp + 31) / 32) * 4)
            if (dataOffset + stride * h > bytes.size) throw Fail(DAMAGED)
        }
        val out = IntArray(width * h)
        if (rle) {
            decodeRle(r, dataOffset, width, h, topDown, compression == 1, palette, out)
        } else {
            val stride = (((width.toLong() * bpp + 31) / 32) * 4)
            for (row in 0 until h) {
                val base = dataOffset + (stride * (if (topDown) row else h - 1 - row)).toInt()
                for (x in 0 until width) out[row * width + x] = when (bpp) {
                    1, 4, 8 -> {
                        val bit = x * bpp
                        val v = (r.u8(base + bit / 8) shr (8 - bpp - bit % 8)) and ((1 shl bpp) - 1)
                        paletteColor(palette, v)
                    }
                    24 -> OPAQUE or (r.u8(base + x * 3 + 2) shl 16) or (r.u8(base + x * 3 + 1) shl 8) or r.u8(base + x * 3)
                    16 -> fromMasks(r.u16(base + x * 2), masks)
                    else -> fromMasks(r.s32(base + x * 4), masks)
                }
            }
        }
        return Pixels(width, h, out)
    }

    private fun paletteColor(palette: IntArray, i: Int): Int = if (i in palette.indices) palette[i] else OPAQUE

    private fun fromMasks(word: Int, masks: IntArray): Int {
        val w = word.toLong() and 0xFFFFFFFFL
        fun ch(maskInt: Int): Int {
            val mask = maskInt.toLong() and 0xFFFFFFFFL
            if (mask == 0L) return 0
            val shift = java.lang.Long.numberOfTrailingZeros(mask)
            val max = mask ushr shift
            val v = (w and mask) ushr shift
            return ((v * 255 + max / 2) / max).coerceIn(0, 255).toInt()
        }
        return OPAQUE or (ch(masks[0]) shl 16) or (ch(masks[1]) shl 8) or ch(masks[2])
    }

    /** Pixels the stream skips stay black. Writes outside the image are dropped. */
    private fun decodeRle(
        r: Reader, start: Int, width: Int, height: Int, topDown: Boolean,
        eight: Boolean, palette: IntArray, out: IntArray,
    ) {
        out.fill(OPAQUE)
        var pos = start
        var x = 0
        var y = 0
        fun put(index: Int) {
            if (x < width && y < height) {
                val row = if (topDown) y else height - 1 - y
                out[row * width + x] = paletteColor(palette, index)
            }
            x++
        }
        while (y < height) {
            // Data ending at a code boundary counts as the end of the bitmap; ending mid-code fails below.
            if (pos >= r.b.size) return
            val count = r.u8(pos)
            val value = r.u8(pos + 1)
            pos += 2
            if (count > 0) {
                if (eight) repeat(count) { put(value) }
                else repeat(count) { i -> put(if (i % 2 == 0) value shr 4 else value and 0xF) }
                continue
            }
            when (value) {
                0 -> { x = 0; y++ }
                1 -> return
                2 -> { x += r.u8(pos); y += r.u8(pos + 1); pos += 2 }
                else -> {
                    if (eight) {
                        for (i in 0 until value) put(r.u8(pos + i))
                        pos += value + (value and 1)
                    } else {
                        for (i in 0 until value) {
                            val byte = r.u8(pos + i / 2)
                            put(if (i % 2 == 0) byte shr 4 else byte and 0xF)
                        }
                        val bytesUsed = (value + 1) / 2
                        pos += bytesUsed + (bytesUsed and 1)
                    }
                }
            }
        }
    }

    private val HEADER_SIZES = intArrayOf(12, 40, 52, 56, 108, 124)
}
