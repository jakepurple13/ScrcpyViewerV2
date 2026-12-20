package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Timeline
import com.programmersbox.scrcpyviewer.ui.theme.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.traces.PerfettoLauncher
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.bugreport.ExpandingRows
import com.programmersbox.scrcpyviewer.ui.bugreport.SectionLabel
import com.programmersbox.scrcpyviewer.ui.bugreport.rememberSnackbarShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.traces.record.RECORD_TRACE_LABEL
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.ShareAnchorRef
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.itemSwitchTransform
import com.programmersbox.scrcpyviewer.ui.common.mimeFor
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.rememberShareAnchor
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import com.programmersbox.scrcpyviewer.ui.common.switchDirection
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.awt.datatransfer.StringSelection
import kotlin.io.path.name

const val TracesTitle = "Traces"
const val OpenTraceFileText = "Open file…"
const val RecordTraceText = RECORD_TRACE_LABEL
const val TraceSearchHint = "Search traces"
const val RecordedGroupLabel = "Recorded on this computer"
const val OpenedGroupLabel = "Opened files"
const val ReportsGroupLabel = "In bug reports"
const val ScanningReportsText = "Looking in bug reports…"
const val DropTracesHint = "Drop .perfetto-trace, .pftrace or .trace files here"
const val EmptyTracesText = "No traces yet. Choose Record trace or Open file…, or drop a .perfetto-trace, .pftrace or .trace file on this window."

/** The empty state (its text and buttons), for tests. */
const val EmptyTracesTag = "traces-empty"
const val NoMatchesText = "No traces match your search."
const val NoTraceSelectedText = "Pick a trace to see it here."

/** The list pane's width range in two panes. */
private val ListMinWidth = 280.dp
private val ListPreferredWidth = 300.dp

/** The list's groups, in order, with their labels. */
private val Groups = listOf(
    TraceGroup.Recorded to RecordedGroupLabel,
    TraceGroup.Opened to OpenedGroupLabel,
    TraceGroup.InReports to ReportsGroupLabel,
)

/** The snackbar after a row is deleted or removed: "Deleted <name>", or "Removed <name> from the list". */
internal fun deletedMessage(entry: TraceEntry): String =
    if (entry.group == TraceGroup.Opened) "Removed ${entry.name} from the list" else "Deleted ${entry.name}"

/** The snackbar when a deleted trace's file couldn't go to the trash (it is kept). */
internal fun trashFailedMessage(entry: TraceEntry): String = "Couldn't move ${entry.name} to the trash"

/** Whether [entry] matches the search [query]: its name, its detail line, its report or its file name. */
internal fun TraceEntry.matches(query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val file = when (val k = key) {
        is TraceKey.File -> k.path.name
        is TraceKey.InReport -> k.entry
    }
    return listOfNotNull(name, detail, reportName, file).any { it.contains(q, ignoreCase = true) }
}

