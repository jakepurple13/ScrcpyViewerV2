package com.programmersbox.scrcpyviewer.capture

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
     * Watching [packages] for [computer]. [counts] holds requests seen per package. The VPN is up only while
     * [packages] is not empty ([wantsVpn]): with none, the desktop has not picked an app yet.
     */
    data class Watching(val packages: List<String>, val computer: String, val counts: Map<String, Int>) : CaptureState

    /** The desktop's heartbeats stopped at [at]; the VPN is down until a new Start. */
    data class Disconnected(val at: Long, val packages: List<String>) : CaptureState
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
    is ControlMessage.Start -> CaptureState.Watching(m.packages, m.computerName, m.packages.associateWith { 0 })
    is ControlMessage.Update -> when (s) {
        is CaptureState.Watching -> s.copy(packages = m.packages, counts = m.packages.associateWith { s.counts[it] ?: 0 })
        else -> s
    }
    ControlMessage.Stop, ControlMessage.StoppedOnPhone -> CaptureState.Idle
    is ControlMessage.Hello, is ControlMessage.Heartbeat, is ControlMessage.Status -> s
}

/** Whether [s] needs the VPN. A VPN with no allowed app would route every app, so watching no app keeps it down. */
fun wantsVpn(s: CaptureState): Boolean = s is CaptureState.Watching && s.packages.isNotEmpty()

/** The heartbeat watchdog expired: stop watching but remember what was watched. */
fun expire(s: CaptureState, now: Long): CaptureState = when (s) {
    is CaptureState.Watching -> CaptureState.Disconnected(now, s.packages)
    else -> s
}

/** One more request from [pkg], if it is watched. */
fun countRequest(s: CaptureState, pkg: String): CaptureState = when {
    s is CaptureState.Watching && pkg in s.counts -> s.copy(counts = s.counts + (pkg to s.counts.getValue(pkg) + 1))
    else -> s
}

object CaptureStateHolder {
    private val mutable = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = mutable.asStateFlow()

    internal fun update(f: (CaptureState) -> CaptureState) = mutable.update(f)
}
