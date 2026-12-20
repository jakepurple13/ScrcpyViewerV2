package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryException
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CardButtons
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NoBrowserText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenedText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoSite
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PortBusyText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StartingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardActions
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceToolCard
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.WaitingText
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.BarItem
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.PriorityBar
import com.programmersbox.scrcpyviewer.ui.common.ShareAnchorRef
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.openWebUrl
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import com.programmersbox.scrcpyviewer.ui.traces.tabs.SqlState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import kotlin.math.roundToInt

/** The viewer's tabs, in order. [tabSources] says which data sources feed each one. */
enum class TraceTab(val label: String) { Overview("Overview"), Timeline("Timeline"), Frames("Frames"), Cpu("CPU"), Memory("Memory"), Power("Power"), Logcat("Logcat"), Sql("SQL"), Info("Trace info") }

/**
 * What the viewer's header says: the trace's [name] and a [meta] line (device · Android · length · size · when).
 * [device] is the phone a recorded trace came from (its sidecar), when known.
 */
data class TraceHeader(val name: String, val meta: String, val device: String? = null)

/**
 * The ⋮ menu's items; a null one is left out. Close trace releases the trace for this view only. [shareAnchor], when
 * given, marks the ⋮ button, so the host's share sheet can point at it.
 */
data class TraceViewerMenu(
    val onReveal: (() -> Unit)?,
    val onShare: (() -> Unit)?,
    val onCopyPath: (() -> Unit)?,
    val onClose: () -> Unit,
    val shareAnchor: ShareAnchorRef? = null,
)

const val OpenInNewWindowText = "Open in new window"
const val OpenInPerfettoText = "Open in Perfetto UI"
const val TraceMenuText = "Trace options"
const val ShareTraceText = "Share…"
const val CopyPathText = "Copy path"
const val CloseTraceText = "Close trace"

/** The tab switcher's test tag; each tab's page has [traceTabTag]. */
const val TraceViewerContentTag = "traceViewerContent"

fun traceTabTag(tab: TraceTab) = "traceTab:${tab.name}"

/** From this viewer width the header buttons show their labels; narrower, icons with descriptions. */
private val HeaderLabelsMinWidth = 600.dp

/** Under this viewer width the download card's buttons stack, full width. */
private val StackButtonsWidth = 520.dp

/**
 * One trace, shared by the Traces screen's detail pane and a trace window: a header (back arrow when [onBack], the
 * name and [TraceHeader.meta], Open in new window when [onOpenInNewWindow], Open in Perfetto UI, and the ⋮ [menu]),
 * then [handle]'s trace. Until it is ready the trace processor card shows in place of the tabs: the [tool]'s download
 * (asked for, followed or joined here, or the installed older version kept; Cancel says [DownloadCanceledText] in the
 * host's [LocalSnackbarHostState], in this view only), the read's progress, or why it failed
 * (Try again when [onRetry]). [onReload] reads the trace again for every holder when the given session is still its
 * own: the SQL tab asks for it when a cancelled query keeps the processor busy (no reload without it). Ready, it shows its [TraceTab]s; a tab with no data offers "Record again with …", which
 * calls [onRecordAgain] with the source to tick (no button when it is null: no phone can record).
 *
 * [perfetto] is the host's Perfetto UI handoff: the button is off while it is busy, and its status shows under the
 * header. The labels drop under 600 dp of viewer width; the card's buttons stack under 520.
 */
