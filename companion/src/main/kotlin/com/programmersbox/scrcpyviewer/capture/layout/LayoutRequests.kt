package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.MAX_LAYOUT_LINE
import com.programmersbox.scrcpyviewer.capture.protocol.layoutLine

/**
 * Answers the desktop's requests. Every [LayoutMessage.Dump] gets exactly one answer with its id: the screen, or why
 * not (a secure window, no active window, a screen too big to send), so a read never hangs the desktop.
 */
class LayoutRequests(private val dump: () -> String, private val send: (LayoutMessage) -> Unit) {
    fun handle(m: LayoutMessage) {
        if (m !is LayoutMessage.Dump) return
        val answer = try {
            val result = LayoutMessage.DumpResult(m.id, dump())
            if (layoutLine(result).toByteArray(Charsets.UTF_8).size > MAX_LAYOUT_LINE) LayoutMessage.DumpFailed(m.id, "too large")
            else result
        } catch (e: Exception) {
            LayoutMessage.DumpFailed(m.id, e.message ?: "couldn't read the screen")
        }
        send(answer)
    }
}
