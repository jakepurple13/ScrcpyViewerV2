package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ViewNode
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** How far each tree level is indented. */
internal val TreeIndent = 14.dp

/** The width a tree row keeps for its own content past its indent; deeper rows scroll sideways inside the tree. */
internal val TreeRowContent = 220.dp

/** Properties shown before "Show all". */
internal const val PropertiesShown = 12

/** One line of a window's open tree: a view's row, or the properties of an open view ([props]). */
internal data class TreeLine(val path: String, val depth: Int, val node: ViewNode, val props: Boolean)

/** The rows of [root]'s tree under [path] that [open] shows: each open view's properties, then its children. */
internal fun treeLines(root: ViewNode, path: String, open: Set<String>, depth: Int = 0): List<TreeLine> {
    val out = mutableListOf<TreeLine>()
    fun walk(node: ViewNode, p: String, d: Int) {
        out += TreeLine(p, d, node, props = false)
        if (p !in open) return
        if (node.shownProperties().isNotEmpty()) out += TreeLine(p, d + 1, node, props = true)
        node.children.forEachIndexed { i, child -> walk(child, "$p/$i", d + 1) }
    }
    walk(root, path, depth)
    return out
}

/** A view's properties as shown: the encoder's own `meta:` bookkeeping (hash, child count) left out. */
internal fun ViewNode.shownProperties(): List<Pair<String, String>> =
    properties.filterKeys { !it.startsWith("meta:") }.toList()

/**
 * One tree line [rowWidth] wide inside the tree's width, scrolled sideways by [scroll]. Every line of one window
 * shares [scroll] and one [rowWidth] (the deepest open row's need, or the tree's width when wider), so they all
 * agree on how far it goes and a sideways scroll over any line moves the whole tree.
 */
@Composable
internal fun TreeFrame(rowWidth: Dp, scroll: ScrollState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().horizontalScroll(scroll)) {
        Box(Modifier.width(rowWidth)) { content() }
    }
}

/**
 * A view's row at [depth]: a chevron (turned while [open]), the class's simple name with a muted pill for `gone` or
 * `invisible`, and under it the id in the primary color and the size. A click opens or closes it.
 */
@Composable
internal fun ViewRow(node: ViewNode, depth: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val turn by layoutFraction(open, glide = !LocalReduceMotion.current)
    Row(
        modifier.fillMaxWidth().expandable(open, onToggle)
            .padding(start = TreeIndent * depth, top = 4.dp, bottom = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = chevronLabel(open),
            Modifier.size(20.dp).rotate(90f * turn),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    node.className.substringAfterLast('.').ifEmpty { node.className.ifEmpty { "View" } },
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val hidden = node.visibility?.takeIf { it == "gone" || it == "invisible" }
                if (hidden != null) VisibilityPill(hidden)
            }
            val size = if (node.width != null && node.height != null) "${node.width}×${node.height}" else null
            if (node.id != null || size != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (node.id != null) {
                        Text(
                            node.id, Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (size != null) {
                        Text(
                            size, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** A button that opens and closes, telling assistive tech whether it is [open] ("Expanded" or "Collapsed"). */
internal fun Modifier.expandable(open: Boolean, onToggle: () -> Unit): Modifier =
    semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
        .clickable(role = Role.Button, onClickLabel = chevronLabel(open), onClick = onToggle)

/** What a click on an open/close chevron does. */
internal fun chevronLabel(open: Boolean): String = if (open) "Collapse" else "Expand"

@Composable
private fun VisibilityPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(50)) {
        Text(
            text, Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * An open view's properties at [depth], as `key: value` lines: the first [PropertiesShown], then all of them once
 * [showAll] (a "Show all" button asks).
 */
@Composable
internal fun PropertyLines(
    node: ViewNode,
    depth: Int,
    showAll: Boolean,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val props = node.shownProperties()
    Column(
        modifier.fillMaxWidth().padding(start = TreeIndent * depth + 24.dp, end = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        for ((key, value) in if (showAll) props else props.take(PropertiesShown)) {
            Text(
                "$key: $value",
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!showAll && props.size > PropertiesShown) {
            TextButton(onClick = onShowAll) { Text("Show all ${props.size} properties", maxLines = 1) }
        }
    }
}
