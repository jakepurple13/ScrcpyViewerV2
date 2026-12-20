package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.MipmapMode
import kotlin.math.roundToInt

/**
 * Draws [bitmap] over the whole scope as a 9-slice. [slice] is (top, right, bottom, left) in 1x image px; one image
 * px is one dp. Corners keep their size, edges and the middle [repeat]. Corners shrink when they don't fit the part.
 */
fun DrawScope.drawNineSlice(bitmap: SkinBitmap, slice: List<Int>, repeat: SliceRepeat, pixelated: Boolean, alpha: Float = 1f) {
    val w = size.width
    val h = size.height
    val image = bitmap.image
    if (w < 1f || h < 1f || image.width == 0 || image.height == 0) return
    val (t, r, b, l) = if (slice.size == 4) slice else listOf(0, 0, 0, 0)
    val quality = if (pixelated) FilterQuality.None else FilterQuality.Low
    // Source edges in bitmap px; dest edges in px. When two opposite edges don't fit, both shrink by one factor.
    val sx = fit(l * bitmap.scale.toFloat(), r * bitmap.scale.toFloat(), image.width.toFloat())
    val sy = fit(t * bitmap.scale.toFloat(), b * bitmap.scale.toFloat(), image.height.toFloat())
    val dx = fit(l * density, r * density, w)
    val dy = fit(t * density, b * density, h)
    val srcX = floatArrayOf(0f, sx.first, image.width - sx.second, image.width.toFloat())
    val srcY = floatArrayOf(0f, sy.first, image.height - sy.second, image.height.toFloat())
    val dstX = floatArrayOf(0f, dx.first, w - dx.second, w)
    val dstY = floatArrayOf(0f, dy.first, h - dy.second, h)
    // One image px is density/scale dest px.
    val k = density / bitmap.scale
    for (row in 0..2) for (col in 0..2) {
        val sw = srcX[col + 1] - srcX[col]
        val sh = srcY[row + 1] - srcY[row]
        val dw = dstX[col + 1] - dstX[col]
        val dh = dstY[row + 1] - dstY[row]
        if (sw < 1f || sh < 1f || dw < 0.5f || dh < 0.5f) continue
        val x0 = dstX[col].roundToInt()
        val y0 = dstY[row].roundToInt()
        val x1 = dstX[col + 1].roundToInt()
        val y1 = dstY[row + 1].roundToInt()
        if (x1 <= x0 || y1 <= y0) continue
        val tileX = repeat == SliceRepeat.Tile && col == 1 && sw * k >= 1f
        val tileY = repeat == SliceRepeat.Tile && row == 1 && sh * k >= 1f
        val sxi = srcX[col].roundToInt()
        val syi = srcY[row].roundToInt()
        val swi = sw.roundToInt().coerceAtLeast(1)
        val shi = sh.roundToInt().coerceAtLeast(1)
        if (!tileX && !tileY) {
            drawImage(
                image,
                srcOffset = IntOffset(sxi, syi),
                srcSize = IntSize(swi, shi),
                dstOffset = IntOffset(x0, y0),
                dstSize = IntSize(x1 - x0, y1 - y0),
                alpha = alpha,
                filterQuality = quality,
            )
        } else {
            // One shader fill per region, however many tiles it holds. The crop is the region alone, so the
            // repeat can't bleed in a neighbour's pixels.
            val crop = bitmap.crop(sxi, syi, swi, shi)
            val matrix = Matrix33.makeTranslate(x0.toFloat(), y0.toFloat())
                .makeConcat(Matrix33.makeScale(if (tileX) k else (x1 - x0) / swi.toFloat(), if (tileY) k else (y1 - y0) / shi.toFloat()))
            val sampling = if (pixelated) FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE) else FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE)
            val shader = crop.makeShader(
                if (tileX) FilterTileMode.REPEAT else FilterTileMode.CLAMP,
                if (tileY) FilterTileMode.REPEAT else FilterTileMode.CLAMP,
                sampling,
                matrix,
            )
            val paint = SkiaPaint().also { p -> p.shader = shader; p.setAlphaf(alpha) }
            try {
                drawIntoCanvas { it.nativeCanvas.drawRect(SkiaRect.makeLTRB(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat()), paint) }
            } finally {
                // The canvas holds its own reference once the rect is drawn; ours would wait for the GC.
                paint.close()
                shader.close()
            }
        }
    }
}

/** [a] and [b] scaled down by one factor when together they exceed [total]. */
private fun fit(a: Float, b: Float, total: Float): Pair<Float, Float> {
    val sum = a + b
    if (sum <= total || sum <= 0f) return a to b
    val f = total / sum
    return a * f to b * f
}
