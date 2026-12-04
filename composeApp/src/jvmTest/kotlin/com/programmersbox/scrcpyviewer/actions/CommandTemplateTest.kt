package com.programmersbox.scrcpyviewer.actions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommandTemplateTest {
    @Test
    fun `finds variables`() {
        assertEquals(
            listOf("package", "activity"),
            CommandTemplate.variables("pm clear {package} && am start {package}/{activity}"),
        )
    }

    @Test
    fun `ignores non-names`() {
        assertTrue(CommandTemplate.variables("echo {1x} { a } {}").isEmpty())
    }

    @Test
    fun `escapes braces`() {
        val cmd = "awk '{{print $1}}' {f}"
        assertEquals("awk '{print $1}' x", CommandTemplate.substitute(cmd, mapOf("f" to "x")))
        assertEquals(listOf("f"), CommandTemplate.variables(cmd))
    }

    @Test
    fun `leaves unknown values`() {
        assertEquals("1 {b}", CommandTemplate.substitute("{a} {b}", mapOf("a" to "1")))
    }

    private fun shell(cmd: String, value: String) = CommandTemplate.substituteForShell(cmd, mapOf("x" to value))

    @Test
    fun `shell values outside quotes are single-quoted`() {
        assertEquals("echo ';reboot'", shell("echo {x}", ";reboot"))
        assertEquals("echo 'it'\\''s'", shell("echo {x}", "it's"))
    }

    @Test
    fun `shell values inside single quotes can't close them`() {
        assertEquals("am start -d 'a;reboot'", shell("am start -d '{x}'", "a;reboot"))
        assertEquals("am start -d 'a'\\'';reboot;'\\'''", shell("am start -d '{x}'", "a';reboot;'"))
    }

    @Test
    fun `shell values inside double quotes can't expand`() {
        assertEquals("echo \"\\$(reboot)\"", shell("echo \"{x}\"", "\$(reboot)"))
        assertEquals("echo \"\\`reboot\\`\"", shell("echo \"{x}\"", "`reboot`"))
        assertEquals("echo \"a\\\\\\\"b\"", shell("echo \"{x}\"", "a\\\"b"))
    }

    @Test
    fun `shell quoting follows the template's quotes and escapes`() {
        // After a closed quote, and after an escaped quote (which opens nothing), the value is outside quotes again.
        assertEquals("echo 'a' ';x'", shell("echo 'a' {x}", ";x"))
        assertEquals("echo \\' ';x'", shell("echo \\' {x}", ";x"))
        // An escaped " inside double quotes doesn't close them; ' inside double quotes opens nothing.
        assertEquals("echo \"\\\" ' \\\$x\"",shell("echo \"\\\" ' {x}\"", "\$x"))
    }

    @Test
    fun `shell raw values go in as written`() {
        assertEquals(
            "am broadcast -a com.x.PING -p 'com.a'",
            CommandTemplate.substituteForShell(
                "am broadcast -a {action} -p {package}", mapOf("package" to "com.a"), raw = mapOf("action" to "com.x.PING"),
            ),
        )
        assertEquals("awk '{print}' 'v'", CommandTemplate.substituteForShell("awk '{{print}}' {x}", mapOf("x" to "v")))
    }
}
