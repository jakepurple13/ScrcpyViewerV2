package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import com.sun.jna.Structure
import java.awt.Rectangle
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsFrameInsetTest {
    /**
     * A Windows window as Nucleus' Tao backend sees it: the size is set as the client area (setInnerSize, points),
     * while the bounds are read from GetWindowRect (physical pixels), which adds the invisible resize borders.
     */
    private class WinWindow(val scale: Float, val borderPx: IntSize) {
        var clientPx = IntSize(600, 900)

        fun outer(): Rectangle = Rectangle(
            0, 0,
            ((clientPx.width + borderPx.width) / scale).roundToInt(),
            ((clientPx.height + borderPx.height) / scale).roundToInt(),
        )

        fun setInner(width: Double, height: Double) {
            clientPx = IntSize((width * scale).roundToInt(), (height * scale).roundToInt())
        }
    }

    @Test
    fun `writing back the bounds read keeps the window's size`() {
        for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
            val win = WinWindow(scale, IntSize((16 * scale).roundToInt(), (8 * scale).roundToInt()))
            val start = win.outer()
            // The quick actions sheet sets the window's bounds every frame from the height it reads back.
            repeat(60) {
                val read = win.outer()
                val inner = innerSizeFor(read, frameInset(IntSize(win.clientPx.width + win.borderPx.width, win.clientPx.height + win.borderPx.height), win.clientPx, scale))
                win.setInner(inner.first, inner.second)
            }
            assertEquals(start, win.outer(), "scale $scale")
        }
    }

    @Test
    fun `no frame means the outer size is the inner size`() {
        assertEquals(800.0 to 600.0, innerSizeFor(Rectangle(0, 0, 800, 600), frameInset(IntSize(1600, 1200), IntSize(1600, 1200), 2f)))
    }

    @Test
    fun `the inset is in window units`() {
        assertEquals(10.0 to 4.0, frameInset(IntSize(615, 906), IntSize(600, 900), 1.5f).let { it.first.round1() to it.second.round1() })
    }

    @Test
    fun `RECT is four ints`() {
        val rect = WinRect()
        assertEquals(16, rect.size())
        assertEquals(listOf("left", "top", "right", "bottom"), rect.fieldNames())
    }

    private fun Double.round1() = (this * 10).roundToInt() / 10.0
    private fun Structure.fieldNames(): List<String> = Structure::class.java.getDeclaredMethod("getFieldOrder")
        .apply { isAccessible = true }.invoke(this).let { @Suppress("UNCHECKED_CAST") (it as List<String>) }
}
