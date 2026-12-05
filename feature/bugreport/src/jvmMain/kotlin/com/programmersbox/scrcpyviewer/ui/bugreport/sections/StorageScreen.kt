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
import com.programmersbox.scrcpyviewer.bugreport.sections.StorageData

/** A `dumpsys diskstats` category in plain words. */
private fun categoryName(raw: String): String = when (raw) {
    "App" -> "Apps"
    "App Data" -> "App data"
    else -> raw
}

/**
 * The report's storage: used and free, use by category as bars, and the largest apps. [data] null: "Not in this
 * report".
 */
@Composable
fun StorageScreen(data: StorageData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Storage", modifier)
    val grow = rememberBarGrowth()
    val used = data.usedBytes
    val total = data.totalBytes
    val sub = when {
        used != null && total != null -> "${formatBytes(used)} of ${formatBytes(total)} used · ${formatBytes(total - used)} free"
        total != null -> "${formatBytes(total)} total"
        else -> null
    }
    val most = data.categories.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1L
    SectionList("Storage", sub, modifier) { stacked ->
        item(key = "categoriesHeading") { SubHeading("By category") }
        if (data.categories.isEmpty()) item(key = "noCategories") { EmptyLine("No categories in this report") }
        itemsIndexed(data.categories, key = { i, _ -> "category:$i" }) { _, (name, bytes) ->
            LabeledBar(categoryName(name), formatBytes(bytes), bytes.toFloat() / most, stacked, growth = grow)
        }
        item(key = "appsHeading") { SubHeading("Largest apps") }
        if (data.largestApps.isEmpty()) item(key = "noApps") { EmptyLine("No app sizes in this report") }
        itemsIndexed(data.largestApps, key = { i, _ -> "app:$i" }) { _, (pkg, bytes) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    pkg, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                )
                Text(formatBytes(bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
