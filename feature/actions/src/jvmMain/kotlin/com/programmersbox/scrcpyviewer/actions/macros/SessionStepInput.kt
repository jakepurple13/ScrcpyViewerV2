package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val ACTION_DOWN = 0
private const val ACTION_UP = 1
private const val ACTION_MOVE = 2
private const val KEY_ACTION_DOWN = 0
private const val KEY_ACTION_UP = 1
private const val MOVE_EVERY_MS = 16L
private const val TEXT_CHUNK = 100
private const val SETTLE_SAMPLE_MS = 100L

/**
 * Steps through a mirror session, as the window's own input goes: exact timing, and any text. [frameSize] is the
 * session's frame, which touches are placed in. [signature] fingerprints what the latest frame shows (null for no
 * frame), for [settle]: scrcpy re-sends a still screen, so new frames alone don't mean the screen changed.
 */
class SessionStepInput(
    private val send: (ControlMessage) -> Boolean,
    private val frameSize: () -> IntSize?,
    private val signature: () -> Long?,
) : StepInput {
    override val viaSession: Boolean = true

    override fun canType(text: String): Boolean = true

    override suspend fun tap(at: Point) {
        val p = position(at)
        touch(ACTION_DOWN, p)
        touch(ACTION_UP, p)
    }

    override suspend fun longPress(at: Point, ms: Long) {
        val p = position(at)
        lifting(p) {
            touch(ACTION_DOWN, p)
            delay(ms)
        }
    }

    override suspend fun swipe(from: Point, to: Point, ms: Long) {
        val start = position(from)
        var last = start
        lifting({ last }) {
            touch(ACTION_DOWN, start)
            val moves = (ms / MOVE_EVERY_MS).coerceAtLeast(1)
            for (i in 1..moves) {
                delay(MOVE_EVERY_MS)
                val f = i.toFloat() / moves
                last = position(Point(from.x + (to.x - from.x) * f, from.y + (to.y - from.y) * f))
                touch(ACTION_MOVE, last)
            }
        }
    }

    override suspend fun key(keycode: Int) {
        sendOrClose(ControlMessage.InjectKeycode(KEY_ACTION_DOWN, keycode, 0, 0))
        sendOrClose(ControlMessage.InjectKeycode(KEY_ACTION_UP, keycode, 0, 0))
    }

    override suspend fun type(text: String) {
        var start = 0
        while (start < text.length) {
            var end = minOf(start + TEXT_CHUNK, text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
            sendOrClose(ControlMessage.InjectText(text.substring(start, end)))
            start = end
        }
    }

    override suspend fun settle() {
        withTimeoutOrNull(SETTLE_MAX_MS) {
            var last = signature()
            var quietSince = 0L
            while (quietSince < SETTLE_QUIET_MS) {
                delay(SETTLE_SAMPLE_MS)
                val now = signature()
                quietSince = if (now == last) quietSince + SETTLE_SAMPLE_MS else 0L
                last = now
            }
        }
    }

    /** Runs [block], then lifts the finger at [at], even when cancelled, so the phone isn't left holding a touch. */
    private suspend fun lifting(at: Position, block: suspend () -> Unit) = lifting({ at }, block)

    private suspend fun lifting(at: () -> Position, block: suspend () -> Unit) {
        try {
            block()
        } finally {
            withContext(NonCancellable) { touch(ACTION_UP, at()) }
        }
    }

    private fun touch(action: Int, at: Position) =
        sendOrClose(ControlMessage.InjectTouch(action, ControlMessage.POINTER_ID_VIRTUAL_FINGER, at, if (action == ACTION_UP) 0f else 1f, 0, 0))

    private fun sendOrClose(msg: ControlMessage) {
        if (!send(msg)) throw InputClosedException()
    }

    private fun position(p: Point): Position {
        val size = frameSize()?.takeIf { it.width > 0 && it.height > 0 } ?: throw InputClosedException()
        return Position((p.x * size.width).roundToInt(), (p.y * size.height).roundToInt(), size.width, size.height)
    }
}
