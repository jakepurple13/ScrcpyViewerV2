package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.common.wrapGlide
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.nio.file.Path

/** Where "Open in Perfetto UI" is: the trace's own Perfetto UI handoff, start to end. */
sealed interface PerfettoOpen {
    /** Nothing running; [note] says why the last try ended (it timed out) when it should be said. */
    data class Idle(val note: String? = null) : PerfettoOpen

    /** Copying the trace out of the report and opening the port. */
    data object Starting : PerfettoOpen

    /** The browser was sent to [url]; waiting for Perfetto UI to fetch the trace. */
    data class Waiting(val url: String) : PerfettoOpen

    /** Perfetto UI fetched the trace. */
    data object Opened : PerfettoOpen

    /** Port 9001 is taken; the trace is at [path] to drag into ui.perfetto.dev by hand. */
    data class PortBusy(val path: Path) : PerfettoOpen

    /** No browser could be opened; the server waits for [url] to be opened by hand. */
    data class NoBrowser(val url: String) : PerfettoOpen

    data class Failed(val message: String) : PerfettoOpen
}

/** Perfetto UI's own site, for dragging a trace in. */
const val PerfettoSite = "https://ui.perfetto.dev"

const val TraceTitle = "Trace"
const val TraceSub = "What threads were doing, frame by frame."
const val TimedOutNote = "Perfetto UI didn't ask for the trace in time. Try again."
const val StartingText = "Getting the trace ready…"
const val WaitingText = "Opened ui.perfetto.dev in your browser. It loads the trace from this computer; nothing is uploaded."
const val OpenedText = "Perfetto UI loaded the trace in your browser."
const val PortBusyText = "Port 9001 is in use, so Perfetto UI can't load the trace from here. " +
    "Drag the file into ui.perfetto.dev instead."
const val NoBrowserText = "Couldn't open a browser. Open this link in one to load the trace:"
const val OpenHereText = "Open here"
const val NextTimeHeading = "To include one next time"
val NextTimeSteps = listOf(
    "1. On the phone, open Developer options › System tracing.",
    "2. Turn on Attach recordings to bug reports (Android 14+: long traces also work).",
    "3. Start a trace, reproduce the bug, then take the bug report.",
)

/**
 * The built-in trace in this window: the card under [trace]'s card shows [card] (none when null); "Open here" on a
 * trace calls [onOpenHere]. While [scrollPending] the list scrolls the card into view once, then calls [onScrolled],
 * so coming back to Trace later leaves the list where it was.
 */
class InAppTraceUi(
    val trace: TraceFile?,
    val card: ToolCardView?,
    val onOpenHere: (TraceFile) -> Unit,
    val actions: ToolCardActions,
    val scrollPending: Boolean = true,
    val onScrolled: () -> Unit = {},
)

/** The status line's test tag. */
const val TraceStatusTag = "traceStatus"

/** The no-trace card's title for [reason]. */
fun noTraceTitle(reason: NoTraceReason): String = when (reason) {
    NoTraceReason.SaveFailed -> "The trace couldn't be saved"
    NoTraceReason.NothingRecorded -> "No trace was recording"
    NoTraceReason.NotCollected -> "This report has no trace"
}

/** The no-trace card's body for [reason]. */
fun noTraceBody(reason: NoTraceReason): String = when (reason) {
    NoTraceReason.SaveFailed ->
        "A trace was recording, but the phone failed to save it into this report. Report health has the error."
    NoTraceReason.NothingRecorded ->
        "The report looked for a trace, but none was recording on the phone, so there was nothing to save."
    NoTraceReason.NotCollected ->
        "This report didn't look for a trace. A report only carries one when a trace was recording as it was taken."
}

private val CardShape = RoundedCornerShape(16.dp)
private val CardPadding = 26.dp

/** Extra space above each card: with the list's 8 dp, about 24 dp between blocks. */
private val CardGap = 16.dp

/** Under this window width the card's buttons stack, full width. */
private const val StackButtonsWindowDp = 520

/**
 * The report's Perfetto traces, one card each (name, size, entry) with **Open in Perfetto UI** ([onOpen]) and Show in
 * Finder ([onReveal]); the card of [activeTrace] (else the first) shows [state]'s status line, sliding in and out.
 * When the port is busy the status line's own Show in Finder shows the copied-out file ([onRevealPath]).
 * Without traces: one card saying why ([TraceData.reason]; [onOpenHealth] for a failed save) and how to record one.
 * [data] null: "Not in this report". Open is off while [state] is busy (starting, or a server waiting).
 * With [inApp], each card leads with **Open here**, and the built-in trace card ([TraceToolCard]) opens under the
 * card of [InAppTraceUi.trace].
 */
