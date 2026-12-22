package com.programmersbox.scrcpyviewer.repro.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.nio.file.Path
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/** The save sheet over the mirror window: [ReproSaveCard] in a dialog. */
@Composable
fun ReproSaveSheet(state: ReproSaveState, model: String, onSave: () -> Unit, onClose: () -> Unit, onTurnOn: () -> Unit, onOpen: (java.nio.file.Path) -> Unit = {}) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(dismissOnBackPress = state.canDismiss, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        ReproSaveCard(state, model, onSave, onClose, onTurnOn, onOpen)
    }
}

/**
 * The sheet's card: every source with a tick box and its size in this file, a What happened note, the total, and
 * Save; then the saved file with Open, Copy path, Show in folder and Share.
 */
@Composable
fun ReproSaveCard(state: ReproSaveState, model: String, onSave: () -> Unit, onClose: () -> Unit, onTurnOn: () -> Unit, onOpen: (java.nio.file.Path) -> Unit = {}) {
    val motion = !LocalReduceMotion.current
    Card(Modifier.padding(16.dp).widthIn(max = 520.dp).fillMaxWidth()) {
        AnimatedContent(
            state.phase is SavePhase.Saved,
            transitionSpec = {
                if (motion) fadeIn().togetherWith(fadeOut()).using(androidx.compose.animation.SizeTransform { _, _ -> layoutSpring() })
                else fadeIn(androidx.compose.animation.core.snap()).togetherWith(fadeOut(androidx.compose.animation.core.snap()))
            },
            label = "reproSheet",
        ) { saved ->
            if (saved) SavedView(state, onClose, onOpen) else EditView(state, model, onSave, onClose, onTurnOn)
        }
    }
}

@Composable
private fun EditView(state: ReproSaveState, model: String, onSave: () -> Unit, onClose: () -> Unit, onTurnOn: () -> Unit) {
    val saving = state.phase == SavePhase.Saving
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Save a repro", style = MaterialTheme.typography.titleLarge)
        Text(
            "What $model did in the kept minute, and what is read now.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // In a short window the list gives up its room first, so the note and Save stay in view.
        Column(Modifier.weight(1f, fill = false).heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            state.rows.forEach { row -> SourceLine(row, enabled = !saving, onToggle = { state.toggle(row.part) }, onTurnOn = onTurnOn) }
        }
        OutlinedTextField(
            value = state.note, onValueChange = { state.note = it }, enabled = !saving,
            label = { Text("What happened") }, modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        (state.phase as? SavePhase.Failed)?.let {
            Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "About ${megabytes(state.totalBytes)}, plus what is read now",
                Modifier.weight(1f).widthIn(min = 160.dp).align(Alignment.CenterVertically),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onClose, enabled = !saving) { Text("Cancel") }
            Button(onClick = onSave, enabled = !saving) {
                if (saving) CircularProgressIndicator(Modifier.padding(end = 8.dp).heightIn(max = 16.dp).widthIn(max = 16.dp), strokeWidth = 2.dp)
                Text("Save")
            }
        }
    }
}

@Composable
private fun SourceLine(row: SourceRow, enabled: Boolean, onToggle: () -> Unit, onTurnOn: () -> Unit) {
    val dim = if (row.enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(row.ticked, enabled = enabled && row.enabled, role = Role.Checkbox) { onToggle() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = row.ticked, onCheckedChange = null, enabled = enabled && row.enabled)
        Spacer(Modifier.padding(start = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(row.label, style = MaterialTheme.typography.bodyLarge, color = if (row.enabled) MaterialTheme.colorScheme.onSurface else dim)
            val detail = row.reason ?: row.cost
            if (detail != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = dim, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (row.turnOn) TextButton(onClick = onTurnOn) { Text("Turn on") }
                }
            }
        }
        row.sizeBytes?.takeIf { row.ticked }?.let {
            Text(megabytes(it), style = MaterialTheme.typography.bodySmall, color = dim, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SavedView(state: ReproSaveState, onClose: () -> Unit, onOpen: (java.nio.file.Path) -> Unit) {
    val file = (state.phase as? SavePhase.Saved)?.file ?: return
    val share = rememberShareLauncher()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Repro saved", style = MaterialTheme.typography.titleLarge)
        Text(file.fileName.toString(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Saved to Downloads › Scrcpy Vwr", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.bugReportLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onOpen(file) }) { Text("Open") }
            // The app's clipboard carries text: the path pastes into a chat, a terminal or a ticket.
            OutlinedButton(onClick = {
                scope.launch { runCatching { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(java.awt.datatransfer.StringSelection(file.toString()))) } }
            }) { Text("Copy path") }
            OutlinedButton(onClick = { revealInFolder(file) }) { Text("Show in folder") }
            OutlinedButton(onClick = { share.share { file(file.toString(), "application/zip") } }) { Text("Share") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = onClose) { Text("Done") }
        }
    }
}

private fun megabytes(bytes: Long): String = when {
    bytes < 100_000 -> "${(bytes / 1_000.0).roundToLong().coerceAtLeast(1)} KB"
    else -> "%.1f MB".format(bytes / 1_000_000.0)
}
