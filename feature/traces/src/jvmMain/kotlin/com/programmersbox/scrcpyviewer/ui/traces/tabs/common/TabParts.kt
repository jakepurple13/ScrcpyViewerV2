package com.programmersbox.scrcpyviewer.ui.traces.tabs.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** What a table cell shows for a value the trace doesn't have. */
internal const val NoValue = "—"

/** A section's title on a tab's page. */
@Composable
internal fun Title(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleMedium)
}

/** A muted line on a tab's page, such as "No … in this trace" for a missing section. */
@Composable
internal fun Note(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
