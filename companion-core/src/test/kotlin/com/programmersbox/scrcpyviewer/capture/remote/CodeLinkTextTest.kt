package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.PairingCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The words both companion apps show while linking a computer with a code. */
class CodeLinkTextTest {
    private val code = PairingCode.parse("123456")!!
    private val now = 1_000_000L
    private val type = "On the computer, open Scrcpy Vwr › Devices › Pair over Wi-Fi › Remote and type:"
    private val expect = "New code in 1:42 · you'll be asked to allow the computer"
    private val allow = "After you allow the computer, Android asks \"Allow debugging?\". Tap Allow there too."
    private val adbOff = "Remote debugging is off on this device. The computer can link now, but it can't connect " +
        "until this device has been plugged into a computer and set up once."

    @Test
    fun showingCountsDown() {
        val lines = codeLinkLines(CodeLinkState.Showing(code, now + 102_000, adbReady = true), now, remoteOn = false)
        assertEquals(CodeLinkLines("Link a computer", "123 456", listOf(type, expect, allow)), lines)
        val late = codeLinkLines(CodeLinkState.Showing(code, now + 5_000, adbReady = true), now, remoteOn = false)
        assertEquals("New code in 0:05 · you'll be asked to allow the computer", late.body[1])
    }

    @Test
    fun codeCardNamesTheRealPath() {
        val lines = codeLinkLines(CodeLinkState.Showing(code, now + 102_000, adbReady = true), now, remoteOn = false)
        assertEquals("On the computer, open Scrcpy Vwr › Devices › Pair over Wi-Fi › Remote and type:", lines.body.first())
        assertEquals("Type it in Scrcpy Vwr · 1:42", watchCodeLine(CodeLinkState.Showing(code, now + 102_000, adbReady = true), now))
    }

    @Test
    fun codeCardWarnsAboutAllowDebugging() {
        val lines = codeLinkLines(CodeLinkState.Showing(code, now + 102_000, adbReady = false), now, remoteOn = false)
        assertEquals(allow, lines.body.last())
    }

    @Test
    fun adbOffLineOnlyWhenOff() {
        val off = codeLinkLines(CodeLinkState.Showing(code, now + 102_000, adbReady = false), now, remoteOn = false)
        assertEquals(listOf(type, expect, adbOff, allow), off.body)
    }

    @Test
    fun noteComesFirst() {
        val note = "You denied Studio. Here is a new code."
        val lines = codeLinkLines(CodeLinkState.Showing(code, now + 102_000, adbReady = true, note = note), now, remoteOn = false)
        assertEquals(listOf(note, type, expect, allow), lines.body)
    }

    @Test
    fun otherStates() {
        assertEquals(CodeLinkLines("Remote access", null, listOf("On")), codeLinkLines(CodeLinkState.Idle, now, remoteOn = true))
        assertEquals(CodeLinkLines("Remote access", null, listOf("Off")), codeLinkLines(CodeLinkState.Idle, now, remoteOn = false))
        assertEquals(
            CodeLinkLines("Allow Studio to connect?", null, listOf("Check that Studio shows 4821.")),
            codeLinkLines(CodeLinkState.Asking("Studio", "4821"), now, remoteOn = false),
        )
        assertEquals(
            CodeLinkLines("Linked to Studio", null, listOf("Studio can now reach this device from anywhere.", "Android will ask \"Allow debugging?\": tap Allow.")),
            codeLinkLines(CodeLinkState.Linked("Studio"), now, remoteOn = true),
        )
        assertNull(codeLinkLines(CodeLinkState.Unavailable("x"), now, remoteOn = false).big)
    }

    @Test fun screenStaysOnWhileACodeOrPromptIsUp() {
        // A screen that times out stops the activity, which ends the code mid-typing or mid-prompt.
        val code = PairingCode.parse("482913")!!
        assertEquals(true, keepsScreenOn(CodeLinkState.Showing(code, 0, true)))
        assertEquals(true, keepsScreenOn(CodeLinkState.Asking("Studio", "4821")))
        assertEquals(false, keepsScreenOn(CodeLinkState.Idle))
        assertEquals(false, keepsScreenOn(CodeLinkState.Linked("Studio")))
        assertEquals(false, keepsScreenOn(CodeLinkState.Unavailable("x")))
    }
}
