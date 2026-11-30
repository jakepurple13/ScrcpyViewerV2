package com.programmersbox.scrcpyviewer.capture

/**
 * Calls [onExpire] once when more than [timeoutMs] passes without a [beat]. It never re-arms: make a new one per
 * session. [check] is called on a timer. An [onExpire] that throws has not happened: the next [check] calls it again,
 * so a failed teardown can't leave the VPN up for good.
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
        try {
            onExpire()
        } catch (t: Throwable) {
            synchronized(this) { expired = false }
            throw t
        }
    }
}

/**
 * One timer tick: [check] (the watchdog) and then [rest], each guarded. A tick scheduled with
 * scheduleWithFixedDelay must never throw: one uncaught exception cancels every later run, which would leave the VPN
 * up on a dead proxy forever.
 */
fun runTick(check: () -> Unit, onError: (Throwable) -> Unit, rest: () -> Unit) {
    try {
        check()
    } catch (t: Throwable) {
        onError(t)
    }
    try {
        rest()
    } catch (t: Throwable) {
        onError(t)
    }
}
