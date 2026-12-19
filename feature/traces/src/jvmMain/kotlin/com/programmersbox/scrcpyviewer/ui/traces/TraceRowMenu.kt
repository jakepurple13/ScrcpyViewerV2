package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel

const val OpenTraceText = "Open"
const val RenameTraceText = "Rename…"
const val DeleteTraceText = "Delete…"
const val RemoveFromListText = "Remove from list"

/** Why Rename and Delete are off for a trace inside a report. */
const val InReportTooltip = "This trace lives inside its bug report"

/** What the row menu's items do; [onShare] is null where the platform can't share. */
internal class TraceRowActions(
    val onOpen: () -> Unit,
    val onOpenWindow: () -> Unit,
    val onPerfetto: () -> Unit,
    val onRename: () -> Unit,
    val onReveal: () -> Unit,
    val onShare: (() -> Unit)?,
    val onDelete: () -> Unit,
)

/**
 * A row's right-click menu: Open, Open in new window (with its shortcut), Open in Perfetto UI, Rename…, Show in
 * Finder (Explorer / file manager), Share…, then Delete… ("Remove from list" for an opened file, which is kept). A
 * trace inside a report has Rename and Delete off, with [InReportTooltip]. Each item closes the menu first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TraceRowMenu(expanded: Boolean, onDismiss: () -> Unit, entry: TraceEntry, actions: TraceRowActions) {
    val inReport = entry.group == TraceGroup.InReports
    fun run(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }

    @Composable
    fun Item(label: String, enabled: Boolean = true, trailing: String? = null, action: () -> Unit) {
        val item = @Composable {
            DropdownMenuItem(
                text = { Text(label, maxLines = 1) },
                onClick = run(action),
                enabled = enabled,
                trailingIcon = trailing?.let {
                    { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                },
            )
        }
        if (!enabled && inReport) TooltipArea(tooltip = { LabelTooltip(InReportTooltip) }) { item() } else item()
    }

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Item(OpenTraceText, action = actions.onOpen)
        Item(OpenInNewWindowText, trailing = openInWindowShortcut(), action = actions.onOpenWindow)
        Item(OpenInPerfettoText, action = actions.onPerfetto)
        HorizontalDivider()
        Item(RenameTraceText, enabled = !inReport, action = actions.onRename)
        Item(revealLabel(OpenPlatform.current()), action = actions.onReveal)
        actions.onShare?.let { share -> Item(ShareTraceText, action = share) }
        HorizontalDivider()
        Item(if (entry.group == TraceGroup.Opened) RemoveFromListText else DeleteTraceText, enabled = !inReport, action = actions.onDelete)
    }
}
