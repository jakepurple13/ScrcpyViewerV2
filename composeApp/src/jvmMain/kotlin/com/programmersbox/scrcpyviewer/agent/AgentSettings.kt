package com.programmersbox.scrcpyviewer.agent

import kotlinx.serialization.Serializable

/** How much an AI agent may do on its own. */
enum class AgentControl { Off, Ask, Allow }

/** Settings for the local MCP server that lets AI agents use Scrcpy Vwr. Off by default. */
@Serializable
data class AgentSettings(
    val enabled: Boolean = false,
    val control: AgentControl = AgentControl.Ask,
    val allApps: Boolean = false,
    val clearAndSave: Boolean = true,
    val hideSecrets: Boolean = true,
    val extraSecretNames: List<String> = emptyList(),
    val bodyLimitKb: Int = 64,
    val port: Int = 47321,
    val portFallback: Boolean = true,
    /** The access key (a secret): never log it. Null until first generated. */
    val key: String? = null,
)

fun validPort(p: Int) = p in 1024..65535
