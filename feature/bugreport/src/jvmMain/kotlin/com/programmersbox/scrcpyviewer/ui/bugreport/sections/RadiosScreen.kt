package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.BluetoothInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.CellInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.WifiInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.signalLabel
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.goodColor

private const val RadiosTitle = "Radios"
private const val RadiosSub = "Wi-Fi, cellular and Bluetooth at report time."

/** What a private detail (a name or an address) reads before the window's "Show private details" switch is on. */
const val HiddenDetail = "Hidden"

/** The "Show private details" switch's label: it covers names (network, Bluetooth, paired devices) and addresses. */
const val ShowPrivateDetails = "Show private details"

/** Shown for a signal the modem didn't report (no reading, or only a sentinel). */
private const val NotReported = "Not reported"

/** Under this window width the cards sit in one column. */
private const val OneColumnWindowDp = 700

/** The narrowest a card gets beside another. */
private const val CardMinDp = 240
private const val CardGapDp = 12

private val CardShape = RoundedCornerShape(12.dp)
private val PillShape = RoundedCornerShape(50)

/** A fact row: [label], its [value], and whether the value is a private detail (it fades when revealed). */
internal data class RadioFact(val label: String, val value: String, val privateDetail: Boolean = false)

/**
 * How good the connection was: Wi-Fi, Cellular and Bluetooth cards (one column under a 700 dp window, else side by
 * side as they fit). The private details (the Wi-Fi network name, BSSID, MAC, IP, the phone's Bluetooth name and the
 * paired devices' names) read "Hidden" (paired devices: only their count) until [showPrivate] (the window's "Show
 * private details" switch in the header, shown when the report has any) is on; the hidden values are never composed.
 * A radio the report lacks reads "Not in this report" in its card. [data] null: "Not in this report".
 */
@Composable
fun RadiosScreen(
    data: RadiosData?,
    showPrivate: Boolean,
    onShowPrivate: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (data == null) return NotInReportScreen(RadiosTitle, modifier)
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val oneColumn = window < OneColumnWindowDp.dp
    val columns = remember(oneColumn) {
        { width: Int, density: Float ->
            if (oneColumn) 1 else ((width + CardGapDp * density) / ((CardMinDp + CardGapDp) * density)).toInt().coerceIn(1, 3)
        }
    }
    val shape = remember(columns) { { width: Int, density: Float -> columns(width, density) as Any } }
    val flips = remember { LayoutFlips() }
    val hasPrivate = data.wifi?.let { it.ssid != null || it.bssid != null || it.mac != null || it.ip != null } == true ||
        data.bluetooth?.let { it.name != null || it.bonded.isNotEmpty() } == true
    val action: (@Composable () -> Unit)? = if (hasPrivate) {
        { PrivateSwitch(showPrivate, onShowPrivate) }
    } else {
        null
    }
    SectionList(RadiosTitle, RadiosSub, modifier, action = action) { _ ->
        item(key = "cards") {
            LookaheadScope {
                ReflowGrid(3, flips, columns, shape, Modifier.fillMaxWidth(), gap = CardGapDp.dp) { i, m ->
                    when (i) {
                        0 -> RadioCard("Wi-Fi", data.wifi?.let(::wifiPill), data.wifi?.let { wifiFacts(it, showPrivate) }, m)
                        1 -> RadioCard("Cellular", null, data.cell?.let(::cellFacts), m)
                        else -> RadioCard(
                            "Bluetooth", data.bluetooth?.let(::bluetoothPill),
                            data.bluetooth?.let { bluetoothFacts(it, showPrivate) }, m,
                        )
                    }
                }
            }
        }
    }
}

/** The Wi-Fi card's pill: "Connected", "Off", else "Not connected". */
internal fun wifiPill(w: WifiInfo): Pill = when (w.state) {
    "COMPLETED" -> Pill("Connected", good = true)
    "Off" -> Pill("Off", good = false)
    else -> Pill("Not connected", good = false)
}

/** The Bluetooth card's pill: "On" or "Off"; none when the report doesn't say. */
internal fun bluetoothPill(b: BluetoothInfo): Pill? = b.on?.let { if (it) Pill("On", good = true) else Pill("Off", good = false) }

/** A card's state pill; [good] ones are green. */
internal data class Pill(val text: String, val good: Boolean)

/**
 * The Wi-Fi card's rows; the network name, BSSID, MAC and IP read "Hidden" unless [show]. A fact the report lacks is
 * left out.
 */
