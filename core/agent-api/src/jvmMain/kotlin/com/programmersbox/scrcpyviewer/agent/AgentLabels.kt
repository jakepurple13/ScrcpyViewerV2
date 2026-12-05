package com.programmersbox.scrcpyviewer.agent

/** Friendly names for the MCP client names agents send (`clientInfo.name`); anything else shows as sent. */
object AgentLabels {
    private val known = mapOf(
        "claude-code" to "Claude Code",
        "gemini-cli" to "Gemini CLI",
        "gemini-cli-mcp-client" to "Gemini CLI",
        "codex" to "Codex",
        "codex-mcp-client" to "Codex",
        "grok" to "Grok CLI",
        "grok-cli" to "Grok CLI",
    )

    /** Longest label or tool id shown or logged. */
    const val MAX_CHARS = 40

    /** The friendly name for [tool], or [tool] made safe to show: no control or format characters, at most [MAX_CHARS]. */
    fun label(tool: String): String = known[tool.trim().lowercase()] ?: clean(tool)

    /**
     * [raw] (an agent-supplied name) without control, format (bidi) or line characters, runs of spaces made one, cut
     * at [MAX_CHARS]; blank gives "Unknown tool".
     */
    fun clean(raw: String): String {
        val kept = raw.map { ch ->
            when {
                Character.isISOControl(ch) || ch == '\u2028' || ch == '\u2029' -> ' '
                Character.getType(ch) == Character.FORMAT.toInt() -> null
                else -> ch
            }
        }.filterNotNull().joinToString("").replace(Regex("\\s+"), " ").trim()
        return kept.take(MAX_CHARS).trim().ifEmpty { "Unknown tool" }
    }
}
