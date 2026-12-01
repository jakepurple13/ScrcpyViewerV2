package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryData
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryLevelPoint
import com.programmersbox.scrcpyviewer.bugreport.sections.BatterySummary
import com.programmersbox.scrcpyviewer.bugreport.sections.batterySummary
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import java.util.Locale

/** The battery level chart's test tag. */
const val BatteryChartTag = "batteryChart"

/** How many app rows "Use since unplugged" shows. */
private const val UseShown = 20

/** Shown in a tile whose value the report doesn't have. */
private const val NoValue = "—"

/** Under this much content width the four tiles sit two by two. */
private const val TilesTwoByTwoDp = 520

private fun tileColumns(width: Int, density: Float) = if (width < TilesTwoByTwoDp * density) 2 else 4

private fun tileShape(width: Int, density: Float): Any = tileColumns(width, density)

/**
 * The report's battery: four summary tiles (time on battery, average drain, hottest, screen on), a level chart
 * (charging shaded) and "Use since unplugged" bars, each app's share of the per-app total. [takenAtMillis] is when
 * the report was taken, the end of the time on battery. [data] null: "Not in this report".
 */
@Composable
fun BatteryScreen(data: BatteryData?, modifier: Modifier = Modifier, takenAtMillis: Long? = null) {
    if (data == null) return NotInReportScreen("Battery", modifier)
    val grow = rememberBarGrowth()
    val sub = data.unpluggedAtMillis?.let { "Since unplugged at ${clockMinute(it)}" } ?: "From dumpsys batterystats"
    val use = data.use.take(UseShown)
    val most = use.maxOfOrNull { it.percent }?.takeIf { it > 0 } ?: 1.0
    val summary = remember(data, takenAtMillis) { batterySummary(data, takenAtMillis) }
    val flips = remember { LayoutFlips() }
    SectionList("Battery", sub, modifier) { stacked ->
        item(key = "tiles") { LookaheadScope { SummaryTiles(summary, flips) } }
        item(key = "chart") {
            if (data.history.isEmpty()) EmptyLine("No level history in this report") else BatteryChart(data.history)
        }
        item(key = "useHeading") {
            Column {
                SubHeading("Use since unplugged")
                Text(
                    "Share of app battery use since unplugged",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (use.isEmpty()) item(key = "noUse") { EmptyLine("No app use in this report") }
        // Index keys: older batterystats print a uid once per period, so names can repeat.
        itemsIndexed(use, key = { i, _ -> "use:$i" }) { _, u ->
            LabeledBar(u.name, percent(u.percent), (u.percent / most).toFloat(), stacked, growth = grow)
        }
    }
}

@Composable
private fun LookaheadScope.SummaryTiles(summary: BatterySummary, flips: LayoutFlips) {
    val tiles = listOf(
        "On battery" to summary.onBatteryMillis?.let(::formatDuration),
        "Average drain" to summary.drainPerHour?.let { String.format(Locale.US, "%.1f %%/h", it) },
        "Hottest" to summary.maxTempC?.let { String.format(Locale.US, "%.1f °C", it) },
        "Screen on" to summary.screenOnMillis?.let(::formatDuration),
    )
    ReflowGrid(tiles.size, flips, ::tileColumns, ::tileShape, Modifier.fillMaxWidth()) { i, m ->
        SummaryTile(tiles[i].first, tiles[i].second, m)
    }
}

@Composable
private fun SummaryTile(label: String, value: String?, modifier: Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(value ?: NoValue, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun percent(p: Double): String = when {
    p < 1 -> "<1%"
    p < 10 -> String.format(Locale.US, "%.1f%%", p)
    else -> "${Math.round(p)}%"
}

/**
 * Battery level over time: a line with its area filled, charging stretches shaded, a dot on the last reading,
 * gridlines at each quarter and hour ticks. It draws at its own width, so a window drag redraws it in the same frame.
 */
@Composable
private fun BatteryChart(history: List<BatteryLevelPoint>) {
    val colors = MaterialTheme.colorScheme
    val line = colors.primary
    // The legend swatch and the chart's bands share one color and alpha.
    val charging = colors.secondaryContainer.copy(alpha = ChargingAlpha)
    val grid = colors.outlineVariant
    val labelColor = colors.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = labelColor)
    val anyCharging = history.any { it.charging }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.testTag(BatteryChartTag).fillMaxWidth().height(170.dp)) {
            drawChart(history, measurer, labelStyle, line, charging, grid)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(line, "Level")
            if (anyCharging) Legend(charging, "Charging")
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val ChargingAlpha = 0.6f
private const val HourMillis = 3_600_000L
private val HourSteps = listOf(1, 2, 3, 4, 6, 12, 24, 48)

private fun DrawScope.drawChart(
    history: List<BatteryLevelPoint>,
    measurer: TextMeasurer,
    labelStyle: TextStyle,
    line: Color,
    charging: Color,
    grid: Color,
) {
    val left = 36.dp.toPx()
    val right = 8.dp.toPx()
    // Room for half the "100%" label above the top gridline, so every label stays inside the canvas.
    val top = measurer.measure("100%", labelStyle).size.height / 2f + 2.dp.toPx()
    val bottom = 20.dp.toPx()
    val plotW = (size.width - left - right).coerceAtLeast(1f)
    val plotH = (size.height - top - bottom).coerceAtLeast(1f)
    val start = history.first().atMillis
    val span = (history.last().atMillis - start).coerceAtLeast(1L)
    fun x(at: Long) = left + (at - start).toFloat() / span * plotW
    fun y(level: Int) = top + (100 - level.coerceIn(0, 100)) / 100f * plotH

    // Charging stretches: from each charging reading to the next.
    history.zipWithNext().forEach { (a, b) ->
        if (a.charging) drawRect(charging,Offset(x(a.atMillis), top), Size(x(b.atMillis) - x(a.atMillis), plotH))
    }

    for (level in listOf(100, 75, 50, 25, 0)) {
        drawLine(grid, Offset(left, y(level)), Offset(left + plotW, y(level)), strokeWidth = 1f)
        val t = measurer.measure("$level%", labelStyle)
        drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(level) - t.size.height / 2f))
    }

    // Hour ticks from the first reading, at most one label per 56 dp.
    val hours = span.toDouble() / HourMillis
    val fit = (plotW / 56.dp.toPx()).toInt().coerceAtLeast(1)
    val step = HourSteps.firstOrNull { hours / it <= fit } ?: HourSteps.last()
    var h = 0
    while (h * HourMillis <= span) {
        val tx = x(start + h * HourMillis)
        drawLine(grid, Offset(tx, top + plotH), Offset(tx, top + plotH + 3.dp.toPx()), strokeWidth = 1f)
        val t = measurer.measure("$h h", labelStyle)
        val lx = (tx - t.size.width / 2f).coerceIn(0f, size.width - t.size.width)
        drawText(t, topLeft = Offset(lx, top + plotH + 5.dp.toPx()))
        h += step
    }

    val path = Path()
    history.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.atMillis), y(p.level)) else path.lineTo(x(p.atMillis), y(p.level)) }
    val area = Path().apply {
        addPath(path)
        lineTo(x(history.last().atMillis), top + plotH)
        lineTo(x(start), top + plotH)
        close()
    }
    drawPath(area, line.copy(alpha = 0.12f))
    drawPath(path, line, style = Stroke(width = 2.2.dp.toPx(), join = StrokeJoin.Round))
    val last = history.last()
    drawCircle(line, radius = 4.dp.toPx(), center = Offset(x(last.atMillis), y(last.level)))
}
