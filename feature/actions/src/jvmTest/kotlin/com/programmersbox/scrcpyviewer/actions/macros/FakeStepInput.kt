package com.programmersbox.scrcpyviewer.actions.macros

import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.delay

/** Records each call as text ("tap 0.50,0.82", "type hello", "key 4", "settle"). */
class FakeStepInput(
    override val viaSession: Boolean = true,
    private val canTypeAll: Boolean = true,
    /** The action call (0-based, settle not counted) that throws [InputClosedException]. */
    private val closeAfter: Int? = null,
) : StepInput {
    val calls = mutableListOf<String>()
    private var actions = 0

    private fun act(call: String) {
        if (closeAfter != null && actions++ >= closeAfter) throw InputClosedException()
        calls += call
    }

    private fun Point.f() = "%.2f,%.2f".format(x, y)

    override fun canType(text: String): Boolean = canTypeAll || text.all { it in ' '..'~' }
    override suspend fun tap(at: Point) = act("tap ${at.f()}")
    override suspend fun longPress(at: Point, ms: Long) = act("long ${at.f()} $ms")
    override suspend fun swipe(from: Point, to: Point, ms: Long) = act("swipe ${from.f()} ${to.f()} $ms")
    override suspend fun key(keycode: Int) = act("key $keycode")
    override suspend fun type(text: String) = act("type $text")
    override suspend fun settle() {
        calls += "settle"
    }
}

/** Answers reads from [queue] (a tree or a [TreeReadException]), repeating the last; each read takes 1 s. */
class FakeTree(vararg answers: Any) : TreeSource {
    private val queue = ArrayDeque(answers.toList())
    var reads = 0

    override suspend fun read(serial: String): ScreenTree {
        reads++
        delay(1000)
        val next = if (queue.size > 1) queue.removeFirst() else queue.first()
        return when (next) {
            is ScreenTree -> next
            is TreeReadException -> throw next
            else -> error("not a tree: $next")
        }
    }
}
