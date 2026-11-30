package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.KeptAwakeData

/**
 * What kept the phone awake: wake locks by time held, each full name on its own wrapping line above its bar (never
 * cut off), and alarms that woke the phone by app. [data] null: "Not in this report".
 */
@Composable
fun KeptAwakeScreen(data: KeptAwakeData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Kept awake", modifier)
    val grow = rememberBarGrowth()
    val most = data.wakeLocks.maxOfOrNull { it.heldMillis }?.takeIf { it > 0 } ?: 1L
    SectionList("Kept awake", data.sinceUnplugMillis?.let { "Since unplugged, ${formatDuration(it)}" }, modifier) {
        item(key = "locksHeading") { SubHeading("Wake locks") }
        if (data.wakeLocks.isEmpty()) item(key = "noLocks") { EmptyLine("No wake locks in this report") }
        itemsIndexed(data.wakeLocks, key = { i, _ -> "lock:$i" }) { _, lock ->
            // Wake lock names run long: always stacked, so the whole name wraps above the bar.
            LabeledBar(
                "${lock.app} · ${lock.name}", formatDuration(lock.heldMillis), lock.heldMillis.toFloat() / most,
                stacked = true, monospace = true, growth = grow,
            )
        }
        item(key = "alarmsHeading") { SubHeading("Alarms that woke the phone") }
        if (data.alarms.isEmpty()) item(key = "noAlarms") { EmptyLine("No alarms woke the phone") }
        itemsIndexed(data.alarms, key = { i, _ -> "alarm:$i" }) { _, a ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(a.app, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (a.wakeups == 1) "1 wakeup" else "${a.wakeups} wakeups",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
