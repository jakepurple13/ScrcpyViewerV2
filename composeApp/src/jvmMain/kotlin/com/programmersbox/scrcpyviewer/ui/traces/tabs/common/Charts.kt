package com.programmersbox.scrcpyviewer.ui.traces.tabs.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.formatMillis
import com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** One line of a [LineChart]: its legend [label] and its points, (time in trace nanoseconds, value), oldest first. */
data class ChartSeries(val label: String, val points: List<Pair<Long, Double>>)

/** One bar of a [Histogram]: the values in [fromNs, toNs) and how many fell there. */
data class HistogramBucket(val fromNs: Long, val toNs: Long, val count: Int)

/** A chart's plot is never shorter than this, however narrow the window. */
val ChartMinHeight = 160.dp

/** Nor taller than this, however wide. */
val ChartMaxHeight = 280.dp

/** The plot area of a [LineChart] or [Histogram]. */
const val ChartPlotTag = "chartPlot"

/**
 * The plot's height: a third of its width, kept between [ChartMinHeight] and [ChartMaxHeight]. It follows the
 * window's width in the same frame (a drag), with no animation.
 */
private fun Modifier.chartHeight(): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
    val height = (width / 3).coerceIn(ChartMinHeight.roundToPx(), ChartMaxHeight.roundToPx())
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.place(0, 0) }
}

@Composable
private fun seriesColors(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    return listOf(scheme.primary, scheme.tertiary, scheme.secondary, scheme.outline)
}

/**
 * Series past the colors (the second round of them) are dashed, so a line keeps its own look: solid for the first
 * [colorCount], dashed after.
 */
private fun Density.seriesDash(index: Int, colorCount: Int): PathEffect? =
    if (index < colorCount) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))

/** A small label over a plot's corner, on the surface so a line under it doesn't cross it. */
@Composable
private fun AxisLabel(text: String, modifier: Modifier) {
    Text(
        text,
        modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(horizontal = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/** The time axis under a plot: [start] at the left, [end] at the right. */
@Composable
private fun TimeAxis(start: String, end: String) {
    Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        AxisLabel(start, Modifier)
        Spacer(Modifier.weight(1f))
        AxisLabel(end, Modifier)
    }
}

/**
 * Lines over [xRange] (trace nanoseconds; the axis reads 0 at its start), one per series, with a legend that wraps.
 * The value axis runs from 0 (or the lowest value, when below 0) to the highest; [yLabel] writes its ends. The plot
 * keeps between [ChartMinHeight] and [ChartMaxHeight] at every width.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineChart(series: List<ChartSeries>, xRange: LongRange, yLabel: (Double) -> String, modifier: Modifier = Modifier) {
    val colors = seriesColors()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val values = series.flatMap { s -> s.points.map { it.second } }
    val lo = minOf(0.0, values.minOrNull() ?: 0.0)
    val hi = (values.maxOrNull() ?: 1.0).let { if (it <= lo) lo + 1.0 else it }
    val span = (xRange.last - xRange.first).coerceAtLeast(1L)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column {
            // Clipped: points outside xRange or the value range never draw past the plot.
            Box(Modifier.fillMaxWidth().chartHeight().clipToBounds()) {
                Canvas(Modifier.fillMaxSize().testTag(ChartPlotTag)) {
                    for (i in 0..3) {
                        val y = size.height * i / 3f
                        drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    series.forEachIndexed { i, s ->
                        if (s.points.isEmpty()) return@forEachIndexed
                        val path = Path()
                        s.points.forEachIndexed { j, (t, v) ->
                            val x = ((t - xRange.first).toDouble() / span * size.width).toFloat()
                            val y = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
                            if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path, colors[i % colors.size], style = Stroke(2.dp.toPx(), pathEffect = seriesDash(i, colors.size)))
                    }
                }
                AxisLabel(yLabel(hi), Modifier.align(Alignment.TopStart))
                AxisLabel(yLabel(lo), Modifier.align(Alignment.BottomStart))
            }
            TimeAxis("0 s", formatSeconds(span))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            series.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val color = colors[i % colors.size]
                    if (i < colors.size) {
                        Box(Modifier.size(10.dp).clip(styledCorner(3.dp)).background(color))
                    } else {
                        // A dashed line's swatch is a short dashed line.
                        Canvas(Modifier.width(14.dp).height(10.dp)) {
                            drawLine(
                                color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2),
                                strokeWidth = 2.dp.toPx(), pathEffect = seriesDash(i, colors.size),
                            )
                        }
                    }
                    Text(s.label, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/**
 * Bars of [buckets] (durations in nanoseconds) side by side, the tallest bucket filling the plot. A [marker] (a
 * duration, such as the frame budget) is a vertical line in the error color where it falls, named by [markerLabel]
 * over the plot; one outside the buckets is drawn at the nearer edge. The plot keeps between [ChartMinHeight] and
 * [ChartMaxHeight] at every width.
 */
@Composable
fun Histogram(buckets: List<HistogramBucket>, marker: Double? = null, markerLabel: String? = null, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val bar = scheme.primary
    val line = scheme.error
    val grid = scheme.outlineVariant
    val from = buckets.minOfOrNull { it.fromNs } ?: 0L
    val to = (buckets.maxOfOrNull { it.toNs } ?: 1L).let { if (it <= from) from + 1 else it }
    val most = (buckets.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (marker != null && markerLabel != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(2.dp).height(12.dp).background(line))
                Text(markerLabel, style = MaterialTheme.typography.bodySmall, color = line)
            }
        }
        Column {
            Box(Modifier.fillMaxWidth().chartHeight()) {
                Canvas(Modifier.fillMaxSize().testTag(ChartPlotTag)) {
                    drawLine(grid, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), strokeWidth = 1f)
                    val scale = size.width / (to - from).toFloat()
                    for (b in buckets) {
                        if (b.count <= 0) continue
                        val left = (b.fromNs - from) * scale
                        val width = ((b.toNs - b.fromNs) * scale - 1f).coerceAtLeast(1f)
                        val height = size.height * b.count / most
                        drawRect(bar, Offset(left, size.height - height), Size(width, height))
                    }
                    if (marker != null) {
                        val x = ((marker - from) * scale).toFloat().coerceIn(0f, size.width)
                        drawLine(line, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                    }
                }
                AxisLabel(most.toString(), Modifier.align(Alignment.TopStart))
            }
            TimeAxis(formatMillis(from), formatMillis(to))
        }
    }
}
