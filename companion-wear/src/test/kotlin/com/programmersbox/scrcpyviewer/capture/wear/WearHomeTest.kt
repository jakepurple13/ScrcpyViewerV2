package com.programmersbox.scrcpyviewer.capture.wear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.LinkVia
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w227dp-h227dp-round-watch")
class WearHomeTest {
    @get:Rule
    val rule = createComposeRule()

    private val id = PeerId("a".repeat(64))
    private val studio = LinkedComputer(id, "Studio MacBook", 0, LinkVia.Usb)
    private val now = 1_000_000_000L

    private fun view(state: RemoteState = RemoteState.Off, computers: List<LinkedComputer> = listOf(studio)) =
        RemoteView(state, state != RemoteState.Off, true, "Wi-Fi", computers, emptyList(), available = true)

    private val done = mutableListOf<Any>()
    private val actions = WearActions(
        onRemote = { done += it },
        onLink = { done += "link" },
        onCloseLink = { done += "close" },
        onAnswer = { done += "answer $it" },
        onStopCapture = { done += "stop" },
    )

    @Test fun offShowsTurnOn() {
        rule.setContent { WearHome(view(), CodeLinkState.Idle, CaptureState.Idle, actions, clock = { now }) }
        rule.onNodeWithText("Remote access off").assertIsDisplayed()
        rule.onNodeWithText("Turn on").performClick()
        assertEquals(listOf<Any>(RemoteAction.TurnOn), done)
    }

    @Test fun codeShowsDigitsAndCountdown() {
        val code = CodeLinkState.Showing(PairingCode.parse("482913")!!, now + 119_000, adbReady = true)
        rule.setContent { WearHome(view(), code, CaptureState.Idle, actions, clock = { now }) }
        rule.onNodeWithText("482 913").assertIsDisplayed()
        rule.onNodeWithText("Type it in Scrcpy Vwr · 1:59").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf<Any>("close"), done)
    }

    @Test fun askingShowsMatchCodeAndAllow() {
        val asking = CodeLinkState.Asking("Studio MacBook", "4821")
        rule.setContent { WearHome(view(), asking, CaptureState.Idle, actions, clock = { now }) }
        rule.onNodeWithText("Allow Studio MacBook to connect?").assertExists()
        rule.onNodeWithText("Check that Studio MacBook shows 4821.").assertExists()
        rule.onNodeWithText("Deny").assertExists()
        rule.onNodeWithText("Allow").performClick()
        assertEquals(listOf<Any>("answer true"), done)
    }

    @Test fun unavailableShowsOnlyTheReason() {
        var link by mutableStateOf<CodeLinkState>(CodeLinkState.Unavailable("Couldn't reach the relay."))
        val closing = WearActions(
            onRemote = { done += it }, onLink = {}, onCloseLink = { link = CodeLinkState.Idle }, onAnswer = {}, onStopCapture = {},
        )
        rule.setContent { WearHome(view(), link, CaptureState.Idle, closing, clock = { now }) }
        rule.onNodeWithText("Couldn't reach the relay.").assertIsDisplayed()
        rule.onNodeWithText("Turn on").assertDoesNotExist()
        rule.onNodeWithText("Link a computer").assertDoesNotExist()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Turn on").assertIsDisplayed()
    }

    @Test fun capturePageListsApps() {
        val capture = CaptureState.Watching(
            listOf("com.example.messages", "com.example.weather"),
            "Studio MacBook",
            mapOf("com.example.messages" to 23, "com.example.weather" to 7),
        )
        val names = mapOf("com.example.messages" to "Messages", "com.example.weather" to "Weather")
        rule.setContent {
            WearHome(view(), CodeLinkState.Idle, capture, actions, appLabel = { names[it] ?: it }, clock = { now }, initialPage = 1)
        }
        rule.onNodeWithText("NETWORK CAPTURE").assertIsDisplayed()
        rule.onNodeWithText("Watching 2 apps").assertIsDisplayed()
        rule.onNodeWithText("Messages").assertExists()
        rule.onNodeWithText("23").assertExists()
        rule.onNodeWithText("Weather").assertExists()
        rule.onNodeWithText("7").assertExists()
        rule.onNode(scrollable and hasAnyDescendantText("NETWORK CAPTURE")).performScrollToNode(hasText("Stop watching"))
        rule.onNodeWithText("Stop watching").performClick()
        assertEquals(listOf<Any>("stop"), done)
    }

    @Test fun appsSharingALabelBothShow() {
        // A cloned or work-profile app has the same label as the original: two rows, not a crash.
        val capture = CaptureState.Watching(
            listOf("com.example.messages", "com.example.messages.work"),
            "Studio MacBook",
            mapOf("com.example.messages" to 3, "com.example.messages.work" to 5),
        )
        rule.setContent {
            WearHome(view(), CodeLinkState.Idle, capture, actions, appLabel = { "Messages" }, clock = { now }, initialPage = 1)
        }
        rule.onAllNodesWithText("Messages").assertCountEquals(2)
        rule.onNodeWithText("3").assertExists()
        rule.onNodeWithText("5").assertExists()
    }

    @Test @Config(qualifiers = "w192dp-h192dp-round-watch")
    fun longNamesScrollOnASmallRoundWatch() {
        val long = studio.copy(name = "A".repeat(60))
        rule.setContent {
            WearHome(view(RemoteState.InSession(id, long, now - 60_000), listOf(long)), CodeLinkState.Idle, CaptureState.Idle, actions, clock = { now })
        }
        rule.onNode(scrollable and hasAnyDescendantText("Computer connected")).performScrollToNode(hasText("End session"))
        rule.onNodeWithText("End session").assertIsDisplayed().performClick()
        assertEquals(listOf<Any>(RemoteAction.EndSession), done)
    }

    /** A page's list, not the pager around it (which can scroll to an index too). */
    private val scrollable = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun hasAnyDescendantText(text: String) = androidx.compose.ui.test.hasAnyDescendant(hasText(text))
}
