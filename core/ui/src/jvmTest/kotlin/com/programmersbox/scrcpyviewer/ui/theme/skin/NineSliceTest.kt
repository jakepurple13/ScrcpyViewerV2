package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.ui.testImageBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NineSliceTest {
    /** A [cols]×[rows] bitmap, each cell [cell] px square, colored by [color]. */
    private fun source(cols: Int, rows: Int, cell: Int = 1, color: (Int, Int) -> Color): ImageBitmap {
        val bmp = testImageBitmap(cols * cell, rows * cell)
        val canvas = Canvas(bmp)
        for (y in 0 until rows) for (x in 0 until cols) {
            canvas.drawRect(
                (x * cell).toFloat(), (y * cell).toFloat(), ((x + 1) * cell).toFloat(), ((y + 1) * cell).toFloat(),
                Paint().apply { this.color = color(x, y) },
            )
        }
        return bmp
    }

    private fun draw(
        bitmap: SkinBitmap,
        w: Int,
        h: Int,
        slice: List<Int>,
        repeat: SliceRepeat = SliceRepeat.Stretch,
        pixelated: Boolean = true,
        density: Float = 1f,
        alpha: Float = 1f,
    ): PixelMap {
        val target = testImageBitmap(w, h)
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(target), Size(w.toFloat(), h.toFloat())) {
            drawNineSlice(bitmap, slice, repeat, pixelated, alpha)
        }
        return target.toPixelMap()
    }

    @Test
    fun cornersStayFixed() {
        val colors = listOf(
            listOf(Color.Red, Color.Green, Color.Blue),
            listOf(Color.Yellow, Color.Cyan, Color.Magenta),
            listOf(Color.Black, Color.Gray, Color.White),
        )
        val px = draw(SkinBitmap(source(3, 3) { x, y -> colors[y][x] }, 1), 9, 9, listOf(1, 1, 1, 1))
        assertEquals(Color.Red, px[0, 0])
        assertEquals(Color.White, px[8, 8])
        assertEquals(Color.Green, px[4, 0])
        assertEquals(Color.Cyan, px[4, 4])
    }

    @Test
    fun tileRepeatsStretchSmears() {
        val src = SkinBitmap(source(4, 1) { x, _ -> if (x % 2 == 0) Color.Red else Color.Blue }, 1)
        val tile = draw(src, 8, 1, listOf(0, 0, 0, 0), SliceRepeat.Tile)
        assertEquals(List(8) { if (it % 2 == 0) Color.Red else Color.Blue }, List(8) { tile[it, 0] })
        val stretch = draw(src, 8, 1, listOf(0, 0, 0, 0), SliceRepeat.Stretch)
        assertEquals(listOf(Color.Red, Color.Red, Color.Blue, Color.Blue, Color.Red, Color.Red, Color.Blue, Color.Blue), List(8) { stretch[it, 0] })
    }

    @Test
    fun pixelatedKeepsHardEdges() {
        val src = SkinBitmap(source(2, 2) { x, y -> if ((x + y) % 2 == 0) Color.Black else Color.White }, 1)
        val hard = draw(src, 16, 16, listOf(0, 0, 0, 0), pixelated = true)
        for (y in 0 until 16) for (x in 0 until 16) assertTrue(hard[x, y] == Color.Black || hard[x, y] == Color.White, "($x,$y) ${hard[x, y]}")
        val soft = draw(src, 16, 16, listOf(0, 0, 0, 0), pixelated = false)
        var between = false
        for (y in 0 until 16) for (x in 0 until 16) if (soft[x, y] != Color.Black && soft[x, y] != Color.White) between = true
        assertTrue(between, "smooth scaling blends")
    }

    @Test
    fun sliceBiggerThanPartShrinksCorners() {
        val src = SkinBitmap(source(10, 10) { x, y -> if (x < 5 && y < 5) Color.Red else if (x >= 5 && y >= 5) Color.Blue else Color.Green }, 1)
        val px = draw(src, 12, 6, listOf(9, 9, 9, 9))
        assertEquals(Color.Red, px[0, 0])
        assertEquals(Color.Blue, px[11, 5])
    }

    @Test
    fun hiDpiUsesSourceScale() {
        val colors = List(3) { y -> List(3) { x -> if (x == 0 && y == 0) Color.Red else Color.Green } }
        val src = SkinBitmap(source(3, 3, cell = 2) { x, y -> colors[y][x] }, 2)
        val px = draw(src, 18, 18, listOf(1, 1, 1, 1), density = 2f)
        assertEquals(Color.Red, px[0, 0])
        assertEquals(Color.Red, px[1, 1])
        assertNotEquals(Color.Red, px[2, 2])
    }

    @Test
    fun emptyPartDrawsNothing() {
        val src = SkinBitmap(source(3, 3) { _, _ -> Color.Red }, 1)
        draw(src, 1, 1, listOf(1, 1, 1, 1))
        val target = testImageBitmap(4, 4)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(0f, 0f)) {
            drawNineSlice(src, listOf(1, 1, 1, 1), SliceRepeat.Tile, false)
        }
    }

    /** A canvas that counts the draws the painter issues. */
    private class CountingCanvas(val inner: Canvas) : Canvas by inner {
        var draws = 0
        override fun drawImageRect(image: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, dstOffset: IntOffset, dstSize: IntSize, paint: Paint) {
            draws++
            inner.drawImageRect(image, srcOffset, srcSize, dstOffset, dstSize, paint)
        }
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            draws++
            inner.drawRect(left, top, right, bottom, paint)
        }
    }

    @Test
    fun tileIsBoundedDrawCalls() {
        val src = SkinBitmap(source(4, 4) { x, y -> if ((x + y) % 2 == 0) Color.Red else Color.Blue }, 1)
        val target = testImageBitmap(1000, 1000)
        val canvas = CountingCanvas(Canvas(target))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(1000f, 1000f)) {
            drawNineSlice(src, listOf(1, 1, 1, 1), SliceRepeat.Tile, true)
        }
        assertTrue(canvas.draws <= 9, "draws ${canvas.draws}")
        val px = target.toPixelMap()
        // Middle region is source 2x2 (cells (1,1)..(2,2)): (1,1) red, (2,1) blue, repeating every 2 px.
        assertEquals(Color.Red, px[1, 1])
        assertEquals(Color.Blue, px[2, 1])
        assertEquals(Color.Red, px[501, 501])
        assertEquals(Color.Blue, px[502, 501])
    }

    @Test
    fun tileEdgesRepeatOnOneAxis() {
        // The top edge is one green cell: it repeats along x only.
        val src = SkinBitmap(source(3, 3) { x, y -> if (y == 0 && x == 1) Color.Green else Color.Gray }, 1)
        val px = draw(src, 50, 20, listOf(1, 1, 1, 1), SliceRepeat.Tile)
        // The top edge is one source row (height 1): never repeats down into the middle.
        assertEquals(Color.Green, px[25, 0])
        assertEquals(Color.Gray, px[25, 1])
    }

    @Test
    fun alphaFadesTilesAndStretches() {
        val src = SkinBitmap(source(3, 3) { _, _ -> Color.Red }, 1)
        for (repeat in SliceRepeat.entries) {
            val px = draw(src, 12, 12, listOf(1, 1, 1, 1), repeat, alpha = 0.5f)
            assertEquals(0.5f, px[6, 6].alpha, 0.02f, "$repeat middle")
            assertEquals(0.5f, px[0, 0].alpha, 0.02f, "$repeat corner")
        }
    }
}
