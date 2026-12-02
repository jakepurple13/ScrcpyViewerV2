package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.DropboxTag
import com.programmersbox.scrcpyviewer.bugreport.sections.ExitSummary
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The "Why processes ended" card's test tag. */
const val ExitCardTag = "crashSummary:exits"

/** The "System health log" card's test tag. */
const val DropboxCardTag = "crashSummary:dropbox"

/** A summary card's header (the part that opens and closes it) carries its card's tag plus this. */
const val SummaryHeaderSuffix = ":header"

/** "Why processes ended · 2,000": the card's title with its total. */
fun exitCardTitle(total: Int): String = "Why processes ended · ${"%,d".format(Locale.US, total)}"

/** "System health log · 174": the card's title with its entry count. */
fun dropboxCardTitle(total: Int): String = "System health log · ${"%,d".format(Locale.US, total)}"

/** True when [CrashSummaryCards] shows at least one card for this summary. */
val CrashSummary.hasCards: Boolean get() = exits?.exits?.isNotEmpty() == true || dropbox.isNotEmpty()

private val LatestFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US)

/** A dropbox bar's value: the count, then the newest entry's time ("58 · Dec 1, 03:53"). */
fun dropboxValue(tag: DropboxTag): String =
    "${tag.count} · ${LatestFormat.format(Instant.ofEpochMilli(tag.latestMillis).atZone(reportZone()))}"

/**
 * Crashes' two summary cards under its controls: why processes ended (bars by reason) and the system health log
 * (bars by dropbox tag, with each tag's newest time). A card shows only when the report has its data. Each opens and
 * closes from its header; [open] holds that per card tag and [defaultOpen] is used until it's set.
 */
@Composable
fun CrashSummaryCards(
    summary: CrashSummary,
    open: Map<String, Boolean>,
    onOpen: (tag: String, open: Boolean) -> Unit,
    defaultOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val exits = summary.exits
        if (exits != null && exits.exits.isNotEmpty()) {
            val o = open[ExitCardTag] ?: defaultOpen
            SummaryCard(ExitCardTag, exitCardTitle(exits.exits.size), "From dumpsys activity exit-info", o, { onOpen(ExitCardTag, !o) }) {
                ExitBars(exits)
            }
        }
        if (summary.dropbox.isNotEmpty()) {
            val o = open[DropboxCardTag] ?: defaultOpen
            val total = summary.dropbox.sumOf { it.count }
            SummaryCard(DropboxCardTag, dropboxCardTitle(total), "From dumpsys dropbox · newest entry per tag", o, { onOpen(DropboxCardTag, !o) }) {
                DropboxBars(summary.dropbox)
            }
        }
    }
}

private val SummaryShape = RoundedCornerShape(12.dp)

/** A [BarCard]-styled card whose header opens and closes its [content] with height (a fade under reduced motion). */
@Composable
private fun SummaryCard(tag: String, title: String, sub: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, if (reduce) snap() else tween(200), label = "summaryChevron")
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = SummaryShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(
                Modifier.fillMaxWidth().testTag(tag + SummaryHeaderSuffix).clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = BarCardPadH, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Outlined.ExpandMore, contentDescription = if (open) "Close" else "Open", Modifier.size(20.dp).graphicsLayer { rotationZ = turn })
            }
            AnimatedVisibility(
                open,
                enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring()) + fadeOut(tween(120)),
            ) {
                Column(Modifier.fillMaxWidth().padding(start = BarCardPadH, end = BarCardPadH, bottom = 12.dp)) { content() }
            }
        }
    }
}

/** A reason's bar color: crashes and kills in the error color, low memory in the warning color, trims muted. */
@Composable
private fun reasonColor(reason: String): Color = when (reason) {
    "Crashed", "Native crash", "Not responding", "Killed by a signal" -> MaterialTheme.colorScheme.error
    "Low memory" -> warnColor()
    "Trimmed by the system", "Other" -> MaterialTheme.colorScheme.outline
    else -> MaterialTheme.colorScheme.primary
}

/** A dropbox tag's bar color: crashes and tombstones in the error color, WTFs and watchdogs in the warning color. */
@Composable
private fun tagColor(tag: String): Color {
    val t = tag.lowercase(Locale.US)
    return when {
        "crash" in t || "tombstone" in t || "anr" in t -> MaterialTheme.colorScheme.error
        "wtf" in t || "watchdog" in t || "lowmem" in t -> warnColor()
        "strictmode" in t -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.outline
    }
}

@Composable
private fun ExitBars(exits: ExitSummary) {
    val growth = rememberBarGrowth()
    val max = exits.byReason.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = barsStacked(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((reason, n) in exits.byReason) {
                LabeledBar(
                    reason, "%,d".format(Locale.US, n), n / max.toFloat(), stacked,
                    growth = growth, color = reasonColor(reason),
                )
            }
        }
    }
}

@Composable
private fun DropboxBars(tags: List<DropboxTag>) {
    val growth = rememberBarGrowth()
    val max = tags.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = barsStacked(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in tags) {
                LabeledBar(
                    t.tag, dropboxValue(t), t.count / max.toFloat(), stacked,
                    monospace = true, growth = growth, color = tagColor(t.tag),
                )
            }
        }
    }
}