@Composable
fun TraceViewer(
    handle: TraceHandle,
    header: TraceHeader,
    tool: TraceTool,
    onOpenInPerfetto: () -> Unit,
    perfetto: PerfettoOpen,
    menu: TraceViewerMenu,
    modifier: Modifier = Modifier,
    onOpenInNewWindow: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRecordAgain: ((TraceSource) -> Unit)? = null,
    onReload: ((TraceQueries) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val wait = remember(tool) { ToolWait(tool, scope) }
    TraceViewer(
        handle, header, tool, wait, onOpenInPerfetto, perfetto, menu, modifier,
        onOpenInNewWindow, onBack, onRetry, onRecordAgain, onReload,
    )
}

/**
 * [TraceViewer] on the host's own [wait] for the tool: a host that shows its own download progress (the bug report's
 * sidebar ring) passes the [ToolWait] it follows, so its Cancel stops that progress at once.
 */
@Composable
fun TraceViewer(
    handle: TraceHandle,
    header: TraceHeader,
    tool: TraceTool,
    wait: ToolWait,
    onOpenInPerfetto: () -> Unit,
    perfetto: PerfettoOpen,
    menu: TraceViewerMenu,
    modifier: Modifier = Modifier,
    onOpenInNewWindow: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onRecordAgain: ((TraceSource) -> Unit)? = null,
    onReload: ((TraceQueries) -> Unit)? = null,
    showPerfettoStatus: Boolean = true,
    collectNotices: Boolean = true,
) {
    val load by handle.state.collectAsState()
    val reduce = LocalReduceMotion.current
    // The handoff ignores a click while a server runs; the buttons are off then too.
    val busy = perfetto is PerfettoOpen.Starting || perfetto is PerfettoOpen.Waiting || perfetto is PerfettoOpen.NoBrowser
    val scope = rememberCoroutineScope()
    // "Download canceled…" from this view's Cancel, in the host's toast. A host showing two viewers on one wait (one
    // closing) lets only one of them say it.
    val snackbar = LocalSnackbarHostState.current
    LaunchedEffect(wait, snackbar, collectNotices) {
        if (!collectNotices) return@LaunchedEffect
        wait.notices.collect { message ->
            launch {
                snackbar?.currentSnackbarData?.dismiss()
                snackbar?.showSnackbar(message)
            }
        }
    }
    // The SQL tab's text, result and note outlive a reload (the trace read again after a query that wouldn't stop).
    // The host's reload as it is now: the one given when this trace was first shown may be stale.
    val reloadNow by rememberUpdatedState(onReload)
    val sql = remember(handle) {
        fun current() = (handle.state.value as? TraceLoad.Ready)?.trace?.queries
        SqlState(
            { q ->
                // A query sent while the trace is read again (after a stuck query) waits for the new session.
                val load = handle.state.first { it is TraceLoad.Ready || it is TraceLoad.Failed }
                ((load as? TraceLoad.Ready)?.trace?.queries ?: throw QueryException("The trace isn't loaded")).query(q)
            },
            scope,
            // No probe without a host reload or a ready session to restart: a cancel while the trace loads says nothing.
            reloader = {
                val stuck = current()
                if (stuck == null || reloadNow == null) null else { { reloadNow?.invoke(stuck) } }
            },
        )
    }
    // A run on a trace this view no longer shows would wait on its handle for good: stop it (no probe, no reload).
    DisposableEffect(sql) { onDispose { sql.release() } }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        Column(Modifier.fillMaxSize()) {
            ViewerHeader(header, width >= HeaderLabelsMinWidth, !busy, onOpenInPerfetto, onOpenInNewWindow, onBack, menu)
            PerfettoStatus(perfetto.takeIf { showPerfettoStatus } ?: PerfettoOpen.Idle())
            // Not ready ↔ ready cross-fades; the card's own states glide inside it.
            AnimatedContent(
                targetState = load,
                modifier = Modifier.fillMaxSize(),
                contentKey = { it is TraceLoad.Ready },
                transitionSpec = {
                    (fadeIn(tween(if (reduce) 120 else 220, delayMillis = if (reduce) 0 else 60)) togetherWith fadeOut(tween(120)))
                        .using(SizeTransform(clip = true) { _, _ -> if (reduce) snap() else layoutSpring() })
                },
                label = "traceLoad",
            ) { shown ->
                if (shown is TraceLoad.Ready) {
                    ReadyViewer(shown.trace, handle.key, header, onOpenInPerfetto, !busy, onRecordAgain, sql)
                } else {
                    NotReady(shown, handle, tool, wait, width < StackButtonsWidth, !busy, onOpenInPerfetto, onRetry)
                }
            }
        }
    }
}

