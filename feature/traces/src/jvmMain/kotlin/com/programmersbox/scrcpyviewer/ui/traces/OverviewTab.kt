package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.bugreport.trace.StandOut
import com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind
import com.programmersbox.scrcpyviewer.bugreport.trace.StartupPhases
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReflowGrid
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

const val WhatStandsOutTitle = "What stands out"
const val NothingStandsOutText = "Nothing stands out in this trace: it has no frames, app slices or app starts to measure."
const val DataSourcesTitle = "Data sources"
const val FactsLoadingText = "Asking the trace…"

/** A stand-out card's title. */
fun standOutTitle(kind: StandOutKind): String = when (kind) {
    StandOutKind.JankyFrames -> "Janky frames"
    StandOutKind.LongestMainThreadBlock -> "Longest main-thread block"
    StandOutKind.ColdStart -> "Cold start"
    StandOutKind.AppStartup -> "App start (not cold)"
}

/** How a data source is named on its chip. */
fun sourceLabel(source: DataSource): String = when (source) {
    DataSource.Scheduling -> "CPU scheduling"
    DataSource.CpuFrequency -> "CPU frequency"
    DataSource.AppTracing -> "App tracing"
    DataSource.FrameTimeline -> "Frame timeline"
    DataSource.Logcat -> "Logcat"
    DataSource.MemoryCounters -> "Memory counters"
    DataSource.BatteryCounters -> "Battery counters"
    DataSource.PowerRails -> "Power rails"
    DataSource.JavaHeap -> "Java heap"
    DataSource.NativeHeap -> "Native heap"
}

/** The startup phase bar's heading: "Cold start phases · app · 420.0 ms", or the start's type when not cold. */
fun startupHeading(s: StartupPhases): String {
    val kind = if (s.type == "cold") "Cold start" else "${s.type.replaceFirstChar { it.uppercase() }} start"
    return listOf("$kind phases", s.app, formatMillis(s.totalNs)).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Under this content width the cards and columns stack in one column. */
private val OneColumnBelow = 488.dp

/** The grid's columns for a content width: one when narrow, else two. */
internal fun twoColumns(widthPx: Int, density: Float): Int = if (widthPx / density < OneColumnBelow.value) 1 else 2

/**
 * Overview: "What stands out" cards (one column under 520 dp; a card with a time jumps to it on the Timeline via
 * [onJump]), the startup phase bar when the trace has an app start, and which data sources the trace holds (present
 * filled, missing dashed). The answer fades in over the loading line.
 */
@Composable
internal fun OverviewTab(load: FactsLoad<OverviewFacts>, modifier: Modifier, onJump: (Long) -> Unit) {
    FactsSwitch(load, modifier) { overview ->
        val flips = remember { LayoutFlips() }
        val reduce = LocalReduceMotion.current
        LookaheadScope {
            // One glideOnFlip per element: each keeps its own size and place while it glides.
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(WhatStandsOutTitle, style = MaterialTheme.typography.titleMedium)
                val cards = overview.standOuts
                if (cards.isEmpty()) {
                    Text(NothingStandsOutText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    ReflowGrid(cards.size, flips, ::twoColumns, ::twoColumns, Modifier.fillMaxWidth()) { i, m ->
                        StandOutCard(cards[i], m, onJump)
                    }
                }
                overview.startup?.let { PhaseBar(it, Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = !reduce).padding(top = 8.dp)) }
                Text(DataSourcesTitle, Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = !reduce).padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                SourceChips(overview.sources, Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = !reduce))
            }
        }
    }
}

/** Loading, the answer or the error, cross-fading as one turns into the next. */
@Composable
internal fun <T> FactsSwitch(load: FactsLoad<T>, modifier: Modifier, content: @Composable (T) -> Unit) {
    val reduce = LocalReduceMotion.current
    AnimatedContent(
        load,
        modifier,
        contentKey = { it::class },
        transitionSpec = { fadeIn(tween(if (reduce) 120 else 200)) togetherWith fadeOut(tween(120)) },
        label = "facts",
    ) { shown ->
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when (shown) {
                FactsLoad.Loading -> Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(FactsLoadingText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is FactsLoad.Failed -> Text(
                    shown.message, Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
                is FactsLoad.Done -> content(shown.value)
            }
        }
    }
}

@Composable
private fun StandOutCard(card: StandOut, modifier: Modifier, onJump: (Long) -> Unit) {
    val at = card.atNs
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier, shape = styledCorner(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        val click = if (at != null) Modifier.clickable(role = Role.Button, onClickLabel = "Show on the timeline") { onJump(at) } else Modifier
        Row(click.fillMaxHeight().padding(16.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(standOutTitle(card.kind), style = MaterialTheme.typography.labelLarge, color = muted)
                Text(card.value, style = MaterialTheme.typography.headlineSmall)
                Text(card.detail, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (at != null) Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
        }
    }
}

/** The startup's phases as one bar split by time, longest first, with a legend that wraps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhaseBar(startup: StartupPhases, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primary, scheme.tertiary, scheme.secondary, scheme.error, scheme.primaryContainer, scheme.tertiaryContainer)
    val total = maxOf(startup.totalNs, startup.phases.sumOf { it.second }, 1L)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(startupHeading(startup), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().height(14.dp).clip(styledCorner(7.dp)).background(scheme.surfaceContainerHighest)) {
            startup.phases.forEachIndexed { i, (_, ns) ->
                if (ns > 0) Box(Modifier.weight(ns.toFloat() / total).fillMaxHeight().background(colors[i % colors.size]))
            }
            val rest = total - startup.phases.sumOf { it.second }
            if (rest > 0) Box(Modifier.weight(rest.toFloat() / total))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            startup.phases.forEachIndexed { i, (name, ns) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).clip(styledCorner(3.dp)).background(colors[i % colors.size]))
                    Text(name, style = MaterialTheme.typography.bodySmall)
                    Text(formatMillis(ns), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Every data source: the ones the trace holds filled with a check, the missing ones dimmed with a dashed outline. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceChips(present: Set<DataSource>, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (source in DataSource.entries) {
            val has = source in present
            val outline = scheme.outline
            val chip = if (has) {
                Modifier.clip(styledCorner(8.dp)).background(scheme.secondaryContainer)
            } else {
                Modifier.drawBehind {
                    val r = 8.dp.toPx()
                    drawRoundRect(
                        outline, cornerRadius = CornerRadius(r, r),
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
                    )
                }
            }
            Row(chip.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (has) Icon(Icons.Filled.Check, contentDescription = null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                Text(
                    sourceLabel(source), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (has) scheme.onSecondaryContainer else scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(start = if (has) 4.dp else 0.dp),
                )
            }
        }
    }
}
