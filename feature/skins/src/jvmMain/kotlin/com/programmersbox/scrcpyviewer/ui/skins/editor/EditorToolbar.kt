package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.ui.common.BarItem
import com.programmersbox.scrcpyviewer.ui.common.BarSpacer
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.PriorityBar
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** Under this width Code and Light / Dark always sit in the overflow menu. */
private val FoldModeAndCodeBelow = 700.dp

/** One lambda per toolbar button and menu item. */
data class EditorActions(
    val onPickSkin: (SkinEntry) -> Unit,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val onToggleMode: () -> Unit,
    val onToggleCode: () -> Unit,
    val onSave: () -> Unit,
    val onDuplicateToEdit: () -> Unit,
    val onDuplicate: () -> Unit,
    val onExport: () -> Unit,
    val onReveal: () -> Unit,
    val onRevert: () -> Unit,
)

/**
 * The editor's toolbar: the skin picker, Undo, Redo, Light / Dark, Code and Save (a sample has Duplicate to edit
 * instead), then ⋮ with Duplicate, Export…, Show in folder and Revert to saved. It is a [PriorityBar]; the picker's
 * menu and ⋮ sit outside it. Under 700 dp Code and Light / Dark are always in the bar's overflow menu. While the
 * draft has unsaved edits Duplicate and Export… are disabled ("Save first"): both use the saved file.
 */
@Composable
fun EditorToolbar(
    state: SkinEditorState,
    skins: List<SkinEntry>,
    actions: EditorActions,
    modifier: Modifier = Modifier,
    platform: OpenPlatform = OpenPlatform.current(),
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        val narrow = maxWidth < FoldModeAndCodeBelow
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                PriorityBar(
                    items = listOf(
                        BarItem("picker", 90, "Skin: ${state.name}", { pickerOpen = true }) {
                            TextButton(onClick = { pickerOpen = true }) {
                                Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                                Text(" ▾")
                            }
                        },
                        BarItem("undo", 80, "Undo", actions.onUndo.takeIf { state.canUndo }) {
                            TextButton(onClick = actions.onUndo, enabled = state.canUndo) { Text("Undo") }
                        },
                        BarItem("redo", 79, "Redo", actions.onRedo.takeIf { state.canRedo }) {
                            TextButton(onClick = actions.onRedo, enabled = state.canRedo) { Text("Redo") }
                        },
                        BarSpacer,
                        BarItem("mode", 30, if (state.previewDark) "Dark" else "Light", actions.onToggleMode) {
                            TextButton(onClick = actions.onToggleMode) { Text(if (state.previewDark) "Dark" else "Light") }
                        },
                        BarItem("code", 40, "Code", actions.onToggleCode) {
                            TextButton(onClick = actions.onToggleCode) { Text("Code") }
                        },
                        if (state.readOnly) {
                            BarItem("save", 100, "Duplicate to edit", actions.onDuplicateToEdit) {
                                Button(onClick = actions.onDuplicateToEdit) { Text("Duplicate to edit") }
                            }
                        } else {
                            val canSave = state.dirty && !state.saving
                            BarItem("save", 100, "Save", actions.onSave.takeIf { canSave }) {
                                Button(onClick = actions.onSave, enabled = canSave) { Text("Save") }
                            }
                        },
                    ),
                    forcedFolded = if (narrow) setOf("mode", "code") else null,
                    gap = 4.dp,
                )
                DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                    skins.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.name, fontWeight = if (entry.id == state.id) androidx.compose.ui.text.font.FontWeight.Bold else null) },
                            onClick = {
                                pickerOpen = false
                                actions.onPickSkin(entry)
                            },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { moreOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Skin actions") }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    val saveFirst = if (state.dirty) "Save first" else null
                    val close = { moreOpen = false }
                    MenuRow("Duplicate", !state.dirty, saveFirst, close, actions.onDuplicate)
                    MenuRow("Export…", !state.dirty, saveFirst, close, actions.onExport)
                    if (state.fileName != null) MenuRow(revealLabel(platform), true, null, close, actions.onReveal)
                    MenuRow("Revert to saved", state.dirty, null, close, actions.onRevert)
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, enabled: Boolean, note: String?, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label)
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        enabled = enabled,
        onClick = {
            close()
            onClick()
        },
    )
}
