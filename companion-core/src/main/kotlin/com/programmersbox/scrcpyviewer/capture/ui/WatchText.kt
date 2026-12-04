package com.programmersbox.scrcpyviewer.capture.ui

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import java.time.ZoneId

/** Button and header words only the watch shows; the rest of its copy comes from the shared text functions. */
object WatchWords {
    const val LINK = "Link a computer"
    const val OK = "OK"
    const val DONE = "Done"
    const val ALLOW = "Allow"
    const val DENY = "Deny"
    const val CAPTURE_HEADER = "NETWORK CAPTURE"
    const val STOP_WATCHING = "Stop watching"
}

/**
 * One app on the watch's Capture page: its [pkg] (unique, unlike labels: a cloned or work-profile app shares its
 * label), its name and how many requests it made.
 */
data class WatchAppRow(val pkg: String, val name: String, val count: String)

/** The watch's Capture page. [body] is null when the title says enough; [stop] null means no Stop button. */
data class WatchCaptureLines(
    val header: String,
    val title: String,
    val body: String?,
    val apps: List<WatchAppRow>,
    val stop: String?,
)

/**
 * The Capture page for [s]: the same title as the phone's status card, the watched apps with their request counts (in
 * All mode, every app seen, busiest first), and Stop watching while watching. [label] turns a package into an app name.
 */
fun watchCapture(
    s: CaptureState,
    zone: ZoneId = ZoneId.systemDefault(),
    label: (String) -> String = { it },
): WatchCaptureLines {
    val text = statusText(s, CertState.Missing, zone, label)
    return when (s) {
        is CaptureState.Watching -> {
            val extra = (s.counts.keys - s.packages.toSet()).sortedByDescending { s.counts[it] ?: 0 }
            WatchCaptureLines(
                WatchWords.CAPTURE_HEADER,
                text.title,
                text.body.takeIf { s.packages.isEmpty() && s.counts.isEmpty() },
                (s.packages + extra).map { WatchAppRow(it, label(it), (s.counts[it] ?: 0).toString()) },
                WatchWords.STOP_WATCHING,
            )
        }
        else -> WatchCaptureLines(WatchWords.CAPTURE_HEADER, text.title, text.body, emptyList(), null)
    }
}

/** How long a code lasts on screen ([com.programmersbox.scrcpyviewer.capture.remote.CodeLinker]'s lifetime). */
const val CODE_LIFETIME_MS = 120_000L

/** The part of [code]'s two minutes still left at [now], 1 when new and 0 when it ran out: the countdown ring. */
fun codeLeft(code: CodeLinkState.Showing, now: Long): Float =
    ((code.expiresAt - now).toFloat() / CODE_LIFETIME_MS).coerceIn(0f, 1f)
