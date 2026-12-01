package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.actions.AiTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

/** Until the installer lands: every tool shows Not added, adding says so, and Copy settings gives a generic entry. */
object StubAgentToolConfigs : AgentToolConfigs {
    const val NOT_YET = "Adding to AI tools comes in a later update. Use Copy settings for now."

    override fun status(tool: AiTool, url: String, key: String) = AgentConfigStatus.NotAdded

    override fun add(tool: AiTool, url: String, key: String): Result<String?> = Result.failure(UnsupportedOperationException(NOT_YET))

    override fun remove(tool: AiTool): Result<Unit> = Result.success(Unit)

    override fun snippet(url: String, key: String): String =
        """
        {
          "mcpServers": {
            "scrcpy-vwr": {
              "type": "http",
              "url": "$url",
              "headers": { "Authorization": "Bearer $key" }
            }
          }
        }
        """.trimIndent()
}

/** The agent server URL agents use on [port]. */
fun agentServerUrl(port: Int) = "http://127.0.0.1:$port/mcp"

/** What Settings › AI reads of the agent server and does to it. */
interface AgentAccess {
    val state: StateFlow<ServerState>
    val sessions: StateFlow<List<AgentSession>>
    val activity: StateFlow<List<ActivityEvent>>
    val configs: AgentToolConfigs

    /** Ends every live session; the server keeps listening. */
    fun disconnectAll()

    /** No server: always Off, nothing connected. For tests and previews. */
    object None : AgentAccess {
        override val state: StateFlow<ServerState> = MutableStateFlow(ServerState.Off)
        override val sessions: StateFlow<List<AgentSession>> = MutableStateFlow(emptyList())
        override val activity: StateFlow<List<ActivityEvent>> = MutableStateFlow(emptyList())
        override val configs: AgentToolConfigs = StubAgentToolConfigs
        override fun disconnectAll() = Unit
    }
}

/** The app's [AgentServer] and [AgentActivity]. */
class AppAgentAccess(
    private val server: AgentServer,
    agentActivity: AgentActivity,
    override val configs: AgentToolConfigs,
) : AgentAccess {
    override val state: StateFlow<ServerState> get() = server.state
    override val sessions: StateFlow<List<AgentSession>> get() = server.sessions
    override val activity: StateFlow<List<ActivityEvent>> = agentActivity.events
    override fun disconnectAll() = server.disconnectAll()
}
