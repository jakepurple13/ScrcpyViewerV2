package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinEntry
import com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode
import com.programmersbox.scrcpyviewer.skins.editor.PreviewMode
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.ui.common.BarItem
import com.programmersbox.scrcpyviewer.ui.common.BarSpacer
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.PriorityBar
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** Under this width the preview switch, Light / Dark and Code always sit in the overflow menu. */
private val FoldModeAndCodeBelow = 700.dp

private val InspectOptions = InspectOrCode.entries.map { SegmentOption(it, it.name) }

private val PreviewOptions = PreviewMode.entries.map { SegmentOption(it, previewLabel(it)) }

private fun previewLabel(mode: PreviewMode) = if (mode == PreviewMode.AllParts) "All parts" else "Devices screen"

/** One lambda per toolbar button and menu item. */
internal data class EditorActions(
    val onPickSkin: (SkinEntry) -> Unit,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val onToggleMode: () -> Unit,
    val setPreviewMode: (PreviewMode) -> Unit,
    val onToggleCode: () -> Unit,
    val setInspectOrCode: (InspectOrCode) -> Unit = {},
    val onSave: () -> Unit,
    val onDuplicateToEdit: () -> Unit,
    val onDuplicate: () -> Unit,
    val onExport: () -> Unit,
    val onReveal: () -> Unit,
    val onRevert: () -> Unit,
)

/**
 * The editor's toolbar: the skin picker, Undo, Redo, the All parts / Devices screen switch, Light / Dark, Code and Save (a sample has Duplicate to edit
 * instead), with ⋮ (the bar's overflow menu, always shown) holding Duplicate, Export…, Show in folder and Revert to
 * saved. [shape] is the editor layout's; Narrow swaps the Code button for the Inspect / Code switch. It is a [PriorityBar]; the picker's menu and ⋮ sit outside it. Under 700 dp the All parts / Devices screen switch, Light / Dark and Code are always
 * in ⋮, and the rest still folds as the bar narrows: the preview switch first, then Light / Dark, then Code, the picker, Redo and Undo. Save (or
 * Duplicate to edit) never folds. While the draft has unsaved edits Duplicate and Export… are disabled ("Save first"):
 * both use the saved file.
 */
@Composable
internal fun EditorToolbar(
    state: SkinEditorState,
    skins: List<SkinEntry>,
    actions: EditorActions,
    shape: EditorShape,
    modifier: Modifier = Modifier,
    platform: OpenPlatform = OpenPlatform.current(),
) {
    var pickerOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        val narrow = maxWidth < FoldModeAndCodeBelow
        // The layout's own shape decides, so the switch and the stacked inspector always agree.
        val stacked = shape == EditorShape.Narrow
        val modeLabel = if (state.previewDark) "Dark" else "Light"
        val otherPreview = if (state.previewMode == PreviewMode.AllParts) PreviewMode.DevicesScreen else PreviewMode.AllParts
        val otherPreviewLabel = previewLabel(otherPreview)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                // The larger the priority, the sooner it folds; 0 never folds.
                val items = buildList {
                    add(
                        BarItem("picker", 30, "Skin: ${state.name}", { pickerOpen = true }) {
                            TextButton(onClick = { pickerOpen = true }) {
                                Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                                Text(" ▾")
                            }
                        },
                    )
                    add(
                        BarItem("undo", 10, "Undo", actions.onUndo.takeIf { state.canUndo }) {
                            TextButton(onClick = actions.onUndo, enabled = state.canUndo) { Text("Undo") }
                        },
                    )
                    add(
                        BarItem("redo", 20, "Redo", actions.onRedo.takeIf { state.canRedo }) {
                            TextButton(onClick = actions.onRedo, enabled = state.canRedo) { Text("Redo") }
                        },
                    )
                    add(BarSpacer)
                    // Under 700 dp these two are ⋮ entries (menuExtras), so the rest of the bar still measures.
                    if (!narrow) {
                        add(
                            BarItem("preview", 55, otherPreviewLabel, { actions.setPreviewMode(otherPreview) }) {
                                AdaptiveSegmentedButtons(
                                    options = PreviewOptions,
                                    selected = state.previewMode,
                                    onSelect = actions.setPreviewMode,
                                    size = ControlSize.Full,
                                    wholeLabels = true,
                                )
                            },
                        )
                        add(
                            BarItem("mode", 50, modeLabel, actions.onToggleMode) {
                                TextButton(onClick = actions.onToggleMode) { Text(modeLabel) }
                            },
                        )
                        if (stacked) {
                            val other = if (state.inspectOrCode == InspectOrCode.Inspect) InspectOrCode.Code else InspectOrCode.Inspect
                            add(
                                BarItem("inspect", 40, other.name, { actions.setInspectOrCode(other) }) {
                                    AdaptiveSegmentedButtons(
                                        options = InspectOptions,
                                        selected = state.inspectOrCode,
                                        onSelect = actions.setInspectOrCode,
                                        size = ControlSize.Full,
                                        wholeLabels = true,
                                    )
                                },
                            )
                        } else {
                            add(
                                BarItem("code", 40, "Code", actions.onToggleCode) {
                                    TextButton(onClick = actions.onToggleCode) { Text("Code") }
                                },
                            )
                        }
                    }
                    if (state.readOnly) {
                        add(
                            BarItem("save", 0, "Duplicate to edit", actions.onDuplicateToEdit) {
                                Button(onClick = actions.onDuplicateToEdit) { Text("Duplicate to edit") }
                            },
                        )
                    } else {
                        val canSave = state.canSave
                        add(
                            BarItem("save", 0, "Save", actions.onSave.takeIf { canSave }) {
                                Button(onClick = actions.onSave, enabled = canSave) { Text("Save") }
                            },
                        )
                    }
                }
                PriorityBar(
                    items = items,
                    gap = 4.dp,
                    menuExtras = { close ->
                        if (narrow) {
                            MenuRow(modeLabel, true, null, close, actions.onToggleMode)
                            PreviewOptions.forEach { option ->
                                MenuCheckRow(option.label, option.value == state.previewMode, close) { actions.setPreviewMode(option.value) }
                            }
                            if (stacked) {
                                InspectOrCode.entries.forEach { option ->
                                    MenuCheckRow(option.name, option == state.inspectOrCode, close) { actions.setInspectOrCode(option) }
                                }
                            } else {
                                MenuRow("Code", true, null, close, actions.onToggleCode)
                            }
                            HorizontalDivider()
                        }
                        val saveFirst = if (state.dirty) "Save first" else null
                        MenuRow("Duplicate", !state.dirty, saveFirst, close, actions.onDuplicate)
                        MenuRow("Export…", !state.dirty, saveFirst, close, actions.onExport)
                        if (state.fileName != null) MenuRow(revealLabel(platform), true, null, close, actions.onReveal)
                        MenuRow("Revert to saved", state.dirty, null, close, actions.onRevert)
                    },
                )
                DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                    skins.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.name, fontWeight = if (entry.id == state.id) FontWeight.Bold else null) },
                            onClick = {
                                pickerOpen = false
                                actions.onPickSkin(entry)
                            },
                        )
                    }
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

/** A menu item with a check in front of the label when [checked]. */
@Composable
private fun MenuCheckRow(label: String, checked: Boolean, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (checked) "✓" else " ")
                Text(label)
            }
        },
        onClick = {
            close()
            onClick()
        },
    )
}
