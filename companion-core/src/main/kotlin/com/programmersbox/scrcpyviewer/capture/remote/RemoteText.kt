package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.restore.TurnOnState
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

/** Said on the card while remote access is on and the session notification would be hidden. */
const val SESSION_NOTIFICATIONS_HIDDEN = "Notifications are off, so you won't see when a computer connects."

/** [card] with [SESSION_NOTIFICATIONS_HIDDEN] after its body while on (not Off) and the notification would be hidden. */
private fun withHiddenNotice(view: RemoteView, card: RemoteCard): RemoteCard =
    if (view.sessionNotificationsHidden && view.state != RemoteState.Off) {
        card.copy(body = listOf(card.body, SESSION_NOTIFICATIONS_HIDDEN).filter { it.isNotEmpty() }.joinToString(" "))
    } else {
        card
    }

/** Card for the phone and tablet; [kind] is "phone", "tablet" or "watch" (from deviceKind). */
fun remoteCard(view: RemoteView, kind: String, now: Long): RemoteCard {
    if (!view.available) return RemoteCard("Remote access isn't available", REMOTE_UNAVAILABLE, null, null, false)
    return withHiddenNotice(view, when (val st = view.state) {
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
            else TURN_ON_OFF_LINE,
            null, RemoteAction.TurnOff, true,
        )
        is RemoteState.InSession -> RemoteCard(
            "${st.computer.name} is connected",
            "It can see and control this $kind.",
            listOfNotNull(view.network, duration(now - st.since)).joinToString(" · "),
            RemoteAction.EndSession, true,
        )
    })
}

/** Shorter copy for the watch, one primary button. */
fun watchCard(view: RemoteView, now: Long): RemoteCard {
    if (!view.available) return RemoteCard("Remote access isn't available", REMOTE_UNAVAILABLE, null, null, false)
    return withHiddenNotice(view, when (val st = view.state) {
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
    })
}

const val TURN_ON_OFF_LINE = "Remote debugging is off, so computers can link but can't mirror."
const val TURN_ON_STEPS_TITLE = "Turn on Wireless debugging"
const val OPEN_DEVELOPER_OPTIONS = "Open Developer options"

/**
 * The "Turn on remote debugging" block under the status card, and its steps card. [line] replaces the card's body
 * while the block shows; [button] null means no button ([enabled] false: shown but disabled); [note] goes under the
 * button. [steps] opens the steps card, with steps before [step] done and [wait] (a spinner line) under them.
 */
data class TurnOnLines(
    val line: String,
    val button: String?,
    val enabled: Boolean,
    val note: String?,
    val steps: Boolean,
    val step: Int,
    val wait: String?,
    val allowNotifications: Boolean = false,
)

/**
 * The words for a turn-on run in [state]; [kind] is "phone", "tablet" or "watch". [adbReady]: 5555 listens now;
 * [paired]: the companion paired once (after a restart no new code is needed); [sdk] below 30 has no Wireless
 * debugging. A run that ended (On, Failed) counts only while it still matches: the On line shows only while adb
 * listens, so adb off again brings the button back. [notificationsBlocked]: the code can't come in, so the button
 * asks for notifications first ([TurnOnLines.allowNotifications]).
 */
fun turnOnLines(
    state: TurnOnState,
    kind: String,
    adbReady: Boolean,
    paired: Boolean,
    sdk: Int,
    notificationsBlocked: Boolean = false,
): TurnOnLines {
    val button = if (kind == "watch") "Turn on" else "Turn on remote debugging"
    val on = TurnOnLines("Remote debugging is on until this $kind restarts.", null, false, null, false, 3, null)
    fun waiting(step: Int, wait: String) = TurnOnLines(TURN_ON_OFF_LINE, null, false, null, true, step, wait)
    fun ready(note: String) = if (notificationsBlocked) {
        TurnOnLines(TURN_ON_OFF_LINE, ALLOW_NOTIFICATIONS, true, NOTIFICATIONS_BLOCKED, false, 0, null, allowNotifications = true)
    } else {
        TurnOnLines(TURN_ON_OFF_LINE, button, true, note, false, 0, null)
    }
    return when (state) {
        TurnOnState.WaitingForWirelessDebugging -> waiting(0, "Waiting for Wireless debugging…")
        is TurnOnState.WaitingForCode -> waiting(2, state.problem ?: "Waiting for the pairing code…")
        TurnOnState.TurningOn -> waiting(3, "Paired. Turning on remote debugging…")
        TurnOnState.Idle, TurnOnState.On, TurnOnState.Unsupported, is TurnOnState.Failed -> when {
            adbReady -> on
            state == TurnOnState.Unsupported || sdk < 30 ->
                TurnOnLines(TURN_ON_OFF_LINE, button, false, "Needs Android 11 or newer. Plug into a computer once instead.", false, 0, null)
            state is TurnOnState.Failed -> ready(state.message)
            paired -> ready("Turn Wireless debugging on again, then tap the button. No new code needed.")
            else -> ready("No cable needed. Needs Wi-Fi for this step.")
        }
    }
}

/** The button that asks for notifications when the pairing notification would be dropped. */
const val ALLOW_NOTIFICATIONS = "Allow notifications"
internal const val NOTIFICATIONS_BLOCKED = "Allow notifications for this app so you can type the pairing code."

/** The steps card's three steps; "About phone" names this device's kind. */
fun turnOnSteps(kind: String): List<String> = listOf(
    "Turn on Developer options: Settings › About $kind › tap Build number 7 times.",
    "In Developer options, turn on Wireless debugging (on Wi-Fi), and allow this network.",
    "Tap Pair device with pairing code, then type the code into the notification from this app.",
)

/**
 * Whether the screens show the turn-on block. Never while remote access is off or unavailable. A run that is going
 * shows it; otherwise only while remote access is online and adb is off, or a run just turned it on (the On line).
 * A failure or an On run never stays in a session or once adb came on another way.
 */
fun showsTurnOn(view: RemoteView): Boolean {
    if (!view.available || view.state == RemoteState.Off) return false
    return when (view.turnOn) {
        TurnOnState.WaitingForWirelessDebugging, is TurnOnState.WaitingForCode, TurnOnState.TurningOn -> true
        TurnOnState.On -> view.state is RemoteState.Online
        TurnOnState.Idle, TurnOnState.Unsupported, is TurnOnState.Failed -> view.state is RemoteState.Online && !view.adbReady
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
