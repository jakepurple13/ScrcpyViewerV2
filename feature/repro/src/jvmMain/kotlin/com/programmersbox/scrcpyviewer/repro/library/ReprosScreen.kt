package com.programmersbox.scrcpyviewer.repro.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.repro.open.MarkKind
import com.programmersbox.scrcpyviewer.ui.bugreport.ExpandingRows
import com.programmersbox.scrcpyviewer.ui.bugreport.SectionLabel
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.itemSwitchTransform
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import com.programmersbox.scrcpyviewer.ui.common.switchDirection
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val REPROS_TITLE = "Repros"
const val OPEN_REPRO_LABEL = "Open…"
private val ListMinWidth = 300.dp
private val ListPreferredWidth = 380.dp
private val DAY = DateTimeFormatter.ofPattern("MMM d")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** The parts a repro may hold, in the detail's order; the summary's labels start with these. */
private val ALL_PARTS = listOf("Video", "Steps", "Logcat", "Network", "Screenshot", "Device", "Bug report")

private fun length(ms: Long?): String = ms?.let { "%d:%02d".format(it / 60_000, it / 1000 % 60) } ?: ""

/** "Today", "Yesterday", or "Dec 18". */
internal fun dayLabel(ms: Long, today: LocalDate, zone: ZoneId): String {
    val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DAY.format(day)
    }
}

private fun ReproSummary.title(): String = phone ?: if (unreadable) file.fileName.toString() else "Repro"

private fun ReproSummary.matches(q: String): Boolean = q.isBlank() ||
    listOfNotNull(phone, note, file.fileName.toString()).any { it.contains(q.trim(), ignoreCase = true) }

/**
 * The Repros rail destination, a task screen ([AdaptiveListDetail]): the saved repros in Downloads › Scrcpy Vwr,
 * newest first and grouped by day, each with its screenshot, phone, time, note and parts; search and Open…. The
 * detail shows the picked one with Open, Open as macro, Open bug report (when it holds one), Show in folder, Share and
 * Delete (Undo in the snackbar).
 * [picture] gives a repro's screenshot at a height in px.
 */
