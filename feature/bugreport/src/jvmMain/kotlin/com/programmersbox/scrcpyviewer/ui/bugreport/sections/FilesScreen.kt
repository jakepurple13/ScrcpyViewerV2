package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ZipItem
import com.programmersbox.scrcpyviewer.bugreport.sections.FileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.isTreeEntry
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes

/** The button of an entry Files opens as a tree. */
const val OpenAsTree = "Open as tree"

/** True for an entry the raw text window shows: `.txt`, no extension, an ANR or a text tombstone. */
fun isTextEntry(name: String): Boolean {
    val base = name.substringAfterLast('/')
    val ext = base.substringAfterLast('.', "")
    return ext.equals("txt", ignoreCase = true) || ext.isEmpty() || name.startsWith("FS/data/anr/") ||
        (name.startsWith("FS/data/tombstones/") && base.startsWith("tombstone_") && !base.endsWith(".pb"))
}

/**
 * Every entry of the report zip with its size, the window's [search] highlighted in the names. A text entry
 * ([isTextEntry]) has Open ([onOpen], the raw text window); a protobuf dump under `proto/` or `visible_windows.zip`
 * ([isTreeEntry]) has Open as tree, which shows it as a tree read through [treeFor]; any other has [revealLabel]
 * ([onReveal]: extract it and show it in Finder). The button moves under the name, then drops its label, as the window
 * narrows. The list fills the width at every size until a tree is open; then the tree shows beside it from an 840 dp
 * window, else pushed over it. Back to list, Esc, ⌘[ (Ctrl+[) or the tree's close button (beside the list) close the
 * tree and the list fills the width again.
 */
@Composable
fun FilesScreen(
    items: List<ZipItem>,
    search: String,
    revealLabel: String,
    onOpen: (ZipItem) -> Unit,
    onReveal: (ZipItem) -> Unit,
    treeFor: suspend (String) -> FileTree,
    modifier: Modifier = Modifier,
) {
    var tree by remember { mutableStateOf<String?>(null) }
    // The tree last open: the detail keeps showing it while it slides away after a close.
    var shown by remember { mutableStateOf<String?>(null) }
    val panes = rememberListDetailPanes()
    // Back (the arrow, Esc, ⌘[) clears the push: that closes the tree.
    LaunchedEffect(panes.pushed) { if (!panes.pushed) tree = null }
    AdaptiveListDetail(
        panes = panes,
        listMinWidth = 300.dp,
        listPreferredWidth = 380.dp,
        hasSelection = tree != null,
        list = {
            FileList(items, search, revealLabel, onOpen, onReveal, onTree = {
                tree = it.name
                shown = it.name
                panes.push()
            })
        },
        detail = { onBack -> FileTreeDetail(shown, treeFor, onBack, onClose = { panes.back() }) },
        modifier = modifier,
        twoPaneOnlyWithSelection = true,
    )
}

@Composable
private fun FileList(
    items: List<ZipItem>,
    search: String,
    revealLabel: String,
    onOpen: (ZipItem) -> Unit,
    onReveal: (ZipItem) -> Unit,
    onTree: (ZipItem) -> Unit,
) {
    val match = matchBackground()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item(key = "count") {
            Text(
                if (items.size == 1) "1 file" else "${items.size} files",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(items, key = { it.name }) { item ->
            Column {
                AdaptiveRow(
                    text = {
                        Column {
                            Text(highlighted(item.name, search, match), style = MaterialTheme.typography.bodyMedium)
                            Text(formatSize(item.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    control = { size ->
                        when {
                            isTextEntry(item.name) -> FileAction("Open", Icons.Outlined.Description, size) { onOpen(item) }
                            isTreeEntry(item.name) -> FileAction(OpenAsTree, Icons.Outlined.AccountTree, size) { onTree(item) }
                            else -> FileAction(revealLabel, Icons.Outlined.FolderOpen, size) { onReveal(item) }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    textMin = 160.dp,
                    gap = 8.dp,
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

/** A row's button: labelled at [ControlSize.Full], an icon named by [label] otherwise. */
@Composable
private fun FileAction(label: String, icon: ImageVector, size: ControlSize, onClick: () -> Unit) {
    if (size == ControlSize.Full) {
        TextButton(onClick = onClick) {
            Icon(icon, contentDescription = null, Modifier.size(16.dp))
            Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
        }
    } else {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = label) }
    }
}
