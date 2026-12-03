package com.programmersbox.scrcpyviewer.capture.tunnel

/** Where the full tunnel is in its life. Only one thread (the tunnel's owner) moves it. */
enum class TunnelPhase { Idle, Starting, Running, Stopping }

enum class TunnelEvent { Start, Started, StartFailed, Stop, Stopped }

/**
 * The next phase, or null when [event] is not allowed in [phase]. A Start while Running restarts with a new plan (a
 * new tun fd needs a new hev). Start and Stop while Starting are refused: the spike showed a teardown racing a start
 * still let establish() and hev start, so the owner thread finishes a start before it runs anything else.
 */
fun transition(phase: TunnelPhase, event: TunnelEvent): TunnelPhase? = when (phase to event) {
    TunnelPhase.Idle to TunnelEvent.Start -> TunnelPhase.Starting
    TunnelPhase.Running to TunnelEvent.Start -> TunnelPhase.Starting
    TunnelPhase.Starting to TunnelEvent.Started -> TunnelPhase.Running
    TunnelPhase.Starting to TunnelEvent.StartFailed -> TunnelPhase.Idle
    TunnelPhase.Running to TunnelEvent.Stop -> TunnelPhase.Stopping
    TunnelPhase.Stopping to TunnelEvent.Stopped -> TunnelPhase.Idle
    else -> null
}
