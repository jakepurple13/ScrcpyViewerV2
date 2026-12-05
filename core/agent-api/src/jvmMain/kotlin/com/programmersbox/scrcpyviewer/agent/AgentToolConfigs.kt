package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.actions.AiTool

/** Whether an AI tool's own settings point at this app's agent server. */
enum class AgentConfigStatus { NotAdded, Added, NeedsUpdate }

/**
 * Adds the agent server to AI tools' user settings (Settings › AI › Connect a tool). [url] is
 * `http://127.0.0.1:<port>/mcp`; [key] the access key, sent as `Authorization: Bearer <key>`. Every call reads or
 * writes files: call it off the UI thread.
 */
interface AgentToolConfigs {
    fun status(tool: AiTool, url: String, key: String): AgentConfigStatus

    /** Adds or updates the entry. Success holds a note for the user (e.g. the file was made owner-only), or null. */
    fun add(tool: AiTool, url: String, key: String): Result<String?>

    fun remove(tool: AiTool): Result<Unit>

    /** Settings text to paste into a tool by hand; holds the key. */
    fun snippet(url: String, key: String): String
}
