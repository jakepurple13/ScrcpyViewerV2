package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.animation.core.tween
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.glideHeightOnFlip
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

const val INSPECT_TREE_TAG = "inspect-tree"
const val INSPECT_PROPS_TAG = "inspect-props"

/** From this sheet width the tree and the properties sit side by side; narrower, the properties go below. */
private val SPLIT_FROM = 1000.dp
private val SPLIT_GAP = 14.dp
private val TREE_MAX_HEIGHT = 420.dp
private val INDENT = 14.dp

@Composable
internal fun LayoutSegment(state: InspectState, sheetWidth: Dp, motion: Boolean, onTap: (ScreenNode) -> Unit, onCopy: (String) -> Unit) {
    val read by state.layout.collectAsState()
    val frozen by state.frozen.collectAsState()
    val picked by state.picked.collectAsState()
    val hovered by state.hovered.collectAsState()
    val dpi by state.densityDpi.collectAsState()
    val lastReadAt by state.lastReadAt.collectAsState()
    val liveOn = state.live?.control?.state?.collectAsState()?.value is com.programmersbox.scrcpyviewer.inspect.live.LiveState.On
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        state.live?.let { live ->
            // Where the tree comes from, then "Make it live" and the hint, above everything else.
            Column {
                com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveSourceRow(live, read, lastReadAt, motion)
                com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveSheetCard(live, state.deviceName(), motion)
                com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveHintCard(live, motion)
            }
        }
        Row(Modifier.clickable { state.setFrozen(!frozen) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = frozen, onCheckedChange = { state.setFrozen(it) })
            Text("Freeze screen", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            if (liveOn) {
                "Hover the phone to see what's under the pointer. Click to pick. Reads the view and Compose tree live " +
                    "through Scrcpy Vwr Capture; Compose test tags show as IDs."
            } else {
                "Hover the phone to see what's under the pointer. Click to pick. Reads the view and Compose tree with " +
                    "uiautomator; Compose test tags show as IDs."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val shown: ScreenTree? = when (val r = read) {
            is LayoutRead.Ready -> r.tree
            is LayoutRead.Reading -> r.last
            is LayoutRead.Failed -> r.last
            LayoutRead.Idle -> null
        }
        // The reason last shown, so the card keeps its words while it fades out. A plain holder.
        val lastFailed = remember { arrayOfNulls<LayoutRead.Failed>(1) }
        (read as? LayoutRead.Failed)?.let { lastFailed[0] = it }
        androidx.compose.animation.AnimatedVisibility(
            visible = read is LayoutRead.Failed,
            enter = if (motion) fadeIn(tween(150)) + expandVertically(layoutSpring()) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(150)) + shrinkVertically(layoutSpring()) else ExitTransition.None,
        ) {
            val failed = (read as? LayoutRead.Failed) ?: lastFailed[0] ?: return@AnimatedVisibility
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Couldn't read this screen", style = MaterialTheme.typography.titleSmall)
                    Text(failed.reason, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = state::retry) { Text("Try again") }
                }
            }
        }
        if (shown == null) {
            if (read is LayoutRead.Reading) Text("Reading the screen…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        TreeBeside(
            side = sheetWidth >= SPLIT_FROM,
            motion = motion,
            tree = { TreeList(shown, picked, hovered, state) },
            props = { Properties(picked, dpi, onTap, onCopy) },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TreeList(tree: ScreenTree, picked: ScreenNode?, hovered: ScreenNode?, state: InspectState) {
    val rows = remember(tree) { tree.all().toList() }
    val highlight = rememberSelectionHighlight()
    val shape = RoundedCornerShape(6.dp)
    Surface(Modifier.testTag(INSPECT_TREE_TAG), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = TREE_MAX_HEIGHT).padding(6.dp)
                .selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape),
        ) {
            itemsIndexed(rows) { _, (node, depth) ->
                Text(
                    rowLabel(node),
                    Modifier.padding(start = INDENT * depth).fillMaxWidth()
                        .selectionHighlightTarget(highlight, node == picked)
                        .background(if (node == hovered && node != picked) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0f), shape)
                        .onPointerEvent(PointerEventType.Enter) { state.hovered.value = node }
                        .onPointerEvent(PointerEventType.Exit) { if (state.hovered.value == node) state.hovered.value = null }
                        .clickable { state.picked.value = node }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "TextView #title “Network & internet”": the short class, the id's name, and the text. */
internal fun rowLabel(node: ScreenNode): String = buildString {
    append(node.cls.substringAfterLast('.'))
    node.resourceId?.let { append(" #").append(it.substringAfter(":id/")) }
    node.text?.let { append(" “").append(it).append('”') }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Properties(node: ScreenNode?, dpi: Int?, onTap: (ScreenNode) -> Unit, onCopy: (String) -> Unit) {
    Surface(Modifier.testTag(INSPECT_PROPS_TAG), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (node == null) {
            Text("Pick something on the phone or in the tree.", Modifier.fillMaxWidth().padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Surface
        }
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(node.cls.substringAfterLast('.'), style = MaterialTheme.typography.titleSmall)
            val b = node.bounds
            Prop("ID", node.resourceId ?: "—")
            Prop("Text", node.text ?: "—")
            if (node.desc == null && node.text == null && node.clickable) Prop("Description", null) else Prop("Description", node.desc ?: "—")
            Prop("Bounds", "[${b.left},${b.top}][${b.right},${b.bottom}]")
            Prop("Size", dpi?.let { "${b.width * 160 / it} × ${b.height * 160 / it} dp" } ?: "${b.width} × ${b.height} px")
            Prop("Clickable", node.clickable.toString())
            Prop("Package", node.pkg)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val first = selectors(node).firstOrNull()
                OutlinedButton(onClick = { first?.let(onCopy) }, enabled = first != null) { Text("Copy selector") }
                OutlinedButton(onClick = { onTap(node) }) { Text("Tap it") }
            }
            selectors(node).forEach {
                Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** One label and value; a null [value] shows the red "missing" badge. */
@Composable
private fun Prop(label: String, value: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, Modifier.weight(0.3f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(0.7f)) {
            if (value == null) {
                Text(
                    "missing",
                    Modifier.background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The tree beside the properties when [side], else above them; the parts glide when that flips. */
@Composable
private fun TreeBeside(side: Boolean, motion: Boolean, tree: @Composable () -> Unit, props: @Composable () -> Unit) {
    val flips = remember { LayoutFlips() }
    LookaheadScope {
        Layout(
            content = {
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) { tree() }
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) { props() }
            },
            modifier = Modifier.glideHeightOnFlip(flips, enabled = motion),
            measurePolicy = remember(flips, side) { SplitPolicy(flips, side) },
        )
    }
}

private class SplitPolicy(flips: LayoutFlips, private val side: Boolean) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        noteShape(side)
        val width = constraints.maxWidth
        val gap = SPLIT_GAP.roundToPx()
        val partWidth = if (side) ((width - gap) / 2).coerceAtLeast(0) else width
        val tree = measurables[0].measure(Constraints(minWidth = partWidth, maxWidth = partWidth))
        val props = measurables[1].measure(Constraints(minWidth = partWidth, maxWidth = partWidth))
        val height = if (side) maxOf(tree.height, props.height) else tree.height + gap + props.height
        return layout(width, height) {
            tree.place(0, 0)
            if (side) props.place(partWidth + gap, 0) else props.place(0, tree.height + gap)
        }
    }
}
