package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.EntryKind
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.bugreport.RawTextState
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** The All services list's test tag. */
const val ServicesListTag = "servicesList"

/**
 * Every dumpsys service, report section and zip file of the report ([entries]), to read any part of it. Above the
 * list, in its pane only: a find field and a filter chip per kind with its count (kinds the report lacks have none),
 * so a pushed detail covers them and gets the full height. The list keeps the
 * entries matching both the window's [search] and the find field, grouped by kind. Picking one shows its text beside
 * the list ([AllServicesDetail], through [textFor]); under two panes' width the list comes first and the text is
 * pushed over it (Back to list returns). [onOpenRaw] opens the entry in a raw text window; [onShowInFinder] reveals a
 * binary file.
 */
@Composable
fun AllServicesScreen(
    entries: List<ReportEntry>,
    search: String,
    textFor: (ReportEntry) -> RawTextState?,
    onOpenRaw: (ReportEntry) -> Unit,
    onShowInFinder: (ReportEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    var find by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(emptySet<EntryKind>()) }
    var selected by remember { mutableStateOf<ReportEntry?>(null) }
    val panes = rememberListDetailPanes()
    val counts = remember(entries) { entries.groupingBy { it.kind }.eachCount() }
    val shown = remember(entries, search, find, hidden) {
        entries.filter { it.kind !in hidden && it.name.contains(search, ignoreCase = true) && it.name.contains(find, ignoreCase = true) }
    }
    // The header rides with the list, so a pushed detail gets the section's full height.
    AdaptiveListDetail(
        panes = panes,
        listMinWidth = 220.dp,
        listPreferredWidth = 260.dp,
        hasSelection = selected != null,
        list = {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                    Text("All services", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Every dumpsys output, report section and zip file.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FindInList(find, { find = it }, Modifier.fillMaxWidth().padding(top = 10.dp))
                    KindChips(
                        counts, hidden,
                        onToggle = { k -> hidden = if (k in hidden) hidden - k else hidden + k },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Box(Modifier.weight(1f)) {
                    EntryList(shown, selected, find.ifEmpty { search }) {
                        selected = it
                        panes.push()
                    }
                }
            }
        },
        detail = { onBack -> AllServicesDetail(selected, onBack, textFor, onOpenRaw, onShowInFinder) },
        modifier = modifier,
    )
}

/** The list's own find field: a 34 dp pill with a search icon, "Find" until typed in, and a clear button. */
@Composable
private fun FindInList(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        modifier = modifier.height(34.dp).semantics { contentDescription = "Find in list" },
        decorationBox = { inner ->
            Row(
                Modifier.background(scheme.surfaceContainerHigh, styledCorner(999.dp)).padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text("Find", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                    inner()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear find", modifier = Modifier.size(16.dp))
                    }
                } else {
                    Spacer(Modifier.width(4.dp))
                }
            }
        },
    )
}

/**
 * A chip per kind the report has, "<kind> <count>", checked while its rows show; the check grows in and out on the
 * layout spring. They wrap onto more lines in a narrow window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindChips(counts: Map<EntryKind, Int>, hidden: Set<EntryKind>, onToggle: (EntryKind) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (kind in EntryKind.entries) {
            val n = counts[kind] ?: 0
            if (n == 0) continue
            FilterChip(
                selected = kind !in hidden,
                onClick = { onToggle(kind) },
                label = { Text("${kind.label} $n", maxLines = 1) },
            )
        }
    }
}

/**
 * [entries] grouped by kind under small uppercase headers, each row its name (monospace, [query] highlighted) with
 * its size at the end; [selected] is highlighted (sliding in the Material style). Rows leaving fade out and the rest
 * glide up, except while the window is dragged.
 */
@Composable
private fun EntryList(entries: List<ReportEntry>, selected: ReportEntry?, query: String, onPick: (ReportEntry) -> Unit) {
    val reduce = LocalReduceMotion.current
    val match = matchBackground()
    val material = materialRows
    val highlight = rememberSelectionHighlight()
    val shape = styledCorner(8.dp)
    val groups = remember(entries) { entries.groupBy { it.kind } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val placement = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        LazyColumn(
            Modifier.fillMaxSize().testTag(ServicesListTag)
                .then(if (material) Modifier.selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        ) {
            if (entries.isEmpty()) {
                item(key = "none") {
                    Text(
                        "Nothing matches.",
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = null).padding(8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            for ((kind, rows) in groups) {
                item(key = "header:$kind") {
                    Text(
                        kind.label.uppercase(), style = MaterialTheme.typography.labelSmall, letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        modifier = Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = placement)
                            .fillMaxWidth().padding(start = 10.dp, top = 10.dp, bottom = 4.dp),
                    )
                }
                items(rows, key = { it.key }) { entry ->
                    val isSelected = entry == selected
                    Row(
                        Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = placement)
                            .fillMaxWidth().height(32.dp)
                            .then(if (material) Modifier.selectionHighlightTarget(highlight, isSelected).clip(shape) else Modifier.listRow(isSelected, shape))
                            .selectable(selected = isSelected, role = Role.Button) { onPick(entry) }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            highlighted(entry.name, query, match), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            formatSize(entry.size), Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** A key unique in the list: the same service can be dumped at two priorities. */
private val ReportEntry.key: String get() = "${kind.name}:$name:${section?.start ?: -1}"
