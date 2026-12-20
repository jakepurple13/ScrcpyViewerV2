package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.LocalStyleTokens
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.SkinnedSnackbar
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.skinSlotModifier
import com.programmersbox.scrcpyviewer.ui.theme.styleRaised

/** The window width from which the rail stands at the left; narrower, it is a row under the title bar. */
private val RailLeftFrom = 520.dp

/** The content width from which the search field shares a row with the toolbar buttons. */
private val ToolbarInlineFrom = 440.dp

private val RailItems = listOf("Devices", "Presets", "Actions", "Logs")

private class SampleDevice(val name: String, val link: String, val connected: Boolean, val selected: Boolean)

private val SampleDevices = listOf(
    SampleDevice("Pixel 8 · USB", "USB", connected = true, selected = true),
    SampleDevice("Galaxy A15 · Wi-Fi", "Wi-Fi", connected = true, selected = false),
    SampleDevice("Tablet · Not connected", "Offline", connected = false, selected = false),
)

/**
 * A purpose-built stand-in for the Devices screen, drawn with fixed sample data and every part tagged for the
 * preview: a title bar, a rail (a left column from 520 dp, a top row below), a toolbar, three device rows and a
 * snackbar. Nothing in it acts; the preview's wrapper swallows presses. The content scrolls.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun DevicesSample(modifier: Modifier = Modifier) {
    // Held here, not in Content, so the search text and the scroll survive the rail flipping between column and row.
    var query by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        val railLeft = width >= RailLeftFrom
        Column(Modifier.fillMaxSize()) {
            TitleStrip()
            if (railLeft) {
                Row(Modifier.fillMaxSize()) {
                    Rail(vertical = true)
                    Content(inline = width - RailWidth >= ToolbarInlineFrom, query, { query = it }, scroll, Modifier.weight(1f))
                }
            } else {
                Rail(vertical = false)
                Content(inline = width >= ToolbarInlineFrom, query, { query = it }, scroll, Modifier.weight(1f))
            }
        }
    }
}

private val RailWidth = 96.dp

@Composable
private fun TitleStrip() {
    val scheme = MaterialTheme.colorScheme
    val custom = currentStyle == ThemeStyle.Custom
    val fill = skinSlotModifier(SkinSlot.TitleBar, emptySet(), RectangleShape, scheme.surfaceContainerHighest)
        ?: Modifier.background(scheme.surfaceContainerHighest)
    Box(Modifier.fillMaxWidth().height(32.dp).skinTag(SkinSlot.TitleBar).then(fill).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            "Scrcpy Vwr", style = MaterialTheme.typography.labelLarge, maxLines = 1,
            color = if (custom) LocalStyleTokens.current.onTitle else scheme.onSurface,
        )
    }
}

@Composable
private fun Rail(vertical: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val container = skinSlotModifier(SkinSlot.Rail, emptySet(), RectangleShape, scheme.surfaceContainer)
        ?: Modifier.background(scheme.surfaceContainer)
    val base = (if (vertical) Modifier.width(RailWidth).fillMaxHeight() else Modifier.fillMaxWidth()).skinTag(SkinSlot.Rail).then(container)
    if (vertical) {
        Column(base.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RailItems.forEachIndexed { i, label -> RailItem(label, selected = i == 0, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(base.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RailItems.forEachIndexed { i, label -> RailItem(label, selected = i == 0, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun RailItem(label: String, selected: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val states = if (selected) setOf(SkinState.Selected) else emptySet()
    val fill = if (selected) {
        skinSlotModifier(SkinSlot.RailItem, states, shape, scheme.secondaryContainer) ?: Modifier.background(scheme.secondaryContainer, shape)
    } else {
        skinSlotModifier(SkinSlot.RailItem, states, shape) ?: Modifier
    }
    Box(
        modifier.skinTag(SkinSlot.RailItem, SkinState.Selected.takeIf { selected }).then(fill).padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Content(inline: Boolean, query: String, onQuery: (String) -> Unit, scroll: ScrollState, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(scroll).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val search: @Composable (Modifier) -> Unit = { m ->
            OutlinedTextField(
                query, onQuery, m.skinTag(SkinSlot.Field),
                placeholder = { Text("Search devices") }, singleLine = true,
            )
        }
        val actions: @Composable () -> Unit = {
            Button({}, Modifier.skinTag(SkinSlot.Button)) { Text("Pair") }
            FilledTonalButton({}, Modifier.skinTag(SkinSlot.TonalButton)) { Text("Emulators") }
            IconButton({}, Modifier.skinTag(SkinSlot.IconButton)) { Icon(Icons.Filled.Lock, "lock") }
        }
        if (inline) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                search(Modifier.weight(1f))
                actions()
            }
        } else {
            search(Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) { actions() }
        }
        SampleDevices.forEach { DeviceRow(it) }
        Box(Modifier.skinTag(SkinSlot.Snackbar)) { SkinnedSnackbar(SampleSnackbarData) }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DeviceRow(device: SampleDevice) {
    val shape = RoundedCornerShape(12.dp)
    // The card is the outer element and the row sits inside it with a margin, so the margin picks the card.
    Box(Modifier.fillMaxWidth().skinTag(SkinSlot.Card).styleRaised(shape).padding(8.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .skinTag(SkinSlot.ListRow, SkinState.Selected.takeIf { device.selected })
                .listRow(device.selected, shape)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(device.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    device.selected, {}, { Text(device.link) },
                    Modifier.skinTag(SkinSlot.Chip, SkinState.Selected.takeIf { device.selected }),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Stay awake", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Switch(
                        device.selected, {},
                        Modifier.skinTag(SkinSlot.SwitchTrack, if (!device.connected) SkinState.Disabled else SkinState.Checked.takeIf { device.selected }),
                        enabled = device.connected,
                    )
                }
            }
        }
    }
}
