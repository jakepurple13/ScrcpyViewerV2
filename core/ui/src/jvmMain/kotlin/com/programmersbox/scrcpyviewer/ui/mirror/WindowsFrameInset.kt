package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.ui.unit.IntSize
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.awt.Rectangle

/**
 * What the native frame adds around a window's client area, in window units: the window's rectangle ([windowPx],
 * GetWindowRect) less its client area ([clientPx], GetClientRect), both in physical pixels, at [scale]. On Windows the
 * window's rectangle holds the invisible resize borders (left, right and bottom), which the client area does not.
 */
internal fun frameInset(windowPx: IntSize, clientPx: IntSize, scale: Float): Pair<Double, Double> {
    val s = if (scale > 0f) scale.toDouble() else 1.0
    return ((windowPx.width - clientPx.width).coerceAtLeast(0) / s) to ((windowPx.height - clientPx.height).coerceAtLeast(0) / s)
}

/** The client (inner) size, in window units, that gives a window with [inset] (see [frameInset]) the [outer] size. */
internal fun innerSizeFor(outer: Rectangle, inset: Pair<Double, Double>): Pair<Double, Double> =
    (outer.width - inset.first).coerceAtLeast(1.0) to (outer.height - inset.second).coerceAtLeast(1.0)

/** The client area's size of the window [hwnd] in physical pixels, or null when Windows cannot say. */
internal fun windowsClientSizePx(hwnd: Pointer): IntSize? = runCatching {
    val rect = WinRect()
    if (clientUser32.GetClientRect(hwnd, rect) == 0) null else IntSize(rect.right - rect.left, rect.bottom - rect.top)
}.getOrNull()

private val clientUser32: ClientUser32 by lazy { Native.load("user32", ClientUser32::class.java) }

internal interface ClientUser32 : Library {
    fun GetClientRect(hwnd: Pointer, rect: WinRect): Int
}

/** RECT, passed by reference (LPRECT) to GetClientRect. */
@Structure.FieldOrder("left", "top", "right", "bottom")
internal class WinRect : Structure() {
    @JvmField var left = 0
    @JvmField var top = 0
    @JvmField var right = 0
    @JvmField var bottom = 0
}
