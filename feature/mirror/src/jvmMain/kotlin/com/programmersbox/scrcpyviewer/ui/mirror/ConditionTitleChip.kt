package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import androidx.compose.material.icons.filled.SignalCellularOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController

/** The mirror window's network condition for its title bar: [title] ("Slow 3G"), red when [offline]. */
data class ConditionChipState(val title: String, val offline: Boolean, val reduceMotion: Boolean)

/** [network]'s condition while one is on; null at Normal or without a Network tab. */
@Composable
fun rememberConditionChip(network: NetworkController?, reduceMotion: Boolean): ConditionChipState? {
    network ?: return null
    val state by network.conditionState.collectAsState()
    val c = state.condition
    if (c.isNormal) return null
    return ConditionChipState(c.preset.title, c.isOffline, reduceMotion)
}

/** The chip's width in the title bar: its name, or only its icon when [compact]. */
internal fun conditionChipWidth(compact: Boolean) = if (compact) CONDITION_CHIP_COMPACT else CONDITION_CHIP_MAX

private val CONDITION_CHIP_COMPACT = 28.dp
private val CONDITION_CHIP_MAX = 118.dp

/**
 * The condition on every tab: amber with its name ("Slow 3G"), red for Offline; only the icon when [compact]. Its
 * colors fade when the condition changes; the strip's slot expands and shrinks it in and out.
 */
@Composable
internal fun ConditionTitleChip(chip: ConditionChipState, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val amber = if (dark) Color(0xFF5C3F00) to Color(0xFFFFDDB0) else Color(0xFFFFDDB0) to Color(0xFF2B1700)
    val (bgTarget, fgTarget) = if (chip.offline) colors.errorContainer to colors.onErrorContainer else amber
    val bg by animateColorAsState(bgTarget, tween(200), label = "conditionChipFill")
    val fg by animateColorAsState(fgTarget, tween(200), label = "conditionChipText")
    Row(
        modifier
            .height(28.dp)
            .widthIn(max = CONDITION_CHIP_MAX)
            .background(bg, CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = "Network conditions: ${chip.title}" }
            .padding(horizontal = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            if (chip.offline) Icons.Filled.SignalCellularOff else Icons.Filled.SignalCellularAlt2Bar,
            contentDescription = null, Modifier.size(16.dp), tint = fg,
        )
        if (!compact) {
            Text(chip.title, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}
