package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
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
            SensorRow(
                s.name, celsius(s.celsius), s.throttleAt?.let(::celsius) ?: "—",
                MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurface,
            )
        }
        // Task 15 revisits this with a real report: the parser reads the cooling devices, not throttling history.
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
