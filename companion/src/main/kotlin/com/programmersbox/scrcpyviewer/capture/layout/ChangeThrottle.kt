package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_CHANGE_GAP_MS

/** Lets one screen-change notice through per [gapMs]; a busy animation would otherwise send dozens a second. */
class ChangeThrottle(private val gapMs: Long = LAYOUT_CHANGE_GAP_MS, private val now: () -> Long) {
    private var last = Long.MIN_VALUE

    @Synchronized
    fun shouldSend(): Boolean {
        val t = now()
        if (last != Long.MIN_VALUE && t - last < gapMs) return false
        last = t
        return true
    }
}
