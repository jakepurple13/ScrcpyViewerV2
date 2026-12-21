package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.ClashChoice
import com.programmersbox.scrcpyviewer.skins.label
import com.programmersbox.scrcpyviewer.skins.skinSlug
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The dialog the view model asked for: a clash, a refused import, a delete, or a failed action. */
@Composable
internal fun SkinDialogs(dialog: SkinDialog?, actions: SettingsActions) {
    when (dialog) {
        null -> Unit
        is SkinDialog.Clash -> AlertDialog(
            onDismissRequest = actions.onDismissSkinDialog,
            title = { Text("Replace ${dialog.name}?") },
            text = { Text("A skin named ${dialog.name} is already in your skins folder.") },
            dismissButton = { TextButton(actions.onDismissSkinDialog) { Text("Cancel") } },
            confirmButton = {
                Row2 {
                    TextButton({ actions.onResolveSkinClash(ClashChoice.KeepBoth) }) { Text("Keep both") }
                    TextButton({ actions.onResolveSkinClash(ClashChoice.Replace) }) { Text("Replace") }
                }
            },
        )
        is SkinDialog.Winamp -> WinampImportDialog(
            dialog, actions.onUseImportedSkin, actions.onOpenImportedSkin, actions.onDismissSkinDialog,
        )
        is SkinDialog.Refused -> AlertDialog(
            onDismissRequest = actions.onDismissSkinDialog,
            title = { Text("Can't import ${dialog.fileName}") },
            text = {
                val reason = (dialog.error?.label() ?: dialog.message ?: "The file isn't a skin").trimEnd('.')
                Text("$reason. Nothing was changed.")
            },
            confirmButton = { TextButton(actions.onDismissSkinDialog) { Text("OK") } },
        )
        is SkinDialog.ConfirmDelete -> AlertDialog(
            onDismissRequest = actions.onDismissSkinDialog,
            title = { Text("Delete ${dialog.name}?") },
            text = { Text("${dialog.fileName} is removed from the skins folder.") },
            dismissButton = { TextButton(actions.onDismissSkinDialog) { Text("Cancel") } },
            confirmButton = { TextButton(actions.onConfirmDeleteSkin) { Text("Delete") } },
        )
        is SkinDialog.Failed -> AlertDialog(
            onDismissRequest = actions.onDismissSkinDialog,
            title = { Text("Couldn't ${dialog.what.lowercase()}") },
            text = { Text(dialog.message) },
            confirmButton = { TextButton(actions.onDismissSkinDialog) { Text("OK") } },
        )
    }
}

/** Two buttons side by side in the dialog's confirm slot. */
@Composable
private fun Row2(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

/** Name and Start from for a new skin. Create is off while the name is blank. */
@Composable
internal fun NewSkinDialog(startFrom: List<String>, onCancel: () -> Unit, onCreate: (name: String, startFrom: String) -> Unit) {
    var name by remember { mutableStateOf("My skin") }
    var from by remember { mutableStateOf(startFrom.first()) }
    var menu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("New skin") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Box {
                    OutlinedButton({ menu = true }) { Text("Start from: $from", maxLines = 1) }
                    DropdownMenu(menu, { menu = false }) {
                        startFrom.forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = { from = option; menu = false })
                        }
                    }
                }
                Text(
                    "Creates ${skinSlug(name)}.json with \"extends\": \"$from\".",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
        confirmButton = { TextButton({ onCreate(name.trim(), from) }, enabled = name.isNotBlank()) { Text("Create") } },
    )
}
