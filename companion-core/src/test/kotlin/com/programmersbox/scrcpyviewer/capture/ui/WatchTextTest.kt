package com.programmersbox.scrcpyviewer.capture.ui

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.remote.PairingCode
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchTextTest {
    private val names = mapOf("com.example.messages" to "Messages", "com.example.weather" to "Weather")

    @Test fun watchingListsAppsWithCounts() {
        val s = CaptureState.Watching(
            listOf("com.example.messages", "com.example.weather"),
            "Studio MacBook",
            mapOf("com.example.messages" to 23, "com.example.weather" to 7),
        )
        assertEquals(
            WatchCaptureLines(
                "NETWORK CAPTURE", "Watching 2 apps", null,
                listOf(WatchAppRow("com.example.messages", "Messages", "23"), WatchAppRow("com.example.weather", "Weather", "7")), "Stop watching",
            ),
            watchCapture(s) { names[it] ?: it },
        )
    }

    @Test fun watchingNoAppIsReady() {
        val s = CaptureState.Watching(emptyList(), "Mac", emptyMap())
        assertEquals(
            WatchCaptureLines("NETWORK CAPTURE", "Ready", "Pick an app to watch in Scrcpy Vwr on Mac.", emptyList(), "Stop watching"),
            watchCapture(s),
        )
    }

    @Test fun allModeListsEverySeenApp() {
        val s = CaptureState.Watching(emptyList(), "Mac", mapOf("b" to 1, "a" to 4), CaptureMode.All)
        assertEquals(listOf(WatchAppRow("a", "a", "4"), WatchAppRow("b", "b", "1")), watchCapture(s).apps)
    }

    @Test fun appsSharingALabelKeepTheirPackages() {
        val s = CaptureState.Watching(listOf("m", "m.work"), "Mac", mapOf("m" to 1, "m.work" to 2))
        assertEquals(listOf("m", "m.work"), watchCapture(s) { "Messages" }.apps.map { it.pkg })
    }

    @Test fun idleHasNoStop() {
        assertEquals(
            WatchCaptureLines(
                "NETWORK CAPTURE", "Not watching", "Start from the Network tab in Scrcpy Vwr on your computer.", emptyList(), null,
            ),
            watchCapture(CaptureState.Idle),
        )
    }

    @Test fun disconnectedSaysSo() {
        val lines = watchCapture(CaptureState.Disconnected(0, listOf("a")), ZoneOffset.UTC)
        assertEquals("Computer disconnected", lines.title)
        assertEquals("Lost Scrcpy Vwr at 12:00. Watching stopped, so a uses the network normally again.", lines.body)
        assertEquals(null, lines.stop)
    }

    @Test fun codeFractionDrainsOverTwoMinutes() {
        val code = CodeLinkState.Showing(PairingCode.parse("482913")!!, expiresAt = 120_000, adbReady = true)
        assertEquals(1f, codeLeft(code, 0))
        assertEquals(0.5f, codeLeft(code, 60_000))
        assertEquals(0f, codeLeft(code, 200_000))
    }

    @Test fun words() {
        assertEquals("Link a computer", WatchWords.LINK)
        assertEquals("OK", WatchWords.OK)
        assertEquals("Stop watching", WatchWords.STOP_WATCHING)
        assertEquals("Allow", WatchWords.ALLOW)
        assertEquals("Deny", WatchWords.DENY)
        assertEquals("Done", WatchWords.DONE)
    }
}
