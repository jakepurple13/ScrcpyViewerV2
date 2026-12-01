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
    val bodyLimitKb: Int = DEFAULT_BODY_LIMIT_KB,
    val port: Int = DEFAULT_PORT,
    val portFallback: Boolean = true,
    /** The access key (a secret): never log it. Null until first generated. */
    val key: String? = null,
) {
    /** Port and body limit back to defaults when a hand-edited file holds an unsupported value. */
    fun normalized(): AgentSettings = copy(
        port = if (validPort(port)) port else DEFAULT_PORT,
        bodyLimitKb = if (bodyLimitKb in BODY_LIMITS_KB) bodyLimitKb else DEFAULT_BODY_LIMIT_KB,
    )

    /** Never includes [key]. */
    override fun toString(): String =
        "AgentSettings(enabled=$enabled, control=$control, allApps=$allApps, clearAndSave=$clearAndSave, " +
            "hideSecrets=$hideSecrets, extraSecretNames=$extraSecretNames, bodyLimitKb=$bodyLimitKb, " +
            "port=$port, portFallback=$portFallback, key=${if (key == null) "null" else "***"})"
}

const val DEFAULT_PORT = 47321
const val DEFAULT_BODY_LIMIT_KB = 64
val BODY_LIMITS_KB = listOf(16, 64, 256)

fun validPort(p: Int) = p in 1024..65535
