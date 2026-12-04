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
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.formatDurationNs
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.FactsSwitch
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.LineChart
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn

/** What the no-data card names when the trace has no power data at all. */
const val PowerMissing = "Power data"
const val LevelTitle = "Battery level"
const val CurrentTitle = "Battery current"
const val RailsTitle = "Power rails"
const val WakelocksTitle = "Wakelocks"

/** A section's note when the trace has data for other sections but not for it. */
const val NoLevelText = "No battery level in this trace"
const val NoCurrentText = "No battery current in this trace"
const val NoWakelocksText = "No wakelocks in this trace"

/** The rails section on a trace without rails: most phones don't expose them, so it says so rather than "missing". */
const val NoRailsText = "This phone doesn't expose power rails, so the trace has none. Pixels and a few other phones do."

/** Under the current chart: which way the sign goes differs between phones. */
const val CurrentNote = "Whether charging reads above or below 0 depends on the phone."

/** Under the rails table: what the numbers are. */
fun railsNote(spanNs: Long): String = "Energy each rail used over ${formatDurationNs(spanNs)}, and its average power."

/** "Showing the N longest-held wakelocks", over a capped table. */
fun wakelocksCapNote(shown: Int): String = "Showing the $shown longest-held wakelocks"

private val railColumns: List<TableColumn<RailEnergy>> = listOf(
    TableColumn("Rail", { it.name }, { it.name }, minWidth = 200.dp),
    TableColumn("Subsystem", { it.subsystem ?: "—" }, { it.subsystem.orEmpty() }, minWidth = 140.dp),
    TableColumn("Energy", { formatEnergy(it.energyUj) }, { it.energyUj }, numeric = true, minWidth = 104.dp),
    TableColumn("Avg power", { r -> r.averageMw?.let(::formatPower) ?: "—" }, { it.averageMw ?: -1.0 }, numeric = true, minWidth = 104.dp),
)

private val wakelockColumns: List<TableColumn<IndexedValue<Wakelock>>> = listOf(
    TableColumn("Tag", { it.value.tag }, { it.value.tag }, minWidth = 240.dp),
    TableColumn("Owner", { it.value.owner }, { it.value.owner }, minWidth = 220.dp),
    TableColumn("Count", { it.value.count.toString() }, { it.value.count }, numeric = true, minWidth = 72.dp),
    TableColumn("Held", { formatMillis(it.value.totalNs) }, { it.value.totalNs }, numeric = true, minWidth = 96.dp),
)

/**
 * Power: the battery's level and current over time, the energy each power rail used (biggest first; a phone without
 * rails gets a line saying so), then the wakelocks held, longest first (a click jumps to the first hold on the
 * Timeline via [onJump]). A trace with none of these ([load] answered null) shows the no-data card, naming the
 * Battery and power preset, whose button calls [onRecordAgain]; a section the trace lacks says so in a line of its
 * own.
 *
 * The page scrolls; each table is as tall as its rows, at most the page, so a long one fills the view and scrolls its
 * own rows. The charts follow the width in the same frame.
 */
@Composable
internal fun PowerTab(
    load: FactsLoad<PowerFacts?>,
    onJump: (Long) -> Unit,
    onRecordAgain: ((TraceSource) -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier) {
        val pageHeight = maxHeight
        FactsSwitch(load, Modifier.fillMaxSize()) { facts ->
            if (facts == null) {
                NoDataCard(
                    PowerMissing, recordsText(TraceSource.BatteryCounters), TraceSource.BatteryCounters, onRecordAgain,
                    Modifier.padding(16.dp),
                )
                return@FactsSwitch
            }
            PowerPage(facts, pageHeight, onJump)
        }
    }
}

@Composable
private fun PowerPage(facts: PowerFacts, pageHeight: Dp, onJump: (Long) -> Unit) {
    val inset = Modifier.padding(horizontal = 16.dp)
    val tableModifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title(LevelTitle, inset)
        val level = facts.level
        if (level == null) {
            Note(NoLevelText, inset)
        } else {
            LineChart(listOf(level), facts.rangeNs, ::formatPercent, inset)
        }

        Title(CurrentTitle, inset.padding(top = 8.dp))
        val current = facts.current
        if (current == null) {
            Note(NoCurrentText, inset)
        } else {
            LineChart(listOf(current), facts.rangeNs, ::formatCurrent, inset)
            Note(CurrentNote, inset)
        }

        Title(RailsTitle, inset.padding(top = 8.dp))
        if (facts.rails.isEmpty()) {
            Note(NoRailsText, inset)
        } else {
            Note(railsNote(facts.rails.maxOf { it.spanNs }), inset)
            DataTable(facts.rails, railColumns, key = { it.trackId }, modifier = tableModifier, maxHeight = pageHeight)
        }

        Title(WakelocksTitle, inset.padding(top = 8.dp))
        if (facts.wakelocks.isEmpty()) {
            Note(NoWakelocksText, inset)
        } else {
            val rows = remember(facts) { facts.wakelocks.withIndex().toList() }
            DataTable(
                rows, wakelockColumns, key = { it.index }, modifier = tableModifier,
                onRowClick = { onJump(it.value.firstNs) },
                capNote = if (facts.wakelocksCapped) wakelocksCapNote(rows.size) else null,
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
