package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.HealthLevel
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportHealth
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor
import java.util.Locale

private const val HealthTitle = "Report health"
private const val HealthSub = "What dumpstate could not collect. Missing data is not the same as no problem."

/**
 * What dumpstate could not collect for this report: one row per [ReportHealth.items] item (its title over its detail,
 * beside a tile coloured by its level), then the slowest step. No items: "Everything was collected.". [health] null:
 * "Not in this report". Rows wrap, so a narrow window keeps every word.
 */
@Composable
fun ReportHealthScreen(health: ReportHealth?, modifier: Modifier = Modifier) {
    if (health == null) return NotInReportScreen(HealthTitle, modifier)
    SectionList(HealthTitle, HealthSub, modifier) {
        if (health.items.isEmpty()) {
            item(key = "allCollected") { HealthRow(HealthLevel.Info, "Everything was collected.", null) }
        }
        itemsIndexed(health.items, key = { i, _ -> "item:$i" }) { _, item ->
            HealthRow(item.level, item.title, item.detail)
        }
        health.slowest?.let { (name, seconds) ->
            item(key = "slowest") {
                HealthRow(
                    HealthLevel.Info, "Slowest step: $name", String.format(Locale.US, "%.2f s", seconds),
                    icon = Icons.Outlined.Timer,
                )
            }
        }
    }
}

/** One health row: a 28 dp tile in [level]'s container, then [title] and, under it, [detail]. */
@Composable
private fun HealthRow(
    level: HealthLevel,
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector = level.icon,
) {
    val (container, content) = level.colors()
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(Modifier.size(28.dp), shape = styledCorner(8.dp), color = container, contentColor = content) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            if (detail != null) {
                Text(
                    detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val HealthLevel.icon: ImageVector
    get() = when (this) {
        HealthLevel.Failed -> Icons.Outlined.ErrorOutline
        HealthLevel.Partial -> Icons.Outlined.WarningAmber
        HealthLevel.Info -> Icons.Outlined.Info
    }

/** The tile's container and content colors: error for lost data, amber for cut-short data, secondary for notes. */
@Composable
private fun HealthLevel.colors(): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        HealthLevel.Failed -> scheme.errorContainer to scheme.onErrorContainer
        HealthLevel.Partial -> warnContainerColor() to onWarnContainerColor()
        HealthLevel.Info -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
}