/**
 * The Traces rail destination, a task screen ([AdaptiveListDetail]): the list of traces (recorded here, opened files,
 * traces in bug reports) with search, Record trace ([onRecord], the record dialog), Open file… and the drop hint; the
 * panel shows the picked trace in the shared [TraceViewer]. Narrower than two panes the list comes first and the
 * viewer is pushed over it.
 *
 * [entries] and [scanning] come from the library (the report scan never holds back the other groups). A row's right
 * click opens its menu; deleting hides the row with an Undo snackbar, and the file goes to the trash when the
 * snackbar ends. [onOpenWindow] opens a trace in its own window; [perfetto] is the main window's Perfetto UI handoff.
 * [onRecordAgain] is a tab's "Record again with …" (null while no phone can record).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TracesScreen(
    state: TracesState,
    entries: List<TraceEntry>,
    scanning: Boolean,
    onOpenFile: () -> Unit,
    onOpenWindow: (TraceKey) -> Unit,
    perfetto: PerfettoLauncher,
    tool: TraceTool,
    modifier: Modifier = Modifier,
    panes: ListDetailPanes = rememberListDetailPanes(),
    recording: List<TraceRecordJob> = emptyList(),
    onStopRecording: (serial: String) -> Unit = {},
    onRecord: () -> Unit = {},
    onRecordAgain: ((TraceSource) -> Unit)? = null,
) {
    val selected by state.selected.collectAsState()
    val openRequest by state.openRequest.collectAsState()
    // A recording that landed: the viewer opens over the list in a narrow window, as a click on its row would.
    LaunchedEffect(openRequest) {
        if (openRequest != null) {
            panes.push()
            state.openHandled()
        }
    }
    val handle by state.handle.collectAsState()
    val perfettoState by perfetto.state.collectAsState()
    val snackbar = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val reduce = LocalReduceMotion.current
    val launcher = rememberSnackbarShareLauncher()
    var renaming by remember { mutableStateOf<TraceKey?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    // The rows on screen, in their order: a deleted shown trace hands the panel to the next of these.
    val visible = entries.filter { it.matches(query) }

    val actions = remember(state, perfetto, snackbar) { ScreenActions(state, perfetto, snackbar) }

    AdaptiveListDetail(
        panes = panes,
        listMinWidth = ListMinWidth,
        listPreferredWidth = ListPreferredWidth,
        hasSelection = selected != null,
        modifier = modifier,
        list = {
            TraceList(
                entries = entries,
                shown = visible,
                recording = recording.filter { query.isBlank() || it.deviceName.contains(query.trim(), ignoreCase = true) }
                    .sortedByDescending { it.startedAtMillis },
                onStopRecording = onStopRecording,
                query = query,
                onQuery = { query = it },
                scanning = scanning,
                selected = selected,
                renaming = renaming,
                onOpenFile = onOpenFile,
                onRecord = onRecord,
                onPick = { key ->
                    state.select(key)
                    panes.push()
                },
                onRename = { key, name ->
                    renaming = null
                    state.rename(key, name)
                },
                onRenameCancel = { renaming = null },
                rowActions = { entry, shareAnchor ->
                    TraceRowActions(
                        onOpen = {
                            state.select(entry.key)
                            panes.push()
                        },
                        onOpenWindow = { onOpenWindow(entry.key) },
                        onPerfetto = { actions.openInPerfetto(entry.key) },
                        onRename = { renaming = entry.key },
                        onReveal = { actions.reveal(entry.key) },
                        onShare = if (launcher.supported) {
                            { launcher.share(shareAnchor) { state.resolve(entry.key).let { file(it.toString(), mimeFor(it)) } } }
                        } else {
                            null
                        },
                        onDelete = { actions.delete(entry, visible.map { it.key }) },
                    )
                },
                onOpenWindow = onOpenWindow,
            )
        },
        detail = { onBack ->
            val keys = entries.map { it.key }
            AnimatedContent(
                targetState = handle,
                contentKey = { it?.key },
                transitionSpec = { itemSwitchTransform(switchDirection(keys.indexOf(initialState?.key), keys.indexOf(targetState?.key)), reduce) },
                modifier = Modifier.fillMaxSize(),
                label = "traceSwitch",
            ) { shown ->
                if (shown == null) {
                    EmptyPanel()
                } else {
                    // Per handle: the viewer's own state (tool prompt, tab, facts) never carries to another trace.
                    key(shown) {
                        val entry = entries.firstOrNull { it.key == shown.key }
                        val filePath = (shown.key as? TraceKey.File)?.path
                        val menuAnchor = rememberShareAnchor()
                        TraceViewer(
                            handle = shown,
                            header = traceHeader(shown.key, entry),
                            tool = tool,
                            onOpenInPerfetto = { actions.openInPerfetto(shown.key) },
                            perfetto = perfettoState,
                            menu = TraceViewerMenu(
                                onReveal = { actions.reveal(shown.key) },
                                onShare = if (launcher.supported) {
                                    { launcher.share(menuAnchor) { state.resolve(shown.key).let { file(it.toString(), mimeFor(it)) } } }
                                } else {
                                    null
                                },
                                onCopyPath = filePath?.let { p -> { state.scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(p.toString()))) } } },
                                onClose = state::closeTrace,
                                shareAnchor = menuAnchor,
                            ),
                            onOpenInNewWindow = { onOpenWindow(shown.key) },
                            onBack = onBack,
                            onRetry = state::retry,
                            onReload = state::reload,
                            onRecordAgain = onRecordAgain,
                        )
                    }
                }
            }
        },
    )
}

/** The viewer's header for [key]: the row's name, and its detail line with the date. */
internal fun traceHeader(key: TraceKey, entry: TraceEntry?): TraceHeader {
    if (entry == null) {
        val name = when (key) {
            is TraceKey.File -> key.path.name
            is TraceKey.InReport -> key.entry.substringAfterLast('/')
        }
        return TraceHeader(name, "")
    }
    return TraceHeader(
        entry.name,
        listOf(entry.detail, traceWhen(entry.modified)).filter { it.isNotEmpty() }.joinToString(" · "),
        entry.device,
    )
}

