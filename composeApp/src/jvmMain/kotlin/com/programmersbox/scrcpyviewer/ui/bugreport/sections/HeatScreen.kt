package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.State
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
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
    SectionList("Heat", sub, modifier) {
        item(key = "sensorsHeader") {
            val style = MaterialTheme.typography.labelMedium
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Column {
                SensorRow("Sensor", "Now", "Throttling starts at", style, color, Modifier.padding(top = 8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (data.sensors.isEmpty()) item(key = "noSensors") { EmptyLine("No temperatures in this report") }
        itemsIndexed(data.sensors, key = { i, _ -> "sensor:$i" }) { _, s ->
            Column {
                SensorRow(
                    s.name, celsius(s.celsius), s.throttleAt?.let(::celsius) ?: "—",
                    MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurface,
                )
                HeatBar(s, grow, Modifier.padding(bottom = 4.dp))
            }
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
        modifier.fillMaxWidth().height(HeatBarHeight).testTag(HeatBarTag).drawBehind {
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

@Composable
private fun SensorRow(name: String, now: String, throttle: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(name, Modifier.weight(1f), style = style, color = color)
        Text(now, Modifier.width(NumberColumn), style = style, color = color, textAlign = TextAlign.End)
        Text(throttle, Modifier.width(NumberColumn), style = style, color = color, textAlign = TextAlign.End)
    }
}