@Composable
fun TraceScreen(
    data: TraceData?,
    state: PerfettoOpen,
    onOpen: (TraceFile) -> Unit,
    onReveal: (TraceFile) -> Unit,
    onRevealPath: (Path) -> Unit,
    onOpenSite: () -> Unit,
    onOpenHealth: () -> Unit,
    modifier: Modifier = Modifier,
    activeTrace: TraceFile? = null,
    inApp: InAppTraceUi? = null,
) {
    if (data == null) return NotInReportScreen(TraceTitle, modifier)
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stacked = window < StackButtonsWindowDp.dp
    val reveal = remember { revealLabel(OpenPlatform.current()) }
    // The view model ignores a call while a server runs; the button is off then too.
    val busy = state is PerfettoOpen.Starting || state is PerfettoOpen.Waiting || state is PerfettoOpen.NoBrowser
    val active = activeTrace?.takeIf { it in data.traces } ?: data.traces.firstOrNull()
    val listState = rememberLazyListState()
    val reduce = LocalReduceMotion.current
    val cardHeight = remember { intArrayOf(0) }
    // Once per Open here: in a short or narrow window the card opens below the trace's card. Snaps under reduce motion.
    val scrollTo = inApp?.trace?.takeIf { inApp.scrollPending && inApp.card != null && it in data.traces }
    val onScrolled by rememberUpdatedState(inApp?.onScrolled ?: {})
    LaunchedEffect(scrollTo) {
        val target = scrollTo ?: return@LaunchedEffect
        // After it is laid out (and, with motion, has slid open).
        repeat(if (reduce) 2 else OpenFrames) { withFrameNanos { } }
        scrollCardIntoView(listState, data.traces.indexOf(target) + 1, cardHeight[0], animate = !reduce)
        onScrolled()
    }
    SectionList(TraceTitle, TraceSub, modifier, state = listState) { _ ->
        if (data.traces.isEmpty()) {
            // The reader always gives a reason without traces; none at all reads as never collected.
            val reason = data.reason ?: NoTraceReason.NotCollected
            item(key = "none") { NoTraceCard(reason, onOpenHealth, Modifier.padding(top = CardGap)) }
            return@SectionList
        }
        for (t in data.traces) {
            item(key = t.entry) {
                Column(Modifier.padding(top = CardGap)) {
                    TraceCard(
                        t, state, showStatus = t == active, stacked, reveal, busy,
                        onOpenHere = inApp?.let { { it.onOpenHere(t) } },
                        onOpen = { onOpen(t) }, onReveal = { onReveal(t) }, onRevealPath, onOpenSite,
                    )
                    if (inApp != null) {
                        InAppCard(inApp.card.takeIf { inApp.trace == t }, inApp.actions, stacked, perfetto = !busy) { cardHeight[0] = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(CardPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
private fun TraceCard(
    trace: TraceFile,
    state: PerfettoOpen,
    showStatus: Boolean,
    stacked: Boolean,
    reveal: String,
    busy: Boolean,
    onOpenHere: (() -> Unit)?,
    onOpen: () -> Unit,
    onReveal: () -> Unit,
    onRevealPath: (Path) -> Unit,
    onOpenSite: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(trace.name, style = MaterialTheme.typography.titleSmall)
            Text(formatBytes(trace.bytes), style = MaterialTheme.typography.bodyMedium)
            Text(
                trace.entry, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = muted,
            )
        }
        CardButtons(stacked) { m ->
            if (onOpenHere != null) {
                Button(onClick = onOpenHere, modifier = m) { Text(OpenHereText) }
                OutlinedButton(onClick = onOpen, modifier = m, enabled = !busy) { Text("Open in Perfetto UI") }
                TextButton(onClick = onReveal, modifier = m) { Text(reveal) }
            } else {
                Button(onClick = onOpen, modifier = m, enabled = !busy) { Text("Open in Perfetto UI") }
                OutlinedButton(onClick = onReveal, modifier = m) { Text(reveal) }
            }
        }
        StatusLine(state, showStatus, stacked, reveal, onRevealPath, onOpenSite)
    }
}

/**
 * The built-in trace card under a trace's card: it slides open and shut on the layout spring (a fade under reduced
 * motion), keeping the last state shown while it closes.
 */
@Composable
private fun InAppCard(
    view: ToolCardView?,
    actions: ToolCardActions,
    stacked: Boolean,
    perfetto: Boolean,
    onHeight: (Int) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    var last by remember { mutableStateOf(view) }
    SideEffect { if (view != null) last = view }
    AnimatedVisibility(
        view != null,
        enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
    ) {
        val shown = view ?: last ?: return@AnimatedVisibility
        TraceToolCard(shown, actions, stacked, Modifier.onSizeChanged { onHeight(it.height) }.padding(top = CardGap), perfetto)
    }
}

/**
 * Scrolls the list so the card at the bottom of item [index] ([cardPx] tall) is in view: its bottom first, never
 * pushing its top out. Animated on the layout spring, or in one step when not [animate].
 */
private suspend fun scrollCardIntoView(state: LazyListState, index: Int, cardPx: Int, animate: Boolean) {
    if (index <= 0) return
    if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) {
        state.scrollToItem(index)
        withFrameNanos { }
    }
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val start = info.viewportStartOffset + info.beforeContentPadding
    val end = info.viewportEndOffset - info.afterContentPadding
    val bottom = item.offset + item.size
    val top = bottom - cardPx
    val distance = when {
        bottom > end -> minOf(bottom - end, top - start).coerceAtLeast(0)
        top < start -> top - start
        else -> 0
    }
    if (distance == 0) return
    if (animate) state.animateScrollBy(distance.toFloat(), layoutSpring()) else state.scrollBy(distance.toFloat())
}

/** About how long the card's slide open takes, in frames. */
private const val OpenFrames = 24

private val PerfettoOpen.hasStatus get() = this !is PerfettoOpen.Idle || note != null

/**
 * [state]'s line under the buttons: it slides open and shut on the layout spring (a fade under reduced motion); a
 * change of state fades the new text in while the height glides to it.
 */
@Composable
private fun StatusLine(
    state: PerfettoOpen,
    show: Boolean,
    stacked: Boolean,
    reveal: String,
    onRevealPath: (Path) -> Unit,
    onOpenSite: () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val visible = show && state.hasStatus
    // While it slides shut, the last status shown stays on it.
    var last by remember { mutableStateOf<PerfettoOpen?>(null) }
    SideEffect { if (visible) last = state }
    val shown = if (visible) state else last
    // The status on screen at the first composition is at its target at once (screenshots); later ones fade in.
    var settled by remember { mutableStateOf(false) }
    SideEffect { settled = true }
    AnimatedVisibility(
        visible,
        Modifier.testTag(TraceStatusTag),
        enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
    ) {
        if (shown == null) return@AnimatedVisibility
        Box(Modifier.wrapGlide(shown, !reduce)) {
            key(shown) {
                val alpha = remember { Animatable(if (settled) 0f else 1f) }
                LaunchedEffect(Unit) { alpha.animateTo(1f, tween(150)) }
                Box(Modifier.graphicsLayer { this.alpha = alpha.value }) {
                    StatusContent(shown, stacked, reveal, onRevealPath, onOpenSite)
                }
            }
        }
    }
}

@Composable
private fun StatusContent(
    state: PerfettoOpen,
    stacked: Boolean,
    reveal: String,
    onRevealPath: (Path) -> Unit,
    onOpenSite: () -> Unit,
) {
    val body = MaterialTheme.typography.bodyMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (state) {
        is PerfettoOpen.Idle -> Text(state.note.orEmpty(), style = body, color = warnColor())
        PerfettoOpen.Starting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(StartingText, style = body, color = muted)
        }
        // The link too, in case the browser "opened" but never showed it.
        is PerfettoOpen.Waiting -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(WaitingText, style = body, color = muted)
            UrlLine(state.url)
        }
        PerfettoOpen.Opened -> Text(OpenedText, style = body, color = muted)
        is PerfettoOpen.PortBusy -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PortBusyText, style = body, color = warnColor())
            CardButtons(stacked) { m ->
                OutlinedButton(onClick = { onRevealPath(state.path) }, modifier = m) { Text(reveal) }
                TextButton(onClick = onOpenSite, modifier = m) { Text("Open ui.perfetto.dev") }
            }
        }
        is PerfettoOpen.NoBrowser -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(NoBrowserText, style = body, color = muted)
            UrlLine(state.url)
        }
        is PerfettoOpen.Failed -> Text(state.message, style = body, color = MaterialTheme.colorScheme.error)
    }
}

/** [url] as small selectable text with Copy, to open by hand. */
@Composable
private fun UrlLine(url: String) {
    SelectionContainer {
        Text(url, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
    CopyButton(text = { url })
}

@Composable
private fun NoTraceCard(reason: NoTraceReason, onOpenHealth: () -> Unit, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(noTraceTitle(reason), style = MaterialTheme.typography.titleSmall)
            Text(noTraceBody(reason), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
        if (reason == NoTraceReason.SaveFailed) {
            TextButton(onClick = onOpenHealth) { Text("See Report health") }
        }
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(NextTimeHeading, style = MaterialTheme.typography.labelLarge, color = muted)
            for (step in NextTimeSteps) Text(step, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
