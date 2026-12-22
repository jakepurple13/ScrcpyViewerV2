package com.programmersbox.scrcpyviewer.inspect.live

/** Live layout on one phone. */
sealed interface LiveState {
    data object Off : LiveState

    data object TurningOn : LiveState

    /** Reading live; [lastReadMs] is the last read's round trip, [reads] how many this connection answered. */
    data class On(val lastReadMs: Long?, val reads: Int) : LiveState

    /** Turned on over adb, but the phone didn't start the service (a device policy, an OEM restriction). */
    data object Blocked : LiveState

    data object NoCompanion : LiveState

    /** The phone's companion is older than the one this app bundles and has no live layout. */
    data object Outdated : LiveState
}
