package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.theme.Badge
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.LocalForcedSkinState
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.InlineMenu
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.PrimaryScrollableTabRow
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.SegmentedButton
import com.programmersbox.scrcpyviewer.ui.theme.SingleChoiceSegmentedButtonRow
import com.programmersbox.scrcpyviewer.ui.theme.SkinnedSnackbar
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.Tab
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** The snackbar the screenshot test and the editor preview show. */
val SampleSnackbarData: SnackbarData = object : SnackbarData {
    override val visuals = object : SnackbarVisuals {
        override val message = "Copied /sdcard/DCIM/shot.png"
        override val actionLabel: String? = "Open"
        override val withDismissAction = true
        override val duration = SnackbarDuration.Indefinite
    }
    override fun performAction() {}
    override fun dismiss() {}
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelSmall)

@Composable
private fun MenuItems() {
    DropdownMenuItem({ Text("Mirror") }, {}, Modifier.skinTag(SkinSlot.MenuItem))
    DropdownMenuItem({ Text("Selected item") }, {}, Modifier.skinTag(SkinSlot.MenuItem, SkinState.Selected), leadingIcon = { Icon(Icons.Filled.Check, null) })
    DropdownMenuItem({ Text("Disabled") }, {}, Modifier.skinTag(SkinSlot.MenuItem, SkinState.Disabled), enabled = false)
}

