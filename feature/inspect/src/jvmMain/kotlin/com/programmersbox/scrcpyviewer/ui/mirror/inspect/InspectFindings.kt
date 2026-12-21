package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** An agent's accessibility check of a phone: who ran it and what it found. */
data class AgentCheck(val agent: String, val run: A11yRun.Done)

/**
 * Agents' `check_accessibility` results by phone, for the Inspect tab's "Checked by <agent>" card. One app-wide store:
 * the agent writes, each mirror window's [A11yState] reads. The newest check of a phone replaces the last.
 */
class InspectFindings {
    private val byPhone = ConcurrentHashMap<String, MutableStateFlow<AgentCheck?>>()

    private fun flow(serial: String) = byPhone.computeIfAbsent(serial) { MutableStateFlow(null) }

    fun put(serial: String, agent: String, run: A11yRun.Done) {
        flow(serial).value = AgentCheck(agent, run)
    }

    fun of(serial: String): StateFlow<AgentCheck?> = flow(serial).asStateFlow()

    /** Dismisses [serial]'s agent check. */
    fun clear(serial: String) {
        flow(serial).value = null
    }
}
