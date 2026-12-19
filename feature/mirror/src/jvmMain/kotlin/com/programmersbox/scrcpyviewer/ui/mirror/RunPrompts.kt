package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.CommandTemplate
import com.programmersbox.scrcpyviewer.actions.PendingRun
import kotlinx.coroutines.flow.first
import com.programmersbox.scrcpyviewer.actions.Variable
import com.programmersbox.scrcpyviewer.actions.VariableKind

/** Longest app list drawn at once; the search field narrows it. */

/**
 * The dialog for the pending run-once action: the variable form while [PendingRun.needsValues], then the confirm
 * dialog. Both name the action; neither shows its command.
 */
@Composable
fun RunPrompts(state: QuickActionsUiState, onEvent: (QuickActionEvent) -> Unit) {
    val prompt = state.prompt ?: return
    if (prompt.needsValues) PromptVariablesDialog(prompt, state.packages, onEvent) else ConfirmRunDialog(prompt, onEvent)
}

@Composable
private fun PromptVariablesDialog(prompt: PendingRun, packages: List<String>?, onEvent: (QuickActionEvent) -> Unit) {
    val action = prompt.action
    val names = remember(action) { CommandTemplate.variables(action.command) }
    VariablesDialog(
        title = action.name,
        variables = names.associateWith { action.variables[it] ?: Variable(label = it) },
        initialValues = prompt.values,
        packages = packages,
        onLoadPackages = { onEvent(QuickActionEvent.LoadPackages(includeSystem = it)) },
        onRun = { onEvent(QuickActionEvent.PromptValues(it)) },
        onCancel = { onEvent(QuickActionEvent.PromptCancel) },
    )
}

@Composable
private fun ConfirmRunDialog(prompt: PendingRun, onEvent: (QuickActionEvent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onEvent(QuickActionEvent.PromptCancel) },
        modifier = Modifier.reportsSheetFocus(),
        title = { Text("Run ${prompt.action.name}?") },
        confirmButton = { TextButton(onClick = { onEvent(QuickActionEvent.PromptConfirm) }) { Text("Run") } },
        dismissButton = { TextButton(onClick = { onEvent(QuickActionEvent.PromptCancel) }) { Text("Cancel") } },
    )
}

