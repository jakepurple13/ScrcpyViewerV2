package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage

/**
 * The seq of the last Start applied in this desktop run, echoed in every Status. A new run's [ControlMessage.Hello]
 * forgets it: until that run's first Start is applied, a Status carries no seq, so a count change from the old run's
 * window never confirms the new run's Starts.
 */
internal class AppliedSeq {
    @Volatile
    var value: Long? = null
        private set

    /** Notes [m]: a Hello starts a new run; [applied] records a Start once its result is in the state. */
    fun onMessage(m: ControlMessage) {
        if (m is ControlMessage.Hello) value = null
    }

    fun applied(start: ControlMessage.Start) {
        value = start.seq
    }
}
