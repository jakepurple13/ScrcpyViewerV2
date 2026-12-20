package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import kotlin.math.roundToInt

/**
 * Draws [bitmap] over the whole scope as a 9-slice. [slice] is (top, right, bottom, left) in 1x image px; one image
 * px is one dp. Corners keep their size, edges and the middle [repeat]. Corners shrink when they don't fit the part.
 */
fun DrawScope.drawNineSlice(bitmap: SkinBitmap, slice: List<Int>, repeat: SliceRepeat, pixelated: Boolean) {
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
        val tileX = repeat == SliceRepeat.Tile && col == 1 && sw * k >= 1f
        val tileY = repeat == SliceRepeat.Tile && row == 1 && sh * k >= 1f
        val stepX = if (tileX) sw * k else dw
        val stepY = if (tileY) sh * k else dh
        var oy = 0f
        while (oy < dh - 0.01f) {
            val tileH = minOf(stepY, dh - oy)
            val srcH = if (tileH < stepY) sh * tileH / stepY else sh
            var ox = 0f
            while (ox < dw - 0.01f) {
                val tileW = minOf(stepX, dw - ox)
                val srcW = if (tileW < stepX) sw * tileW / stepX else sw
                val x0 = (dstX[col] + ox).roundToInt()
                val y0 = (dstY[row] + oy).roundToInt()
                val x1 = (dstX[col] + ox + tileW).roundToInt()
                val y1 = (dstY[row] + oy + tileH).roundToInt()
                if (x1 > x0 && y1 > y0) {
                    drawImage(
                        image,
                        srcOffset = IntOffset(srcX[col].roundToInt(), srcY[row].roundToInt()),
                        srcSize = IntSize(srcW.roundToInt().coerceAtLeast(1), srcH.roundToInt().coerceAtLeast(1)),
                        dstOffset = IntOffset(x0, y0),
                        dstSize = IntSize(x1 - x0, y1 - y0),
                        filterQuality = quality,
                    )
                }
                ox += stepX
            }
            oy += stepY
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
