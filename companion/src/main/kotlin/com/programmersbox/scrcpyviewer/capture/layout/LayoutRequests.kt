package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.MAX_LAYOUT_LINE
import com.programmersbox.scrcpyviewer.capture.protocol.layoutLine

/**
 * Answers the desktop's requests. Every [LayoutMessage.Dump] gets exactly one answer with its id: the screen, or why
 * not (a secure window, no active window, a screen too big to send), so a read never hangs the desktop.
 */
class LayoutRequests(private val dump: () -> String, private val send: (line: String) -> Unit) {
    fun handle(m: LayoutMessage) {
        if (m !is LayoutMessage.Dump) return
        // Encoded once: a big screen is megabytes per copy. Errors are caught too, because one that escaped the dump
        // thread would kill the whole companion, network capture included.
        val line = try {
            layoutLine(LayoutMessage.DumpResult(m.id, dump())).takeIf { it.utf8Size() <= MAX_LAYOUT_LINE }
                ?: layoutLine(LayoutMessage.DumpFailed(m.id, "too large"))
        } catch (_: OutOfMemoryError) {
            layoutLine(LayoutMessage.DumpFailed(m.id, "too large"))
        } catch (e: Throwable) {
            layoutLine(LayoutMessage.DumpFailed(m.id, (e as? Exception)?.message ?: "couldn't read the screen"))
        }
        send(line)
    }
}

/** The UTF-8 length without making a copy. */
private fun String.utf8Size(): Int {
    var n = 0
    var i = 0
    while (i < length) {
        val c = this[i]
        n += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate() -> { i++; 4 }
            else -> 3
        }
        i++
    }
    return n
}
