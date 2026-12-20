package com.programmersbox.scrcpyviewer.ui.theme.skin

import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.file.Files
import java.nio.file.Path

/**
 * The average color of the middle of the image at [file], opaque `0xFFRRGGBB`: the part inside the 9-slice
 * [slice] (top, right, bottom, left), or the whole image when the slice leaves no middle. Null when the file fails
 * [SkinImageFiles.check] or can't be decoded. Decodes with Skia, never AWT.
 */
fun skinImageMiddleAverage(file: Path, slice: List<Int>): Long? {
    if (SkinImageFiles.check(file) != null) return null
    return try {
        val image = Image.makeFromEncoded(Files.readAllBytes(file))
        val w = image.width
        val h = image.height
        val bitmap = Bitmap.makeFromImage(image)
        val bytes = bitmap.readPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) ?: return null
        val (t, r, b, l) = slice.let { if (it.size == 4) it else listOf(0, 0, 0, 0) }
        var x0 = l; var x1 = w - r; var y0 = t; var y1 = h - b
        if (x1 <= x0 || y1 <= y0) { x0 = 0; x1 = w; y0 = 0; y1 = h }
        var sr = 0L; var sg = 0L; var sb = 0L
        for (y in y0 until y1) for (x in x0 until x1) {
            val i = (y * w + x) * 4
            // BGRA premultiplied: transparent pixels count as black, which is what an unpainted fill shows.
            sb += bytes[i].toInt() and 0xFF
            sg += bytes[i + 1].toInt() and 0xFF
            sr += bytes[i + 2].toInt() and 0xFF
        }
        val n = ((x1 - x0).toLong() * (y1 - y0)).coerceAtLeast(1)
        0xFF000000L or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
    } catch (e: Exception) {
        null
    }
}
