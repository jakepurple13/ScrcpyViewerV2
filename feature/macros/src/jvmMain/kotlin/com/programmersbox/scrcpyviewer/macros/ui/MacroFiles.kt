package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.typedTextSteps
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/**
 * Export…: a checkbox per macro ([picked] checked at first), how many of the picked steps hold typed text and the
 * Leave typed text out switch (only when some do), then Export or Cancel.
 */
@Composable
internal fun ExportMacrosDialog(
    macros: List<StepsAction>,
    picked: Set<String>,
    onExport: (ids: Set<String>, leaveTypedTextOut: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var ids by remember { mutableStateOf(picked) }
    var leaveOut by remember { mutableStateOf(false) }
    val typed = typedTextSteps(macros.filter { it.id in ids })
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Export macros") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                macros.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clickable { ids = if (m.id in ids) ids - m.id else ids + m.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(m.id in ids, { ids = if (it) ids + m.id else ids - m.id })
                        Text(m.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (typed > 0) {
                    Text(
                        if (typed == 1) "1 step holds typed text." else "$typed steps hold typed text.",
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        Modifier.fillMaxWidth().clickable { leaveOut = !leaveOut },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Leave typed text out", Modifier.weight(1f))
                        Switch(leaveOut, { leaveOut = it })
                    }
                    Text(
                        "A step left out asks for its text when the macro plays, so passwords stay off the file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onExport(ids, leaveOut && typed > 0) }, enabled = ids.isNotEmpty()) { Text("Export") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
