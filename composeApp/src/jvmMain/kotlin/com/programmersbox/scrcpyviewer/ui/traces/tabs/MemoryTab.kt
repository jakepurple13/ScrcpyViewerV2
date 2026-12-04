package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.FactsSwitch
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.LineChart
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn

/** What the no-data card names when the trace has no memory data at all. */
const val MemoryMissing = "Memory data"
const val RssTitle = "RSS by process"
const val SystemTitle = "System memory"
const val LmksTitle = "Low-memory kills"
const val GcTitle = "Garbage collection"
const val AtEndTitle = "Memory at the end"

/** A section's note when the trace has data for other sections but not for it. */
const val NoRssText = "No process memory counters in this trace"
const val NoSystemText = "No system memory counters in this trace"
const val NoLmksText = "No low-memory kills in this trace"
const val NoGcsText = "No GC events in this trace"

/** Under the RSS chart when more processes have an RSS than it draws. */
fun rssChartNote(shown: Int): String = "The $shown processes with the highest peak. Every process is in $AtEndTitle."

/** "Showing the first N kills", over a capped table. */
fun lmksCapNote(shown: Int): String = "Showing the first $shown kills"

/** "Showing the first N GC events", over a capped table. */
fun gcsCapNote(shown: Int): String = "Showing the first $shown GC events"

/** A cell with no value (not recorded). */
private const val NoValue = "—"

private fun lmkColumns(startNs: Long): List<TableColumn<IndexedValue<Lmk>>> = listOf(
    TableColumn("Time", { formatSeconds(it.value.tsNs - startNs) }, { it.value.tsNs }, numeric = true, minWidth = 88.dp),
    TableColumn("Process", { it.value.process }, { it.value.process }, minWidth = 240.dp),
    TableColumn("PID", { it.value.pid?.toString() ?: NoValue }, { it.value.pid ?: -1L }, numeric = true, minWidth = 72.dp),
    TableColumn("oom_adj", { it.value.oomAdj?.toString() ?: NoValue }, { it.value.oomAdj ?: Long.MIN_VALUE }, numeric = true, minWidth = 88.dp),
    TableColumn("Reason", { it.value.reason ?: NoValue }, { it.value.reason.orEmpty() }, minWidth = 200.dp),
)

private fun gcColumns(startNs: Long): List<TableColumn<IndexedValue<GcEvent>>> = listOf(
    TableColumn("Time", { formatSeconds(it.value.tsNs - startNs) }, { it.value.tsNs }, numeric = true, minWidth = 88.dp),
    TableColumn("Process", { it.value.process }, { it.value.process }, minWidth = 240.dp),
    TableColumn("Type", { it.value.type ?: NoValue }, { it.value.type.orEmpty() }, minWidth = 120.dp),
    TableColumn("Duration", { formatMillis(it.value.durNs) }, { it.value.durNs }, numeric = true, minWidth = 96.dp),
    TableColumn("Freed", { r -> r.value.freedMb?.let { formatMb(it * 1_000_000) } ?: NoValue }, { it.value.freedMb ?: -1.0 }, numeric = true, minWidth = 88.dp),
    TableColumn("Paused", { r -> r.value.pausedNs?.let(::formatMillis) ?: NoValue }, { it.value.pausedNs ?: -1L }, numeric = true, minWidth = 88.dp),
)

private fun bytes(v: Long?): String = v?.let { formatMb(it.toDouble()) } ?: NoValue

private val atEndColumns: List<TableColumn<ProcessMemory>> = listOf(
    TableColumn("Process", { it.name }, { it.name }, minWidth = 240.dp),
    TableColumn("PID", { it.pid?.toString() ?: NoValue }, { it.pid ?: -1L }, numeric = true, minWidth = 72.dp),
    TableColumn("RSS", { bytes(it.rssBytes) }, { it.rssBytes }, numeric = true, minWidth = 88.dp),
    TableColumn("Anon", { bytes(it.anonBytes) }, { it.anonBytes ?: -1L }, numeric = true, minWidth = 88.dp),
    TableColumn("File", { bytes(it.fileBytes) }, { it.fileBytes ?: -1L }, numeric = true, minWidth = 88.dp),
    TableColumn("Swap", { bytes(it.swapBytes) }, { it.swapBytes ?: -1L }, numeric = true, minWidth = 88.dp),
    TableColumn("oom_adj", { it.oomAdj?.toString() ?: NoValue }, { it.oomAdj ?: Long.MIN_VALUE }, numeric = true, minWidth = 88.dp),
)

