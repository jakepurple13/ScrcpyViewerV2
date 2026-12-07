package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.restore.TurnOnState
import com.programmersbox.scrcpyviewer.remote.PeerId
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteTextTest {
    private val zone = ZoneId.of("UTC")
    private val locale = Locale.US
    private val id = PeerId("a".repeat(64))
    private val studio = LinkedComputer(id, "Studio MacBook", 0, LinkVia.Usb)

    // Thursday 2026-12-03 18:00 UTC
    private val now = ZonedDateTime.of(2026, 12, 3, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun at(d: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private fun view(
        state: RemoteState = RemoteState.Off,
        adbReady: Boolean = false,
        network: String? = null,
        computers: List<LinkedComputer> = emptyList(),
        available: Boolean = true,
    ) = RemoteView(state, state != RemoteState.Off, adbReady, network, computers, emptyList(), available)

    @Test fun offSaysTurnOn() {
        assertEquals(
            RemoteCard("Off", "Turn on to reach this phone from anywhere.", null, RemoteAction.TurnOn, false),
            remoteCard(view(), "phone", now),
        )
    }

    @Test fun offWithAdbStillListeningSaysUntilRestart() {
        assertEquals(
            "Turn on to reach this tablet from anywhere. Remote debugging stays on until this tablet restarts.",
            remoteCard(view(adbReady = true), "tablet", now).body,
        )
    }

    @Test fun startingCanBeCancelled() {
        assertEquals(
            RemoteCard("Turning on…", "Starting the secure link.", null, RemoteAction.Cancel, true),
            remoteCard(view(RemoteState.Starting), "phone", now),
        )
    }

    @Test fun onlineWithoutAdbSaysHowToFixIt() {
        assertEquals(
            RemoteCard("Online", "Your computer can connect over Wi-Fi or mobile data.", null, RemoteAction.TurnOff, true),
            remoteCard(view(RemoteState.Online(id), adbReady = true), "phone", now),
        )
        assertEquals(
            "Remote debugging is off, so computers can link but can't mirror.",
            remoteCard(view(RemoteState.Online(id), adbReady = false), "phone", now).body,
        )
    }

    @Test fun connectedShowsNetworkAndDuration() {
        val state = RemoteState.InSession(id, studio, since = now - 768_000)
        assertEquals(
            RemoteCard("Studio MacBook is connected", "It can see and control this phone.", "Mobile data · 12:48", RemoteAction.EndSession, true),
            remoteCard(view(state, adbReady = true, network = "Mobile data"), "phone", now),
        )
        assertEquals("12:48", remoteCard(view(state, adbReady = true), "phone", now).session)
    }

    @Test fun unavailableHasNoActions() {
        val card = remoteCard(view(available = false), "phone", now)
        assertEquals("Remote access isn't available", card.title)
        assertEquals(REMOTE_UNAVAILABLE, card.body)
        assertNull(card.primary)
        assertNull(card.session)
        assertEquals(false, card.toggleOn)
    }

    @Test fun watchOffMentionsAdbWhenReady() {
        assertEquals(
            "Reach this watch from your computer, anywhere. Remote debugging stays on until this watch restarts.",
            watchCard(view(adbReady = true), now).body,
        )
    }

    @Test fun watchCopyIsShort() {
        assertEquals(RemoteCard("Remote access off", "Reach this watch from your computer, anywhere.", null, RemoteAction.TurnOn, false), watchCard(view(), now))
        assertEquals(RemoteCard("Turning on…", "", null, RemoteAction.Cancel, true), watchCard(view(RemoteState.Starting), now))
        val online = RemoteState.Online(id)
        assertEquals("Over Wi-Fi or LTE. No computers linked yet.", watchCard(view(online), now).body)
        assertEquals("Over Wi-Fi or LTE. 1 computer can connect.", watchCard(view(online, computers = listOf(studio)), now).body)
        assertEquals("Over Wi-Fi or LTE. 2 computers can connect.", watchCard(view(online, computers = listOf(studio, studio)), now).body)
        assertEquals(RemoteAction.TurnOff, watchCard(view(online), now).primary)
        assertEquals(
            RemoteCard("Computer connected", "Studio MacBook is connected.", null, RemoteAction.EndSession, true),
            watchCard(view(RemoteState.InSession(id, studio, now)), now),
        )
        val gone = watchCard(view(available = false), now)
        assertNull(gone.primary)
        assertEquals(REMOTE_UNAVAILABLE, gone.body)
    }

    @Test fun turnOnLinesTexts() {
        val off = "Remote debugging is off, so computers can link but can't mirror."
        assertEquals(
            TurnOnLines(off, "Turn on remote debugging", true, "No cable needed. Needs Wi-Fi for this step.", false, 0, null),
            turnOnLines(TurnOnState.Idle, "phone", adbReady = false, paired = false, sdk = 34),
        )
        // After a restart: paired once, adb off again.
        assertEquals(
            "Turn Wireless debugging on again, then tap the button. No new code needed.",
            turnOnLines(TurnOnState.Idle, "phone", adbReady = false, paired = true, sdk = 34).note,
        )
        // Android 10: the button is there but disabled.
        val android10 = TurnOnLines(off, "Turn on remote debugging", false, "Needs Android 11 or newer. Plug into a computer once instead.", false, 0, null)
        assertEquals(android10, turnOnLines(TurnOnState.Idle, "phone", adbReady = false, paired = false, sdk = 29))
        assertEquals(android10, turnOnLines(TurnOnState.Unsupported, "phone", adbReady = false, paired = false, sdk = 29))
        assertEquals(
            TurnOnLines(off, null, false, null, true, 0, "Waiting for Wireless debugging…"),
            turnOnLines(TurnOnState.WaitingForWirelessDebugging, "phone", adbReady = false, paired = false, sdk = 34),
        )
        assertEquals(
            TurnOnLines(off, null, false, null, true, 2, "Waiting for the pairing code…"),
            turnOnLines(TurnOnState.WaitingForCode(null), "phone", adbReady = false, paired = false, sdk = 34),
        )
        val wrong = "That code didn't work. Check Wireless debugging still shows it, and type it again."
        assertEquals(wrong, turnOnLines(TurnOnState.WaitingForCode(wrong), "phone", false, false, 34).wait)
        assertEquals(
            TurnOnLines(off, null, false, null, true, 3, "Paired. Turning on remote debugging…"),
            turnOnLines(TurnOnState.TurningOn, "phone", adbReady = false, paired = true, sdk = 34),
        )
        assertEquals(
            TurnOnLines("Remote debugging is on until this phone restarts.", null, false, null, false, 3, null),
            turnOnLines(TurnOnState.On, "phone", adbReady = true, paired = true, sdk = 34),
        )
        assertEquals("Remote debugging is on until this watch restarts.", turnOnLines(TurnOnState.On, "watch", true, true, 34).line)
        assertEquals("Remote debugging is on until this tablet restarts.", turnOnLines(TurnOnState.Idle, "tablet", true, true, 34).line)
        // A failed run brings the button back with why.
        assertEquals(
            TurnOnLines(off, "Turn on remote debugging", true, "Remote debugging didn't turn on. Try again.", false, 0, null),
            turnOnLines(TurnOnState.Failed("Remote debugging didn't turn on. Try again."), "phone", false, true, 34),
        )
        // The watch's button is short.
        assertEquals("Turn on", turnOnLines(TurnOnState.Idle, "watch", false, false, 34).button)
        assertEquals(
            listOf(
                "Turn on Developer options: Settings › About phone › tap Build number 7 times.",
                "In Developer options, turn on Wireless debugging (on Wi-Fi), and allow this network.",
                "Tap Pair device with pairing code, then type the code into the notification from this app.",
            ),
            turnOnSteps("phone"),
        )
        assertEquals("Turn on Wireless debugging", TURN_ON_STEPS_TITLE)
    }

    @Test fun turnOnShowsWhenOnlineWithAdbOffOrWhileRunning() {
        val online = RemoteState.Online(id)
        assertEquals(true, showsTurnOn(view(online, adbReady = false)))
        assertEquals(false, showsTurnOn(view(online, adbReady = true)))
        assertEquals(false, showsTurnOn(view(RemoteState.Off, adbReady = false)))
        assertEquals(false, showsTurnOn(view(online, adbReady = false, available = false)))
        assertEquals(true, showsTurnOn(view(online, adbReady = true).copy(turnOn = TurnOnState.On)))
        assertEquals(true, showsTurnOn(view(online, adbReady = false).copy(turnOn = TurnOnState.On)))
        val session = RemoteState.InSession(id, studio, now)
        assertEquals(true, showsTurnOn(view(session, adbReady = false).copy(turnOn = TurnOnState.WaitingForCode(null))))
    }

    @Test fun endedRunsNeverOutstayTheirPlace() {
        val online = RemoteState.Online(id)
        val session = RemoteState.InSession(id, studio, now)
        val failed = TurnOnState.Failed("Remote debugging didn't turn on. Try again.")
        // Remote access off: no block at all, whatever the run did (the watch keeps one Turn on button).
        assertEquals(false, showsTurnOn(view(RemoteState.Off).copy(turnOn = failed)))
        assertEquals(false, showsTurnOn(view(RemoteState.Off).copy(turnOn = TurnOnState.On)))
        assertEquals(false, showsTurnOn(view(RemoteState.Off).copy(turnOn = TurnOnState.WaitingForWirelessDebugging)))
        // A failure never replaces the session's body, and goes once adb is on another way.
        assertEquals(false, showsTurnOn(view(session, adbReady = false).copy(turnOn = failed)))
        assertEquals(false, showsTurnOn(view(session, adbReady = true).copy(turnOn = TurnOnState.On)))
        assertEquals(false, showsTurnOn(view(online, adbReady = true).copy(turnOn = failed)))
        assertEquals(true, showsTurnOn(view(online, adbReady = false).copy(turnOn = failed)))
    }

    @Test fun onLineOnlyWhileAdbListens() {
        // adb went off again after an On run: the button comes back, no new code needed.
        assertEquals(
            TurnOnLines(
                "Remote debugging is off, so computers can link but can't mirror.", "Turn on remote debugging", true,
                "Turn Wireless debugging on again, then tap the button. No new code needed.", false, 0, null,
            ),
            turnOnLines(TurnOnState.On, "phone", adbReady = false, paired = true, sdk = 34),
        )
        assertEquals(
            "Remote debugging is on until this phone restarts.",
            turnOnLines(TurnOnState.Failed("x"), "phone", adbReady = true, paired = true, sdk = 34).line,
        )
        assertNull(turnOnLines(TurnOnState.Failed("x"), "phone", adbReady = true, paired = true, sdk = 34).button)
    }

    @Test fun blockedNotificationsAskFirst() {
        val allow = TurnOnLines(
            "Remote debugging is off, so computers can link but can't mirror.", "Allow notifications", true,
            "Allow notifications for this app so you can type the pairing code.", false, 0, null, allowNotifications = true,
        )
        assertEquals(allow, turnOnLines(TurnOnState.Idle, "phone", false, false, 34, notificationsBlocked = true))
        assertEquals(allow, turnOnLines(TurnOnState.Failed("x"), "watch", false, true, 34, notificationsBlocked = true))
        // Android 10 can't turn it on anyway.
        assertEquals(
            "Needs Android 11 or newer. Plug into a computer once instead.",
            turnOnLines(TurnOnState.Idle, "phone", false, false, 29, notificationsBlocked = true).note,
        )
        assertEquals(false, turnOnLines(TurnOnState.Idle, "phone", false, false, 34).allowNotifications)
    }

    @Test fun buttonLabels() {
        assertEquals(
            listOf("Turn on", "Cancel", "Turn off", "End session now"),
            listOf(RemoteAction.TurnOn, RemoteAction.Cancel, RemoteAction.TurnOff, RemoteAction.EndSession).map { it.label() },
        )
        assertEquals("End session", RemoteAction.EndSession.label(watch = true))
    }

    @Test fun computerLines() {
        fun line(via: LinkVia, linkedAt: Long) = computerLine(LinkedComputer(id, "x", linkedAt, via), now, zone, locale)
        assertEquals("Linked over USB · today", line(LinkVia.Usb, at(3, 9, 0)))
        assertEquals("Linked with a code · just now", line(LinkVia.Code, now - 20_000))
        assertEquals("Linked over USB · yesterday", line(LinkVia.Usb, at(2, 23, 0)))
        assertEquals("Linked over USB · Mon", line(LinkVia.Usb, ZonedDateTime.of(2026, 11, 30, 9, 0, 0, 0, zone).toInstant().toEpochMilli()))
        assertEquals("Linked over USB · Nov 20", line(LinkVia.Usb, ZonedDateTime.of(2026, 11, 20, 9, 0, 0, 0, zone).toInstant().toEpochMilli()))
    }

    @Test fun sessionLines() {
        fun line(start: Long, end: Long) = sessionLine(PastSession("x", start, end), now, zone, locale)
        assertEquals("Yesterday 4:12 PM" to "38 min", line(at(2, 16, 12), at(2, 16, 50)))
        assertEquals("Today 12:05 AM" to "1 h 5 min", line(at(3, 0, 5), at(3, 1, 10)))
        assertEquals("Mon 9:03 AM" to "< 1 min", line(ZonedDateTime.of(2026, 11, 30, 9, 3, 0, 0, zone).toInstant().toEpochMilli(), ZonedDateTime.of(2026, 11, 30, 9, 3, 20, 0, zone).toInstant().toEpochMilli()))
        assertEquals("Nov 20 12:00 PM" to "2 h", line(ZonedDateTime.of(2026, 11, 20, 12, 0, 0, 0, zone).toInstant().toEpochMilli(), ZonedDateTime.of(2026, 11, 20, 14, 0, 0, 0, zone).toInstant().toEpochMilli()))
    }

    @Test fun durations() {
        assertEquals("0:42", duration(42_000))
        assertEquals("12:48", duration(768_000))
        assertEquals("1:05:10", duration(3_910_000))
        assertEquals("0:00", duration(-5))
    }

    @Test fun footerNamesVersion() {
        assertEquals("Version 1.2 · while remote access is on, only computers you linked can connect", remoteFooter("1.2"))
    }

    @Test fun removeAsksByName() {
        assertEquals("Remove Studio MacBook? It won't be able to connect until you link it again.", removeConfirm("Studio MacBook"))
    }

    @Test fun headerNamesFirstComputer() {
        assertEquals("Linked to Studio MacBook", linkedHeader(listOf(studio, studio.copy(name = "Field laptop"))))
        assertNull(linkedHeader(emptyList()))
    }

    @Test fun navRowsForTheTablet() {
        val idle = navRows(view(), CaptureState.Idle, "1.30.0")
        assertEquals(
            listOf(NavRow("Remote access", "Off"), NavRow("Network capture", "Not watching"), NavRow("About", "Version 1.30.0")),
            idle,
        )
        fun remote(v: RemoteView) = navRows(v, CaptureState.Idle, "1")[0].status
        assertEquals("Turning on…", remote(view(RemoteState.Starting)))
        assertEquals("Online", remote(view(RemoteState.Online(id))))
        assertEquals("Connected", remote(view(RemoteState.InSession(id, studio, now))))
        assertEquals("Not available", remote(view(available = false)))
        fun capture(s: CaptureState) = navRows(view(), s, "1")[1].status
        assertEquals("Ready", capture(CaptureState.Watching(emptyList(), "Studio MacBook", emptyMap())))
        assertEquals("Watching 2 apps", capture(CaptureState.Watching(listOf("a", "b"), "Studio MacBook", emptyMap())))
        assertEquals("Computer disconnected", capture(CaptureState.Disconnected(now, emptyList())))
    }

    @Test fun aboutPaneText() {
        assertEquals(
            "Scrcpy Vwr on your computer uses this app to reach this tablet from anywhere and to show an app’s " +
                "network requests. Only computers you linked can connect.\n\nRelay: Public",
            aboutText("tablet", "Relay: Public"),
        )
    }

    @Test fun aboutShowsTheRelayInUse() {
        val dir = kotlin.io.path.createTempDirectory("relay-line").toFile()
        try {
            val prefs = RemotePrefs(dir)
            assertEquals("Relay: Public", relayInUseLine(prefs, debuggable = false))
            prefs.setRelay(listOf("https://r.example"), "Studio MacBook")
            assertEquals("Relay: Custom (set by Studio MacBook)", relayInUseLine(prefs, debuggable = false))
            // Debug builds always use the public relay, so About says so even with a custom one saved.
            assertEquals("Relay: Public", relayInUseLine(prefs, debuggable = true))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun relayLineTexts() {
        assertEquals("Relay: Public", relayLine(emptyList(), null))
        assertEquals("Relay: Public", relayLine(emptyList(), "Studio MacBook"))
        assertEquals("Relay: Custom (set by Studio MacBook)", relayLine(listOf("https://r.example"), "Studio MacBook"))
        assertEquals("Relay: Custom (set by your computer)", relayLine(listOf("https://r.example"), null))
    }

    @Test fun hiddenSessionNotificationsAreNamedWhileOn() {
        val notice = "Notifications are off, so you won't see when a computer connects."
        fun hidden(state: RemoteState) = view(state, adbReady = true).copy(sessionNotificationsHidden = true)
        val online = remoteCard(hidden(RemoteState.Online(id)), "phone", now).body
        assertEquals("Your computer can connect over Wi-Fi or mobile data. $notice", online)
        val session = RemoteState.InSession(id, studio, now)
        assertEquals("It can see and control this phone. $notice", remoteCard(hidden(session), "phone", now).body)
        assertEquals("Studio MacBook is connected. $notice", watchCard(hidden(session), now).body)
        // Off: no computer can connect, so nothing to warn about.
        assertEquals("Turn on to reach this phone from anywhere. Remote debugging stays on until this phone restarts.",
            remoteCard(hidden(RemoteState.Off), "phone", now).body)
        assertEquals("Reach this watch from your computer, anywhere. Remote debugging stays on until this watch restarts.",
            watchCard(hidden(RemoteState.Off), now).body)
    }
}
