package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.programmersbox.scrcpyviewer.capture.remote.LinkVia
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.capture.remote.restore.TurnOnState
import com.programmersbox.scrcpyviewer.remote.PeerId
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class RemoteSectionTest {
    @get:Rule
    val rule = createComposeRule()

    private val id = PeerId("a".repeat(64))
    private val studio = LinkedComputer(id, "Studio MacBook", 0, LinkVia.Code)

    private fun view(
        adbReady: Boolean,
        turnOn: TurnOnState = TurnOnState.Idle,
        paired: Boolean = false,
        blocked: Boolean = false,
        state: RemoteState = RemoteState.Online(id),
    ) = RemoteView(state, state != RemoteState.Off, adbReady, "Wi-Fi", listOf(studio), emptyList(), true,
        turnOn = turnOn, adbPaired = paired, notificationsBlocked = blocked)

    private val done = mutableListOf<String>()
    private val actions = RemoteSectionActions(
        onAction = { done += "$it" },
        onToggle = {},
        onRemove = {},
        onTurnOnAdb = { done += "turnOnAdb" },
        onCancelTurnOn = { done += "cancelTurnOn" },
        onOpenDeveloperOptions = { done += "developerOptions" },
        onAllowNotifications = { done += "allowNotifications" },
    )

    @Test @Config(sdk = [34])
    fun buttonShowsWhenAdbIsOff() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false), null, actions) } }
        rule.onNodeWithText("Remote debugging is off, so computers can link but can't mirror.").assertIsDisplayed()
        rule.onNodeWithText("No cable needed. Needs Wi-Fi for this step.").assertIsDisplayed()
        rule.onNodeWithText("Turn on remote debugging").assertIsEnabled().performClick()
        assertEquals(listOf("turnOnAdb"), done)
    }

    @Test @Config(sdk = [34])
    fun noButtonWhenAdbIsOn() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = true), null, actions) } }
        rule.onNodeWithText("Turn on remote debugging").assertDoesNotExist()
    }

    @Test @Config(sdk = [29])
    fun buttonIsDisabledOnAndroid10() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false), null, actions) } }
        rule.onNodeWithText("Turn on remote debugging").assertIsNotEnabled()
        rule.onNodeWithText("Needs Android 11 or newer. Plug into a computer once instead.").assertIsDisplayed()
    }

    @Test @Config(sdk = [34])
    fun stepsFoldOpenWhileWaitingThenClose() {
        var remote by mutableStateOf(view(adbReady = false))
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(remote, null, actions) } }
        rule.onNodeWithText("Turn on Wireless debugging").assertDoesNotExist()
        remote = view(adbReady = false, TurnOnState.WaitingForWirelessDebugging)
        rule.waitForIdle()
        // The section sits in the screen's scroll; here, without one, the steps card runs past the window's bottom.
        rule.onNodeWithText("Turn on Wireless debugging").assertExists()
        rule.onNodeWithText("Waiting for Wireless debugging…").assertExists()
        rule.onNodeWithText("Open Developer options").performClick()
        remote = view(adbReady = false, TurnOnState.WaitingForCode(null))
        rule.waitForIdle()
        rule.onNodeWithText("Waiting for the pairing code…").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("developerOptions", "cancelTurnOn"), done)
        remote = view(adbReady = true, TurnOnState.On, paired = true)
        rule.waitForIdle()
        rule.onNodeWithText("Remote debugging is on until this phone restarts.").assertIsDisplayed()
        rule.onNodeWithText("Turn on Wireless debugging").assertDoesNotExist()
    }

    @Test @Config(sdk = [34])
    fun afterARestartNoNewCodeIsNeeded() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false, paired = true), null, actions) } }
        rule.onNodeWithText("Turn Wireless debugging on again, then tap the button. No new code needed.").assertIsDisplayed()
    }

    @Test @Config(sdk = [34])
    fun blockedNotificationsAskBeforeARun() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false, blocked = true), null, actions) } }
        rule.onNodeWithText("Allow notifications for this app so you can type the pairing code.").assertIsDisplayed()
        rule.onNodeWithText("Turn on remote debugging").assertDoesNotExist()
        rule.onNodeWithText("Allow notifications").performClick()
        assertEquals(listOf("allowNotifications"), done)
    }

    @Test @Config(sdk = [34])
    fun adbOffAgainAfterOnBringsTheButtonBack() {
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false, TurnOnState.On, paired = true), null, actions) } }
        rule.onNodeWithText("Remote debugging is on until this phone restarts.").assertDoesNotExist()
        rule.onNodeWithText("Turn on remote debugging").assertIsEnabled()
    }

    @Test @Config(sdk = [34])
    fun aFailureLeavesTheSessionBodyAlone() {
        val session = RemoteState.InSession(id, studio, System.currentTimeMillis())
        val failed = TurnOnState.Failed("Remote debugging didn't turn on. Try again.")
        rule.setContent { CaptureTheme(dark = false) { RemoteSection(view(adbReady = false, failed, state = session), null, actions) } }
        rule.onNodeWithText("It can see and control this phone.").assertIsDisplayed()
        rule.onNodeWithText("Remote debugging didn't turn on. Try again.").assertDoesNotExist()
        rule.onNodeWithText("Turn on remote debugging").assertDoesNotExist()
    }
}