@Composable
fun ReprosScreen(
    state: ReprosState,
    entries: List<ReproSummary>,
    onOpen: (Path) -> Unit,
    onOpenFile: () -> Unit,
    onOpenAsMacro: (Path) -> Unit,
    picture: suspend (Path, Int) -> ImageBitmap?,
    modifier: Modifier = Modifier,
    /** Opens the bug report a repro holds in the bug report window. */
    onOpenBugReport: (Path) -> Unit = {},
    panes: ListDetailPanes = rememberListDetailPanes(),
    today: () -> LocalDate = { LocalDate.now() },
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val reduce = LocalReduceMotion.current
    val shown = entries.filter { it.file !in state.hidden }
    val visible = shown.filter { it.matches(state.query) }
    val selected = shown.firstOrNull { it.file == state.selected }
    // A picked repro that left the folder (deleted in Finder) is no longer picked.
    LaunchedEffect(entries, state.selected) {
        if (state.selected != null && entries.none { it.file == state.selected }) state.select(null)
    }
    val snackbar = LocalSnackbarHostState.current
    val ui = rememberCoroutineScope()
    AdaptiveListDetail(
        panes = panes,
        listMinWidth = ListMinWidth,
        listPreferredWidth = ListPreferredWidth,
        hasSelection = selected != null,
        modifier = modifier,
        list = {
            ReproList(shown, visible, state, today(), zone, onOpenFile, picture) { file ->
                state.select(file)
                panes.push()
            }
        },
        detail = { onBack ->
            val keys = visible.map { it.file }
            AnimatedContent(
                targetState = selected,
                contentKey = { it?.file },
                transitionSpec = { itemSwitchTransform(switchDirection(keys.indexOf(initialState?.file), keys.indexOf(targetState?.file)), reduce) },
                modifier = Modifier.fillMaxSize(),
                label = "reproSwitch",
            ) { repro ->
                if (repro == null) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text("Pick a repro to see it here", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    ReproDetail(
                        repro, onBack, zone, today(), picture,
                        onOpen = { onOpen(repro.file) },
                        onOpenAsMacro = { onOpenAsMacro(repro.file) },
                        onOpenBugReport = { onOpenBugReport(repro.file) },
                        onDelete = {
                            onBack?.invoke()
                            state.delete(repro.file, snackbar, ui)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun ReproList(
    all: List<ReproSummary>,
    visible: List<ReproSummary>,
    state: ReprosState,
    today: LocalDate,
    zone: ZoneId,
    onOpenFile: () -> Unit,
    picture: suspend (Path, Int) -> ImageBitmap?,
    onPick: (Path) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val material = materialRows
    val highlight = rememberSelectionHighlight()
    val shape = styledCorner(14.dp)
    val enter = if (reduce) fadeIn(tween(120)) else expandFadeIn()
    val exit = if (reduce) fadeOut(tween(120)) else shrinkFadeOut()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val iconOnly = maxWidth < 400.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(REPROS_TITLE, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    if (iconOnly) {
                        IconButton(onClick = onOpenFile) { Icon(Icons.Outlined.FolderOpen, contentDescription = OPEN_REPRO_LABEL) }
                    } else {
                        OutlinedButton(onClick = onOpenFile) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = OPEN_REPRO_LABEL, Modifier.size(18.dp))
                            Text(OPEN_REPRO_LABEL, Modifier.padding(start = 8.dp), maxLines = 1)
                        }
                    }
                }
                SearchField(state.query, { state.query = it }, "Search notes and phones", Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp))
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp)
                    .then(if (material) Modifier.selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier)
                    .padding(bottom = 16.dp),
            ) {
                AnimatedVisibility(all.isEmpty(), enter = enter, exit = exit) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("No repros yet", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Repros you save from a mirror window show here. Drop a .vwrrepro file to add one.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                AnimatedVisibility(all.isNotEmpty() && visible.isEmpty(), enter = enter, exit = exit) {
                    Text(
                        "No repro matches “${state.query.trim()}”",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                }
                val groups = visible.groupBy { dayLabel(it.atMs, today, zone) }
                for ((day, rows) in groups) {
                    Box(Modifier.padding(horizontal = 8.dp)) { SectionLabel(day) }
                    ExpandingRows(rows, key = { it.file }) { r ->
                        val isSelected = r.file == state.selected
                        ReproRow(
                            r, zone, picture, onClick = { onPick(r.file) },
                            modifier = Modifier.padding(vertical = 1.dp).then(
                                if (material) Modifier.selectionHighlightTarget(highlight, isSelected).clip(shape)
                                else Modifier.listRow(isSelected, shape),
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** The repro's screenshot at [heightDp], or a plain tile while it loads or when there is none. */
@Composable
private fun Picture(r: ReproSummary, heightDp: Int, picture: suspend (Path, Int) -> ImageBitmap?, modifier: Modifier) {
    val px = with(LocalDensity.current) { heightDp.dp.roundToPx() }
    val image by produceState<ImageBitmap?>(null, r.file, r.hasScreenshot, px) {
        value = if (r.hasScreenshot) picture(r.file, px) else null
    }
    val shape = RoundedCornerShape((heightDp / 10).dp)
    Box(
        modifier.height(heightDp.dp).aspectRatio(9f / 19.5f).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        AnimatedVisibility(image != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            image?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReproRow(r: ReproSummary, zone: ZoneId, picture: suspend (Path, Int) -> ImageBitmap?, onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Picture(r, 78, picture, Modifier)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                Text(r.title(), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!r.unreadable) {
                    Text(
                        listOf(TIME.format(Instant.ofEpochMilli(r.atMs).atZone(zone)), length(r.lengthMs)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    )
                }
            }
            Text(
                if (r.unreadable) "Can't read this repro" else r.note ?: "No note",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!r.unreadable) {
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (r.crash) Chip("Crash", MaterialTheme.colorScheme.error)
                    r.parts.take(3).forEach { Chip(it) }
                    if (r.parts.size > 3) Chip("+${r.parts.size - 3}")
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        Modifier.border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp),
        style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReproDetail(
    r: ReproSummary,
    onBack: (() -> Unit)?,
    zone: ZoneId,
    today: LocalDate,
    picture: suspend (Path, Int) -> ImageBitmap?,
    onOpen: () -> Unit,
    onOpenAsMacro: () -> Unit,
    onOpenBugReport: () -> Unit,
    onDelete: () -> Unit,
) {
    val share = rememberShareLauncher()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BackArrowRow(onBack) { m ->
            Column(m) {
                val title = if (r.unreadable) r.title() else
                    "${r.title()} · ${dayLabel(r.atMs, today, zone)}, ${TIME.format(Instant.ofEpochMilli(r.atMs).atZone(zone))}"
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(length(r.lengthMs).takeIf { it.isNotEmpty() }?.let { "$it long" }, r.file.fileName.toString()).filterNotNull().joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (r.unreadable) {
            Text("Can't read this repro. It may be damaged, or not a repro at all.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpen)) {
                    Picture(r, 300, picture, Modifier)
                    Box(
                        Modifier.align(Alignment.Center).size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = Color.White) }
                }
                // Beside the picture while there is room for 240 dp, else under it at full width.
                Column(Modifier.weight(1f).widthIn(min = 240.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(12.dp),
                    ) {
                        Text("Note", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(r.note ?: "No note")
                    }
                    Marks(r)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ALL_PARTS.forEach { p ->
                            val has = r.parts.firstOrNull { it == p || it.startsWith("$p ") }
                            Text(
                                if (has == null) "$p · left out" else has,
                                Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (has == null) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!r.unreadable) {
                Button(onClick = onOpen) { Text("Open", maxLines = 1) }
                OutlinedButton(onClick = onOpenAsMacro, enabled = r.parts.any { it.startsWith("Steps") }) { Text("Open as macro", maxLines = 1) }
                // Only a repro saved with a bug report has one to open.
                if ("Bug report" in r.parts) OutlinedButton(onClick = onOpenBugReport) { Text("Open bug report", maxLines = 1) }
            }
            OutlinedButton(onClick = { revealInFolder(r.file) }) { Text("Show in folder", maxLines = 1) }
            if (!r.unreadable) OutlinedButton(onClick = { share.share { file(r.file.toString(), "application/zip") } }) { Text("Share", maxLines = 1) }
            OutlinedButton(onClick = onDelete) { Text("Delete", maxLines = 1, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** The repro's steps, errors, crashes and failed requests on a strip as long as the repro. */
@Composable
private fun Marks(r: ReproSummary) {
    val start = r.startMs ?: return
    val len = r.lengthMs?.takeIf { it > 0 } ?: return
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Timeline", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().heightIn(min = 28.dp).height(28.dp).clip(RoundedCornerShape(8.dp)).background(scheme.surfaceContainerLow)) {
            for (m in r.marks) {
                val x = ((m.atMs - start).toFloat() / len).coerceIn(0f, 1f) * size.width
                val (color, h, w) = when (m.kind) {
                    MarkKind.Crash -> Triple(scheme.error, 20.dp.toPx(), 5.dp.toPx())
                    MarkKind.FailedRequest -> Triple(Color(0xFFE8452C), 10.dp.toPx(), 3.dp.toPx())
                    MarkKind.LogError -> Triple(Color(0xFFF5A524), 16.dp.toPx(), 3.dp.toPx())
                    else -> Triple(scheme.primary, 16.dp.toPx(), 3.dp.toPx())
                }
                drawLine(color, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), strokeWidth = w)
            }
        }
    }
}
