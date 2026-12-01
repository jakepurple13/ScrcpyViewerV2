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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.Charger
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.WakeSource
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import java.util.Locale

private const val PowerTitle = "Power & Doze"
private const val PowerSub = "Charging and sleep state at report time."

private val FactsShape = RoundedCornerShape(12.dp)

/**
 * Was it charging, dozing or held awake: facts on the charger, battery, screen, Doze, wake locks and scheduled jobs,
 * then the kernel wake sources that woke the CPU most as bars (only when the report has that table). A fact the report
 * lacks is left out. Bars stack their labels when the card is too narrow, following a window drag in the same frame.
 * [data] null: "Not in this report".
 */
@Composable
fun PowerScreen(data: PowerData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(PowerTitle, modifier)
    val grow = rememberBarGrowth()
    val facts = powerFacts(data)
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The bars sit inside a card: they stack by the card's inner width, not the list's.
        val stacked = barsStacked(maxWidth - SectionPadding * 2 - BarCardPadH * 2)
        SectionList(PowerTitle, PowerSub) { _ ->
            if (facts.isNotEmpty()) {
                item(key = "facts") { PowerFacts(facts) }
            }
            if (data.wakeSources.isNotEmpty()) {
                item(key = "wake") { WakeCard(data.wakeSources, stacked, grow) }
            }
        }
    }
}

/** The facts block's label and value rows, in order; a fact the report lacks is left out. */
internal fun powerFacts(data: PowerData): List<Pair<String, String>> = listOfNotNull(
    chargerText(data)?.let { "Charger" to it },
    data.voltageMv?.let { "Battery voltage" to "${volts(it)} V" },
    listOfNotNull(data.health, data.technology).takeIf { it.isNotEmpty() }?.let { "Health" to it.joinToString(" · ") },
    data.tempC?.let { "Temperature" to String.format(Locale.US, "%.1f °C", it) },
    data.awake?.let { "Screen" to screenText(it) },
    dozeText(data.deepIdle, data.lightIdle, data.deepEnabled, data.lightEnabled)?.let { "Doze" to it },
    data.wakeLocksHeld?.let { "Wake locks held now" to "$it" },
    data.jobs?.let { "Scheduled jobs" to "$it" },
)

/** "USB · 500 mA max · 5 V", "USB" when the limits aren't reported, "Not plugged in"; null without charger lines. */
internal fun chargerText(data: PowerData): String? {
    val name = when (data.charger ?: return null) {
        Charger.None -> return "Not plugged in"
        Charger.Ac -> "AC"
        Charger.Usb -> "USB"
        Charger.Wireless -> "Wireless"
        Charger.Dock -> "Dock"
    }
    return listOfNotNull(
        name,
        data.maxCurrentMa?.let { "$it mA max" },
        data.maxVoltageMv?.let { "${volts(it)} V" },
    ).joinToString(" · ")
}

/** [mv] in volts with at most three decimals and no trailing zeros: 4.413, 5, 9. */
private fun volts(mv: Int): String = String.format(Locale.US, "%.3f", mv / 1000.0).trimEnd('0').trimEnd('.')

/** The screen from `mWakefulness`: "On · awake", "Off · asleep", "Off · dozing", "Screen saver"; else as written. */
internal fun screenText(wakefulness: String): String = when (wakefulness) {
    "Awake" -> "On · awake"
    "Asleep" -> "Off · asleep"
    "Dozing" -> "Off · dozing"
    "Dreaming" -> "Screen saver"
    else -> wakefulness
}

/**
 * Doze from deviceidle's deep [deep] and light [light] states: "Deep idle", "Light idle" (with "· maintenance window"
 * during one), "Not dozing (deep and light active)", else "Not dozing (deep idle pending, light inactive)" naming
 * both states. When a mode is turned off ([deepEnabled] or [lightEnabled] false): "Doze turned off" for both, else
 * "Deep Doze off · light idle" or "Light Doze off · deep active" with the other mode's state. Null when the report has
 * none of these.
 */
internal fun dozeText(
    deep: String?,
    light: String?,
    deepEnabled: Boolean? = null,
    lightEnabled: Boolean? = null,
): String? = when {
    deepEnabled == false && lightEnabled == false -> "Doze turned off"
    deepEnabled == false -> listOfNotNull("Deep Doze off", light?.let { "light ${modeState(it)}" }).joinToString(" · ")
    lightEnabled == false -> listOfNotNull("Light Doze off", deep?.let { "deep ${modeState(it)}" }).joinToString(" · ")
    deep == null && light == null -> null
    deep == "IDLE" -> "Deep idle"
    deep == "IDLE_MAINTENANCE" -> "Deep idle · maintenance window"
    light == "IDLE" -> "Light idle"
    light == "IDLE_MAINTENANCE" -> "Light idle · maintenance window"
    deep == "ACTIVE" && light == "ACTIVE" -> "Not dozing (deep and light active)"
    else -> "Not dozing (" + listOfNotNull(
        deep?.let { "deep ${stateWords(it)}" },
        light?.let { "light ${stateWords(it)}" },
    ).joinToString(", ") + ")"
}

/** One mode's state: "idle", "idle · maintenance window", else its words ("active", "idle pending"). */
private fun modeState(state: String): String =
    if (state == "IDLE_MAINTENANCE") "idle · maintenance window" else stateWords(state)

/** IDLE_PENDING → "idle pending". */
private fun stateWords(state: String): String = state.lowercase(Locale.US).replace('_', ' ')

/** "44,348": wakeups with thousands separators. */
internal fun wakeupsText(n: Long): String = String.format(Locale.US, "%,d", n)

@Composable
private fun PowerFacts(facts: List<Pair<String, String>>) {
    Surface(Modifier.fillMaxWidth(), shape = FactsShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            for ((label, value) in facts) {
                AdaptiveRow(
                    text = {
                        Text(
                            label, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    control = {
                        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    textMin = 140.dp,
                )
            }
        }
    }
}

@Composable
private fun WakeCard(sources: List<WakeSource>, stacked: Boolean, grow: State<Float>) {
    val most = sources.maxOf { it.wakeups }.coerceAtLeast(1)
    BarCard("What woke the CPU most", "Kernel wakeups since boot") {
        for (s in sources) {
            LabeledBar(
                s.name, wakeupsText(s.wakeups), s.wakeups.toFloat() / most, stacked,
                monospace = true, growth = grow,
            )
        }
    }
}
