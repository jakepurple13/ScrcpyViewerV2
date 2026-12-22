package com.programmersbox.scrcpyviewer.capture.layout

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the live layout service is on, for the home screen's Live layout card. */
sealed interface LayoutStatus {
    data object Off : LayoutStatus

    /** [computer] is the name the desktop sent in its last Hello; blank before one arrives. */
    data class On(val computer: String, val offOnDisconnect: Boolean) : LayoutStatus

    /** The service is on, but its socket didn't open, so Scrcpy Vwr can't reach it. */
    data object NoSocket : LayoutStatus
}

/**
 * The card's status, owned by the service instance that set it last. Android can start a new instance before the old
 * one is told to stop (an update with the service on): the old one going away mustn't turn the card Off.
 */
object LayoutStatusHolder {
    private val mutable = MutableStateFlow<LayoutStatus>(LayoutStatus.Off)
    val status: StateFlow<LayoutStatus> = mutable.asStateFlow()
    private var owner: Any? = null

    @Synchronized
    fun set(owner: Any, s: LayoutStatus) {
        this.owner = owner
        mutable.value = s
    }

    /** Off, if [owner] made the last [set]. */
    @Synchronized
    fun clear(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        mutable.value = LayoutStatus.Off
    }
}

/** The card after the service tried to open its socket. */
fun statusAfterOpen(opened: Boolean, offOnDisconnect: Boolean): LayoutStatus =
    if (opened) LayoutStatus.On(computer = "", offOnDisconnect = offOnDisconnect) else LayoutStatus.NoSocket

/** The card's tag and line for [s]. */
fun layoutCardText(s: LayoutStatus): Pair<String, String> = when (s) {
    LayoutStatus.Off -> "Off" to "Scrcpy Vwr can read layouts faster with this on. Turn it on from Inspect in Scrcpy Vwr, or here."
    is LayoutStatus.On -> {
        val computer = s.computer.ifBlank { "your computer" }
        val tail = if (s.offOnDisconnect) " · turns off when the phone disconnects" else ""
        "On" to "Reading the screen for Scrcpy Vwr on $computer when it asks$tail"
    }
    LayoutStatus.NoSocket ->
        "Error" to "Turned on, but it couldn't open its connection. Turn it off and on again in Accessibility settings."
}
