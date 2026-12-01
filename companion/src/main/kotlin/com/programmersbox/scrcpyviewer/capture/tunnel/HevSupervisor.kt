package com.programmersbox.scrcpyviewer.capture.tunnel

/** What [HevSupervisor] needs from hev; [HevTunnel] in the app, a fake in tests. */
interface HevControl {
    fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String)
    fun stop()
    val running: Boolean
}

/**
 * Starts hev and keeps it alive. A start counts only if hev is still running [settleMs] later (a stale stop bit can
 * end it at once), with one retry. [ensureRunning] is the periodic health check: a hev that died later is restarted
 * once on the same fd; false means it will not come back and the VPN must go down (apps would have no network).
 * Call only from the tunnel's owner thread. A [HevHungException] from hev (see [BoundedHev]) is never retried or
 * swallowed: it goes to the caller at once.
 */
class HevSupervisor(
    private val hev: HevControl,
    private val settleMs: Long,
    private val sleep: (Long) -> Unit,
    private val log: (String) -> Unit,
) {
    val running: Boolean get() = hev.running

    fun start(fd: Int, port: Int, password: String): Boolean = startOnce(fd, port, password, 1) ||
        startOnce(fd, port, password, 2)

    /** Stops hev and waits for it to end. */
    fun stop() = hev.stop()

    fun ensureRunning(fd: Int, port: Int, password: String): Boolean {
        if (hev.running) return true
        log("hev is not running; restarting it once")
        return startOnce(fd, port, password, 1)
    }

    private fun startOnce(fd: Int, port: Int, password: String, attempt: Int): Boolean {
        try {
            hev.start(fd, port, TUN_MTU, password)
            sleep(settleMs)
            if (hev.running) return true
            log("hev ended right after start (attempt $attempt)")
        } catch (e: IllegalStateException) {
            log("hev start failed (attempt $attempt): ${e.message}")
        }
        // Reaps an ended worker so the next start is accepted. A hang here is part of the start, and reported as one.
        try {
            hev.stop()
        } catch (_: HevHungException) {
            throw HevHungException("start")
        }
        return false
    }
}
