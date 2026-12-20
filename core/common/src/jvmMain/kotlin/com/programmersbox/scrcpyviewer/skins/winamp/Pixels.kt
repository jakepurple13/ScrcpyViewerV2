package com.programmersbox.scrcpyviewer.skins.winamp

/** A decoded image: [argb] holds [width] × [height] pixels, row by row from the top. */
class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width >= 0 && height >= 0 && argb.size.toLong() == width.toLong() * height) { "Pixel count doesn't match the size." }
    }

    operator fun get(x: Int, y: Int): Int = argb[y * width + x]

    /** The rectangle at ([x], [y]), [w] × [h]. Throws [IllegalArgumentException] when it leaves the image. */
    fun crop(x: Int, y: Int, w: Int, h: Int): Pixels {
        require(x >= 0 && y >= 0 && w >= 0 && h >= 0 && x <= width && y <= height && w <= width - x && h <= height - y) {
            "Crop $x,$y ${w}x$h is outside ${width}x$height."
        }
        val out = IntArray(w * h)
        for (row in 0 until h) System.arraycopy(argb, (y + row) * width + x, out, row * w, w)
        return Pixels(w, h, out)
    }

    /** Every pixel as a 2 × 2 block, nearest neighbour. */
    fun scale2x(): Pixels {
        val out = IntArray(width * 2 * height * 2)
        val ow = width * 2
        for (y in 0 until height) for (x in 0 until width) {
            val c = argb[y * width + x]
            val o = y * 2 * ow + x * 2
            out[o] = c
            out[o + 1] = c
            out[o + ow] = c
            out[o + ow + 1] = c
        }
        return Pixels(ow, height * 2, out)
    }

    fun flipVertical(): Pixels {
        val out = IntArray(argb.size)
        for (y in 0 until height) System.arraycopy(argb, y * width, out, (height - 1 - y) * width, width)
        return Pixels(width, height, out)
    }

    /** The mean of red, green and blue over all pixels, opaque. Black for an empty image. */
    fun average(): Int {
        if (argb.isEmpty()) return 0xFF000000.toInt()
        var r = 0L
        var g = 0L
        var b = 0L
        for (c in argb) {
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
        }
        val n = argb.size
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** Copies [src] onto this image at ([x], [y]). Throws [IllegalArgumentException] when it leaves the image. */
    fun paste(src: Pixels, x: Int, y: Int) {
        require(x >= 0 && y >= 0 && x <= width && y <= height && src.width <= width - x && src.height <= height - y) {
            "Paste at $x,$y ${src.width}x${src.height} is outside ${width}x$height."
        }
        for (row in 0 until src.height) System.arraycopy(src.argb, row * src.width, argb, (y + row) * width + x, src.width)
    }

    companion object {
        fun blank(w: Int, h: Int, argb: Int): Pixels = Pixels(w, h, IntArray(w * h).also { it.fill(argb) })
    }
}
