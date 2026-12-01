package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.AppJank
import com.programmersbox.scrcpyviewer.bugreport.sections.DisplayInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.util.Locale

private const val GraphicsTitle = "Graphics"
private const val GraphicsSub = "Frames that missed their deadline, per app."

/** At or above this share of janky frames (%), an app's bar is drawn in the error color. */
internal const val JankErrorPercent = 25.0

/** At or above this share of janky frames (%), an app's bar is drawn in the warn color. */
internal const val JankWarnPercent = 10.0

/** Apps that rendered fewer frames than this are listed under "Few frames" instead of ranked with a bar. */
internal const val FewFramesMin = 30L

private val FactsShape = RoundedCornerShape(12.dp)

/**
 * Which apps dropped frames: janky frames per app as bars, highest share first (25% or more in the error color, 10%
 * or more in the warn color), apps with under 30 frames named on a "Few frames" line instead, then each display's
 * size and refresh rates. A card whose data the report lacks is left out. Bars stack their labels when the card is
 * too narrow, following a window drag in the same frame. [data] null: "Not in this report".
 */
@Composable
fun GraphicsScreen(data: GraphicsData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(GraphicsTitle, modifier)
    val grow = rememberBarGrowth()
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The bars sit inside a card: they stack by the card's inner width, not the list's.
        val stacked = barsStacked(maxWidth - SectionPadding * 2 - BarCardPadH * 2)
        SectionList(GraphicsTitle, GraphicsSub) { _ ->
            if (data.apps.isNotEmpty()) {
                item(key = "jank") { JankCard(data.apps, stacked, grow) }
            }
            if (data.displays.isNotEmpty()) {
                item(key = "displays") { DisplayFacts(data.displays) }
            }
        }
    }
}

/** "78 · 36.1%": the janky frames and their share. */
internal fun jankValue(app: AppJank): String = String.format(Locale.US, "%d · %.1f%%", app.janky, app.percent)

/** "Few frames: com.a (18), com.b (0)", the apps under [FewFramesMin] frames in report order; null when none. */
internal fun fewFramesLine(apps: List<AppJank>): String? {
    val few = apps.filter { it.frames < FewFramesMin }
    if (few.isEmpty()) return null
    return "Few frames: " + few.joinToString { "${it.pkg} (${it.frames})" }
}

/** "60 Hz only", "60, 90, 120 Hz"; null without any rate. */
internal fun refreshRates(rates: List<Double>): String? = when (rates.size) {
    0 -> null
    1 -> "${hz(rates[0])} Hz only"
    else -> rates.joinToString(", ", postfix = " Hz") { hz(it) }
}

/** [v] with at most two decimals and no trailing zeros: 60, 59.94. */
private fun hz(v: Double): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

@Composable
private fun JankCard(apps: List<AppJank>, stacked: Boolean, grow: State<Float>) {
    val ranked = apps.filter { it.frames >= FewFramesMin }.sortedByDescending { it.percent }
    // Out of 40% (or the highest, if more): small shares stay small.
    val scale = maxOf(40.0, ranked.maxOfOrNull { it.percent } ?: 0.0)
    val error = MaterialTheme.colorScheme.error
    val warn = warnColor()
    val few = fewFramesLine(apps)
    BarCard("Janky frames", null) {
        for (a in ranked) {
            val color = when {
                a.percent >= JankErrorPercent -> error
                a.percent >= JankWarnPercent -> warn
                else -> Color.Unspecified
            }
            LabeledBar(
                a.pkg, jankValue(a), (a.percent / scale).toFloat(), stacked,
                monospace = true, growth = grow, color = color,
            )
        }
        if (few != null) {
            Text(few, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Each display's "Display" (name and size) and "Refresh rate" rows; "—" for what the report lacks. */
@Composable
private fun DisplayFacts(displays: List<DisplayInfo>) {
    val facts = displays.flatMap { d ->
        listOf(
            "Display" to "${d.name} · ${d.width} × ${d.height}",
            "Refresh rate" to (refreshRates(d.refreshRates) ?: "—"),
        )
    }
    Surface(Modifier.fillMaxWidth(), shape = FactsShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            for ((label, value) in facts) {
                AdaptiveRow(
                    text = {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    control = { Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    textMin = 140.dp,
                )
            }
        }
    }
}
