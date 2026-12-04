package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.capture.CaptureState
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
            "Remote debugging is off on this phone. Plug it into Scrcpy Vwr once and choose Set up remote access.",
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
}