@Composable
private fun ViewerHeader(
    header: TraceHeader,
    labels: Boolean,
    perfettoEnabled: Boolean,
    onOpenInPerfetto: () -> Unit,
    onOpenInNewWindow: (() -> Unit)?,
    onBack: (() -> Unit)?,
    menu: TraceViewerMenu,
) {
    val reduce = LocalReduceMotion.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val items = buildList {
        if (onOpenInNewWindow != null) {
            add(
                BarItem("window", priority = 2, menuLabel = OpenInNewWindowText, onMenuClick = onOpenInNewWindow) {
                    HeaderButton(Icons.Outlined.FilterNone, OpenInNewWindowText, labels, tonal = false, enabled = true, onOpenInNewWindow)
                },
            )
        }
        add(
            BarItem("perfetto", priority = 1, menuLabel = OpenInPerfettoText, onMenuClick = onOpenInPerfetto.takeIf { perfettoEnabled }) {
                HeaderButton(Icons.AutoMirrored.Outlined.OpenInNew, OpenInPerfettoText, labels, tonal = true, enabled = perfettoEnabled, onOpenInPerfetto)
            },
        )
    }
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
        BackArrowRow(onBack) { m ->
            Row(m, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(header.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(header.meta, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                // The buttons drop or regain their labels at one width: only then does the bar's width glide; a
                // window drag otherwise moves it in the same frame.
                PriorityBar(items, Modifier.glideWidthOnFlip(labels, enabled = !reduce))
                TraceMenu(menu)
            }
        }
    }
}

/**
 * The width this lays out at: the content's own, in the same frame, except after [flip] changes (the header's labels
 * on or off), when it glides there with [layoutSpring] from the width shown before. Content wider than the width shown
 * mid-glide is clipped. A width change during a glide re-aims it. Instant without [enabled] (reduced motion).
 */
@Composable
private fun Modifier.glideWidthOnFlip(flip: Any, enabled: Boolean): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val glide = remember { WidthGlide() }
    return clipToBounds().layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val width = glide.widthFor(placeable.width, flip, scope)
        layout(width, placeable.height) { placeable.place(0, 0) }
    }
}

/** [glideWidthOnFlip]'s width: its target, or on the way there after a flip. */
private class WidthGlide {
    private var shape: Any? = null
    private var last: Int? = null
    private var anim: Animatable<Float, AnimationVector1D>? = null

    // Counted at once (not when the coroutine first runs), so the frame that starts a glide already shows it.
    private var running = 0

    fun widthFor(target: Int, flip: Any, scope: CoroutineScope): Int {
        val flipped = shape != null && shape != flip
        shape = flip
        val shown = anim?.takeIf { running > 0 }?.value?.roundToInt() ?: last
        last = target
        val a = anim
        if (flipped && shown != null && shown != target) {
            animate(Animatable(shown.toFloat()).also { anim = it }, target, scope)
        } else if (a != null && running > 0 && a.targetValue != target.toFloat()) {
            animate(a, target, scope)
        }
        val now = anim?.takeIf { running > 0 }?.value?.roundToInt() ?: target
        return now.coerceAtLeast(0)
    }

    private fun animate(a: Animatable<Float, AnimationVector1D>, target: Int, scope: CoroutineScope) {
        running++
        scope.launch {
            try {
                a.animateTo(target.toFloat(), layoutSpring())
            } finally {
                running--
            }
        }
    }
}

/** A header button: icon and label, or the icon alone (described by [label]) when not [labels]. */
@Composable
private fun HeaderButton(icon: ImageVector, label: String, labels: Boolean, tonal: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (!labels) {
        IconButton(onClick = onClick, enabled = enabled) { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) }
        return
    }
    val content: @Composable () -> Unit = {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, Modifier.padding(start = 8.dp), maxLines = 1)
    }
    if (tonal) FilledTonalButton(onClick = onClick, enabled = enabled) { content() }
    else OutlinedButton(onClick = onClick, enabled = enabled) { content() }
}

/** The ⋮ button and its menu, outside the [PriorityBar] (menus never go in bar items). */
@Composable
private fun TraceMenu(menu: TraceViewerMenu) {
    var open by remember { mutableStateOf(false) }
    val reveal = remember { revealLabel(OpenPlatform.current()) }
    Box {
        IconButton(onClick = { open = true }, modifier = menu.shareAnchor?.modifier ?: Modifier) {
            Icon(Icons.Filled.MoreVert, contentDescription = TraceMenuText)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun item(label: String, action: (() -> Unit)?) = action?.let { label to it }
            listOfNotNull(
                item(reveal, menu.onReveal),
                item(ShareTraceText, menu.onShare),
                item(CopyPathText, menu.onCopyPath),
                item(CloseTraceText, menu.onClose),
            ).forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    action()
                })
            }
        }
    }
}

