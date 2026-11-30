package com.programmersbox.scrcpyviewer.capture

/**
 * Calls [onExpire] once when more than [timeoutMs] passes without a [beat]. It never re-arms: make a new one per
 * session. [check] is called on a timer.
 */
class Watchdog(private val timeoutMs: Long, private val now: () -> Long, private val onExpire: () -> Unit) {
    private var last = now()
    private var expired = false

    @Synchronized
    fun beat() {
        last = now()
    }

    fun check() {
        synchronized(this) {
            if (expired || now() - last <= timeoutMs) return
            expired = true
        }
        onExpire()
    }
}