/**
 * Memory: RSS over time for the processes with the highest peaks, the system's available (or free) memory over time,
 * the low-memory kills and GC events by time (a click jumps there on the Timeline via [onJump]), then each process's
 * memory at the end. A trace with none of these ([load] answered null) shows the no-data card, whose button calls
 * [onRecordAgain]; a section the trace lacks says so in a line of its own. [startNs] is the trace's start, which the
 * Time columns count from.
 *
 * The page scrolls; each table is as tall as its rows, at most the page, so a long one fills the view and scrolls its
 * own rows. The charts follow the width in the same frame.
 */
@Composable
internal fun MemoryTab(
    load: FactsLoad<MemoryFacts?>,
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
                    MemoryMissing, recordsText(TraceSource.MemoryCounters), TraceSource.MemoryCounters, onRecordAgain,
                    Modifier.padding(16.dp),
                )
                return@FactsSwitch
            }
            MemoryPage(facts, startNs, pageHeight, onJump)
        }
    }
}

@Composable
private fun MemoryPage(facts: MemoryFacts, startNs: Long, pageHeight: Dp, onJump: (Long) -> Unit) {
    val inset = Modifier.padding(horizontal = 16.dp)
    val tableModifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(RssTitle, inset)
        if (facts.rssSeries.isEmpty()) {
            Note(NoRssText, inset)
        } else {
            LineChart(facts.rssSeries, facts.rangeNs, { formatMb(it) }, inset)
            if (facts.atEnd.size > facts.rssSeries.size) Note(rssChartNote(facts.rssSeries.size), inset)
        }

        Title(SystemTitle, inset.padding(top = 8.dp))
        val system = facts.systemFree
        if (system == null) {
            Note(NoSystemText, inset)
        } else {
            LineChart(listOf(system), facts.rangeNs, { formatMb(it) }, inset)
        }

        Title(LmksTitle, inset.padding(top = 8.dp))
        if (facts.lmks.isEmpty()) {
            Note(NoLmksText, inset)
        } else {
            val rows = remember(facts) { facts.lmks.withIndex().toList() }
            val columns = remember(startNs) { lmkColumns(startNs) }
            DataTable(
                rows, columns, key = { it.index }, modifier = tableModifier,
                onRowClick = { onJump(it.value.tsNs) },
                capNote = if (facts.lmksCapped) lmksCapNote(rows.size) else null,
                maxHeight = pageHeight,
            )
        }

        Title(GcTitle, inset.padding(top = 8.dp))
        if (facts.gcs.isEmpty()) {
            Note(NoGcsText, inset)
        } else {
            val rows = remember(facts) { facts.gcs.withIndex().toList() }
            val columns = remember(startNs) { gcColumns(startNs) }
            DataTable(
                rows, columns, key = { it.index }, modifier = tableModifier,
                onRowClick = { onJump(it.value.tsNs) },
                capNote = if (facts.gcsCapped) gcsCapNote(rows.size) else null,
                maxHeight = pageHeight,
            )
        }

        Title(AtEndTitle, inset.padding(top = 8.dp))
        if (facts.atEnd.isEmpty()) {
            Note(NoRssText, inset)
        } else {
            DataTable(
                facts.atEnd, atEndColumns, key = { it.upid }, modifier = tableModifier,
                capNote = if (facts.atEndCapped) processesCapNote(facts.atEnd.size) else null,
                maxHeight = pageHeight,
            )
        }
    }
}

@Composable
private fun Title(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Note(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
