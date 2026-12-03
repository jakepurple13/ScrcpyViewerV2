package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.DeviceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteServiceLogicTest {
    @Test fun restartDecision() {
        assertTrue(restartDecision(null, enabled = true), "restarted by Android after a kill, remote access on")
        assertFalse(restartDecision(null, enabled = false))
        assertFalse(restartDecision(ACTION_STOP, enabled = true))
        assertTrue(restartDecision(ACTION_START, enabled = false), "adb starts it for setup")
    }

    @Test fun deviceKind() {
        assertEquals(DeviceKind.Watch, deviceKind(isWatch = true, smallestWidthDp = 200))
        assertEquals(DeviceKind.Tablet, deviceKind(isWatch = false, smallestWidthDp = 600))
        assertEquals(DeviceKind.Phone, deviceKind(isWatch = false, smallestWidthDp = 599))
    }

    @Test fun refusedForegroundStopsInsteadOfCrashing() {
        // Android 12+ may refuse startForeground when it restarts a sticky service after a kill
        // (ForegroundServiceStartNotAllowedException, an IllegalStateException).
        assertFalse(tryForeground { throw IllegalStateException("startForeground() not allowed") })
        assertTrue(tryForeground { })
    }
}
