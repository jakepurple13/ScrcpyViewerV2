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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.theme.Badge
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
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
    DropdownMenuItem({ Text("Mirror") }, {})
    DropdownMenuItem({ Text("Selected item") }, {}, leadingIcon = { Icon(Icons.Filled.Check, null) })
    DropdownMenuItem({ Text("Disabled") }, {}, enabled = false)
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
            Button({}) { Text("Button") }
            Button({}, enabled = false) { Text("Disabled") }
            FilledTonalButton({}) { Text("Tonal") }
            OutlinedButton({}) { Text("Outlined") }
            TextButton({}) { Text("Text") }
            IconButton({}) { Icon(Icons.Filled.Lock, "lock") }
            IconButton({}, enabled = false) { Icon(Icons.Filled.Lock, "lock") }
            IconButton({}) { Icon(Icons.Filled.Delete, "delete", tint = Color(0xFFD32F2F)) }
        }
        Label("Switch, checkbox, radio: off, on, disabled")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Switch(false, {}); Switch(true, {}); Switch(true, {}, enabled = false)
            Checkbox(false, {}); Checkbox(true, {}); Checkbox(true, {}, enabled = false)
            RadioButton(false, {}); RadioButton(true, {}); RadioButton(true, {}, enabled = false)
        }
        Label("Tabs (second selected)")
        PrimaryScrollableTabRow(selectedTabIndex = 1, edgePadding = 0.dp) {
            Tab(false, {}, text = { Text("Logcat") })
            Tab(true, {}, text = { Text("Files") })
            Tab(false, {}, text = { Text("Network") })
            Tab(false, {}, enabled = false, text = { Text("Off") })
        }
        Label("Segmented (middle selected, last disabled)")
        SingleChoiceSegmentedButtonRow {
            val labels = listOf("Light", "Dark", "System", "Off")
            labels.forEachIndexed { i, l ->
                SegmentedButton(i == 1, {}, SegmentedButtonDefaults.itemShape(i, labels.size), enabled = i != 3) { Text(l) }
            }
        }
        Label("Slider: 30%, disabled; progress: bar 60%, spinner")
        Slider(0.3f, {}, Modifier.width(300.dp))
        Slider(0.6f, {}, Modifier.width(300.dp), enabled = false)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            LinearProgressIndicator({ 0.6f }, Modifier.width(220.dp))
            CircularProgressIndicator({ 0.6f }, Modifier.size(28.dp))
            Badge { Text("3") }
            Badge()
        }
        Label("Tooltip")
        LabelTooltip("Mirror this phone")
        Label("Snackbar")
        SkinnedSnackbar(snackbar)
        Spacer(Modifier.height(380.dp)) // taller than the window so the scrollbar thumb shows
    }
    // The menu is a popup anchored here, beside the tooltip and progress rows (wide) or lower down (narrow).
    // [popups] false draws it in this box instead, so a preview keeps it inside its own bounds.
    Box(Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 330.dp, end = 60.dp)) {
        if (popups) {
            DropdownMenu(expanded = true, onDismissRequest = {}) { MenuItems() }
        } else {
            InlineMenu { MenuItems() }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight())
    }
}
