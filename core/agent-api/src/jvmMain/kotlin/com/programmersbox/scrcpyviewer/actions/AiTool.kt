package com.programmersbox.scrcpyviewer.actions

/** An AI tool that reads skills from a folder under the user's home. */
enum class AiTool(val label: String, val skillsDir: String, val markerDir: String) {
    Claude("Claude Code", ".claude/skills", ".claude"),
    Gemini("Gemini CLI", ".gemini/skills", ".gemini"),
    Codex("Codex", ".agents/skills", ".codex"),
    Grok("Grok CLI", ".grok/skills", ".grok"),
}
