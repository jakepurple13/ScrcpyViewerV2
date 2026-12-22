package com.programmersbox.scrcpyviewer.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.LongPress
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.Point
import com.programmersbox.scrcpyviewer.actions.macros.StepTarget
import com.programmersbox.scrcpyviewer.actions.macros.Swipe
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitForText
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot

private const val ACTION_DOWN = 0
private const val ACTION_UP = 1
private const val ACTION_MOVE = 2
private const val LONG_PRESS_MS = 500L

/** How far, as a share of the frame's shorter side, a finger may move and still be a tap. */
private const val SLOP = 0.02

/** When a step started ([atMs], its first message) and who sent that message. */
data class StepInfo(val atMs: Long, val by: InputSender)

/** A finished layout read: [generation] is the screen generation when the read started; [display] the display in px. */
data class Snapshot(val tree: ScreenTree, val generation: Long, val display: IntSize)

/**
 * Turns what a mirror window sends into macro steps: taps, long presses, swipes, keys and text. A tap or long press
 * gets its element only from a read of the screen it was made on (the generation then equals the read's); otherwise
 * it's kept by position. Only a gesture's first finger is recorded.
 */
class StepRecorder {
    private val _steps = MutableStateFlow<List<MacroStep>>(emptyList())
    val steps: StateFlow<List<MacroStep>> = _steps.asStateFlow()

    private val _info = mutableListOf<StepInfo>()

    /** One per step, in order: when it started and who sent it. */
    val info: List<StepInfo> get() = _info.toList()

    /** The sender of the message being handled. */
    private var by: InputSender = InputSender.You

    private class Gesture(
        val by: InputSender,
        val pointer: Long, val downAt: Long, val down: Point, val downPx: Pair<Int, Int>, val frame: IntSize,
        val target: StepTarget?, var last: Point, var lastPx: Pair<Int, Int>,
    )

    private var gesture: Gesture? = null

    /** When the previous step ended, for the next one's delay; null before the first. */
    private var lastEnd: Long? = null

    fun onSent(msg: ControlMessage, at: Long, generation: Long, latest: Snapshot?, by: InputSender = InputSender.You) {
        this.by = by
        when (msg) {
            is ControlMessage.InjectTouch -> touch(msg, at, generation, latest)
            is ControlMessage.InjectKeycode -> if (msg.action == ACTION_DOWN && msg.repeat == 0) keyDown(msg, at)
            is ControlMessage.BackOrScreenOn -> if (msg.action == ACTION_DOWN) add(Key(BACK, delay(at)), at)
            is ControlMessage.InjectText -> type(msg.text, at)
            else -> Unit
        }
    }

    /**
     * The window's default key mode sends letters and space as key presses (shift in the metastate) and the rest as
     * text: typed letters become text here too, so "Hi" is one Type step that keeps its capitals and that "Leave
     * typed text out" strips. Modifier keys alone are dropped; shortcuts (Ctrl, Alt, Meta held) stay key steps.
     */
    private fun keyDown(msg: ControlMessage.InjectKeycode, at: Long) {
        if (msg.keycode in MODIFIER_KEYS) return
        val shortcut = msg.metastate and (META_CTRL_ON or META_ALT_ON or META_META_ON) != 0
        val char = when (msg.keycode) {
            in KEYCODE_A..KEYCODE_Z -> 'a' + (msg.keycode - KEYCODE_A)
            KEYCODE_SPACE -> ' '
            else -> null
        }
        if (char != null && !shortcut) {
            val upper = (msg.metastate and META_SHIFT_ON != 0) != (msg.metastate and META_CAPS_LOCK_ON != 0)
            type((if (upper) char.uppercaseChar() else char).toString(), at)
        } else {
            add(Key(msg.keycode, delay(at)), at)
        }
    }

    private fun type(text: String, at: Long) {
        val prev = _steps.value.lastOrNull()
        if (prev is Type && prev.text != null) {
            _steps.value = _steps.value.dropLast(1) + prev.copy(text = prev.text + text)
            lastEnd = at
        } else {
            add(Type(text, delay(at)), at)
        }
    }

    fun addWait(text: String, timeoutMs: Long = 10_000) {
        _steps.value += WaitForText(text, timeoutMs)
        _info += StepInfo(lastEnd ?: 0, InputSender.You)
    }

    fun undo() {
        _steps.value = _steps.value.dropLast(1)
        if (_info.isNotEmpty()) _info.removeAt(_info.lastIndex)
    }

