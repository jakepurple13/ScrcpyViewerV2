package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.traces.OpenInPerfettoText
import com.programmersbox.scrcpyviewer.ui.traces.PerfettoStatus
import com.programmersbox.scrcpyviewer.ui.traces.ToolWait
import com.programmersbox.scrcpyviewer.ui.traces.TraceHeader
import com.programmersbox.scrcpyviewer.ui.traces.TraceViewer
import com.programmersbox.scrcpyviewer.ui.traces.TraceViewerMenu
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The open viewer's test tag under [trace]'s card (its height animates as it opens and closes). */
fun reportTraceViewerTag(trace: TraceFile) = "reportTraceViewer:${trace.entry}"

/** The test tag of the Perfetto UI status under [trace]'s card (it slides in and out). */
fun cardStatusTag(trace: TraceFile) = "reportTraceStatus:${trace.entry}"

/** The viewer is never shorter than this; in a shorter window the section scrolls. */
private val ViewerMinHeight = 360.dp

/** At most this many frames following a viewer into view (about two seconds). */
private const val ScrollFrames = 120

/**
 * The bug report's Trace section: the title, then one card per trace (name, size, entry; **Open here** ([onPick]),
 * Open in Perfetto UI, Show in Finder). The card of the held trace ([selected], whose [handle] is on that trace)
 * grows the shared [TraceViewer] under its buttons, as tall as the visible section (at least 360 dp), inside the
 * section's scroll; its Open here hides. Open here on another card collapses the old viewer while the new one grows,
 * and the section scrolls the new viewer to its top, filling the section (in one step under reduce motion, and when
 * the section shows with a trace already open). The viewer's ⋮ has Show in Finder,
 * Share… (with [onShare]) and Close trace ([onCloseTrace]); it has no "Record again" (a report can't record). The
 * viewer follows the [tool] on the window's own [wait] (`ReportTrace.wait`), so its Cancel stops the sidebar ring at
 * once.
 * [perfetto] is the window's Perfetto UI handoff, started for [perfettoTrace]: its status shows under that trace's
 * viewer header when it is open, else under that trace's card; every Open in Perfetto UI is off while it is busy.
 * [data] null: "Not in this report"; no traces: a card saying why ([onOpenHealth] for a failed save) and how to record
 * one.
 */
