package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.Pressure
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.util.Locale

private const val CpuTitle = "CPU"

/** At or above this share of time stalled (%), a pressure bar is drawn in the warn color. */
internal const val StallWarnPercent = 5.0

private val CardShape = RoundedCornerShape(12.dp)
private val CardPadH = 14.dp
private val CardPadV = 12.dp

/**
 * Was the phone busy or stalled: the load average on its cores, the busiest processes as bars, and how long tasks
 * stalled waiting for the CPU, memory and disk over the last 10 seconds (5% or more in the warn color). A card whose
 * data the report lacks is left out. Bars stack their labels when a card is too narrow, following a window drag in
 * the same frame. [data] null: "Not in this report".
 */
@Composable
fun CpuScreen(data: CpuData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(CpuTitle, modifier)
    val grow = rememberBarGrowth()
    val stalls = listOfNotNull(
        data.cpu?.let { "CPU" to it },
        data.memory?.let { "Memory" to it },
        data.io?.let { "Disk I/O" to it },
    )
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The bars sit inside a card: they stack by the card's inner width, not the list's.
        val stacked = barsStacked(maxWidth - SectionPadding * 2 - CardPadH * 2)
        SectionList(CpuTitle, cpuSub(data)) { _ ->
            if (data.top.isNotEmpty()) {
                item(key = "busiest") { BusiestCard(data, stacked, grow) }
            }
            if (stalls.isNotEmpty()) {
                item(key = "stalls") { StallCard(stalls, stacked, grow) }
            }
        }
    }
}

/** "Load average 11.32 / 12.14 / 12.82 (1, 5, 15 min) on 8 cores."; null when the report has neither. */
internal fun cpuSub(data: CpuData): String? {
    val cores = data.cores?.let { if (it == 1) "1 core" else "$it cores" }
    val load = data.load ?: return cores?.let { "$it." }
    val l = "Load average ${number(load.first)} / ${number(load.second)} / ${number(load.third)} (1, 5, 15 min)"
    return if (cores == null) "$l." else "$l on $cores."
}

/** [v] with at most two decimals and no trailing zeros: 24.7, 12.82, 12. */
private fun number(v: Double): String =
    String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

@Composable
private fun BusiestCard(data: CpuData, stacked: Boolean, grow: State<Float>) {
    val most = data.top.maxOf { it.percent }.takeIf { it > 0.0 } ?: 1.0
    CpuCard("Busiest processes", data.window) {
        for (p in data.top) {
            LabeledBar(
                p.name, String.format(Locale.US, "%.1f%%", p.percent), (p.percent / most).toFloat(), stacked,
                monospace = true, growth = grow,
            )
        }
    }
}

@Composable
private fun StallCard(stalls: List<Pair<String, Pressure>>, stacked: Boolean, grow: State<Float>) {
    // Out of 10% (or the highest, if more): small stalls stay small.
    val scale = maxOf(10.0, stalls.maxOf { it.second.avg10 })
    val warn = warnColor()
    CpuCard("Time stalled waiting (last 10 s)", "Share of time at least one task was waiting") {
        for ((label, p) in stalls) {
            LabeledBar(
                label, String.format(Locale.US, "%.2f%%", p.avg10), (p.avg10 / scale).toFloat(), stacked,
                growth = grow, color = if (p.avg10 >= StallWarnPercent) warn else Color.Unspecified,
            )
        }
    }
}

/** A card: [title], its [sub] line when there is one, then [content] (bar rows). */
@Composable
private fun CpuCard(title: String, sub: String?, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.padding(horizontal = CardPadH, vertical = CardPadV),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (sub != null) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}
