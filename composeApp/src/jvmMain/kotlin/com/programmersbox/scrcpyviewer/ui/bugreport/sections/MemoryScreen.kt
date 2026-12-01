package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.MemoryData

/** How many processes "Largest processes" shows. */
private const val TopShown = 15

/**
 * The report's memory: free and total RAM, the largest processes by PSS as bars, and the apps closed for memory (by
 * lmkd or ActivityManager) with their time and, when known, the memory freed. [data] null: "Not in this report".
 */
@Composable
fun MemoryScreen(data: MemoryData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Memory", modifier)
    val grow = rememberBarGrowth()
    val ram = when {
        data.freeKb != null && data.totalKb != null -> "${formatKb(data.freeKb)} free of ${formatKb(data.totalKb)}"
        data.totalKb != null -> "${formatKb(data.totalKb)} total"
        else -> null
    }
    val killed = data.kills.size.let { if (it == 1) "1 app closed for memory" else "$it apps closed for memory" }
    val top = data.top.take(TopShown)
    val most = top.maxOfOrNull { it.pssKb }?.takeIf { it > 0 } ?: 1L
    SectionList("Memory", listOfNotNull(ram, killed).joinToString(" · "), modifier) { stacked ->
        if (data.usedKb != null && data.cachedKb != null && data.freeOnlyKb != null) {
            item(key = "ramBar") { RamBar(data.usedKb, data.cachedKb, data.freeOnlyKb, grow) }
        }
        item(key = "topHeading") { SubHeading("Largest processes (PSS)") }
        if (top.isEmpty()) item(key = "noTop") { EmptyLine("No process sizes in this report") }
        itemsIndexed(top, key = { i, _ -> "top:$i" }) { _, p ->
            LabeledBar(p.process, formatKb(p.pssKb), p.pssKb.toFloat() / most, stacked, monospace = true, growth = grow)
        }
        item(key = "killsHeading") { SubHeading("Apps closed for memory") }
        if (data.kills.isEmpty()) item(key = "noKills") { EmptyLine("No apps were closed for memory") }
        itemsIndexed(data.kills, key = { i, _ -> "kill:$i" }) { _, k ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    clockTime(k.atMillis),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    k.process, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                )
                k.freedKb?.let {
                    Text(
                        "freed ${formatKb(it)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private val RamBarHeight = 14.dp
private val RamBarCorner = 6.dp
private val RamBarGap = 2.dp

/**
 * Used, cached and free RAM as one stacked bar with a legend. The segments follow the window's width in the same
 * frame (they are drawn from the bar's own size) and grow from 0 with the shared [growth].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RamBar(usedKb: Long, cachedKb: Long, freeKb: Long, growth: State<Float>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val used = scheme.primary
    val track = scheme.surfaceContainerHighest
    val cached = used.copy(alpha = 0.45f).compositeOver(track)
    val parts = listOf(usedKb, cachedKb, freeKb).map { it.coerceAtLeast(0L) }
    val sum = parts.sum().coerceAtLeast(1L).toFloat()
    val colors = listOf(used, cached, track)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().height(RamBarHeight).drawBehind {
                val gap = RamBarGap.toPx()
                val room = (size.width - gap * 2).coerceAtLeast(0f)
                val grow = growth.value.coerceIn(0f, 1f)
                val r = CornerRadius(RamBarCorner.toPx())
                var x = 0f
                parts.forEachIndexed { i, kb ->
                    val full = room * kb / sum
                    val w = full * grow
                    if (w > 0f) drawRoundRect(colors[i], Offset(x * grow, 0f), Size(w, size.height), r)
                    x += full + gap
                }
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Used ${formatKb(usedKb)}", "Cached ${formatKb(cachedKb)}", "Free ${formatKb(freeKb)}")
                .forEachIndexed { i, label ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(colors[i], CircleShape))
                        Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
        }
    }
}