@Composable
internal fun ReportTraceSection(
    data: TraceData?,
    selected: TraceFile?,
    handle: TraceHandle?,
    tool: TraceTool,
    wait: ToolWait,
    perfetto: PerfettoOpen,
    perfettoTrace: TraceFile?,
    onPick: (TraceFile) -> Unit,
    onOpenInPerfetto: (TraceFile) -> Unit,
    onOpenInNewWindow: (TraceFile) -> Unit,
    onReveal: (TraceFile) -> Unit,
    onShare: ((TraceFile) -> Unit)?,
    onCloseTrace: () -> Unit,
    onRetry: () -> Unit,
    onReload: (TraceQueries) -> Unit,
    onOpenHealth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (data == null) return NotInReportScreen(TraceTitle, modifier)
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stacked = window < StackButtonsWindowDp.dp
    val reveal = remember { revealLabel(OpenPlatform.current()) }
    // The handoff ignores a click while a server runs; the buttons are off then too.
    val busy = perfetto is PerfettoOpen.Starting || perfetto is PerfettoOpen.Waiting || perfetto is PerfettoOpen.NoBrowser
    // The card showing the viewer: the picked trace, once the handle is on it (never a frame of the old trace).
    val open = data.traces.firstOrNull { it == selected && handle != null && handle.key.entry == it.entry }
    val reduce = LocalReduceMotion.current
    val scroll = rememberScrollState()
    val viewers = remember { HashMap<String, LayoutCoordinates>() }
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // A viewer that opens comes to the top of the section, which it fills (its card's name and buttons scroll away
    // above it): gliding there, or in one step under reduce motion and when the section shows with a trace already
    // open (coming back to Trace).
    var composed by remember { mutableStateOf(false) }
    val pad = with(LocalDensity.current) { SectionPadding.toPx() }
    LaunchedEffect(open) {
        val instant = reduce || !composed
        composed = true
        val target = open ?: return@LaunchedEffect
        followIntoView(scroll, instant) {
            val card = viewers[target.entry]?.takeIf { it.isAttached } ?: return@followIntoView null
            val box = viewport?.takeIf { it.isAttached } ?: return@followIntoView null
            scroll.value + box.localPositionOf(card, Offset.Zero).y - pad
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { viewport = it }) {
        // Scrolled to the top, the viewer (under its 1 dp divider) fills the section inside its padding.
        val viewerHeight = (maxHeight - SectionPadding * 2 - 1.dp).coerceAtLeast(ViewerMinHeight)
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(SectionPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionTitle(TraceTitle, TraceSub)
            if (data.traces.isEmpty()) {
                // The reader always gives a reason without traces; none at all reads as never collected.
                NoTraceCard(data.reason ?: NoTraceReason.NotCollected, onOpenHealth, Modifier.padding(top = CardGap))
            } else {
                for (t in data.traces) key(t.entry) {
                    // The status follows the trace that started it: in its open viewer, else under its card.
                    val ownStatus = perfettoTrace == t
                    TraceCard(
                        t, isOpen = open == t, stacked, reveal, busy,
                        status = perfetto.takeIf { ownStatus && open != t } ?: PerfettoOpen.Idle(),
                        onOpenHere = { onPick(t) },
                        onOpenInPerfetto = { onOpenInPerfetto(t) }, onReveal = { onReveal(t) },
                        modifier = Modifier.padding(top = CardGap),
                    ) {
                        CardViewer(
                            t, handle.takeIf { open == t }, viewerHeight, tool, wait, perfetto, showStatus = ownStatus,
                            onPlaced = { viewers[t.entry] = it },
                            onOpenInPerfetto = { onOpenInPerfetto(t) },
                            menu = TraceViewerMenu(
                                onReveal = { onReveal(t) },
                                onShare = onShare?.let { share -> { share(t) } },
                                onCopyPath = null,
                                onClose = onCloseTrace,
                            ),
                            onOpenInNewWindow = { onOpenInNewWindow(t) },
                            onRetry = onRetry, onReload = onReload,
                        )
                    }
                }
            }
        }
    }
}

/** The entry of a report trace's key; null for a file. */
private val TraceKey.entry: String? get() = (this as? TraceKey.InReport)?.entry

/**
 * Scrolls [scroll] to [target] (re-read each frame: the card moves while the viewer above it closes), gliding there on
 * the layout spring, or following it in one step a frame when [instant]. Ends once the target holds still after the
 * glide, when it is gone (null), after [ScrollFrames], or as soon as the user scrolls (it never pulls against them).
 */
internal suspend fun followIntoView(scroll: ScrollState, instant: Boolean, target: () -> Float?) {
    kotlinx.coroutines.coroutineScope {
        val start = scroll.value.toFloat()
        val progress = Animatable(if (instant) 1f else 0f)
        val glide = if (!instant) launch { progress.animateTo(1f, layoutSpring()) } else null
        var last = Float.NaN
        var still = 0
        // Where this loop left the scroll. A wheel tick is a one-step scrollBy, never in progress at a frame,
        // so a position this loop didn't write is the user's too.
        var wrote = scroll.value
        repeat(ScrollFrames) {
            withFrameNanos { }
            // Content shrinking under the scroll clamps it to the new end: that move is layout's, not the user's.
            val clamped = wrote > scroll.maxValue && scroll.value == scroll.maxValue
            val moved = abs(scroll.value - wrote) > 1 && !clamped
            // Between this loop's own one-step scrolls, a scroll in progress is the user's (a wheel, a drag).
            if (scroll.isScrollInProgress || moved) {
                glide?.cancel()
                return@coroutineScope
            }
            val to = target() ?: return@coroutineScope
            val at = (start + (to - start) * progress.value).roundToInt().coerceIn(0, scroll.maxValue)
            if (at != scroll.value) scroll.scrollTo(at)
            wrote = scroll.value
            still = if (to == last && !progress.isRunning) still + 1 else 0
            last = to
            if (still >= 3) return@coroutineScope
        }
    }
}

/**
 * One trace's card: name, size and entry, then its buttons (Open here hidden while [isOpen], sliding out and back
 * in), the Perfetto UI [status] this card started (sliding in under the buttons; nothing while it has none), then
 * [viewer] across the card's full width.
 */
@Composable
private fun TraceCard(
    trace: TraceFile,
    isOpen: Boolean,
    stacked: Boolean,
    reveal: String,
    busy: Boolean,
    status: PerfettoOpen,
    onOpenHere: () -> Unit,
    onOpenInPerfetto: () -> Unit,
    onReveal: () -> Unit,
    modifier: Modifier,
    viewer: @Composable () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier.fillMaxWidth(), shape = TraceCardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Column(Modifier.padding(TraceCardPadding)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(trace.name, style = MaterialTheme.typography.titleSmall)
                        Text(formatBytes(trace.bytes), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            trace.entry, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = muted,
                        )
                    }
                    CardButtons(stacked) { m ->
                        AnimatedVisibility(
                            !isOpen,
                            enter = if (reduce) fadeIn(tween(120)) else expandIn(layoutSpring(), expandFrom = Alignment.TopStart) + fadeIn(tween(150)),
                            exit = if (reduce) fadeOut(tween(120)) else shrinkOut(layoutSpring(), shrinkTowards = Alignment.TopStart) + fadeOut(tween(120)),
                        ) {
                            Button(onClick = onOpenHere, modifier = m) { Text(OpenHereText) }
                        }
                        OutlinedButton(onClick = onOpenInPerfetto, modifier = m, enabled = !busy) { Text(OpenInPerfettoText) }
                        TextButton(onClick = onReveal, modifier = m) { Text(reveal) }
                    }
                }
                // Its 12 dp gap is inside it, so the gap slides open and shut with it.
                PerfettoStatus(status, Modifier.testTag(cardStatusTag(trace)), padding = PaddingValues(top = 12.dp))
            }
            viewer()
        }
    }
}

