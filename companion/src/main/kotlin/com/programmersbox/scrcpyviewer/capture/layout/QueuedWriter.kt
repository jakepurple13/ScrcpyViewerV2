package com.programmersbox.scrcpyviewer.capture.layout

import java.util.concurrent.LinkedBlockingQueue

/**
 * Writes lines to one client on its own thread, so no caller (the main thread delivering accessibility events, the
 * dump thread) ever waits on a desktop that stopped reading. A full queue refuses rather than waits: the desktop times
 * out the read and falls back. After a failed write it reports [onFailure] once and takes no more lines.
 */
class QueuedWriter(
    private val write: (String) -> Unit,
    private val onFailure: () -> Unit,
    capacity: Int = 32,
) {
    private val queue = LinkedBlockingQueue<String>(capacity)
    @Volatile private var stopped = false
    private val thread = Thread(::run, "layout-write").apply { isDaemon = true; start() }

    fun offer(line: String): Boolean = !stopped && queue.offer(line)

    fun close() {
        stopped = true
        thread.interrupt()
    }

    private fun run() {
        try {
            while (!stopped) write(queue.take())
        } catch (_: InterruptedException) {
            // Closed.
        } catch (_: Exception) {
            stopped = true
            queue.clear()
            onFailure()
        }
    }
}
