package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelEvent.Start
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelEvent.StartFailed
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelEvent.Started
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelEvent.Stop
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelEvent.Stopped
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelPhase.Idle
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelPhase.Running
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelPhase.Starting
import com.programmersbox.scrcpyviewer.capture.tunnel.TunnelPhase.Stopping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TunnelLifecycleTest {
    @Test
    fun `the happy path goes round`() {
        assertEquals(Starting, transition(Idle, Start))
        assertEquals(Running, transition(Starting, Started))
        assertEquals(Stopping, transition(Running, Stop))
        assertEquals(Idle, transition(Stopping, Stopped))
    }

    @Test
    fun `a failed start is idle again`() {
        assertEquals(Idle, transition(Starting, StartFailed))
    }

    @Test
    fun `a running tunnel restarts for a new plan`() {
        assertEquals(Starting, transition(Running, Start))
    }

    @Test
    fun `a stop while starting waits for the start to finish, then stops`() {
        // The spike's race: a teardown during start still let establish() and hev start. Here a stop is refused while
        // starting; the owner thread runs it after the start ends.
        assertNull(transition(Starting, Stop))
        assertNull(transition(Starting, Start))
    }

    @Test
    fun `nothing else is allowed`() {
        assertNull(transition(Idle, Stop))
        assertNull(transition(Idle, Started))
        assertNull(transition(Stopping, Start))
        assertNull(transition(Running, Started))
    }
}
