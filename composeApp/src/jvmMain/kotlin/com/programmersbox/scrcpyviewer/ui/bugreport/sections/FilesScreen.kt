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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ZipItem
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize

/** True for an entry the raw text window shows: `.txt`, no extension, an ANR or a text tombstone. */
fun isTextEntry(name: String): Boolean {
    val base = name.substringAfterLast('/')
    val ext = base.substringAfterLast('.', "")
    return ext.equals("txt", ignoreCase = true) || ext.isEmpty() || name.startsWith("FS/data/anr/") ||
        (name.startsWith("FS/data/tombstones/") && base.startsWith("tombstone_") && !base.endsWith(".pb"))
}

/**
 * Every entry of the report zip with its size, the window's [search] highlighted in the names. A text entry
 * ([isTextEntry]) has Open ([onOpen], the raw text window); any other has [revealLabel] ([onReveal]: extract it and
 * show it in Finder). The button moves under the name, then drops its label, as the window narrows.
 */
@Composable
fun FilesScreen(
    items: List<ZipItem>,
    search: String,
    revealLabel: String,
    onOpen: (ZipItem) -> Unit,
    onReveal: (ZipItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val match = matchBackground()
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item(key = "count") {
            Text(
                if (items.size == 1) "1 file" else "${items.size} files",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(items, key = { it.name }) { item ->
            val text = isTextEntry(item.name)
            Column {
                AdaptiveRow(
                    text = {
                        Column {
                            Text(highlighted(item.name, search, match), style = MaterialTheme.typography.bodyMedium)
                            Text(formatSize(item.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    control = { size ->
                        if (text) {
                            FileAction("Open", Icons.Outlined.Description, size) { onOpen(item) }
                        } else {
                            FileAction(revealLabel, Icons.Outlined.FolderOpen, size) { onReveal(item) }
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
