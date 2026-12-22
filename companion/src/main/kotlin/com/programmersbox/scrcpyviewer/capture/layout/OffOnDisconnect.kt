package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_OFF_DELAY_MS

/** Where the desktop's last "turn off when this phone disconnects" choice is kept, so it outlives a reboot. */
interface FlagStore {
    var offOnDisconnect: Boolean
}

fun interface Cancel {
    fun cancel()
}

/**
 * Turns live layout off by itself [LAYOUT_OFF_DELAY_MS] after the desktop goes, when the desktop asked for that. The
 * phone decides, because an unplugged phone can't be reached over adb. A phone that restarts away from the computer
 * arms the same timer at start, so it doesn't stay on with no one asking. A client that connects in time keeps it on.
 */
class OffOnDisconnect(
    private val store: FlagStore,
    private val schedule: (delayMs: Long, action: () -> Unit) -> Cancel,
    private val isConnected: () -> Boolean = { false },
    private val turnOff: () -> Unit,
) {
    private var pending: Cancel? = null

    @Synchronized
    fun onServiceConnected() {
        if (store.offOnDisconnect) arm()
    }

    @Synchronized
    fun onHello(offOnDisconnect: Boolean) {
        store.offOnDisconnect = offOnDisconnect
    }

    @Synchronized
    fun onClientConnected() {
        pending?.cancel()
        pending = null
    }

    @Synchronized
    fun onClientGone() {
        if (store.offOnDisconnect) arm()
    }

    private fun arm() {
        if (pending != null) return
        pending = schedule(LAYOUT_OFF_DELAY_MS) {
            synchronized(this) { pending = null }
            // A client can connect between the old one's socket closing and onClientGone, with nothing yet to cancel.
            if (!isConnected()) turnOff()
        }
    }
}