internal fun wifiFacts(w: WifiInfo, show: Boolean): List<RadioFact> = listOfNotNull(
    w.ssid?.let { RadioFact("Network", if (show) it else HiddenDetail, privateDetail = true) },
    w.rssi?.let { RadioFact("Signal", wifiSignalText(it)) },
    w.standard?.let { RadioFact("Standard", it) },
    w.linkMbps?.let { RadioFact("Link speed", "$it Mbps") },
    if (w.txMbps != null && w.rxMbps != null) RadioFact("Upload / download", "${w.txMbps} / ${w.rxMbps} Mbps") else null,
    w.bssid?.let { RadioFact("BSSID", if (show) it else HiddenDetail, privateDetail = true) },
    w.mac?.let { RadioFact("MAC", if (show) it else HiddenDetail, privateDetail = true) },
    w.ip?.let { RadioFact("IP address", if (show) it else HiddenDetail, privateDetail = true) },
)

/** "−50 dBm · excellent", with a real minus sign. */
internal fun wifiSignalText(rssi: Int): String = "${dbm(rssi)} · ${signalLabel(rssi)}"

private fun dbm(value: Int): String = if (value < 0) "−${-value} dBm" else "$value dBm"

/** ServiceStates with no network, so no current network type. */
private val noService = setOf("OUT_OF_SERVICE", "POWER_OFF")

/**
 * The Cellular card's rows; the signal always shows, "Not reported" without a reading. The network type is left out
 * when voice and data both have no service: the modem's last technology is stale then.
 */
internal fun cellFacts(c: CellInfo): List<RadioFact> = listOfNotNull(
    c.carrier?.let { RadioFact("Carrier", it) },
    c.voiceState?.let { RadioFact("Voice", serviceText(it)) },
    c.dataState?.let { RadioFact("Data", serviceText(it)) },
    c.type?.takeUnless { c.voiceState in noService && c.dataState in noService }?.let { RadioFact("Network type", it) },
    RadioFact("Signal", cellSignalText(c)),
)

/** "−109 dBm RSRP · 1 of 4 bars", the RSSI when there's no RSRP, or "Not reported". */
internal fun cellSignalText(c: CellInfo): String {
    val reading = c.rsrp?.let { "${dbm(it)} RSRP" } ?: c.rssi?.let { "${dbm(it)} RSSI" } ?: return NotReported
    return listOfNotNull(reading, c.level?.let { "$it of 4 bars" }).joinToString(" · ")
}

/** A ServiceState name in words: IN_SERVICE "In service", OUT_OF_SERVICE "Out of service", and so on. */
internal fun serviceText(state: String): String = when (state) {
    "IN_SERVICE" -> "In service"
    "OUT_OF_SERVICE" -> "Out of service"
    "EMERGENCY_ONLY" -> "Emergency calls only"
    "POWER_OFF" -> "Radio off"
    else -> state.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * The Bluetooth card's rows: the phone's Bluetooth name and its paired devices (names only, never addresses). Unless
 * [show], the name reads "Hidden" and the paired devices only their count ("2 paired devices").
 */
internal fun bluetoothFacts(b: BluetoothInfo, show: Boolean): List<RadioFact> = listOfNotNull(
    b.name?.let { RadioFact("Name", if (show) it else HiddenDetail, privateDetail = true) },
    when {
        b.bonded.isNotEmpty() -> RadioFact(
            "Paired devices",
            if (show) b.bonded.joinToString(", ") else pairedCount(b.bonded.size),
            privateDetail = true,
        )
        b.on == true -> RadioFact("Paired devices", "None")
        else -> RadioFact("Paired devices", "Listed when on")
    },
)

/** "1 paired device", "2 paired devices". */
internal fun pairedCount(n: Int): String = if (n == 1) "1 paired device" else "$n paired devices"

@Composable
private fun PrivateSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(ShowPrivateDetails, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RadioCard(title: String, pill: Pill?, facts: List<RadioFact>?, modifier: Modifier) {
    Surface(modifier, shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (pill != null) StatePill(pill)
            }
            if (facts == null) {
                Text(NotInReport, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Facts(facts)
            }
        }
    }
}

@Composable
private fun Facts(facts: List<RadioFact>) {
    val reduce = LocalReduceMotion.current
    for (f in facts) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                f.label, Modifier.padding(end = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val value = @Composable { v: String ->
                Text(
                    v, Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    color = if (v == HiddenDetail) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (f.privateDetail) {
                // Revealing or hiding a private detail fades between the two; reduced motion swaps at once.
                Crossfade(f.value, Modifier.weight(1f), animationSpec = if (reduce) snap() else tween(150), label = "private") {
                    value(it)
                }
            } else {
                Column(Modifier.weight(1f)) { value(f.value) }
            }
        }
    }
}

@Composable
private fun StatePill(pill: Pill) {
    val scheme = MaterialTheme.colorScheme
    val content = if (pill.good) goodColor(scheme) else scheme.onSurfaceVariant
    val container = if (pill.good) content.copy(alpha = 0.14f) else scheme.surfaceContainerHighest
    Surface(color = container, shape = PillShape) {
        Text(
            pill.text, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = content,
        )
    }
}
