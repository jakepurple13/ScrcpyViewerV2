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
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.LabeledBar
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.barsStacked
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.rememberBarGrowth
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.FactsSwitch
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn

/** What the no-data card names when the trace has no scheduling data. */
const val CpuSchedMissing = "CPU scheduling"
const val PerCoreTitle = "Use per core"
const val ByProcessTitle = "CPU time by process"
const val FreqTitle = "Time at each frequency"
const val TopThreadsTitle = "Top threads"

/** "Showing the top N processes", over a capped table. */
fun processesCapNote(shown: Int): String = "Showing the top $shown processes"

/** "Showing the top N threads", over a capped table. */
fun threadsCapNote(shown: Int): String = "Showing the top $shown threads"

/** A cell with no value (no process, or no thread states to tell the runnable time). */
private const val NoValue = "—"

/** The by-process table's columns; [busyNs] is all the CPUs' busy time, which the Share column divides by. */
private fun processColumns(busyNs: Long): List<TableColumn<ProcessCpu>> = listOf(
    TableColumn("Process", { it.name }, { it.name }, minWidth = 240.dp),
    TableColumn("PID", { it.pid?.toString() ?: NoValue }, { it.pid ?: -1L }, numeric = true, minWidth = 72.dp),
    TableColumn("CPU time", { formatMillis(it.cpuNs) }, { it.cpuNs }, numeric = true, minWidth = 104.dp),
    TableColumn(
        "Share", { formatShare(if (busyNs > 0) it.cpuNs.toDouble() / busyNs else 0.0) }, { it.cpuNs },
        numeric = true, minWidth = 80.dp,
    ),
)

private val threadColumns: List<TableColumn<ThreadCpu>> = listOf(
    TableColumn("Thread", { it.name }, { it.name }, minWidth = 200.dp),
    TableColumn("TID", { it.tid?.toString() ?: NoValue }, { it.tid ?: -1L }, numeric = true, minWidth = 72.dp),
    TableColumn("Process", { it.process ?: NoValue }, { it.process.orEmpty() }, minWidth = 220.dp),
    TableColumn("Running", { formatMillis(it.runningNs) }, { it.runningNs }, numeric = true, minWidth = 104.dp),
    TableColumn("Runnable", { r -> r.runnableNs?.let(::formatMillis) ?: NoValue }, { it.runnableNs ?: -1L }, numeric = true, minWidth = 104.dp),
)

/**
 * CPU: each core's use as a bar (its share of the trace's span spent running threads other than the idle task), CPU
 * time by process, each cluster's time at each frequency as bars, then the busiest threads with their running and
 * runnable time. A trace with neither scheduling nor cpufreq ([load] answered null) shows the no-data card, whose
 * button calls [onRecordAgain]; one with cpufreq only shows the card above its frequencies.
 *
 * The page scrolls; each table is as tall as its rows, at most the page, so a long one fills the view and scrolls its
 * own rows. The bars grow in once when the page shows (at once under reduce motion), and switch between label beside
 * and label above on the layout spring as the width crosses [barsStacked].
 */
@Composable
internal fun CpuTab(
    load: FactsLoad<CpuFacts?>,
    onRecordAgain: ((TraceSource) -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier) {
        val pageHeight = maxHeight
        val stacked = barsStacked(maxWidth - 32.dp)
        FactsSwitch(load, Modifier.fillMaxSize()) { facts ->
            val card: @Composable () -> Unit = {
                NoDataCard(
                    CpuSchedMissing, recordsText(TraceSource.Scheduling), TraceSource.Scheduling, onRecordAgain,
                    Modifier.padding(16.dp),
                )
            }
            if (facts == null) {
                card()
                return@FactsSwitch
            }
            CpuPage(facts, stacked, pageHeight, card)
        }
    }
}

@Composable
private fun CpuPage(facts: CpuFacts, stacked: Boolean, pageHeight: Dp, noSched: @Composable () -> Unit) {
    val growth = rememberBarGrowth()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (facts.perCore.isEmpty()) {
            noSched()
        } else {
            Section(PerCoreTitle) {
                for (core in facts.perCore) {
                    LabeledBar("CPU ${core.cpu}", formatShare(core.fraction.toDouble()), core.fraction, stacked, growth = growth)
                }
            }
            Title(ByProcessTitle, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
            val busy = remember(facts) { facts.perCore.sumOf { it.busyNs } }
            val columns = remember(busy) { processColumns(busy) }
            DataTable(
                facts.byProcess, columns, key = { it.upid },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                capNote = if (facts.processesCapped) processesCapNote(facts.byProcess.size) else null,
                maxHeight = pageHeight,
            )
        }
        if (facts.freqResidency.isNotEmpty()) {
            Section(FreqTitle, Modifier.padding(top = 8.dp)) {
                for (cluster in facts.freqResidency) {
                    Text(cluster.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = muted)
                    val total = cluster.freqs.sumOf { it.ns }
                    for (f in cluster.freqs) {
                        val share = if (total > 0) f.ns.toDouble() / total else 0.0
                        LabeledBar(
                            formatFreq(f.khz), "${formatSeconds(f.ns)} · ${formatShare(share)}", share.toFloat(), stacked,
                            growth = growth,
                        )
                    }
                }
            }
        }
        if (facts.topThreads.isNotEmpty()) {
            Title(TopThreadsTitle, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
            DataTable(
                facts.topThreads, threadColumns, key = { it.utid },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                capNote = if (facts.threadsCapped) threadsCapNote(facts.topThreads.size) else null,
                maxHeight = pageHeight,
            )
        }
    }
}

@Composable
private fun Title(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleMedium)
}

/** A titled run of bars, inset from the page's edges. */
@Composable
private fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(title, Modifier)
        content()
    }
}