/**
 * The shared viewer under a card while [handle] is set, a divider above it: it grows open from the top on the layout
 * spring and shrinks shut, keeping the last trace shown while it closes; under reduce motion it fades in and goes at
 * once. [height] (the viewer's, without the divider) comes from the section's constraints, so a window drag resizes it
 * in the same frame. [onPlaced] gives its place, for the section's scroll.
 */
@Composable
private fun CardViewer(
    trace: TraceFile,
    handle: TraceHandle?,
    height: Dp,
    tool: TraceTool,
    wait: ToolWait,
    perfetto: PerfettoOpen,
    showStatus: Boolean,
    onPlaced: (LayoutCoordinates) -> Unit,
    onOpenInPerfetto: () -> Unit,
    menu: TraceViewerMenu,
    onOpenInNewWindow: () -> Unit,
    onRetry: () -> Unit,
    onReload: (TraceQueries) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    var last by remember { mutableStateOf(handle) }
    SideEffect { if (handle != null) last = handle }
    AnimatedVisibility(
        handle != null,
        Modifier.testTag(reportTraceViewerTag(trace)).onGloballyPositioned(onPlaced),
        enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        // Under reduce motion it goes at once: a viewer fading out above the next one would hold the section's layout,
        // then jump it when it leaves.
        exit = if (reduce) ExitTransition.None else shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
    ) {
        val shown = handle ?: last ?: return@AnimatedVisibility
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val header = TraceHeader(trace.name, "${formatBytes(trace.bytes)} · ${trace.entry}")
            val m = Modifier.fillMaxWidth().height(height)
            // Per handle: Try again, or Close then Open here, starts the viewer's own state (tab, prompt) fresh.
            key(shown) {
                TraceViewer(
                    shown, header, tool, wait, onOpenInPerfetto, perfetto, menu, m,
                    onOpenInNewWindow = onOpenInNewWindow, onRetry = onRetry, onRecordAgain = null, onReload = onReload,
                    showPerfettoStatus = showStatus,
                    // Only the open viewer says "Download canceled…", not one still closing beside it.
                    collectNotices = handle != null,
                )
            }
        }
    }
}

/** The trace and no-trace cards' shape and padding. */
internal val TraceCardShape = RoundedCornerShape(16.dp)
internal val TraceCardPadding = 26.dp

/** Extra space above each card: with the column's 8 dp, about 24 dp between blocks. */
private val CardGap = 16.dp

/** Under this window width the card's buttons stack, full width. */
private const val StackButtonsWindowDp = 520
