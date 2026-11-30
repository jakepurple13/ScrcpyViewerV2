package com.programmersbox.scrcpyviewer.capture.ui

import com.programmersbox.scrcpyviewer.capture.CaptureState
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class StatusTextTest {
    private val utc = ZoneOffset.UTC

    @Test fun idle() {
        assertEquals(
            StatusText("Not watching", "Start from the Network tab in Scrcpy Vwr on your computer."),
            statusText(CaptureState.Idle, CertState.Missing),
        )
    }

    @Test fun watchingTwoApps() {
        val s = CaptureState.Watching(listOf("a", "b"), "MacBook Pro", mapOf("a" to 0, "b" to 0))
        assertEquals(
            StatusText("Watching 2 apps", "Sending to Scrcpy Vwr on MacBook Pro over USB"),
            statusText(s, CertState.User),
        )
    }

    @Test fun watchingOneAppIsSingular() {
        val s = CaptureState.Watching(listOf("a"), "Mac", mapOf("a" to 0))
        assertEquals("Watching 1 app", statusText(s, CertState.System).title)
    }

    @Test fun disconnectedNamesAppsAndTime() {
        val at = 9L * 3_600_000 + 41 * 60_000
        val s = CaptureState.Disconnected(at, listOf("n", "w"))
        val labels = mapOf("n" to "Notes", "w" to "Weather Lab")
        assertEquals(
            StatusText(
                "Computer disconnected",
                "Lost Scrcpy Vwr at 9:41. Watching stopped, so Notes and Weather Lab use the network normally again.",
            ),
            statusText(s, CertState.Missing, zone = utc, label = { labels.getValue(it) }),
        )
    }

    @Test fun disconnectedWithOneAppUsesSingularVerb() {
        val s = CaptureState.Disconnected(13L * 3_600_000 + 5 * 60_000, listOf("n"))
        assertEquals(
            "Lost Scrcpy Vwr at 1:05. Watching stopped, so Notes uses the network normally again.",
            statusText(s, CertState.Missing, zone = utc, label = { "Notes" }).body,
        )
    }

    @Test fun disconnectedListsThreeApps() {
        val s = CaptureState.Disconnected(0, listOf("a", "b", "c"))
        assertEquals(
            "Lost Scrcpy Vwr at 12:00. Watching stopped, so a, b and c use the network normally again.",
            statusText(s, CertState.Missing, zone = utc).body,
        )
    }
}
