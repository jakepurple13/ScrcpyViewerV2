package com.programmersbox.scrcpyviewer.agent

/** What agents do on a background session, for the Agents screen (a mirror window shows it in its agent chip). */
data class SessionActivity(
    /** The agents the user allowed here, in order. */
    val agents: List<String> = emptyList(),
    /** Each agent's last action ("tap", "took a screenshot"). */
    val lastAction: Map<String, String> = emptyMap(),
    val recording: AgentRecordingNote? = null,
    /** A question waits for the user's answer on a notification. */
    val asking: Boolean = false,
    /** The agents whose question waits, oldest first, as a person reads them ("Claude Code"). */
    val askingAgents: List<String> = emptyList(),
)
