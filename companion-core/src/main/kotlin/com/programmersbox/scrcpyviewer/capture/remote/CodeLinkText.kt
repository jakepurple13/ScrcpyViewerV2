package com.programmersbox.scrcpyviewer.capture.remote

/** What a Link screen shows: a [title], the code in large digits ([big]) when there is one, and lines of [body]. */
data class CodeLinkLines(val title: String, val big: String?, val body: List<String>)

/**
 * The words both companion apps show for [state] at [now] (spec 5.4); [remoteOn] is whether remote access is on, for
 * the idle screen. One place for the copy, so the phone and the watch say the same.
 */
fun codeLinkLines(state: CodeLinkState, now: Long, remoteOn: Boolean): CodeLinkLines = when (state) {
    CodeLinkState.Idle -> CodeLinkLines("Remote access", null, listOf(if (remoteOn) "On" else "Off"))
    is CodeLinkState.Showing -> {
        val left = ((state.expiresAt - now).coerceAtLeast(0) + 999) / 1000
        CodeLinkLines(
            "Link a computer",
            state.code.toString(),
            listOfNotNull(
                state.note,
                "Type this code in Scrcpy Vwr on your computer: Devices › Pair over Wi-Fi › Remote. " +
                    "It changes in ${left / 60}:${"%02d".format(left % 60)}.",
                "After you allow the computer, Android asks \"Allow debugging?\". Tap Allow there too.",
                if (state.adbReady) null
                else "Remote debugging is off on this device. The computer can link now, but it can't connect " +
                    "until this device has been plugged into a computer and set up once.",
            ),
        )
    }
    is CodeLinkState.Asking -> CodeLinkLines(
        "Allow ${state.computer} to connect?", null, listOf("Check that ${state.computer} shows ${state.matchCode}."),
    )
    is CodeLinkState.Linked -> CodeLinkLines(
        "Linked to ${state.computer}", null, listOf("${state.computer} can now reach this device from anywhere."),
    )
    is CodeLinkState.Unavailable -> CodeLinkLines("Remote access", null, listOf(state.message))
}

/**
 * Whether the screen must stay on in [state]: a screen that times out stops the activity, which ends the code while
 * someone types it on the computer, or the prompt while the owner reads it.
 */
fun keepsScreenOn(state: CodeLinkState): Boolean = state is CodeLinkState.Showing || state is CodeLinkState.Asking
