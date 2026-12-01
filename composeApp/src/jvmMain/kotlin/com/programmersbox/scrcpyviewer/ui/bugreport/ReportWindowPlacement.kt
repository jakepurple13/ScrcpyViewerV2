package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.ui.mirror.usableScreenBounds
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import java.awt.Rectangle

/** Each next report window opens this many window units further down and right. */
internal const val REPORT_WINDOW_STEP = 32

/** The cascade starts again from the first place after this many steps, so windows stay on screen. */
internal const val REPORT_WINDOW_CASCADE_STEPS = 10

/** Where a report window goes when the platform cannot say where the screens are. */
private val FallbackScreen = Rectangle(0, 0, 1280, 800)

/**
 * The usable area (less menu bar, Dock or taskbar) of the screen a new report window opens on: the one holding
 * [opener] (the window it was opened from), else the main screen (the first of [screens]).
 */
internal fun reportWindowScreen(opener: Rectangle?, screens: List<ScreenArea>): Rectangle = when {
    opener != null && screens.isNotEmpty() -> usableScreenBounds(opener, screens)
    else -> screens.firstOrNull()?.workArea ?: FallbackScreen
}

/**
 * A new report window's bounds, in window units: [width] × [height] (no larger than [screen]), centered on [opener]
 * (or on [screen] without one), then [cascade] steps (wrapping after [REPORT_WINDOW_CASCADE_STEPS]) of
 * [REPORT_WINDOW_STEP] down and right, kept wholly inside [screen].
 */
internal fun reportWindowBounds(screen: Rectangle, opener: Rectangle?, width: Int, height: Int, cascade: Int): Rectangle {
    val w = width.coerceAtMost(screen.width)
    val h = height.coerceAtMost(screen.height)
    val around = opener ?: screen
    val step = REPORT_WINDOW_STEP * Math.floorMod(cascade, REPORT_WINDOW_CASCADE_STEPS)
    val x = around.x + (around.width - w) / 2 + step
    val y = around.y + (around.height - h) / 2 + step
    return Rectangle(
        x.coerceIn(screen.x, screen.x + screen.width - w),
        y.coerceIn(screen.y, screen.y + screen.height - h),
        w, h,
    )
}
