package com.programmersbox.scrcpyviewer.actions

/** `{name}` variables in run-once commands; `{{` and `}}` are literal braces. */
object CommandTemplate {
    private val name = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /** Distinct variable names, in first-appearance order. */
    fun variables(command: String): List<String> {
        val found = LinkedHashSet<String>()
        scan(command) { variable, _ -> found += variable; null }
        return found.toList()
    }

    /** Replaces known variables as-is; unknown ones stay as `{name}`; `{{`/`}}` become `{`/`}`. */
    fun substitute(command: String, values: Map<String, String>): String =
        scan(command) { variable, _ -> values[variable] }

    /**
     * Fills variables for the shell, or null when [quoted] values can't be placed safely. [quoted] values (from someone
     * other than the command's author) stay one literal word: outside quotes they are single-quoted; inside '…' each '
     * closes, escapes and reopens; inside "…" `\`, `"`, `$` and backticks are backslash-escaped. [raw] values go in as
     * written. Where a variable sits is read from the command as built, [raw] values included, with sh's quotes,
     * backslash escapes and `#` comments.
     *
     * With [quoted] values it refuses (null) what this can't model: a value holding NUL, CR or LF; a variable in a
     * comment, after a backslash or after `$`; a heredoc (`<<`), `$'…'`, backticks, `${…}`, `$((…))`, `((`, `[[`,
     * words that evaluate text ([EVALUATES]: `eval`, `sh -c`, `source`, `test`, a pipe into a shell, …), or `$(…)` inside
     * double quotes anywhere in the command as built; and quotes left open at the end. With no [quoted] values it is
     * [substitute].
     */
    fun substituteForShell(command: String, quoted: Map<String, String>, raw: Map<String, String> = emptyMap()): String? {
        if (quoted.isEmpty()) return substitute(command, raw)
        if (quoted.values.any { v -> v.any { it == '\u0000' || it == '\r' || it == '\n' } }) return null
        // Checked on the command as built (defaults in, agent values as a plain word): a default can bring syntax in.
        val built = substitute(command, raw + quoted.mapValues { "v" })
        if (UNMODELLED.any { it in built } || EVALUATES.containsMatchIn(built)) return null
        val sh = ShellScan()
        val out = StringBuilder()
        var i = 0
        while (i < command.length) {
            val c = command[i]
            val end = if (c == '{' && !command.startsWith("{{", i)) command.indexOf('}', i + 1) else -1
            val candidate = if (end > i) command.substring(i + 1, end) else null
            if (candidate != null && name.matches(candidate) && (candidate in quoted || candidate in raw)) {
                val value = quoted[candidate]
                if (value == null) {
                    // The user's own text: as written, and it moves the quote state as the shell would see it.
                    val text = raw.getValue(candidate)
                    out.append(text)
                    text.forEach(sh::feed)
                } else {
                    if (!sh.canPlace) return null
                    val text = escapeFor(sh.quote, value)
                    out.append(text)
                    sh.placed(text)
                }
                i = end + 1
                continue
            }
            val step = if (c == '{' && command.startsWith("{{", i) || c == '}' && command.startsWith("}}", i)) 2 else 1
            out.append(c)
            sh.feed(c)
            i += step
        }
        return if (sh.closed) out.toString() else null
    }

    /** Shell syntax whose quoting [ShellScan] doesn't follow. */
    private val UNMODELLED = listOf("<<", "$'", "`", "\${", "$((", "[[", "((")

    /**
     * Words that may run a correctly quoted value as code, matched conservatively: `eval`, `let`, `source`, `xargs`,
     * `typeset`, `integer`, `test` and `[` (mksh evaluates `-eq`'s sides as arithmetic); flags ending in c (`sh -c`,
     * `sh -ec`, `bash -lc`, `su -c`); `.` as a command; and a pipe into a shell (`| sh`, `| bash`, `| su`, `| mksh`).
     */
    private val EVALUATES = Regex(
        listOf(
            """(^|[\s;&|()])(eval|let|source|xargs|typeset|integer|test|\[|-[A-Za-z]*c)($|[\s;&|()])""",
            """(^|[;&|()]|\b(then|do|else)\s)\s*\.($|\s)""",
            """\|\s*(\S*/)?(sh|bash|su|mksh)($|[\s;&|()])""",
        ).joinToString("|"),
    )

    private enum class ShellQuote { None, Single, Double }

    /** sh's quoting, one character at a time: quotes, backslash escapes, `#` comments, `$`. */
    private class ShellScan {
        var quote = ShellQuote.None
            private set
        private var escaped = false
        private var comment = false
        private var afterDollar = false
        private var prev: Char? = null

        /** `$(…)` inside double quotes starts a fresh quoting context this doesn't follow. */
        private var substInDouble = false

        /** A value can go here: not in a comment, not after a backslash or a `$`. */
        val canPlace: Boolean get() = !comment && !escaped && !afterDollar

        /** Every quote closed and nothing unfollowed: a comment running to the end is fine. */
        val closed: Boolean get() = !substInDouble && (comment || quote == ShellQuote.None && !escaped)

        fun feed(c: Char) {
            val dollar = c == '$' && !escaped && !comment && quote != ShellQuote.Single
            when {
                comment -> if (c == '\n') comment = false
                escaped -> escaped = false
                quote == ShellQuote.None -> when (c) {
                    '\\' -> escaped = true
                    '\'' -> quote = ShellQuote.Single
                    '"' -> quote = ShellQuote.Double
                    '#' -> if (prev.let { it == null || it.isWhitespace() || it in WORD_BREAKS }) comment = true
                }
                quote == ShellQuote.Single -> if (c == '\'') quote = ShellQuote.None
                else -> when (c) {
                    '\\' -> escaped = true
                    '"' -> quote = ShellQuote.None
                    '(' -> if (afterDollar) substInDouble = true
                }
            }
            afterDollar = dollar
            prev = c
        }

        /** [text], escaped for [quote], went in: the state is as before it. */
        fun placed(text: String) {
            afterDollar = false
            prev = text.lastOrNull() ?: prev
        }

        companion object {
            private const val WORD_BREAKS = ";&|()<>"
        }
    }

    private fun escapeFor(quote: ShellQuote, value: String): String = when (quote) {
        ShellQuote.None -> "'" + value.replace("'", "'\\''") + "'"
        ShellQuote.Single -> value.replace("'", "'\\''")
        ShellQuote.Double -> buildString {
            for (ch in value) {
                if (ch == '\\' || ch == '"' || ch == '$' || ch == '`') append('\\')
                append(ch)
            }
        }
    }

    private fun scan(command: String, onVariable: (name: String, raw: String) -> String?): String {
        val out = StringBuilder()
        var i = 0
        while (i < command.length) {
            val c = command[i]
            when {
                c == '{' && command.startsWith("{{", i) -> { out.append('{'); i += 2 }
                c == '}' && command.startsWith("}}", i) -> { out.append('}'); i += 2 }
                c == '{' -> {
                    val end = command.indexOf('}', i + 1)
                    val candidate = if (end > i) command.substring(i + 1, end) else null
                    if (candidate != null && name.matches(candidate)) {
                        val raw = command.substring(i, end + 1)
                        out.append(onVariable(candidate, raw) ?: raw)
                        i = end + 1
                    } else {
                        out.append(c); i++
                    }
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}