/** The status [PerfettoStatus] shows for this; null when there is none (idle without a note). */
internal val PerfettoOpen.statusText: String?
    get() = when (this) {
        is PerfettoOpen.Idle -> note
        PerfettoOpen.Starting -> StartingText
        is PerfettoOpen.Waiting -> WaitingText
        PerfettoOpen.Opened -> OpenedText
        is PerfettoOpen.PortBusy -> PortBusyText
        is PerfettoOpen.NoBrowser -> NoBrowserText
        is PerfettoOpen.Failed -> message
    }

/**
 * The Perfetto UI handoff's status (under a viewer's header, or a report trace card's buttons), sliding open and shut
 * (a fade under reduce motion): its text, the link to open by hand while waiting or without a browser, and with the port
 * busy, Show in Finder (the copied-out file) and Open ui.perfetto.dev to drag it in.
 */
@Composable
fun PerfettoStatus(perfetto: PerfettoOpen, modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
    val reduce = LocalReduceMotion.current
    val text = perfetto.statusText
    // While it slides shut, the last status stays on it.
    var last by remember { mutableStateOf(perfetto) }
    SideEffect { if (text != null) last = perfetto }
    val shown = if (text != null) perfetto else last
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val reveal = remember { revealLabel(OpenPlatform.current()) }
    AnimatedVisibility(
        text != null,
        modifier,
        enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
    ) {
        val color = when (shown) {
            is PerfettoOpen.Failed -> MaterialTheme.colorScheme.error
            is PerfettoOpen.Idle, is PerfettoOpen.PortBusy -> warnColor()
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(shown.statusText.orEmpty(), style = MaterialTheme.typography.bodySmall, color = color)
            val url = (shown as? PerfettoOpen.Waiting)?.url ?: (shown as? PerfettoOpen.NoBrowser)?.url
            if (url != null) {
                SelectionContainer {
                    Text(url, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
            if (shown is PerfettoOpen.PortBusy) {
                fun say(message: String) = scope.launch { snackbar?.showSnackbar(message) }
                CardButtons(stacked = false) { m ->
                    OutlinedButton(onClick = { if (!revealInFolder(shown.path)) say("Couldn't show ${shown.path.fileName}") }, modifier = m) {
                        Text(reveal)
                    }
                    TextButton(onClick = { if (!openWebUrl(PerfettoSite)) say("Couldn't open a browser") }, modifier = m) {
                        Text(OpenPerfettoSiteText)
                    }
                }
            }
        }
    }
}

const val OpenPerfettoSiteText = "Open ui.perfetto.dev"

/** The trace processor card until the trace is ready: the tool's download, the read's progress, or the failure. */
@Composable
private fun NotReady(
    load: TraceLoad,
    handle: TraceHandle,
    tool: TraceTool,
    wait: ToolWait,
    stacked: Boolean,
    perfettoEnabled: Boolean,
    onOpenInPerfetto: () -> Unit,
    onRetry: (() -> Unit)?,
) {
    val state by tool.state.collectAsState()
    val scanned by tool.scanned.collectAsState()
    val flags by wait.flags.collectAsState()
    val traceBytes by produceState(0L, handle.key) { value = fileSize(handle.key) }
    val view = when (load) {
        TraceLoad.WaitingForTool -> waitingCardView(flags, state, scanned, tool, traceBytes)
        is TraceLoad.Reading -> ToolCardView.Reading(load.loadedBytes, traceBytes)
        is TraceLoad.Failed -> ToolCardView.ReadFailed(load.message, retry = onRetry != null, back = false)
        // Only while the ready content fades in.
        is TraceLoad.Ready -> ToolCardView.Reading(traceBytes, traceBytes)
    }
    val actions = remember(wait, handle, onOpenInPerfetto, onRetry) {
        ToolCardActions(
            onDownload = wait::download,
            onCancel = wait::cancel,
            onBack = wait::back,
            onOpenInPerfetto = onOpenInPerfetto,
            onKeepInstalled = handle::keepInstalled,
            onRetryRead = { onRetry?.invoke() },
        )
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TraceToolCard(view, actions, stacked, perfetto = perfettoEnabled)
    }
}

/** The trace file's size for the read's progress; 0 when it isn't a file on disk or can't be read. */
internal suspend fun fileSize(key: TraceKey): Long = when (key) {
    is TraceKey.File -> withContext(Dispatchers.IO) { runCatching { Files.size(key.path) }.getOrDefault(0L) }
    is TraceKey.InReport -> 0L
}
