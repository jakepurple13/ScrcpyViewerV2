package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One open trace window: [key]'s trace. [cascade] counts up with each window opened, so a new window never lands on
 * an open one's offset.
 */
data class OpenTrace(val key: TraceKey, val cascade: Int)

/**
 * The open trace windows (hosted in `Main.kt`, one per trace). Each window holds its own handle on [sessions], so a
 * window and the Traces panel on one trace share one processor. Opening a trace already open asks its window to come
 * forward ([focusRequests]) instead.
 */
class TraceWindows(val sessions: TraceSessions) {
    private val lock = Any()

    // The next window's cascade step.
    private var nextCascade = 0

    private val _open = MutableStateFlow<List<OpenTrace>>(emptyList())
    val open: StateFlow<List<OpenTrace>> = _open.asStateFlow()

    private val _focusRequests = MutableSharedFlow<TraceKey>(extraBufferCapacity = 16)

    /** A trace asked to open again: its window comes forward and flashes. */
    val focusRequests: SharedFlow<TraceKey> = _focusRequests.asSharedFlow()

    // Keys whose window is fading out: opening one again gives it a new window rather than a focus request.
    private val closing = HashSet<TraceKey>()

    /**
     * Opens [key] in its own window, or brings its window forward when it is already open. A window still closing
     * ([closing]) is replaced by a new one (a new [OpenTrace], so its host composes a fresh window).
     */
    fun open(key: TraceKey) {
        val k = key.normalized()
        val already = synchronized(lock) {
            val shown = _open.value.firstOrNull { it.key == k }
            when {
                shown == null -> {
                    _open.value = _open.value + OpenTrace(k, nextCascade++)
                    false
                }
                k in closing -> {
                    closing -= k
                    _open.value = _open.value.map { if (it === shown) OpenTrace(k, nextCascade++) else it }
                    false
                }
                else -> true
            }
        }
        if (already) _focusRequests.tryEmit(k)
    }

    /** [key]'s window started to close (its fade-out): an open meanwhile makes a new window. */
    fun closing(key: TraceKey) {
        val k = key.normalized()
        synchronized(lock) { if (_open.value.any { it.key == k }) closing += k }
    }

    /** [window] finished closing: it leaves the list, unless a new window for its trace has replaced it. */
    fun closed(window: OpenTrace) {
        synchronized(lock) {
            if (_open.value.none { it == window }) return
            _open.value = _open.value.filterNot { it == window }
            closing -= window.key
        }
    }

    /** [key]'s trace was deleted (or its window is gone): it leaves the list, and the window with it, at once. */
    fun close(key: TraceKey) {
        val k = key.normalized()
        synchronized(lock) {
            _open.value = _open.value.filterNot { it.key == k }
            closing -= k
        }
    }
}

/** Keyed as [TraceSessions] keys it: a file by its absolute, normalized path. */
private fun TraceKey.normalized(): TraceKey = when (this) {
    is TraceKey.File -> TraceKey.File(path.toAbsolutePath().normalize())
    is TraceKey.InReport -> this
}
