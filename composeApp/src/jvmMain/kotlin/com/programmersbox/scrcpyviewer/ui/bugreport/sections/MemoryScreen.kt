package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