/** Hover, Pressed and Focus looks forced on a few parts, each tagged with its state so a click picks it in the editor. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun StateSamples() {
    Label("States: hover, pressed, focus")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CompositionLocalProvider(LocalForcedSkinState provides (SkinSlot.Button to SkinState.Hover)) {
            Button({}, Modifier.skinTag(SkinSlot.Button, SkinState.Hover)) { Text("Hover") }
        }
        CompositionLocalProvider(LocalForcedSkinState provides (SkinSlot.Button to SkinState.Pressed)) {
            Button({}, Modifier.skinTag(SkinSlot.Button, SkinState.Pressed)) { Text("Pressed") }
        }
        CompositionLocalProvider(LocalForcedSkinState provides (SkinSlot.Field to SkinState.Focus)) {
            OutlinedTextField(
                // A picture of a focused field: no text-field semantics, so nothing mistakes it for the editor's own fields.
                "Focus", {}, Modifier.width(120.dp).skinTag(SkinSlot.Field, SkinState.Focus).clearAndSetSemantics {},
                readOnly = true, singleLine = true,
            )
        }
        CompositionLocalProvider(LocalForcedSkinState provides (SkinSlot.ListRow to SkinState.Hover)) {
            val shape = RoundedCornerShape(8.dp)
            Text(
                "Hover row",
                Modifier.skinTag(SkinSlot.ListRow, SkinState.Hover).listRow(selected = false, shape = shape, hovered = true)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * One of every skinned part: normal, selected/checked and disabled, plus an open menu, a tooltip, a snackbar and
 * progress. [popups] false draws the open menu inside the sheet instead of in a popup window.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AllPartsSheet(snackbar: SnackbarData, modifier: Modifier = Modifier, popups: Boolean = true) {
    val scroll = rememberScrollState()
    Box(modifier.fillMaxSize()) {
    Column(Modifier.verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("Buttons: normal, disabled")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({}, Modifier.skinTag(SkinSlot.Button)) { Text("Button") }
            Button({}, Modifier.skinTag(SkinSlot.Button, SkinState.Disabled), enabled = false) { Text("Disabled") }
            FilledTonalButton({}, Modifier.skinTag(SkinSlot.TonalButton)) { Text("Tonal") }
            OutlinedButton({}, Modifier.skinTag(SkinSlot.OutlinedButton)) { Text("Outlined") }
            TextButton({}, Modifier.skinTag(SkinSlot.TextButton)) { Text("Text") }
            IconButton({}, Modifier.skinTag(SkinSlot.IconButton)) { Icon(Icons.Filled.Lock, "lock") }
            IconButton({}, Modifier.skinTag(SkinSlot.IconButton, SkinState.Disabled), enabled = false) { Icon(Icons.Filled.Lock, "lock") }
            IconButton({}, Modifier.skinTag(SkinSlot.IconButton)) { Icon(Icons.Filled.Delete, "delete", tint = Color(0xFFD32F2F)) }
        }
        // Clickable samples of states a pointer can't hold still: only in the editor's preview, so other renders don't change.
        if (LocalPartTags.current != null) StateSamples()
        Label("Switch, checkbox, radio: off, on, disabled")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Switch(false, {}, Modifier.skinTag(SkinSlot.SwitchTrack))
            Switch(true, {}, Modifier.skinTag(SkinSlot.SwitchTrack, SkinState.Checked))
            Switch(true, {}, Modifier.skinTag(SkinSlot.SwitchTrack, SkinState.Disabled), enabled = false)
            Checkbox(false, {}, Modifier.skinTag(SkinSlot.Checkbox))
            Checkbox(true, {}, Modifier.skinTag(SkinSlot.Checkbox, SkinState.Checked))
            Checkbox(true, {}, Modifier.skinTag(SkinSlot.Checkbox, SkinState.Disabled), enabled = false)
            RadioButton(false, {}, Modifier.skinTag(SkinSlot.Radio))
            RadioButton(true, {}, Modifier.skinTag(SkinSlot.Radio, SkinState.Checked))
            RadioButton(true, {}, Modifier.skinTag(SkinSlot.Radio, SkinState.Disabled), enabled = false)
        }
        Label("Tabs (second selected)")
        PrimaryScrollableTabRow(selectedTabIndex = 1, edgePadding = 0.dp) {
            Tab(false, {}, Modifier.skinTag(SkinSlot.Tab), text = { Text("Logcat") })
            Tab(true, {}, Modifier.skinTag(SkinSlot.Tab, SkinState.Selected), text = { Text("Files") })
            Tab(false, {}, Modifier.skinTag(SkinSlot.Tab), text = { Text("Network") })
            Tab(false, {}, Modifier.skinTag(SkinSlot.Tab, SkinState.Disabled), enabled = false, text = { Text("Off") })
        }
        Label("Segmented (middle selected, last disabled)")
        SingleChoiceSegmentedButtonRow {
            val labels = listOf("Light", "Dark", "System", "Off")
            labels.forEachIndexed { i, l ->
                val tag = when (i) {
                    1 -> Modifier.skinTag(SkinSlot.Segmented, SkinState.Selected)
                    3 -> Modifier.skinTag(SkinSlot.Segmented, SkinState.Disabled)
                    else -> Modifier.skinTag(SkinSlot.Segmented)
                }
                SegmentedButton(i == 1, {}, SegmentedButtonDefaults.itemShape(i, labels.size), tag, enabled = i != 3) { Text(l) }
            }
        }
        Label("Slider: 30%, disabled; progress: bar 60%, spinner")
        Slider(0.3f, {}, Modifier.width(300.dp).skinTag(SkinSlot.Slider))
        Slider(0.6f, {}, Modifier.width(300.dp).skinTag(SkinSlot.Slider, SkinState.Disabled), enabled = false)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            LinearProgressIndicator({ 0.6f }, Modifier.width(220.dp).skinTag(SkinSlot.Progress))
            CircularProgressIndicator({ 0.6f }, Modifier.size(28.dp).skinTag(SkinSlot.Progress))
            Badge(Modifier.skinTag(SkinSlot.Badge)) { Text("3") }
            Badge(Modifier.skinTag(SkinSlot.Badge))
        }
        Label("Tooltip")
        Box(Modifier.skinTag(SkinSlot.Tooltip)) { LabelTooltip("Mirror this phone") }
        Label("Snackbar")
        Box(Modifier.skinTag(SkinSlot.Snackbar)) { SkinnedSnackbar(snackbar) }
        Spacer(Modifier.height(380.dp)) // taller than the window so the scrollbar thumb shows
    }
    // The menu is a popup anchored here, beside the tooltip and progress rows (wide) or lower down (narrow).
    // [popups] false draws it in this box instead, so a preview keeps it inside its own bounds.
    Box(Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 330.dp, end = 60.dp)) {
        if (popups) {
            DropdownMenu(expanded = true, onDismissRequest = {}) { MenuItems() }
        } else {
            InlineMenu(Modifier.skinTag(SkinSlot.Menu)) { MenuItems() }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight())
    }
}
