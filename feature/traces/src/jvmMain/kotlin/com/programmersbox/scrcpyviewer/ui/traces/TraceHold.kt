package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.trace.normalized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/**
 * One view's hold on one trace in [sessions] (spec "Loaded-trace lifetime", pick B): the Traces panel, a trace window
 * and the bug report each keep one. Holding another trace releases the current one first, so its processor can stop
 * before the next loads. [resolve] gives a key's file on disk; it is called only when no session exists yet, and
 * again by a retry, so it should outlive the view (`TraceLibrary.resolve`).
 */
class TraceHold(private val sessions: TraceSessions, private val resolve: suspend (TraceKey) -> Path) {
    private val lock = Any()

    private val _key = MutableStateFlow<TraceKey?>(null)

    /** The held trace (normalized as [TraceSessions] keys it), or null. */
    val key: StateFlow<TraceKey?> = _key.asStateFlow()

    private val _handle = MutableStateFlow<TraceHandle?>(null)

    /** The hold's handle on [key]'s trace, or null when nothing is held. A [retry] replaces it. */
    val handle: StateFlow<TraceHandle?> = _handle.asStateFlow()

    /** Holds [key]'s trace. The same trace already held: nothing changes. Else the current one is released first. */
    fun hold(key: TraceKey) {
        val k = key.normalized()
        synchronized(lock) {
            if (_key.value == k && _handle.value != null) return
            releaseHeld()
            _key.value = k
            _handle.value = acquire(k)
        }
    }

    /** Lets go of the held trace; [key] and [handle] become null. Safe to call twice. */
    fun release() {
        synchronized(lock) { releaseHeld() }
    }

    /**
     * The load failed: loads the same trace again, in the shared session, so every view showing it loads too. A new
     * handle (the view's own state starts over) comes before the old one is released, so the session stays.
     */
    fun retry() {
        val k = synchronized(lock) {
            val k = _key.value ?: return
            val old = _handle.value
            _handle.value = acquire(k)
            old?.release()
            k
        }
        sessions.retry(k)
    }

    /**
     * Reads the trace whose session [stuck] is again, for every holder, when it is still that trace's session (a SQL
     * query that wouldn't stop). That trace may no longer be the held one: the view moved on while its probe waited.
     */
    fun reload(stuck: TraceQueries) = sessions.reload(stuck)

    private fun releaseHeld() {
        val old = _handle.value
        _handle.value = null
        _key.value = null
        old?.release()
    }

    private fun acquire(k: TraceKey): TraceHandle = sessions.acquire(k) { resolve(k) }
}
