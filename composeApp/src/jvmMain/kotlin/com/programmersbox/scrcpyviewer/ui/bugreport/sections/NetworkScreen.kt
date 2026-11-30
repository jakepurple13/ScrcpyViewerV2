package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.NetworkData

/** How many connectivity events the Network screen shows, newest first. */
const val NetworkEventsShown = 50

/** The newest [NetworkEventsShown] of [data]'s events (the report lists them oldest first), newest first. */
fun recentEvents(data: NetworkData): List<Pair<String, String>> = data.events.takeLast(NetworkEventsShown).asReversed()

/**
 * The report's network: the connection and Private DNS mode, the newest [NetworkEventsShown] connectivity events
 * (newest first), and data used per app as bars. [data] null: "Not in this report".
 */
@Composable
fun NetworkScreen(data: NetworkData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Network", modifier)
    val grow = rememberBarGrowth()
    val events = remember(data) { recentEvents(data) }
    val most = data.dataUse.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1L
    val sub = listOfNotNull(data.current, data.privateDns?.let { "Private DNS $it" }).joinToString(" · ").ifEmpty { null }
    SectionList("Network", sub, modifier) { stacked ->
        item(key = "eventsHeading") {
            SubHeading(if (data.events.size > NetworkEventsShown) "Recent events (newest $NetworkEventsShown)" else "Recent events")
        }
        if (events.isEmpty()) item(key = "noEvents") { EmptyLine("No connectivity events in this report") }
        itemsIndexed(events, key = { i, _ -> "event:$i" }) { _, (time, event) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    time,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(event, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            }
        }
        item(key = "useHeading") { SubHeading("Data used") }
        if (data.dataUse.isEmpty()) item(key = "noUse") { EmptyLine("No data use in this report") }
        itemsIndexed(data.dataUse, key = { i, _ -> "use:$i" }) { _, (name, bytes) ->
            LabeledBar(name, formatBytes(bytes), bytes.toFloat() / most, stacked, growth = grow)
        }
    }
}
