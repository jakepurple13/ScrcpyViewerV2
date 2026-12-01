package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppliedSeqTest {
    private fun start(seq: Long?) = ControlMessage.Start(listOf("com.android.chrome"), "Mac", mode = CaptureMode.Picked, seq = seq)

    @Test fun echoesTheLastAppliedStart() {
        val applied = AppliedSeq()
        assertNull(applied.value)
        applied.applied(start(12))
        assertEquals(12, applied.value)
        applied.onMessage(ControlMessage.Heartbeat(1))
        assertEquals(12, applied.value)
    }

    @Test fun aNewRunsHelloForgetsTheOldRunsSeq() {
        val applied = AppliedSeq()
        applied.applied(start(12))
        // The desktop reconnected within the watchdog: the phone still watches under run 1's Start.
        applied.onMessage(ControlMessage.Hello("1.0"))
        assertNull(applied.value, "a Status before run 2's first Start carries no seq")
        applied.applied(start(1_700_000_000_001))
        assertEquals(1_700_000_000_001, applied.value)
    }
}
