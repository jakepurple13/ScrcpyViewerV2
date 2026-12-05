package com.programmersbox.scrcpyviewer.actions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    @Test
    fun `an apostrophe in a comment doesn't open a quote`() {
        assertEquals("echo hi # don't\necho ';echo PWNED'", shell("echo hi # don't\necho {x}", ";echo PWNED"))
        // # inside a word is not a comment.
        assertEquals("echo a#b ';x'", shell("echo a#b {x}", ";x"))
    }

    @Test
    fun `values the scanner can't place are refused`() {
        for ((template, value) in listOf(
            "echo hi # {x}" to "a\necho PWNED #",
            "echo hi # {x}" to "a",
            "cat <<EOF\n{x}\nEOF" to "\$(echo PWNED)",
            "cat <<'EOF'\n{x}\nEOF" to "a\nEOF\necho PWNED #",
            "echo \\{x}" to ";echo PWNED;'",
            "echo \"\\{x}\"" to "\"; echo PWNED; #",
            "echo \$'{x}'" to "\\';echo PWNED;#",
            "echo `echo {x}`" to "\$(echo PWNED)",
            "echo \${{x}}" to "(echo PWNED)",
            "echo \"\$(echo '{x}')\"" to "';echo PWNED;'",
            "echo \$(( {x} ))" to "1",
            "echo '{x}" to "a",
        )) {
            assertNull(shell(template, value), "refused: $template with $value")
        }
    }

    @Test
    fun `defaults can't bring in unmodelled syntax`() {
        for ((template, default, value) in listOf(
            Triple("echo {a}'{x}'", "$", "\\';echo PWNED;#"),
            Triple("echo {a}\"{x}\"{a}", "`", "\$(echo PWNED)"),
            Triple("echo {a} {x} ))", "$((", "a[\$(echo PWNED >&2)]"),
            Triple("{a}\n{x}\nEOF", "cat <<EOF", "\$(echo PWNED)"),
        )) {
            assertNull(
                CommandTemplate.substituteForShell(template, mapOf("x" to value), raw = mapOf("a" to default)),
                "refused: $template with a=$default",
            )
        }
    }

    @Test
    fun `commands that evaluate text take no values`() {
        for (template in listOf("eval {x}", "sh -c '{x}'", "su -c \"{x}\"", "[[ {x} -eq 0 ]]", "(( {x} ))", "let {x}", "echo a;eval {x}")) {
            assertNull(shell(template, "1"), "refused: $template")
        }
        // Through a default too.
        assertNull(CommandTemplate.substituteForShell("{a} {x}", mapOf("x" to "1"), raw = mapOf("a" to "eval")))
        // Defaults alone still run, and plain words that contain the names are fine.
        assertEquals("eval hi", CommandTemplate.substituteForShell("eval {x}", emptyMap(), raw = mapOf("x" to "hi")))
        assertEquals("echo evaluate 'v'", shell("echo evaluate {x}", "v"))
        assertEquals(
            "logcat --pid=\$(pidof -s 'com.a')",
            CommandTemplate.substituteForShell("logcat --pid=\$(pidof -s {package})", mapOf("package" to "com.a")),
        )
    }

    @Test
    fun `more ways to evaluate text take no values`() {
        val rows = listOf(
            "sh -ec '{x}'", // combined flags ending in c
            "bash -lc \"{x}\"",
            "su 0 -xc {x}",
            "source {x}",
            "xargs sh < {x}",
            "echo {x} | xargs",
            "typeset -i n={x}",
            "integer n={x}",
            "test {x} -eq 0", // arithmetic -eq evaluates on mksh
            "[ {x} -eq 0 ]",
            "if [ -n {x} ]; then echo y; fi",
            ". {x}",
            "cd /sdcard && . {x}",
            "true; . {x}",
            "echo {x} | sh",
            "echo {x}|bash",
            "echo {x} | su",
            "echo {x} | mksh -s",
            "echo {x} | /system/bin/sh",
        )
        for (template in rows) assertNull(shell(template, "1"), "refused: $template")
        // Plain words that only look alike still fill.
        assertEquals("ls . 'v'", shell("ls . {x}", "v"))
        assertEquals("echo testing 'v' | grep sh", shell("echo testing {x} | grep sh", "v"))
        assertEquals(
            "logcat --pid=\$(pidof -s 'com.a')",
            CommandTemplate.substituteForShell("logcat --pid=\$(pidof -s {package})", mapOf("package" to "com.a")),
        )
    }

    @Test
    fun `a variable right after a dollar is refused`() {
        assertNull(CommandTemplate.substituteForShell("echo {d}{x}", mapOf("x" to "(echo PWNED)"), raw = mapOf("d" to "$")))
        assertNull(CommandTemplate.substituteForShell("echo \"{d}{x}\"", mapOf("x" to "(echo PWNED)"), raw = mapOf("d" to "$")))
    }

    @Test
    fun `line breaks and NUL in values are refused`() {
        for (v in listOf("a\nb", "a\rb", "a\u0000b")) assertNull(shell("echo {x}", v))
    }

    @Test
    fun `defaults move the quote state`() {
        // it's leaves a quote open, so the value would sit inside it: refused.
        assertNull(
            CommandTemplate.substituteForShell("echo {a} {x}", mapOf("x" to ";echo PWNED;'"), raw = mapOf("a" to "it's")),
        )
        // A default that opens a quote and one that closes it: the value between them is inside single quotes.
        assertEquals(
            "echo 'a '\\''c' 'd'",
            CommandTemplate.substituteForShell("echo {a}{x}{b} 'd'", mapOf("x" to "'c"), raw = mapOf("a" to "'a ", "b" to "'")),
        )
    }

    @Test
    fun `defaults alone run as written`() {
        assertEquals("cat <<EOF\nhi\nEOF", CommandTemplate.substituteForShell("cat <<EOF\n{x}\nEOF", emptyMap(), raw = mapOf("x" to "hi")))
    }

    /** What `/bin/sh -c` prints for [cmd]. */
    private fun sh(cmd: String): String {
        val p = ProcessBuilder("/bin/sh", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().decodeToString()
        p.waitFor()
        return out
    }

    @Test
    fun `values come out of a real shell literally`() {
        if (System.getProperty("os.name").startsWith("Windows")) return
        val hostile = "a';echo PWNED;'\"\$(echo PWNED)`echo PWNED`\\ \$HOME #x"
        for (template in listOf("printf %s {x}", "printf %s '{x}'", "printf %s \"{x}\"", "printf %s x{x}y", "echo hi # don't\nprintf %s {x}")) {
            val cmd = assertNotNull(shell(template, hostile), template)
            val expected = when {
                template.startsWith("echo hi") -> "hi\n$hostile"
                "x{x}y" in template -> "x${hostile}y"
                else -> hostile
            }
            assertEquals(expected, sh(cmd), "$template → $cmd")
        }
        val withDefault = CommandTemplate.substituteForShell(
            "printf '%s|' {a} {x}", mapOf("x" to hostile), raw = mapOf("a" to "'x y'"),
        )
        assertEquals("x y|$hostile|", sh(assertNotNull(withDefault)))
    }
}
