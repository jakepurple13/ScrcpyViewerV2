package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.traces.record.label

/** The no-data card's first line: what [missing] names isn't in the trace. */
fun noDataText(missing: String): String = "$missing isn't in this trace."

/**
 * The no-data card's second line (without its full stop): the presets that record [source], quoted (their names can
 * hold "and"), or how to tick it by hand when none does.
 */
fun recordsText(source: TraceSource): String {
    val presets = TracePreset.entries.filter { source in it.sources }.map { "\u201c${it.label}\u201d" }
    return when (presets.size) {
        0 -> "Tick ${source.label} under Custom when you record"
        1 -> "The ${presets.single()} preset records it"
        else -> "The ${presets.dropLast(1).joinToString(", ")} and ${presets.last()} presets record it"
    }
}

/** The no-data card's button: record again with [source] ticked. */
fun recordAgainText(source: TraceSource): String = "Record again with ${source.label}"

/**
 * A tab's card for a trace without its data, in a dashed outline: "<[missing]> isn't in this trace.", then
 * "<[records]>." (which preset or source records it), then "Record again with <[source]>", which calls
 * [onRecordAgain] with [source]. No button without [source] or [onRecordAgain] (no phone can record).
 */
@Composable
fun NoDataCard(
    missing: String,
    records: String,
    source: TraceSource?,
    onRecordAgain: ((TraceSource) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val outline = scheme.outline
    Column(
        modifier.fillMaxWidth()
            .drawBehind {
                val r = 12.dp.toPx()
                drawRoundRect(
                    outline, cornerRadius = CornerRadius(r, r),
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(noDataText(missing), style = MaterialTheme.typography.titleSmall)
        Text("$records.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        if (source != null && onRecordAgain != null) {
            OutlinedButton(onClick = { onRecordAgain(source) }, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Outlined.Timeline, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(recordAgainText(source), Modifier.padding(start = 8.dp))
            }
        }
    }
}
