package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.ui.CertState
import com.programmersbox.scrcpyviewer.capture.ui.statusText
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.effective
import com.programmersbox.scrcpyviewer.remote.relayOf
import com.programmersbox.scrcpyviewer.remote.toUrls
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class RemoteAction { TurnOn, Cancel, TurnOff, EndSession }

/** The words on the button for this action; the watch has less room for "End session now". */
fun RemoteAction.label(watch: Boolean = false): String = when (this) {
    RemoteAction.TurnOn -> "Turn on"
    RemoteAction.Cancel -> "Cancel"
    RemoteAction.TurnOff -> "Turn off"
    RemoteAction.EndSession -> if (watch) "End session" else "End session now"
}

/** What the status card shows. [toggleOn] is the switch position; [primary] null means no button (and no switch). */
data class RemoteCard(val title: String, val body: String, val session: String?, val primary: RemoteAction?, val toggleOn: Boolean)

/** Card for the phone and tablet; [kind] is "phone", "tablet" or "watch" (from deviceKind). */
fun remoteCard(view: RemoteView, kind: String, now: Long): RemoteCard {
    if (!view.available) return RemoteCard("Remote access isn't available", REMOTE_UNAVAILABLE, null, null, false)
    return when (val st = view.state) {
        RemoteState.Off -> RemoteCard(
            "Off",
            "Turn on to reach this $kind from anywhere." +
                if (view.adbReady) " Remote debugging stays on until this $kind restarts." else "",
            null, RemoteAction.TurnOn, false,
        )
        RemoteState.Starting -> RemoteCard("Turning on…", "Starting the secure link.", null, RemoteAction.Cancel, true)
        is RemoteState.Online -> RemoteCard(
            "Online",
            if (view.adbReady) "Your computer can connect over Wi-Fi or mobile data."
            else "Remote debugging is off on this $kind. Plug it into Scrcpy Vwr once and choose Set up remote access.",
            null, RemoteAction.TurnOff, true,
        )
        is RemoteState.InSession -> RemoteCard(
            "${st.computer.name} is connected",
            "It can see and control this $kind.",
            listOfNotNull(view.network, duration(now - st.since)).joinToString(" · "),
            RemoteAction.EndSession, true,
        )
    }
}

/** Shorter copy for the watch, one primary button. */
fun watchCard(view: RemoteView, now: Long): RemoteCard {
    if (!view.available) return RemoteCard("Remote access isn't available", REMOTE_UNAVAILABLE, null, null, false)
    return when (val st = view.state) {
        RemoteState.Off -> RemoteCard(
            "Remote access off",
            "Reach this watch from your computer, anywhere." +
                if (view.adbReady) " Remote debugging stays on until this watch restarts." else "",
            null, RemoteAction.TurnOn, false,
        )
        RemoteState.Starting -> RemoteCard("Turning on…", "", null, RemoteAction.Cancel, true)
        is RemoteState.Online -> RemoteCard(
            "Online",
            "Over Wi-Fi or LTE. " + when (val n = view.computers.size) {
                0 -> "No computers linked yet."
                1 -> "1 computer can connect."
                else -> "$n computers can connect."
            },
            null, RemoteAction.TurnOff, true,
        )
        is RemoteState.InSession -> RemoteCard("Computer connected", "${st.computer.name} is connected.", null, RemoteAction.EndSession, true)
    }
}

/** The Remove dialog's question. */
fun removeConfirm(name: String): String = "Remove $name? It won't be able to connect until you link it again."

/** The line under the app bar: "Linked to Studio MacBook" for the first linked computer; null when none. */
fun linkedHeader(computers: List<LinkedComputer>): String? = computers.firstOrNull()?.let { "Linked to ${it.name}" }

fun remoteFooter(version: String): String = "Version $version · while remote access is on, only computers you linked can connect"

/** One row of the tablet's left pane: what it opens and its status line. */
data class NavRow(val label: String, val status: String)

/** The tablet's left pane, in order: Remote access, Network capture, About. */
fun navRows(remote: RemoteView, capture: CaptureState, version: String): List<NavRow> = listOf(
    NavRow(
        "Remote access",
        if (!remote.available) "Not available" else when (remote.state) {
            RemoteState.Off -> "Off"
            RemoteState.Starting -> "Turning on…"
            is RemoteState.Online -> "Online"
            is RemoteState.InSession -> "Connected"
        },
    ),
    NavRow("Network capture", statusText(capture, CertState.Missing).title),
    NavRow("About", "Version $version"),
)

/** The tablet's About pane; [kind] is "phone" or "tablet" (from deviceKind); [relayLine] from [relayLine]. */
fun aboutText(kind: String, relayLine: String): String =
    "Scrcpy Vwr on your computer uses this app to reach this $kind from anywhere and to show an app’s network " +
        "requests. Only computers you linked can connect.\n\n$relayLine"

/** The relay this device binds with: the one a computer set, but always the public one when [debuggable]. Reads a file. */
fun relayInUse(prefs: RemotePrefs, debuggable: Boolean): RelayConfig = relayOf(prefs.relayUrls).effective(debuggable)

/** The About line for the relay in use ([relayInUse]), not merely the saved one. Reads a file. */
fun relayInUseLine(prefs: RemotePrefs, debuggable: Boolean): String =
    relayLine(relayInUse(prefs, debuggable).toUrls(), prefs.relaySetBy)

/** "Relay: Public", or "Relay: Custom (set by Studio MacBook)" when a computer set its own relay. */
fun relayLine(urls: List<String>, setBy: String?): String =
    if (urls.isEmpty()) "Relay: Public" else "Relay: Custom (set by ${setBy ?: "your computer"})"

/** "0:42", "12:48" or "1:05:10". */
fun duration(millis: Long): String {
    val s = (millis.coerceAtLeast(0) / 1000)
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    return if (h > 0) "$h:${"%02d".format(m)}:${"%02d".format(sec)}" else "$m:${"%02d".format(sec)}"
}

/** "Linked over USB · today", "Linked with a code · just now". */
fun computerLine(
    c: LinkedComputer,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val how = if (c.via == LinkVia.Usb) "over USB" else "with a code"
    val when_ = if (now - c.linkedAt in 0 until 60_000) "just now" else day(c.linkedAt, now, zone, locale, capital = false)
    return "Linked $how · $when_"
}

/** ("Yesterday 4:12 PM", "38 min"). */
fun sessionLine(
    s: PastSession,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): Pair<String, String> {
    val z = Instant.ofEpochMilli(s.start).atZone(zone)
    val hour = if (z.hour % 12 == 0) 12 else z.hour % 12
    val time = "$hour:${"%02d".format(z.minute)} ${if (z.hour < 12) "AM" else "PM"}"
    return "${day(s.start, now, zone, locale, capital = true)} $time" to length(s.end - s.start)
}

private fun length(millis: Long): String {
    val min = millis.coerceAtLeast(0) / 60_000
    return when {
        min < 1 -> "< 1 min"
        min < 60 -> "$min min"
        min % 60 == 0L -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }
}

/** today / yesterday / weekday within the last week / "Nov 20". */
private fun day(at: Long, now: Long, zone: ZoneId, locale: Locale, capital: Boolean): String {
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val ago = ChronoUnit.DAYS.between(date, today)
    fun cased(s: String) = if (capital) s.replaceFirstChar { it.uppercase(locale) } else s
    return when {
        ago == 0L -> cased("today")
        ago == 1L -> cased("yesterday")
        ago in 2..6 -> date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        else -> "${date.month.getDisplayName(TextStyle.SHORT, locale)} ${date.dayOfMonth}"
    }
}
