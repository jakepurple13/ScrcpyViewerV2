package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.FactsSwitch
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.Histogram
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn

/** What the no-data card names when the trace has no frame timeline. */
const val FrameTimelineMissing = "Frame timeline"
const val FrameTimesTitle = "Frame times"
const val JankyFramesTitle = "Janky frames"
const val NoJankyFramesText = "No janky frames: every frame met its deadline."

/** "Showing the first N janky frames", over a capped table. */
fun jankyCapNote(shown: Int): String = "Showing the first $shown janky frames"

/** The janky-frame table's columns; a row is a frame and its place in the query's order (the table's key). */
private fun jankyColumns(startNs: Long): List<TableColumn<IndexedValue<JankyFrame>>> = listOf(
    TableColumn("Time", { formatSeconds(it.value.tsNs - startNs) }, { it.value.tsNs }, numeric = true, minWidth = 88.dp),
    TableColumn("Duration", { formatMillis(it.value.durNs) }, { it.value.durNs }, numeric = true, minWidth = 88.dp),
    TableColumn("Jank type", { it.value.jankType }, { it.value.jankType }, minWidth = 200.dp),
    TableColumn("Layer", { it.value.layer }, { it.value.layer }, minWidth = 240.dp),
    // A dropped display frame has no token (0).
    TableColumn("Frame", { if (it.value.frame > 0) it.value.frame.toString() else "—" }, { it.value.frame }, numeric = true, minWidth = 96.dp),
)

/**
 * Frames: the 50th, 90th and 99th percentile frame times side by side, how many frames were janky, the frame-time
 * histogram with the budget line, then the janky frames by time (a click jumps there on the Timeline via [onJump]).
 * A trace with no frame timeline ([load] answered null) shows the no-data card, whose button calls [onRecordAgain].
 * [startNs] is the trace's start, which the Time column counts from.
 *
 * The page scrolls; the table is as tall as the page, so once scrolled to it fills the view and scrolls its own rows.
 */
@Composable
internal fun FramesTab(
    load: FactsLoad<FramesFacts?>,
    startNs: Long,
    onJump: (Long) -> Unit,
    onRecordAgain: ((TraceSource) -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier) {
        val pageHeight = maxHeight
        FactsSwitch(load, Modifier.fillMaxSize()) { facts ->
            if (facts == null) {
                NoDataCard(
                    FrameTimelineMissing, recordsText(TraceSource.FrameTimeline), TraceSource.FrameTimeline, onRecordAgain,
                    Modifier.padding(16.dp),
                )
                return@FactsSwitch
            }
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(FrameTimesTitle, style = MaterialTheme.typography.titleMedium)
                    // Three equal tiles: they follow the width in the same frame and never reflow.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PercentileTile("p50", facts.p50Ns, Modifier.weight(1f))
                        PercentileTile("p90", facts.p90Ns, Modifier.weight(1f))
                        PercentileTile("p99", facts.p99Ns, Modifier.weight(1f))
                    }
                    Text(
                        "${facts.janky} of ${facts.count} frames janky",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (facts.janky > 0) MaterialTheme.colorScheme.error else muted,
                    )
                    Histogram(
                        facts.histogram,
                        marker = facts.budgetNs.toDouble(),
                        markerLabel = "${formatMillis(facts.budgetNs)} budget",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    facts.histogram.lastOrNull()?.let {
                        Text(
                            "Frames over ${formatMillis(it.fromNs)} are in the last bar.",
                            style = MaterialTheme.typography.bodySmall, color = muted,
                        )
                    }
                    Text(JankyFramesTitle, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (facts.jankyRows.isEmpty()) {
                    Text(NoJankyFramesText, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
                } else {
                    val rows = remember(facts) { facts.jankyRows.withIndex().toList() }
                    val columns = remember(startNs) { jankyColumns(startNs) }
                    DataTable(
                        rows, columns, key = { it.index },
                        modifier = Modifier.fillMaxWidth().height(pageHeight).padding(horizontal = 8.dp),
                        onRowClick = { onJump(it.value.tsNs) },
                        capNote = if (facts.janky > rows.size) jankyCapNote(rows.size) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun PercentileTile(label: String, ns: Long, modifier: Modifier) {
    Surface(modifier, shape = styledCorner(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(formatMillis(ns), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
