package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import kotlinx.serialization.Serializable

/** [kind] is "toggle" (on, off, read) or "once" (command, variables). */
@Serializable
data class ActionDto(
    val id: String,
    val name: String,
    val kind: String,
    val command: String?,
    val on: String?,
    val off: String?,
    val read: String?,
    val variables: List<String>,
)

@Serializable
data class ActionListDto(val actions: List<ActionDto>)

/** `list_actions`: the user's quick actions. Takes no phone: actions belong to the user, not a device. */
internal fun AgentToolsImpl.actionTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_actions",
        "Lists the user's quick actions: toggles (on, off and read commands) and run-once commands (with their " +
            "variable names). It only reads; it never runs one.",
        schema(),
        readOnly = true, switch = AgentSwitch.ActionsList,
    ) {
        // Macros aren't commands; agents get them with their own tools later.
        val actions = phone.actions().filterNot { it is StepsAction }.map {
            when (it) {
                is ToggleAction -> ActionDto(it.id, it.name, "toggle", null, it.on, it.off, it.read, emptyList())
                is RunOnceAction -> ActionDto(it.id, it.name, "once", it.command, null, null, null, it.variables.keys.toList())
                is StepsAction -> error("filtered out above")
            }
        }
        ok(ActionListDto(actions), "${actions.size} actions")
    }
}
