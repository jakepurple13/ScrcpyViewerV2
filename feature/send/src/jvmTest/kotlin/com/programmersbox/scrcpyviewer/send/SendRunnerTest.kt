package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.ShellResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SendRunnerTest {
    @Test
    fun notificationOkHeadline() = runTest {
        val shell = FakeShell()
        val r = NotificationRequest("a", "b")
        assertEquals(SendOutcome(true, "Notification posted", null), SendRunner(shell).send(r))
        assertEquals(listOf(r.deviceCommand()), shell.ran)
    }

    @Test
    fun errorLineIsTheHeadline() = runTest {
        val out = "Error: no such service\nmore detail"
        val o = SendRunner(FakeShell { ShellResult(out, 255, 1) }).send(NotificationRequest("a", "b"))
        assertFalse(o.ok)
        assertEquals("Error: no such service", o.headline)
        assertEquals(out, o.raw)
        val printed = SendRunner(FakeShell { ShellResult("Exception occurred while executing 'post':\njava.lang.X", 0, 1) })
            .send(NotificationRequest("a", "b"))
        assertFalse(printed.ok, "an error printed with exit 0 is still an error")
    }

    @Test
    fun transportFailureIsAnOutcome() = runTest {
        val o = SendRunner(FakeShell { throw java.io.IOException("device offline") }).send(NotificationRequest("a", "b"))
        assertEquals(SendOutcome(false, "device offline", null), o)
    }

    @Test
    fun sdkIsReadOnce() = runTest {
        val shell = FakeShell { ShellResult("34", 0, 1) }
        val runner = SendRunner(shell)
        assertEquals(34, runner.sdk())
        assertEquals(34, runner.sdk())
        assertEquals(listOf("getprop ro.build.version.sdk"), shell.ran)
    }

    @Test
    fun streamEndingWithoutAnExitIsAFailure() = runTest {
        val o = SendRunner(FakeShell { ShellResult("", null, 1) }).send(NotificationRequest("a", "b"))
        kotlin.test.assertFalse(o.ok)
        kotlin.test.assertEquals("Lost the phone before it answered", o.headline)
    }

    @Test
    fun timeoutSaysThePhoneDidNotAnswer() = runTest {
        val o = SendRunner(FakeShell { throw com.programmersbox.scrcpyviewer.adb.ShellTimeoutException() }).send(NotificationRequest("a", "b"))
        kotlin.test.assertFalse(o.ok)
        kotlin.test.assertEquals("The phone didn't answer in 30 s", o.headline)
    }
}
