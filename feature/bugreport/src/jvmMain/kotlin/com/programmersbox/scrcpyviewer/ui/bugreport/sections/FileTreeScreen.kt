package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.WindowDump
import com.programmersbox.scrcpyviewer.bugreport.sections.FileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.ProtoKind
import com.programmersbox.scrcpyviewer.bugreport.sections.ProtoNode
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import kotlinx.coroutines.CancellationException

/** The file tree's list test tag. */
const val FileTreeTag = "fileTree"

/** The caption over a protobuf tree: it is read without its `.proto` schema. */
const val ProtoSchemaCaption = "Read without its schema: field numbers, not names."

/** The tree header's close button, shown when the tree sits beside the list. */
const val CloseTreeLabel = "Close tree"

/** The row a file that can't be decoded shows. */
const val CouldNotReadFile = "Couldn't read this file"

/** One line of an open protobuf tree: a field at [depth], [path] its index chain from the top ("3/0/2"). */
internal data class ProtoLine(val path: String, val depth: Int, val node: ProtoNode)

/** The lines [fields] shows with the nested messages in [open] (by path) opened. */
internal fun protoLines(fields: List<ProtoNode>, open: Set<String>): List<ProtoLine> {
    val out = mutableListOf<ProtoLine>()
    fun walk(nodes: List<ProtoNode>, prefix: String, depth: Int) {
        nodes.forEachIndexed { i, n ->
            val path = if (prefix.isEmpty()) "$i" else "$prefix/$i"
            out += ProtoLine(path, depth, n)
            if (n.children.isNotEmpty() && path in open) walk(n.children, path, depth + 1)
        }
    }
    walk(fields, "", 0)
    return out
}

/**
 * Files' detail: entry [name] read as a tree through [treeFor] (asked once per name, off the UI thread by its
 * caller), with its name in a header: Back to list while [onBack] is set (pushed over the list), else a close button
 * ([onClose]) beside the list. A protobuf dump shows its fields under a caption that says it is read without its
 * schema; a nested message opens into its own; `visible_windows.zip` shows a card per window that opens into its view
 * tree, as What was running does. An empty file, or one that can't be read, says so. Rows open and close on the layout
 * spring (fades under reduced motion). [name] null: nothing (the list shows alone).
 */
@Composable
internal fun FileTreeDetail(name: String?, treeFor: suspend (String) -> FileTree, onBack: (() -> Unit)?, onClose: () -> Unit) {
    if (name == null) return
    val tree by produceState<FileTree?>(null, name) {
        value = null
        value = try {
            treeFor(name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileTree.Failed(e.message ?: "It can't be read")
        }
    }
    val reduce = LocalReduceMotion.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                BackArrowRow(onBack) { m ->
                    Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name.substringAfterLast('/'), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Pushed over the list, Back closes it; beside the list, this does.
            if (onBack == null) {
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = CloseTreeLabel) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Crossfade(tree, Modifier.weight(1f), animationSpec = if (reduce) snap() else tween(150), label = "fileTree") { t ->
            when (t) {
                null -> Box(Modifier.fillMaxSize().padding(16.dp)) { EmptyLine("Reading…") }
                FileTree.Empty -> Box(Modifier.fillMaxSize().padding(16.dp)) { EmptyLine("This file is empty") }
                is FileTree.Failed -> Box(Modifier.fillMaxSize().padding(16.dp)) { FailedRow(t.reason) }
                is FileTree.Proto -> ProtoTreeList(t.fields)
                is FileTree.Windows -> WindowTreeList(t.windows)
            }
        }
    }
}

/** "Couldn't read this file" over [reason], in the error color. */
@Composable
private fun FailedRow(reason: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(CouldNotReadFile, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A protobuf tree under [ProtoSchemaCaption]: each field a row; a nested message opens into its fields. Deep rows
 * scroll sideways together.
 */
@Composable
private fun ProtoTreeList(fields: List<ProtoNode>) {
    var open by remember(fields) { mutableStateOf(emptySet<String>()) }
    val reduce = LocalReduceMotion.current
    val scroll = remember(fields) { ScrollState(0) }
    // Flattened once per open or close, not on every frame of a window resize.
    val lines = remember(fields, open) { protoLines(fields, open) }
    val deepest = remember(lines) { lines.maxOfOrNull { it.depth } ?: 0 }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val placement = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        val fadeIn = if (reduce) null else tween<Float>(150)
        val fadeOut = if (reduce) null else tween<Float>(120)
        val rowWidth = maxOf(maxWidth - 16.dp, TreeIndent * deepest + TreeRowContent)
        LazyColumn(Modifier.fillMaxSize().testTag(FileTreeTag), contentPadding = PaddingValues(8.dp)) {
            item(key = "caption") {
                Text(
                    ProtoSchemaCaption, Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (fields.isEmpty()) item(key = "none") { EmptyLine("This message has no fields") }
            items(lines, key = { it.path }) { line ->
                TreeFrame(rowWidth, scroll, Modifier.animateItem(fadeInSpec = fadeIn, fadeOutSpec = fadeOut, placementSpec = placement)) {
                    ProtoRow(
                        line.node, line.depth, open = line.path in open,
                        onToggle = { open = if (line.path in open) open - line.path else open + line.path },
                    )
                }
            }
        }
    }
}

/**
 * One protobuf field at [depth]: a chevron for a nested message (turned while [open]), "field N" with its kind in a
 * pill, then its value (a number, a quoted string, a byte count, a field count).
 */
@Composable
private fun ProtoRow(node: ProtoNode, depth: Int, open: Boolean, onToggle: () -> Unit) {
    val opens = node.children.isNotEmpty()
    val turn by layoutFraction(open, glide = !LocalReduceMotion.current)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        (if (opens) Modifier.fillMaxWidth().expandable(open, onToggle) else Modifier.fillMaxWidth())
            .padding(start = TreeIndent * depth, top = 4.dp, bottom = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (opens) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = chevronLabel(open),
                Modifier.size(20.dp).rotate(90f * turn), tint = muted,
            )
        } else {
            Spacer(Modifier.size(20.dp))
        }
        if (node.kind == ProtoKind.More) {
            Text(
                node.value, Modifier.weight(1f).padding(start = 4.dp),
                style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = muted,
            )
            return@Row
        }
        Column(Modifier.weight(1f).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("field ${node.field}", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, maxLines = 1)
                KindPill(node.kind.label)
            }
            Text(
                node.value,
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                color = if (node.kind == ProtoKind.Text) MaterialTheme.colorScheme.primary else muted,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun KindPill(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(50)) {
        Text(
            text, Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        )
    }
}

/** `visible_windows.zip`: What was running's window cards and view tree rows, every window closed at first. */
@Composable
private fun WindowTreeList(windows: List<WindowDump>) {
    val trees = remember(windows) { WindowTrees(windows) }
    val reduce = LocalReduceMotion.current
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val placement = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        val fadeIn = if (reduce) null else tween<Float>(150)
        val fadeOut = if (reduce) null else tween<Float>(120)
        LazyColumn(
            Modifier.fillMaxSize().testTag(FileTreeTag),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (windows.isEmpty()) item(key = "none") { EmptyLine("No window dumps in this file") }
            windowTreeItems(windows, trees, window >= SizeMinWindow, maxWidth - 32.dp - TreeInset, placement, fadeIn, fadeOut)
        }
    }
}
