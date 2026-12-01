package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.State
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import com.programmersbox.scrcpyviewer.bugreport.sections.HeatLevel
import com.programmersbox.scrcpyviewer.bugreport.sections.ThermalSensor
import com.programmersbox.scrcpyviewer.bugreport.sections.heatFill
import com.programmersbox.scrcpyviewer.bugreport.sections.heatLevel
import com.programmersbox.scrcpyviewer.bugreport.sections.heatTickAt
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.HeatData
import java.util.Locale

private val NumberColumn = 84.dp

private fun celsius(c: Double) = String.format(Locale.US, "%.1f °C", c)

/**
 * The report's heat: the throttling status, each sensor's temperature beside where throttling starts, and the
 * cooling devices. [data] null: "Not in this report".
 */
@Composable
fun HeatScreen(data: HeatData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Heat", modifier)
    val sub = "Status: ${data.status}" + if (data.status == "none") " · no throttling when taken" else ""
    val grow = rememberBarGrowth()
    val reduce = LocalReduceMotion.current
    BoxWithConstraints(modifier) {
        // Narrow, each bar drops under its sensor's name and values (see HeatRow).
        val stacked = maxWidth - SectionPadding * 2 < HeatInlineMin
        HeatList(data, sub, stacked, grow, reduce)
    }
}

@Composable
private fun HeatList(data: HeatData, sub: String, stacked: Boolean, grow: State<Float>, reduce: Boolean) {
    val t = layoutFraction(stacked, glide = !reduce)
    SectionList("Heat", sub, Modifier) {
        item(key = "sensorsHeader") {
            val style = MaterialTheme.typography.labelMedium
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Column {
                HeatRow("Sensor", "Now", "Throttling starts at", style, color, null, t, Modifier.padding(top = 8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (data.sensors.isEmpty()) item(key = "noSensors") { EmptyLine("No temperatures in this report") }
        itemsIndexed(data.sensors, key = { i, _ -> "sensor:$i" }) { _, s ->
            HeatRow(
                s.name, celsius(s.celsius), s.throttleAt?.let(::celsius) ?: "—",
                MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurface,
                { HeatBar(s, grow) }, t,
            )
        }
        item(key = "coolingHeading") { SubHeading("Cooling devices") }
        if (data.history.isEmpty()) item(key = "noCooling") { EmptyLine("No cooling devices in this report") }
        itemsIndexed(data.history, key = { i, _ -> "cooling:$i" }) { _, line ->
            Text(
                line,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
            )
        }
    }
}

/** The tag on each sensor's bar, for tests. */
const val HeatBarTag = "heatBar"

private val HeatBarHeight = 8.dp
private val TickWidth = 2.dp
private val GreenLight = Color(0xFF2F6B2B)
private val GreenDark = Color(0xFF9DD893)

/**
 * A sensor's bar: 0 °C to the throttle point at 85% of the track, with a tick there. The bar is drawn from its own
 * size, so it follows a window drag in the same frame; it grows from 0 with the shared [growth], and its color
 * tweens when the level changes.
 */
@Composable
private fun HeatBar(sensor: ThermalSensor, growth: State<Float>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val target = when (heatLevel(sensor.celsius, sensor.throttleAt)) {
        HeatLevel.Ok -> if (isDarkScheme(scheme)) GreenDark else GreenLight
        HeatLevel.Near -> warnColor()
        HeatLevel.Over -> scheme.error
    }
    val color by animateColorAsState(target, tween(150))
    val track = scheme.surfaceContainerHighest
    val tickColor = scheme.onSurfaceVariant
    val fill = heatFill(sensor.celsius, sensor.throttleAt)
    val tick = heatTickAt(sensor.throttleAt)
    Box(
        modifier.fillMaxSize().testTag(HeatBarTag).drawBehind {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = r)
            // Springs overshoot: keep the fill inside its track.
            val f = fill * growth.value.coerceIn(0f, 1f)
            if (f > 0f) drawRoundRect(color, size = Size(size.width * f, size.height), cornerRadius = r)
            if (tick != null) {
                val w = TickWidth.toPx()
                drawRect(tickColor, Offset((size.width * tick - w / 2).coerceAtLeast(0f), 0f), Size(w, size.height))
            }
        },
    )
}

/** The narrowest content width that keeps the bar inline between a sensor's name and its two values. */
private val HeatInlineMin = 440.dp
private val RowGap = 12.dp
private val BarStackGap = 4.dp

/** The name's share of the room left beside the two value columns when the bar is inline. */
private const val NameShare = 0.4f

/**
 * One sensor line: name, [bar] (null for the header), now and throttle values. Inline the bar fills the space between
 * the name and the values; stacked ([stack] 1) it drops full width under the line. The value columns stay at the
 * row's end either way, so the header lines up with every row. A switch glides with [stack]; a window drag lays the
 * row out in the same frame.
 */
@Composable
private fun HeatRow(
    name: String,
    now: String,
    throttle: String,
    style: TextStyle,
    color: Color,
    bar: (@Composable () -> Unit)?,
    stack: State<Float>,
    modifier: Modifier = Modifier,
) {
    Layout(
        contents = listOf(
            { Text(name, style = style, color = color) },
            { Text(now, style = style, color = color, textAlign = TextAlign.End) },
            { Text(throttle, style = style, color = color, textAlign = TextAlign.End) },
            { bar?.invoke() },
        ),
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) { (nameM, nowM, throttleM, barM), constraints ->
        val w = constraints.maxWidth
        val gap = RowGap.roundToPx()
        val col = NumberColumn.roundToPx().coerceAtMost(w)
        val barH = HeatBarHeight.roundToPx()
        val small = BarStackGap.roundToPx()
        val nowP = nowM.first().measure(Constraints(minWidth = col, maxWidth = col))
        val throttleP = throttleM.first().measure(Constraints(minWidth = col, maxWidth = col))
        val hasBar = barM.isNotEmpty()
        val room = (w - 2 * col - 2 * gap).coerceAtLeast(0)
        // The layout spring overshoots; the layout stays between its two shapes.
        val t = if (hasBar) stack.value.coerceIn(0f, 1f) else 1f
        fun lerp(a: Int, b: Int) = (a + (b - a) * t).roundToInt()

        val inlineRoom = (room - gap).coerceAtLeast(0)
        val inlineName = (inlineRoom * NameShare).roundToInt()
        val inlineBar = (inlineRoom - inlineName).coerceAtLeast(0)
        val nameP = nameM.first().measure(Constraints(maxWidth = lerp(inlineName, room).coerceAtLeast(0)))
        val barP = barM.firstOrNull()?.measure(Constraints.fixed(lerp(inlineBar, w).coerceAtLeast(0), barH))

        val lineH = maxOf(nameP.height, nowP.height, throttleP.height)
        val height = if (barP == null) lineH else lerp(lineH, lineH + small + barH)
        layout(w, height.coerceAtLeast(0)) {
            nameP.place(0, lineH - nameP.height)
            nowP.place(w - col * 2 - gap, lineH - nowP.height)
            throttleP.place(w - col, lineH - throttleP.height)
            barP?.place(lerp(inlineName + gap, 0), lerp((lineH - barH) / 2, lineH + small))
        }
    }
}
