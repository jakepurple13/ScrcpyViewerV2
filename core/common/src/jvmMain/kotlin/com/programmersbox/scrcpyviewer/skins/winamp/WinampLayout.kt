package com.programmersbox.scrcpyviewer.skins.winamp

/** Where the pieces sit in Winamp's bitmaps. Values come from webamp's `skinSprites` and Winamp's `genex` template. */
internal object WinampLayout {
    /** A rectangle in Winamp pixels. */
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
    }

    /** The rectangles of one frame: three title pieces, two sides, two bottom halves and the bottom fill. */
    data class Frame(
        val topLeft: Rect, val topFill: Rect, val topRight: Rect,
        val sideLeft: Rect, val sideRight: Rect,
        val bottomLeft: Rect, val bottomRight: Rect, val bottomFill: Rect,
    ) {
        val all get() = listOf(topLeft, topFill, topRight, sideLeft, sideRight, bottomLeft, bottomRight, bottomFill)
    }

    val GEN = Frame(
        topLeft = Rect(0, 0, 25, 20), topFill = Rect(104, 0, 25, 20), topRight = Rect(130, 0, 25, 20),
        sideLeft = Rect(127, 42, 11, 29), sideRight = Rect(139, 42, 8, 29),
        bottomLeft = Rect(0, 42, 125, 14), bottomRight = Rect(0, 57, 125, 14), bottomFill = Rect(127, 72, 25, 14),
    )

    val PLEDIT = Frame(
        topLeft = Rect(0, 0, 25, 20), topFill = Rect(127, 0, 25, 20), topRight = Rect(153, 0, 25, 20),
        sideLeft = Rect(0, 42, 12, 29), sideRight = Rect(31, 42, 20, 29),
        bottomLeft = Rect(0, 72, 125, 38), bottomRight = Rect(126, 72, 150, 38), bottomFill = Rect(179, 0, 25, 38),
    )

    /** The playlist's scroll handle in `pledit.bmp`: normal, then selected. */
    val PLEDIT_HANDLE = Rect(52, 53, 8, 18)
    val PLEDIT_HANDLE_SELECTED = Rect(61, 53, 8, 18)

    val BUTTON = Rect(0, 0, 47, 15)
    val BUTTON_PRESSED = Rect(0, 16, 47, 15)

    /** The width of the middle of a frame, which is stretched or tiled. */
    const val FILL = 25
}
