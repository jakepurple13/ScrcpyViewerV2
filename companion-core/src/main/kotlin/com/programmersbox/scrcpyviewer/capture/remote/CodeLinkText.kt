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
        CodeLinkLines(
            "Link a computer",
            state.code.toString(),
            listOfNotNull(
                state.note,
                "On the computer, open Scrcpy Vwr › Devices › Pair over Wi-Fi › Remote and type:",
                "New code in ${countdown(state, now)} · you'll be asked to allow the computer",
                if (state.adbReady) null
                else "Remote debugging is off on this device. The computer can link now, but it can't connect " +
                    "until this device has been plugged into a computer and set up once.",
                "After you allow the computer, Android asks \"Allow debugging?\". Tap Allow there too.",
            ),
        )
    }
    is CodeLinkState.Asking -> CodeLinkLines(
        "Allow ${state.computer} to connect?", null, listOf("Check that ${state.computer} shows ${state.matchCode}."),
    )
    is CodeLinkState.Linked -> CodeLinkLines(
        "Linked to ${state.computer}", null, listOf(
            "${state.computer} can now reach this device from anywhere.",
            "Android will ask \"Allow debugging?\": tap Allow.",
        ),
    )
    is CodeLinkState.Unavailable -> CodeLinkLines("Remote access", null, listOf(state.message))
}

private fun countdown(state: CodeLinkState.Showing, now: Long): String {
    val left = ((state.expiresAt - now).coerceAtLeast(0) + 999) / 1000
    return "${left / 60}:${"%02d".format(left % 60)}"
}

/** The watch's one line under the code: "Type it in Scrcpy Vwr · 1:42". */
fun watchCodeLine(state: CodeLinkState.Showing, now: Long): String = "Type it in Scrcpy Vwr · ${countdown(state, now)}"

/**
 * Whether the screen must stay on in [state]: a screen that times out stops the activity, which ends the code while
 * someone types it on the computer, or the prompt while the owner reads it.
 */
fun keepsScreenOn(state: CodeLinkState): Boolean = state is CodeLinkState.Showing || state is CodeLinkState.Asking
