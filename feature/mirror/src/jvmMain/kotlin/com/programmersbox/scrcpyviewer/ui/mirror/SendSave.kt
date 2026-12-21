package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.actions.ActionTemplate
import com.programmersbox.scrcpyviewer.actions.OutputTarget
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.TemplateGroup

/**
 * The Send tab's Save as quick action: a run-once action that runs [command] as previewed, opened in the new-action
 * editor like the Link segment's Save. Braces are doubled: the action runner reads `{name}` as a variable.
 */
fun sendTemplate(name: String, command: String): ActionTemplate = ActionTemplate(
    TemplateGroup.Intents, name, "",
    RunOnceAction(
        id = "send", name = name, icon = "send", command = command.replace("{", "{{").replace("}", "}}"),
        output = OutputTarget.Toast, confirm = false,
    ),
)
