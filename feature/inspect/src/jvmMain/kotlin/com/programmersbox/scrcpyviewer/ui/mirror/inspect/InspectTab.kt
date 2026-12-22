package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Switch

private const val LAYOUT_TITLE = "Layout inspector"
private const val LAYOUT_DESCRIPTION = "Hover the mirror to see each view and Compose node: its ID, text, bounds and size."
private const val STATUS_OFF = "Off. Costs nothing while off."
private const val LAYOUT_STATUS_ON = "On. Reads the screen when it changes, at most once a second."
private val LAYOUT_PHONE_COSTS = listOf(
    "Each read runs uiautomator dump: about 0.5 to 2 s of work on one CPU core.",
    "Reads again only when the screen changes, at most once a second. Freeze screen stops reads.",
    "Can interrupt UI tests (Appium, UiAutomator) running at the same time.",
)
private val LAYOUT_APP_COSTS = listOf("Parses the tree, a few hundred KB per read.", "No effect on the mirror video.")

/** A tool's header and off-card words. */
private class ToolCopy(val title: String, val description: String, val statusOn: String, val phone: List<String>, val app: List<String>)

private val COPY = mapOf(
    InspectTool.Layout to ToolCopy(LAYOUT_TITLE, LAYOUT_DESCRIPTION, LAYOUT_STATUS_ON, LAYOUT_PHONE_COSTS, LAYOUT_APP_COSTS),
    InspectTool.Accessibility to ToolCopy(
        "Accessibility check",
        "Finds missing labels, small touch targets and low-contrast text on the current screen.",
        "On. Checks when you press Check screen.",
        listOf(
            "Nothing between checks.",
            "Each check is one layout read: about 0.5 to 2 s on one core.",
            "Contrast uses the frame the mirror already has, so it costs the phone nothing.",
        ),
        listOf("Under 100 ms of work per check."),
    ),
    InspectTool.Performance to ToolCopy(
        "Performance overlay",
        "Frame rate, janky frames, CPU and memory of the app in front, shown over the mirror.",
        "On. Reading every 500 ms.",
        listOf(
            "Reads frame stats and CPU every 500 ms: about 1 to 3% of one core.",
            "Reads memory every 5 s, since dumpsys meminfo is slow.",
            "That small cost shows in the numbers. Record trace gives exact ones.",
        ),
        listOf("A few KB a second.", "The HUD is drawn over the mirror, so it never lands in screenshots or recordings."),
    ),
)

/** Below this sheet width the segments drop their labels; below [MENU_BELOW] they become one menu. */
private val ICONS_BELOW = 360.dp
private val MENU_BELOW = 260.dp

private val TOOL_ICONS = mapOf(
    InspectTool.Layout to Icons.Outlined.Layers,
    InspectTool.Performance to Icons.Outlined.Speed,
    InspectTool.Accessibility to Icons.Outlined.Accessibility,
)

/**
 * The mirror window's Inspect tab: the tool segments, then the shown tool's header with its switch, then the tool, or
 * what it costs while it is off. [onTap] taps a node on the phone for real; [onCopy] puts a selector on the clipboard.
 */
@Composable
fun InspectTab(
    state: InspectState,
    sheetWidth: Dp,
    motion: Boolean,
    onTap: (ScreenNode) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: ((String) -> Unit)? = null,
    /** Asks where to save the accessibility export, from a suggested file name (no extension); null cancels. */
    onSave: suspend (suggestedName: String) -> java.nio.file.Path? = { null },
) {
    val clipboard = LocalClipboardManager.current
    val copy = onCopy ?: { text: String -> clipboard.setText(AnnotatedString(text)) }
    val on by state.on.collectAsState()
    val segment = state.segment.value
    // The whole tab scrolls: the source row, the tree (which keeps its own capped scroll) and the picked view's
    // details are taller than a short panel together.
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AdaptiveSegmentedButtons(
            options = InspectTool.entries.map { SegmentOption(it, it.label, TOOL_ICONS[it]) },
            selected = segment,
            onSelect = { state.segment.value = it },
            size = when {
                sheetWidth < MENU_BELOW -> ControlSize.Menu
                sheetWidth < ICONS_BELOW -> ControlSize.Icons
                else -> ControlSize.Full
            },
            fillWidth = true,
        )
        val words = COPY.getValue(segment)
        val toolOn = segment in on
        val autoCheck by state.a11y.autoCheck.collectAsState()
        val liveOn = state.live?.control?.state?.collectAsState()?.value is com.programmersbox.scrcpyviewer.inspect.live.LiveState.On
        val statusOn = when {
            segment == InspectTool.Accessibility && autoCheck -> "On. Checks again when the screen changes."
            segment == InspectTool.Layout && liveOn -> "On. Updates as the screen changes."
            else -> words.statusOn
        }
        ToolHeader(words.title, if (toolOn) statusOn else STATUS_OFF, toolOn) { state.setOn(segment, it) }
        when {
            !toolOn -> OffCard(segment, words) { state.setOn(segment, true) }
            segment == InspectTool.Layout -> LayoutSegment(state, sheetWidth, motion, onTap, copy)
            segment == InspectTool.Performance -> PerformanceSegment(state, sheetWidth, motion)
            else -> AccessibilitySegment(state, sheetWidth, motion, copy, onSave)
        }
    }
}

@Composable
private fun ToolHeader(title: String, status: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = on, onCheckedChange = onChange)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OffCard(tool: InspectTool, words: ToolCopy, onTurnOn: () -> Unit) {
    // The tab scrolls as a whole (see InspectTab), so this card needs no scroll of its own.
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(TOOL_ICONS.getValue(tool), contentDescription = null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${words.title} is off", style = MaterialTheme.typography.titleMedium)
        Text(words.description, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CostCard("On the phone, while on", words.phone, Modifier.weight(1f).widthIn(min = 200.dp))
            CostCard("In Scrcpy Vwr, while on", words.app, Modifier.weight(1f).widthIn(min = 200.dp))
        }
        Button(onClick = onTurnOn) { Text("Turn on") }
        Text(
            "Turns itself off when this window is minimized or closed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun CostCard(title: String, lines: List<String>, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            lines.forEach {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", style = MaterialTheme.typography.bodySmall)
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
