package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Duration
import java.time.Instant

/**
 * One line of the agent activity list: a tool call or a refused request. [summary] is short and never holds a secret
 * (no access key, no header values, no bodies). [tool] is the agent's name (MCP `clientInfo.name`), null when the
 * request was refused before any session existed. [count] is how many times a repeated refusal happened (see
 * [AgentActivity.record]); [time] is the latest. [id] is given by [AgentActivity.record] and kept when a repeat updates
 * the line, so a list can follow one line as its count grows.
 */
data class ActivityEvent(
    val time: Instant,
    val tool: String?,
    val call: String,
    val summary: String,
    val refused: Boolean,
    val count: Int = 1,
    val id: Long = 0,
)

/** What agents did, newest last; in memory only (cleared on quit), the last [MAX_EVENTS]. Safe from any thread. */
class AgentActivity {
    private val _events = MutableStateFlow<List<ActivityEvent>>(emptyList())
    private val nextId = java.util.concurrent.atomic.AtomicLong(1)
    val events: StateFlow<List<ActivityEvent>> = _events.asStateFlow()

    /**
     * Adds [e]. An event repeating one of the same tool, call, summary and outcome within [COALESCE_MS] of it updates
     * that line (count + 1, latest time, moved to the end) instead, so a client retrying a wrong key, or an agent
     * polling the same read, can't flood the list.
     */
    fun record(e: ActivityEvent) = _events.update { list ->
        val i = list.indexOfLast { it.refused == e.refused && it.tool == e.tool && it.call == e.call && it.summary == e.summary }
        val prior = list.getOrNull(i)
        if (prior != null && Duration.between(prior.time, e.time).toMillis() in 0 until COALESCE_MS) {
            list.filterIndexed { j, _ -> j != i } + prior.copy(time = e.time, count = prior.count + e.count)
        } else {
            (list + e.copy(id = nextId.getAndIncrement())).takeLast(MAX_EVENTS)
        }
    }

    companion object {
        const val MAX_EVENTS = 200

        /** Repeats of one event within this long of the last make one line. */
        const val COALESCE_MS = 5_000L
    }
}
