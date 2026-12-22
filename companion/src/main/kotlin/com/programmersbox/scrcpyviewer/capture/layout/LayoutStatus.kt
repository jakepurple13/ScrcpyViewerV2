package com.programmersbox.scrcpyviewer.capture.layout

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the live layout service is on, for the home screen's Live layout card. */
sealed interface LayoutStatus {
    data object Off : LayoutStatus

    /** [computer] is the name the desktop sent in its last Hello; blank before one arrives. */
    data class On(val computer: String, val offOnDisconnect: Boolean) : LayoutStatus
}

object LayoutStatusHolder {
    private val mutable = MutableStateFlow<LayoutStatus>(LayoutStatus.Off)
    val status: StateFlow<LayoutStatus> = mutable.asStateFlow()

    fun set(s: LayoutStatus) {
        mutable.value = s
    }
}

/** The card's tag and line for [s]. */
fun layoutCardText(s: LayoutStatus): Pair<String, String> = when (s) {
    LayoutStatus.Off -> "Off" to "Scrcpy Vwr can read layouts faster with this on. Turn it on from Inspect in Scrcpy Vwr, or here."
    is LayoutStatus.On -> {
        val computer = s.computer.ifBlank { "your computer" }
        val tail = if (s.offOnDisconnect) " · turns off when the phone disconnects" else ""
        "On" to "Reading the screen for Scrcpy Vwr on $computer when it asks$tail"
    }
}
