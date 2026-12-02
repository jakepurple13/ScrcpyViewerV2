package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.WindowDump
import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing

private const val RunningTitle = "What was running"
private const val RunningSub = "The app on screen and each visible window's views when the report was taken."

/** The What was running list's test tag. */
const val RunningListTag = "runningList"

/** The window width under which window cards leave out their size. */
internal val SizeMinWindow = 520.dp

private val CardShape = RoundedCornerShape(12.dp)

/** How far a window's tree sits in from its card's edge. */
internal val TreeInset = 8.dp

/**
 * What was on screen when the report was taken: the focused app, its activity and task, the notifications posted,
 * then one card per visible window that opens into its view tree. Each view's row opens into its properties and
 * children; a tree deeper than the window scrolls sideways inside itself, never the page. Opening and closing glide
 * on the layout spring (fades under reduced motion). [data] null: "Not in this report".
 */
@Composable
fun RunningScreen(data: RunningData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(RunningTitle, modifier)
    val trees = remember(data) { WindowTrees(data.windows) }
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val window = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val placement = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        val fadeIn = if (reduce) null else tween<Float>(150)
        val fadeOut = if (reduce) null else tween<Float>(120)
        // The list's padding and the tree's inset.
        val treeWidth = maxWidth - 32.dp - TreeInset
        LazyColumn(
            Modifier.fillMaxSize().testTag(RunningListTag),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "title") { SectionTitle(RunningTitle, RunningSub, Modifier.padding(bottom = 8.dp)) }
            item(key = "facts") { Facts(data) }
            item(key = "windowsHeading") { SubHeading("Visible windows") }
            if (data.windows.isEmpty()) item(key = "noWindows") { EmptyLine("No window dumps in this report") }
            windowTreeItems(data.windows, trees, window >= SizeMinWindow, treeWidth, placement, fadeIn, fadeOut)
        }
    }
}

/**
 * Which window cards and views of [windows] are open, which views show all their properties, and one sideways scroll
 * per window's tree (shared by its lines). Each window's root view starts open.
 */
internal class WindowTrees(windows: List<WindowDump>) {
    var openWindows by mutableStateOf(emptySet<Int>())

    /** Paths of open views ("w<window>/<child>/<child>…"). */
    var openNodes by mutableStateOf(windows.indices.map { "w$it" }.toSet())
    var allProps by mutableStateOf(emptySet<String>())
    val scrolls = windows.map { ScrollState(0) }
}

/**
 * A card per window of [windows] and, under each open one, its view tree's rows, [treeWidth] wide or as wide as the
 * deepest open row needs (one width for every line of a tree, set in the same frame as a window drag). Rows come and
 * go with [fadeIn] and [fadeOut] and move with [placement].
 */
internal fun LazyListScope.windowTreeItems(
    windows: List<WindowDump>,
    trees: WindowTrees,
    showSize: Boolean,
    treeWidth: Dp,
    placement: FiniteAnimationSpec<IntOffset>?,
    fadeIn: FiniteAnimationSpec<Float>?,
    fadeOut: FiniteAnimationSpec<Float>?,
) {
    windows.forEachIndexed { i, w ->
        item(key = "window:$i") {
            WindowCard(
                w, open = i in trees.openWindows, showSize = showSize,
                onToggle = { trees.openWindows = if (i in trees.openWindows) trees.openWindows - i else trees.openWindows + i },
                modifier = Modifier.animateItem(fadeInSpec = fadeIn, fadeOutSpec = fadeOut, placementSpec = placement),
            )
        }
        val root = w.root
        val lines = if (i in trees.openWindows && root != null) treeLines(root, "w$i", trees.openNodes) else emptyList()
        val deepest = lines.maxOfOrNull { it.depth } ?: 0
        val rowWidth = maxOf(treeWidth, TreeIndent * deepest + TreeRowContent)
        items(lines, key = { "${if (it.props) "props" else "node"}:${it.path}" }) { line ->
            TreeFrame(
                rowWidth, trees.scrolls[i],
                Modifier.animateItem(fadeInSpec = fadeIn, fadeOutSpec = fadeOut, placementSpec = placement)
                    .padding(start = TreeInset),
            ) {
                if (line.props) {
                    PropertyLines(
                        line.node, line.depth, showAll = line.path in trees.allProps,
                        onShowAll = { trees.allProps = trees.allProps + line.path },
                    )
                } else {
                    ViewRow(
                        line.node, line.depth, open = line.path in trees.openNodes,
                        onToggle = {
                            trees.openNodes = if (line.path in trees.openNodes) trees.openNodes - line.path else trees.openNodes + line.path
                        },
                    )
                }
            }
        }
    }
}

/** The focused app, its activity, its task and the notifications posted; "—" for what the report lacks. */
@Composable
private fun Facts(data: RunningData, modifier: Modifier = Modifier) {
    val task = listOfNotNull(data.taskId?.let { "#$it" }, "resumed".takeIf { data.resumed }).joinToString(" · ")
    val facts = listOf(
        "Focused app" to (data.focusedPackage ?: "—"),
        "Activity" to (data.activity ?: "—"),
        "Task" to task.ifEmpty { "—" },
        "Notifications posted" to (data.notifications?.toString() ?: "—"),
    )
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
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

/**
 * The short name a window's card shows: its entry name after the window hash, then after the last `/` and the last
 * `.` (`d7780d0 com.example/app.Main` gives `Main`). A name without a hash is shown whole.
 */
internal fun windowTitle(name: String): String {
    if (' ' !in name) return name
    return name.substringAfter(' ').substringAfterLast('/').substringAfterLast('.').ifEmpty { name.substringAfter(' ') }
}

/**
 * A window's card: a chevron (turned while [open]), its short name over its full name, and its size when [showSize]
 * (a window of 520 dp or more). A window that could not be read says why and does not open.
 */
@Composable
internal fun WindowCard(w: WindowDump, open: Boolean, showSize: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val turn by layoutFraction(open, glide = !reduce)
    val readable = w.root != null
    Surface(modifier.fillMaxWidth().padding(top = 4.dp), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            (if (readable) Modifier.expandable(open, onToggle) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = if (readable) chevronLabel(open) else null,
                Modifier.size(20.dp).rotate(90f * turn),
                tint = if (readable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outlineVariant,
            )
            Column(Modifier.weight(1f).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(windowTitle(w.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    w.name, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (w.error != null) {
                    Text(
                        "Couldn't read this window (${w.error})", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            AnimatedVisibility(
                showSize && w.bytes > 0,
                enter = if (reduce) EnterTransition.None else fadeIn(tween(150)) + expandHorizontally(layoutSpring()),
                exit = if (reduce) ExitTransition.None else fadeOut(tween(120)) + shrinkHorizontally(layoutSpring()),
            ) {
                Text(
                    "${(w.bytes + 1023) / 1024} KB", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
        }
    }
}
