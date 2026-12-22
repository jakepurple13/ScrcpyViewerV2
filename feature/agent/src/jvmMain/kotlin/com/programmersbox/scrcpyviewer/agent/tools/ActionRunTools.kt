package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.ActionSource
import com.programmersbox.scrcpyviewer.actions.CommandTemplate
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.bool
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What `run_action` answers: the command's output (cut to [MAX_OUTPUT] characters, with a note when it was). */
@Serializable
data class ActionRunDto(val name: String, val output: String, val note: String? = null)

private const val MAX_OUTPUT = 8 * 1024
private const val CHIP_NAME = 60

/** `run_action`: runs one of the user's quick actions on the phone, as its mirror window would. */
internal fun AgentToolsImpl.actionRunTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "run_action",
        "Runs one of the user's quick actions (see list_actions) on the phone by id or exact name, and answers its " +
            "output (at most $MAX_OUTPUT characters). A toggle needs on: true runs its on command, false its off " +
            "command, and takes no values. A run-once action's {variables} take values, else the action's defaults; " +
            "values are inserted quoted for the shell, so each stays one literal word. Values are filled only into plain command words; " +
            "actions whose command evaluates text (eval, sh -c, arithmetic) take no values from agents. An action " +
            "marked confirm, or one an agent made or changed, asks the user every time.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "id" to str("The action's id from list_actions. Used before name when both are given."),
            "name" to str("The action's exact name, when id is left out."),
            "on" to bool("For a toggle: true to turn it on, false to turn it off."),
            "values" to buildJsonObject {
                put("type", "object")
                put("additionalProperties", buildJsonObject { put("type", "string") })
                put(
                    "description",
                    "For a run-once action: a value per variable name, e.g. {\"package\": \"com.example.app\"}. " +
                        "Inserted quoted for the shell.",
                )
            },
        ),
        readOnly = false, switch = AgentSwitch.RunActions,
    ) {
        val action = findAction(phone.actions())
        val (command, verb) = when (action) {
            is ToggleAction -> {
                if (stringMap("values") != null) throw BadArgs("Toggles take no values.")
                val on = bool("on") ?: throw BadArgs("Pass on: true runs ${action.name}'s on command, false its off command.")
                (if (on) action.on else action.off) to "run ${action.name.take(CHIP_NAME)} (${if (on) "on" else "off"})"
            }
            is RunOnceAction -> substitute(action, stringMap("values").orEmpty()) to "run ${action.name.take(CHIP_NAME)}"
            is StepsAction -> return@tool AgentToolsImpl.Reply.Error("\"${action.name}\" is a macro, not a quick action. Use play_macro.", "macro")
        }
        // A confirm action, or one an agent wrote or changed, gets one prompt for this run alone; the others go
        // through the usual gate.
        val askEveryTime = action is RunOnceAction && action.confirm || action.source == ActionSource.Ai
        val gated = if (askEveryTime) confirmEveryTime(AgentSwitch.RunActions, verb) else change(AgentSwitch.RunActions, verb)
        val serial = gated.serialOr { return@tool it }
        // In a subshell on its own line: the whole command's errors are kept, and neither an `exit` nor a trailing
        // #comment can hide the exit code.
        val (out, exit) = runWithExit(serial, "( $command\n)")
        if (exit != 0) return@tool failed("${action.name} failed", out, exit, serial)
        val text = out.trim()
        val dto = if (text.length > MAX_OUTPUT) {
            // Never half an emoji: a high surrogate at the cut goes too.
            val end = if (text[MAX_OUTPUT - 1].isHighSurrogate()) MAX_OUTPUT - 1 else MAX_OUTPUT
            ActionRunDto(action.name, text.take(end), "Showing the first $end of ${text.length} characters.")
        } else {
            ActionRunDto(action.name, text)
        }
        ok(dto, "$serial · ran ${action.name.take(CHIP_NAME)}")
    }
}

/** The action named by `id`, else by exact `name`; refuses with the actions' names when there is none. */
private fun AgentToolsImpl.Call.findAction(actions: List<CustomAction>): CustomAction {
    val id = string("id")
    val name = string("name")
    val names = actions.joinToString { "\"${it.name}\"" }.ifEmpty { "none yet" }
    if (id == null && name == null) throw BadArgs("Pass id or name (see list_actions). Actions: $names.")
    val found = actions.firstOrNull { if (id != null) it.id == id else it.name == name }
    if (found != null) return found
    val asked = when {
        id != null && name != null -> "with id \"${id.take(CHIP_NAME)}\" (id is used before name when both are given)"
        id != null -> "with id \"${id.take(CHIP_NAME)}\""
        else -> "named \"${name.orEmpty().take(CHIP_NAME)}\""
    }
    throw BadArgs("No quick action $asked. Actions: $names.")
}

/**
 * [action]'s command with its variables filled: the agent's [values] quoted for where each variable sits in the
 * command, else the user's defaults as written (as the mirror window runs them). A variable with neither, or a value
 * for a variable the command doesn't have, is refused by name.
 */
private fun substitute(action: RunOnceAction, values: Map<String, String>): String {
    val variables = CommandTemplate.variables(action.command)
    val unknown = values.keys - variables.toSet()
    if (unknown.isNotEmpty()) {
        val known = if (variables.isEmpty()) "it has no variables" else "its variables are ${variables.joinToString()}"
        throw BadArgs("${action.name} has no variable ${unknown.joinToString { it.take(CHIP_NAME) }}: $known.")
    }
    val defaults = variables.filter { it !in values }.associateWith { action.variables[it]?.default.orEmpty() }
    val missing = defaults.filterValues { it.isEmpty() }.keys
    if (missing.isNotEmpty()) {
        val them = if (missing.size == 1) "it" else "them"
        throw BadArgs("Pass values for ${missing.joinToString()}: ${action.name} has no default for $them.")
    }
    values.entries.firstOrNull { (_, v) -> v.any { it == '\u0000' || it == '\r' || it == '\n' } }?.let { (k, _) ->
        throw BadArgs("The value for ${k.take(CHIP_NAME)} can't hold a line break or NUL.")
    }
    return CommandTemplate.substituteForShell(action.command, values, raw = defaults) ?: throw BadArgs(TOO_COMPLEX)
}

private const val TOO_COMPLEX =
    "This action's command is too complex to fill safely; leave out values or ask the user to run it."
