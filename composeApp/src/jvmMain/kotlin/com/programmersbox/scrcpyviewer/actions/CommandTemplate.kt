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
     * Fills variables for the shell. [quoted] values (from someone other than the command's author) stay one literal
     * word wherever the variable sits: outside quotes they are single-quoted; inside '…' each ' closes, escapes and
     * reopens; inside "…" `\`, `"`, `$` and backticks are backslash-escaped. [raw] values go in as written. Where a
     * variable sits is read from [command] alone (backslash escapes count outside quotes and inside "…").
     */
    fun substituteForShell(command: String, quoted: Map<String, String>, raw: Map<String, String> = emptyMap()): String {
        var quote = ShellQuote.None
        var escaped = false
        val out = StringBuilder()
        var i = 0
        while (i < command.length) {
            val c = command[i]
            val end = if (c == '{' && !command.startsWith("{{", i)) command.indexOf('}', i + 1) else -1
            val candidate = if (end > i) command.substring(i + 1, end) else null
            if (candidate != null && name.matches(candidate) && (candidate in quoted || candidate in raw)) {
                out.append(quoted[candidate]?.let { escapeFor(quote, it) } ?: raw.getValue(candidate))
                escaped = false
                i = end + 1
                continue
            }
            val step = if (c == '{' && command.startsWith("{{", i) || c == '}' && command.startsWith("}}", i)) 2 else 1
            out.append(c)
            if (escaped) {
                escaped = false
            } else {
                when (quote) {
                    ShellQuote.None -> when (c) {
                        '\\' -> escaped = true
                        '\'' -> quote = ShellQuote.Single
                        '"' -> quote = ShellQuote.Double
                    }
                    ShellQuote.Single -> if (c == '\'') quote = ShellQuote.None
                    ShellQuote.Double -> when (c) {
                        '\\' -> escaped = true
                        '"' -> quote = ShellQuote.None
                    }
                }
            }
            i += step
        }
        return out.toString()
    }

    private enum class ShellQuote { None, Single, Double }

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
