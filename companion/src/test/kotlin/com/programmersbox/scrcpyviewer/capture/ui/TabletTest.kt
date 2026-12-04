package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.LinkVia
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.PastSession
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.remote.PeerId
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
class TabletTest {
    @get:Rule
    val rule = createComposeRule()

    private val studio = LinkedComputer(PeerId("a".repeat(64)), "Studio MacBook", 0, LinkVia.Usb)
    private val start = System.currentTimeMillis() - 86_400_000L

    private fun sessions(n: Int) = List(n) { i -> PastSession("Mac $i", start - i * 3_600_000L, start - i * 3_600_000L + 600_000L) }

    private fun home(
        capture: CaptureState = CaptureState.Watching(listOf("com.example.mail"), "Studio MacBook", emptyMap()),
        recent: List<PastSession> = emptyList(),
    ) {
        val view = RemoteView(RemoteState.Off, false, true, null, listOf(studio), recent, true, relay = "Relay: Public")
        rule.setContent {
            CaptureTheme(dark = false) {
                CompanionHome(
                    capture = capture,
                    certState = CertState.Missing,
                    appLabel = { it },
                    remoteView = view,
                    linker = null,
                    remoteActions = RemoteSectionActions({}, {}, {}),
                    version = "1.30.0",
                    actions = HomeActions(onStop = {}, onUninstall = {}, onSaveCert = {}, onOpenSecuritySettings = {}),
                )
            }
        }
    }

    @Test @Config(qualifiers = "w900dp-h700dp")
    fun twoPanesFrom840dp() {
        home()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.Remote.name).assertIsDisplayed()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.Capture.name).assertIsDisplayed()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.About.name).assertIsDisplayed()
        // The Remote pane: its status card.
        rule.onNodeWithText("Turn on").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w800dp-h1200dp")
    fun phoneLayoutBelow840dp() {
        home()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.Remote.name).assertDoesNotExist()
        rule.onNodeWithText("REMOTE ACCESS").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w400dp-h800dp")
    fun phoneAboutShowsRelay() {
        home()
        rule.onNodeWithText("Relay: Public", substring = true).assertExists()
    }

    @Test @Config(qualifiers = "w900dp-h700dp")
    fun tabletAboutShowsRelay() {
        home()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.About.name).performClick()
        rule.onNodeWithText("Relay: Public", substring = true).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w900dp-h700dp")
    fun navSwitchesPanes() {
        home()
        rule.onNodeWithText("Stop watching").assertDoesNotExist()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.Capture.name).performClick()
        rule.onNodeWithText("Stop watching").assertIsDisplayed()
        rule.onNodeWithTag(NAV_TAG + CompanionPane.About.name).performClick()
        rule.onNodeWithText("Uninstall").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w900dp-h700dp")
    fun recentSessionsListed() {
        home(recent = sessions(3))
        (0 until 3).forEach { rule.onNodeWithText("Mac $it").assertIsDisplayed() }
    }

    @Test @Config(qualifiers = "w900dp-h1200dp")
    fun tabletShowsMoreThanThePhonesThree() {
        home(recent = sessions(5))
        (0 until 5).forEach { rule.onNodeWithText("Mac $it").assertExists() }
    }
}
