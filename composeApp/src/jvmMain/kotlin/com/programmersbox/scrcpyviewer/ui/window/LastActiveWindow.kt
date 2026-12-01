package com.programmersbox.scrcpyviewer.ui.window

import dev.nucleusframework.application.NucleusWindow
import java.awt.Rectangle
import kotlin.math.roundToInt

/**
 * The app window (any [AppWindow]) that last had focus, so a window opened from it (a bug report) can open on its
 * screen. Cleared when that window closes.
 */
object LastActiveWindow {
    @Volatile private var window: NucleusWindow? = null

    fun focused(window: NucleusWindow) {
        this.window = window
    }

    fun closed(window: NucleusWindow) {
        if (this.window === window) this.window = null
    }

    /** Its bounds on screen in window units, or null when no app window has had focus. */
    fun bounds(): Rectangle? = window?.screenRect()
}

/** This window's bounds on screen in window units (points on macOS), rounded; null when Nucleus cannot say. */
fun NucleusWindow.screenRect(): Rectangle? =
    boundsOnScreen()?.let { Rectangle(it.x.roundToInt(), it.y.roundToInt(), it.width.roundToInt(), it.height.roundToInt()) }
