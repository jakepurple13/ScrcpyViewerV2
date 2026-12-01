package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * One line of the agent activity list: a tool call or a refused request. [summary] is short and never holds a secret
 * (no access key, no header values, no bodies). [tool] is the agent's name (MCP `clientInfo.name`), null when the
 * request was refused before any session existed.
 */
data class ActivityEvent(
    val time: Instant,
    val tool: String?,
    val call: String,
    val summary: String,
    val refused: Boolean,
)

/** What agents did, newest last; in memory only (cleared on quit), the last [MAX_EVENTS]. Safe from any thread. */
class AgentActivity {
    private val _events = MutableStateFlow<List<ActivityEvent>>(emptyList())
    val events: StateFlow<List<ActivityEvent>> = _events.asStateFlow()

    fun record(e: ActivityEvent) = _events.update { (it + e).takeLast(MAX_EVENTS) }

    companion object {
        const val MAX_EVENTS = 200
    }
}