/** The screen's actions that outlive a click: they run on the state's scope and report in the snackbar. */
private class ScreenActions(val state: TracesState, val perfetto: PerfettoLauncher, val snackbar: SnackbarHostState?) {
    fun openInPerfetto(key: TraceKey) {
        state.scope.launch {
            val path = try {
                state.resolve(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbar?.showSnackbar("Couldn't open the trace: ${e.message ?: e.toString()}")
                return@launch
            }
            perfetto.open(path)
        }
    }

    fun reveal(key: TraceKey) {
        when (key) {
            is TraceKey.File -> revealInFolder(key.path)
            is TraceKey.InReport -> revealInFolder(key.zip)
        }
    }

    /**
     * Hides the row at once ([visible]: the rows on screen, in order); Undo brings it back, the snackbar ending (or
     * the window closing) commits it.
     */
    fun delete(entry: TraceEntry, visible: List<TraceKey>) {
        state.delete(entry.key, visible)
        val failed = { trashFailed(entry) }
        if (snackbar == null) {
            state.commitDelete(entry.key, failed)
            return
        }
        // A delete still waiting on its Undo ends now (and is committed); any other snackbar is left alone.
        state.pendingDelete?.cancel()
        state.pendingDelete = state.scope.launch {
            var result: SnackbarResult? = null
            try {
                result = snackbar.showSnackbar(deletedMessage(entry), actionLabel = "Undo", duration = SnackbarDuration.Long)
            } finally {
                if (result == SnackbarResult.ActionPerformed) state.undoDelete(entry) else state.commitDelete(entry.key, failed)
            }
        }
    }

    /** The file couldn't go to the trash: it is kept and its row is back; say so. */
    private fun trashFailed(entry: TraceEntry) {
        state.scope.launch { snackbar?.showSnackbar(trashFailedMessage(entry)) }
    }
}

@Composable
private fun EmptyPanel() {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            NoTraceSelectedText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** The list pane: the header with Record trace and Open file…, search, the groups, and the drop hint at the end. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraceList(
    entries: List<TraceEntry>,
    shown: List<TraceEntry>,
    recording: List<TraceRecordJob>,
    onStopRecording: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    scanning: Boolean,
    selected: TraceKey?,
    renaming: TraceKey?,
    onOpenFile: () -> Unit,
    onRecord: () -> Unit,
    onPick: (TraceKey) -> Unit,
    onRename: (TraceKey, String) -> Unit,
    onRenameCancel: () -> Unit,
    rowActions: (TraceEntry, ShareAnchorRef) -> TraceRowActions,
    onOpenWindow: (TraceKey) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val material = materialRows
    val highlight = rememberSelectionHighlight()
    val shape = styledCorner(12.dp)
    val enter = if (reduce) fadeIn(tween(120)) else expandFadeIn()
    val exit = if (reduce) fadeOut(tween(120)) else shrinkFadeOut()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            AdaptiveRow(
                text = {
                    Text(TracesTitle, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                control = { size -> HeaderButtons(size, onRecord, onOpenFile) },
                textMin = 80.dp,
            )
            SearchField(query, onQuery, TraceSearchHint, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp))
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
                .then(if (material) Modifier.selectionHighlight(highlight, MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier)
                .padding(bottom = 16.dp),
        ) {
            AnimatedVisibility(entries.isEmpty() && recording.isEmpty() && !scanning, enter = enter, exit = exit) {
                Column(Modifier.fillMaxWidth().testTag(EmptyTracesTag).padding(horizontal = 8.dp, vertical = 12.dp)) {
                    Text(
                        EmptyTracesText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // The header's two actions again; a narrow list wraps Open file… under Record trace.
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RecordButton(onRecord, iconOnly = false)
                        OpenFileButton(onOpenFile, iconOnly = false)
                    }
                }
            }
            AnimatedVisibility(entries.isNotEmpty() && shown.isEmpty() && recording.isEmpty(), enter = enter, exit = exit) {
                Text(
                    NoMatchesText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            }
            for ((group, label) in Groups) {
                val rows = shown.filter { it.group == group }
                // Recordings still running sit at the top of Recorded; a finished one's row collapses as its trace's
                // row slides in.
                val items = (if (group == TraceGroup.Recorded) recording.map { ListItem.Recording(it) } else emptyList()) +
                    rows.map { ListItem.Saved(it) }
                AnimatedVisibility(items.isNotEmpty(), enter = enter, exit = exit) {
                    Box(Modifier.padding(horizontal = 8.dp)) { SectionLabel(label) }
                }
                if (group == TraceGroup.InReports) {
                    AnimatedVisibility(scanning && rows.isEmpty(), enter = enter, exit = exit) { ScanningLine() }
                }
                ExpandingRows(items, key = { it.key }) { item ->
                    if (item is ListItem.Recording) {
                        var menuOpen by remember { mutableStateOf(false) }
                        RecordingRow(
                            job = item.job,
                            onMenu = { menuOpen = true },
                            modifier = Modifier.padding(vertical = 1.dp),
                            menu = {
                                RecordingRowMenu(menuOpen, { menuOpen = false }, item.job) { onStopRecording(item.job.serial) }
                            },
                        )
                    } else {
                        val entry = (item as ListItem.Saved).entry
                        var menuOpen by remember { mutableStateOf(false) }
                        val anchor = rememberShareAnchor()
                        val isSelected = entry.key == selected
                        TraceRow(
                            entry = entry,
                            renaming = renaming == entry.key,
                            onClick = { onPick(entry.key) },
                            onMenu = { menuOpen = true },
                            onOpenWindow = { onOpenWindow(entry.key) },
                            onRename = { name -> onRename(entry.key, name) },
                            onRenameCancel = onRenameCancel,
                            modifier = Modifier.padding(vertical = 1.dp)
                                .then(
                                    if (material) Modifier.selectionHighlightTarget(highlight, isSelected).clip(shape)
                                    else Modifier.listRow(isSelected, shape),
                                )
                                .then(anchor.modifier),
                            menu = {
                                TraceRowMenu(menuOpen, { menuOpen = false }, entry, rowActions(entry, anchor))
                            },
                        )
                    }
                }
            }
            DropHint(Modifier.padding(horizontal = 8.dp).padding(top = 16.dp))
        }
    }
}

/** One row of the list: a recording still running, or a trace on disk or in a report. */
private sealed interface ListItem {
    val key: Any

    data class Recording(val job: TraceRecordJob) : ListItem {
        override val key: Any get() = "recording:${job.serial}"
    }

    data class Saved(val entry: TraceEntry) : ListItem {
        override val key: Any get() = entry.key
    }
}

@Composable
private fun ScanningLine() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text(
            ScanningReportsText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The dashed box saying trace files can be dropped (the whole main window takes the drop). */
@Composable
private fun DropHint(modifier: Modifier = Modifier) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier.fillMaxWidth()
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    outline,
                    cornerRadius = CornerRadius(10.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .padding(horizontal = 12.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            DropTracesHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The list header's actions at [size]: Record trace (filled, the primary action) then Open file… (tonal), labels only,
 * so both fit the 300 dp list of two panes. [ControlSize.Icons] keeps Record trace's label and drops Open file…'s to an
 * icon; [ControlSize.Menu] drops both. An icon-only button is named by its tooltip. Composed in [AdaptiveRow]'s probes
 * too, so no effects here.
 */
@Composable
private fun HeaderButtons(size: ControlSize, onRecord: () -> Unit, onOpenFile: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        RecordButton(onRecord, iconOnly = size == ControlSize.Menu, leadingIcon = false)
        OpenFileButton(onOpenFile, iconOnly = size != ControlSize.Full, leadingIcon = false)
    }
}

@Composable
private fun RecordButton(onClick: () -> Unit, iconOnly: Boolean, leadingIcon: Boolean = true) {
    if (iconOnly) {
        IconTooltip(RecordTraceText) {
            FilledIconButton(onClick = onClick) {
                Icon(Icons.Outlined.Timeline, contentDescription = RecordTraceText, modifier = Modifier.size(18.dp))
            }
        }
    } else {
        Button(onClick = onClick) {
            if (leadingIcon) {
                Icon(Icons.Outlined.Timeline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(RecordTraceText, maxLines = 1)
        }
    }
}

@Composable
private fun OpenFileButton(onClick: () -> Unit, iconOnly: Boolean, leadingIcon: Boolean = true) {
    if (iconOnly) {
        IconTooltip(OpenTraceFileText) {
            FilledTonalIconButton(onClick = onClick) {
                Icon(Icons.Outlined.FileOpen, contentDescription = OpenTraceFileText, modifier = Modifier.size(18.dp))
            }
        }
    } else {
        FilledTonalButton(onClick = onClick) {
            if (leadingIcon) {
                Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(OpenTraceFileText, maxLines = 1)
        }
    }
}

/** An icon-only button named by a tooltip of [label]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconTooltip(label: String, content: @Composable () -> Unit) {
    TooltipArea(tooltip = { LabelTooltip(label) }) { content() }
}
