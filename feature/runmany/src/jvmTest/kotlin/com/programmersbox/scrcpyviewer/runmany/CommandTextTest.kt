package com.programmersbox.scrcpyviewer.runmany

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandTextTest {
    @Test
    fun splitsQuotedWords() {
        // The shell text: shell "echo a b" 'it'"'"'s'
        val text = "shell \"echo a b\" 'it'\"'\"'s'"
        assertEquals(listOf("shell", "echo a b", "it's"), splitAdbArgs(text))
    }

    @Test
    fun splitsEscapes() {
        assertEquals(listOf("a b", "say \"hi\"", "back\\slash", ""), splitAdbArgs("""a\ b "say \"hi\"" "back\\slash" ''"""))
        assertEquals(emptyList(), splitAdbArgs("   "))
    }

    @Test
    fun unclosedQuoteIsNull() = assertNull(splitAdbArgs("reverse 'tcp"))

    @Test
    fun unclosedQuoteIsRefused() = assertEquals(AdbCheck.Refused("A quote isn't closed."), checkAdb("shell \"ls"))

    @Test
    fun refusesDeviceFlags() {
        listOf("-s X reverse tcp:1 tcp:1", "-t 3 root", "-d root", "-e root", "-H h root", "-P 1 root", "-L x root")
            .forEach { assertEquals(AdbCheck.Refused("Scrcpy Vwr fills in each phone. Leave out -s."), checkAdb(it)) }
    }

    @Test
    fun refusesHostCommands() {
        listOf(
            "devices", "connect 1.2.3.4", "disconnect", "pair 1.2.3.4:5 123456", "start-server", "kill-server",
            "reconnect offline", "version", "help", "mdns check", "host-features",
        ).forEach { assertTrue(checkAdb(it) is AdbCheck.Refused, it) }
        assertEquals(AdbCheck.Refused("This adb command isn't for one phone."), checkAdb("devices"))
    }

    @Test
    fun allowsPerPhone() {
        listOf(
            "reverse tcp:8081 tcp:8081", "root", "logcat -c", "reconnect", "wait-for-device",
            "forward tcp:9222 localabstract:chrome_devtools_remote",
        ).forEach { assertTrue(checkAdb(it) is AdbCheck.Ok, it) }
        assertEquals(AdbCheck.Ok(listOf("logcat", "-d")), checkAdb("logcat -d"))
    }

    @Test
    fun shellMovesOver() = assertEquals(AdbCheck.MoveToShell("ls /sdcard"), checkAdb("shell ls /sdcard"))

    @Test
    fun shellKeepsQuotingWhenMovedOver() =
        assertEquals(AdbCheck.MoveToShell("echo 'a  b'"), checkAdb("  shell echo 'a  b'"))

    @Test
    fun riskyWords() {
        listOf(
            "rm -rf /sdcard/x", "pm clear com.a", "pm uninstall com.a", "uninstall com.a", "reboot", "wipe data",
            "format", "dd if=/dev/zero", "setprop persist.x 1", "settings delete global x",
        ).forEach { assertTrue(isRisky(it), it) }
        listOf("getprop ro.build.version.release", "pm list packages", "ls /sdcard/rmdir_notes", "logcat -c")
            .forEach { assertFalse(isRisky(it), it) }
    }
}