    /** Ends a gesture still held (the recording stopped mid-press) and returns the steps. */
    fun finish(at: Long): List<MacroStep> {
        gesture?.let { end(it, at) }
        gesture = null
        return _steps.value
    }

    private fun touch(msg: ControlMessage.InjectTouch, at: Long, generation: Long, latest: Snapshot?) {
        val p = msg.position
        if (p.screenWidth <= 0 || p.screenHeight <= 0) return
        val point = Point(p.x.toFloat() / p.screenWidth, p.y.toFloat() / p.screenHeight)
        val g = gesture
        when (msg.action) {
            ACTION_DOWN -> if (g == null || g.pointer == msg.pointerId) {
                // The same finger down again: its UP was lost (the sent buffer drops the oldest when flooded).
                g?.let { end(it, at) }
                val fresh = latest?.takeIf { it.generation == generation }
                gesture = Gesture(
                    by, msg.pointerId, at, point, p.x to p.y, IntSize(p.screenWidth, p.screenHeight),
                    fresh?.let { targetAt(it, point) }, point, p.x to p.y,
                )
            }
            ACTION_MOVE -> if (g != null && g.pointer == msg.pointerId) {
                g.last = point
                g.lastPx = p.x to p.y
            }
            ACTION_UP -> if (g != null && g.pointer == msg.pointerId) {
                g.last = point
                g.lastPx = p.x to p.y
                end(g, at)
                gesture = null
            }
        }
    }

    private fun end(g: Gesture, at: Long) {
        val held = at - g.downAt
        val moved = hypot((g.lastPx.first - g.downPx.first).toDouble(), (g.lastPx.second - g.downPx.second).toDouble())
        val delay = delay(g.downAt)
        val step = when {
            moved > SLOP * minOf(g.frame.width, g.frame.height) -> Swipe(g.down, g.last, held, delay)
            held > LONG_PRESS_MS -> LongPress(g.down, g.target, held, delay)
            else -> Tap(g.down, g.target, delay)
        }
        add(step, at, g.downAt, g.by)
    }

    private fun delay(start: Long): Long = lastEnd?.let { (start - it).coerceAtLeast(0) } ?: 0

    private fun add(step: MacroStep, end: Long, start: Long = end, sender: InputSender = by) {
        _steps.value += step
        _info += StepInfo(start, sender)
        lastEnd = end
    }

    /**
     * What to find the tap by: under [point], from the deepest node up to the clickable one it belongs to, the first
     * with words (text or description), since a row's container often has no id or words of its own and a bare id
     * may be shared by every row. With no words anywhere, the clickable node itself (its id, or only its class).
     */
    private fun targetAt(snap: Snapshot, point: Point): StepTarget? {
        val x = (point.x * snap.display.width).toInt()
        val y = (point.y * snap.display.height).toInt()
        val path = pathAt(snap.tree.roots, x, y).ifEmpty { return null }
        val clickable = path.indexOfLast { it.clickable || it.longClickable }.takeIf { it >= 0 } ?: path.lastIndex
        val span = path.subList(clickable, path.size).asReversed()
        val node = span.firstOrNull { !it.text.isNullOrEmpty() || !it.desc.isNullOrEmpty() } ?: path[clickable]
        return StepTarget(
            resourceId = node.resourceId?.takeIf { it.isNotEmpty() },
            desc = node.desc?.takeIf { it.isNotEmpty() },
            text = node.text?.takeIf { it.isNotEmpty() },
            cls = node.cls.takeIf { it.isNotEmpty() },
        )
    }

    /** The nodes from a root down to the deepest one containing ([x], [y]); the topmost sibling wins, as drawn. */
    private fun pathAt(level: List<ScreenNode>, x: Int, y: Int): List<ScreenNode> {
        val hit = level.lastOrNull { it.bounds.contains(x, y) } ?: return emptyList()
        return listOf(hit) + pathAt(hit.children, x, y)
    }

    private companion object {
        const val BACK = 4
        const val KEYCODE_A = 29
        const val KEYCODE_Z = 54
        const val KEYCODE_SPACE = 62
        const val META_SHIFT_ON = 0x1
        const val META_ALT_ON = 0x2
        const val META_CTRL_ON = 0x1000
        const val META_META_ON = 0x10000
        const val META_CAPS_LOCK_ON = 0x100000

        /** Alt, Shift, Ctrl, Caps Lock and Meta, left and right. */
        val MODIFIER_KEYS = setOf(57, 58, 59, 60, 113, 114, 115, 117, 118)
    }
}
