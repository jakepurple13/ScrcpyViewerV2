package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.LinkVia
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.capture.remote.remoteCard
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PhoneRemoteTest {
    @get:Rule
    val rule = createComposeRule()

    private val id = PeerId("a".repeat(64))
    private val studio = LinkedComputer(id, "Studio MacBook", 0, LinkVia.Usb)
    private val now = 1_000_000_000L

    private fun view(
        state: RemoteState = RemoteState.Off,
        network: String? = null,
        computers: List<LinkedComputer> = listOf(studio),
        available: Boolean = true,
    ) = RemoteView(state, state != RemoteState.Off, true, network, computers, emptyList(), available)

    private val actions = mutableListOf<Any>()
    private val sectionActions = RemoteSectionActions(
        onAction = { actions += it },
        onToggle = { actions += "toggle $it" },
        onRemove = { actions += it },
    )

    @Test fun offShowsTurnOn() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(), null, sectionActions) } }
        rule.onNodeWithText("Turn on").performClick()
        assertEquals(listOf<Any>(RemoteAction.TurnOn), actions)
    }

    @Test fun connectedShowsEndSession() {
        val card = remoteCard(view(RemoteState.InSession(id, studio, now - 768_000), "Mobile data"), "phone", now)
        rule.setContent {
            CaptureTheme(dark = false) { RemoteStatusCard(card, { actions += it }, { actions += "toggle $it" }) }
        }
        rule.onNodeWithText("Mobile data · 12:48").assertIsDisplayed()
        rule.onNodeWithText("End session now").performClick()
        assertEquals(listOf<Any>(RemoteAction.EndSession), actions)
    }

    @Test fun removeAsksFirst() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(), null, sectionActions) } }
        rule.onNodeWithText("Remove").performClick()
        assertTrue(actions.isEmpty())
        rule.onNodeWithText("Remove Studio MacBook? It won't be able to connect until you link it again.").assertIsDisplayed()
        rule.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf<Any>(studio), actions)
    }

    @Test fun askingKeepsTheCode() {
        val state = MutableStateFlow<CodeLinkState>(
            CodeLinkState.Showing(PairingCode.parse("482913")!!, System.currentTimeMillis() + 120_000, adbReady = true),
        )
        // The code's countdown ticks every second while it shows, so the clock never goes idle on its own: step it.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CaptureTheme(dark = false) { LinkCodeContent(state, onStart = {}, onCancel = {}, onAnswer = {}) }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("8").assertIsDisplayed()
        state.value = CodeLinkState.Asking("Studio MacBook", "ABCD")
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Allow Studio MacBook to connect?").assertIsDisplayed()
        rule.onNodeWithText("8").assertExists()
        rule.onNodeWithText("2").assertExists()
    }

    @Test fun unavailableHasNoToggle() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(available = false), null, sectionActions) } }
        rule.onNodeWithText("Remote access isn't available").assertIsDisplayed()
        rule.onNode(isToggleable()).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h640dp")
    fun longComputerNameFitsAt320dp() {
        val long = studio.copy(name = "A".repeat(60))
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(computers = listOf(long)), null, sectionActions) } }
        val remove = rule.onNodeWithText("Remove")
        remove.assertIsDisplayed()
        val bounds = remove.getBoundsInRoot()
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        assertTrue(bounds.right <= root.right && bounds.left >= root.left, "Remove at $bounds, root $root")
    }
}
