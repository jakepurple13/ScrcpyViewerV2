package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the companion is doing; shown on its screen and notification and reported to the desktop. */
sealed interface CaptureState {
    /** Not watching: no VPN, no relay. */
    data object Idle : CaptureState

    /**
     * Watching [packages] for [computer] in [mode]. [counts] holds requests (or tunnel flows) seen per package. In
     * Picked mode the VPN is up only while [packages] is not empty ([wantsVpn]): with none, the desktop has not picked
     * an app yet. In All mode every app but the companion is watched, and [counts] gains any package seen.
     */
    data class Watching(
        val packages: List<String>,
        val computer: String,
        val counts: Map<String, Int>,
        val mode: CaptureMode = CaptureMode.Picked,
    ) : CaptureState

    /** The desktop's heartbeats stopped at [at]; the VPN is down until a new Start. [mode] is what was watched. */
    data class Disconnected(val at: Long, val packages: List<String>, val mode: CaptureMode = CaptureMode.Picked) : CaptureState
}

/** The state name sent in [ControlMessage.Status]. */
val CaptureState.statusName: String
    get() = when (this) {
        CaptureState.Idle -> "Idle"
        is CaptureState.Watching -> "Watching"
        is CaptureState.Disconnected -> "Disconnected"
    }

/** Applies a control message. Start (re)starts watching with fresh counts; Update keeps counts for kept packages. */
fun reduce(s: CaptureState, m: ControlMessage, now: Long): CaptureState = when (m) {
    is ControlMessage.Start -> CaptureState.Watching(m.packages, m.computerName, m.packages.associateWith { 0 }, m.mode)
    is ControlMessage.Update -> when (s) {
        is CaptureState.Watching -> s.copy(packages = m.packages, counts = m.packages.associateWith { s.counts[it] ?: 0 })
        else -> s
    }
    ControlMessage.Stop, ControlMessage.StoppedOnPhone -> CaptureState.Idle
    is ControlMessage.Hello, is ControlMessage.Heartbeat, is ControlMessage.Status -> s
}

/**
 * Whether [s] needs the VPN. In Picked mode a VPN with no allowed app would route every app, so watching no app keeps
 * it down; All mode routes every app on purpose.
 */
fun wantsVpn(s: CaptureState): Boolean =
    s is CaptureState.Watching && (s.mode == CaptureMode.All || s.packages.isNotEmpty())

/** The heartbeat watchdog expired: stop watching but remember what was watched. */
fun expire(s: CaptureState, now: Long): CaptureState = when (s) {
    is CaptureState.Watching -> CaptureState.Disconnected(now, s.packages, s.mode)
    else -> s
}

/** One more request from [pkg], if it is watched (in All mode every package is). */
fun countRequest(s: CaptureState, pkg: String): CaptureState = when {
    s is CaptureState.Watching && (pkg in s.counts || s.mode == CaptureMode.All) ->
        s.copy(counts = s.counts + (pkg to (s.counts[pkg] ?: 0) + 1))
    else -> s
}

object CaptureStateHolder {
    private val mutable = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = mutable.asStateFlow()

    internal fun update(f: (CaptureState) -> CaptureState) = mutable.update(f)
}
