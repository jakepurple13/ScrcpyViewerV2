package com.programmersbox.scrcpyviewer.actions

/**
 * A run-once action waiting for the user: the variable prompt while [needsValues], then the confirm dialog while
 * [needsConfirm]. [values] prefill the prompt and, once entered, are what runs.
 */
data class PendingRun(val action: RunOnceAction, val needsValues: Boolean, val needsConfirm: Boolean, val values: Map<String, String>)

/**
 * Gets [action] ready to run: each variable in its command takes its [remembered] value, else its default, else "".
 * It asks for values when the command has any, and to confirm when the action says so or an AI made it.
 */
fun prepareRun(action: RunOnceAction, remembered: (name: String) -> String?): PendingRun {
    val names = CommandTemplate.variables(action.command)
    val values = names.associateWith { name -> remembered(name) ?: action.variables[name]?.default.orEmpty() }
    return PendingRun(
        action,
        needsValues = names.isNotEmpty(),
        needsConfirm = action.confirm || action.source == ActionSource.Ai,
        values = values,
    )
}
