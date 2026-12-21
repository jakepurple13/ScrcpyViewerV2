package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender

/** A control message the mirror window sent, at [atMs] on the computer's clock. */
class KeptMessage(val message: ControlMessage, val atMs: Long, val by: InputSender = InputSender.You)

/** The last [windowMs] of sent input, and never more than [MAX_MESSAGES] of it (a held key repeats fast). */
class StepRing(windowMs: Long) {
    private val lock = Any()
    private val messages = ArrayDeque<KeptMessage>()
    private var windowMs = windowMs

    fun push(m: ControlMessage, atMs: Long, by: InputSender = InputSender.You) = synchronized(lock) {
        messages.addLast(KeptMessage(m, atMs, by))
        while (messages.size > MAX_MESSAGES) messages.removeFirst()
        trim()
    }

    fun setWindow(ms: Long) = synchronized(lock) {
        windowMs = ms
        trim()
    }

    fun clear() = synchronized(lock) { messages.clear() }

    fun snapshot(): List<KeptMessage> = synchronized(lock) { messages.toList() }

    private fun trim() {
        val cut = (messages.lastOrNull() ?: return).atMs - windowMs
        while (messages.isNotEmpty() && messages.first().atMs < cut) messages.removeFirst()
    }

    companion object {
        const val MAX_MESSAGES = 10_000
    }
}
