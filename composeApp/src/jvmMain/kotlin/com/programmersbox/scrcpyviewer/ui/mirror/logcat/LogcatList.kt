package com.programmersbox.scrcpyviewer.ui.mirror.logcat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.logcat.withTerm
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import java.awt.datatransfer.StringSelection
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.common.wrapGlide
import com.programmersbox.scrcpyviewer.ui.common.flipGliding

/** A batch with more new lines than this (the `-T 1000` backlog, a resume's read-back) appears without growing. */
private const val MAX_GROW_BATCH = 50

/** How long a pinned list keeps re-pinning after new lines, while they grow in. */
private const val STICK_MILLIS = 340L

/**
 * Calls [action] for each line of this list newer than [after], newest first (lines are in key order; gaps are
 * skipped), until [action] returns false.
 */
internal inline fun List<LogcatItem>.eachLineAfter(after: Long, action: (LogcatItem.Line) -> Boolean) {
    for (i in indices.reversed()) {
        val item = this[i] as? LogcatItem.Line ?: continue
        if (item.key <= after || !action(item)) return
    }
}

/** The newest line's key, or [Long.MIN_VALUE] with no lines. */
internal fun List<LogcatItem>.newestLineKey(): Long {
    var key = Long.MIN_VALUE
    eachLineAfter(Long.MIN_VALUE) { key = it.key; false }
    return key
}

/**
 * Which rows arrived live, for the grow-in and the crash flash. [observe] is called with every new item list: line
 * keys newer than any seen before become [fresh], except on the first look at lines, in a flood (over
 * [MAX_GROW_BATCH] new lines), and for [backlog] entries (read back after Play or a resume). Rows revealed by a
 * filter change are older than the newest key seen, so they never grow.
 */
internal class LiveRows(private val backlog: (com.programmersbox.scrcpyviewer.logcat.LogcatEntry) -> Boolean = { false }) {
    private var last: List<LogcatItem>? = null
    private var newest = Long.MIN_VALUE
    private val flashed = HashSet<Long>()

    /** Keys of the lines the last batch added live. */
    var fresh: Set<Long> = emptySet()
        private set

    fun observe(items: List<LogcatItem>) {
        if (items === last) return
        last = items
        val first = newest == Long.MIN_VALUE
        val added = HashSet<Long>()
        var flood = false
        items.eachLineAfter(newest) {
            if (!backlog(it.entry)) added += it.key
            flood = added.size > MAX_GROW_BATCH
            !flood
        }
        newest = maxOf(newest, items.newestLineKey())
        fresh = if (first || flood) emptySet() else added
    }

    /** True the first time it's asked about [key]. */
    fun flashOnce(key: Long): Boolean = flashed.add(key)
}

/**
 * Following the newest line. The list is [pinned] until the user scrolls up, and pins again at the end. While
 * pinned each change scrolls to the last row, again every frame for [STICK_MILLIS] as new rows grow in; while not,
 * [unseen] counts new lines that pass the filter.
 */
@Stable
internal class LogcatFollow(val state: LazyListState) {
    var pinned by mutableStateOf(true)
        private set
    var unseen by mutableIntStateOf(0)
        private set
    private var newest = Long.MIN_VALUE

    /**
     * The rows shown while the primary button is down in the list, else null. Compose's selection across many
     * texts crashes when rows arrive, move or change under a drag, so the list holds still until the button is up.
     */
    var held by mutableStateOf<List<LogcatItem>?>(null)

    /** Unpins on a user scroll toward the top. */
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput && available.y > 0f && state.canScrollBackward) pinned = false
            return Offset.Zero
        }
    }

    /** The scrollbar: like [state]'s adapter, but dragging toward the top unpins like the wheel does. */
    fun scrollbar(adapter: ScrollbarAdapter): ScrollbarAdapter = object : ScrollbarAdapter by adapter {
        override suspend fun scrollTo(scrollOffset: Double) {
            if (scrollOffset < adapter.scrollOffset && state.canScrollBackward) pinned = false
            adapter.scrollTo(scrollOffset)
        }
    }

    /**
     * Follows [items] (everything received) and [visible] (what passes the filter). New lines are counted by
     * arrival: lines in [visible] newer than the newest of [items] last time, so loosening the filter while scrolled
     * up reveals older lines without counting them.
     */
    suspend fun run(items: () -> List<LogcatItem>, visible: () -> List<LogcatItem>, motion: Boolean) = coroutineScope {
        launch {
            snapshotFlow { state.canScrollForward }.collect { more ->
                if (!more) {
                    pinned = true
                    unseen = 0
                } else if (pinned && held == null) {
                    // The rows grew under a pinned list (a resize stacked them, a fold opened) with no new line to
                    // follow: keep the newest in view. A user scroll up unpins first, so this never fights it. Rows
                    // that glide keep growing after a stick, so it re-sticks each frame until the end stays put (or
                    // the last row is at the top: one taller than the list can't be stuck any further). Each stick
                    // waits for a frame first: this can resume mid-measure, where scrolling throws.
                    while (true) {
                        withFrameMillis { }
                        if (!pinned || held != null || !state.canScrollForward) break
                        stick()
                        if (state.firstVisibleItemIndex >= state.layoutInfo.totalItemsCount - 1) break
                    }
                }
            }
        }
        snapshotFlow { Triple(items(), visible(), held != null) }.collectLatest { (all, v, holding) ->
            // Lines that come while held are counted, and followed, once the button is up.
            if (holding) return@collectLatest
            val added = countNew(all, v)
            if (!pinned) {
                unseen += added
                return@collectLatest
            }
            unseen = 0
            if (v.isEmpty()) return@collectLatest
            if (motion) stickAWhile() else stick()
        }
    }

    /** Scrolls to the end now; on the pill, smoothly with [motion]. */
    suspend fun jump(motion: Boolean) {
        pinned = true
        unseen = 0
        val last = state.layoutInfo.totalItemsCount - 1
        if (last < 0) return
        try {
            if (motion) state.animateScrollToItem(last) else state.scrollToItem(last)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
        stickAWhile()
    }

    /** Re-pins every frame for [STICK_MILLIS] while rows grow in. */
    private suspend fun stickAWhile() {
        stick()
        val start = withFrameMillis { it }
        while (pinned && withFrameMillis { it } - start < STICK_MILLIS) stick()
    }

    private suspend fun stick() {
        val last = state.layoutInfo.totalItemsCount - 1
        if (last < 0) return
        try {
            state.scrollToItem(last)
        } catch (e: CancellationException) {
            // A user scroll took over; keep following only if this coroutine is still wanted.
            currentCoroutineContext().ensureActive()
        }
    }

    private fun countNew(all: List<LogcatItem>, v: List<LogcatItem>): Int {
        var n = 0
        v.eachLineAfter(newest) { n++; true }
        val counted = if (newest == Long.MIN_VALUE) 0 else n
        newest = maxOf(newest, all.newestLineKey())
        return counted
    }
}

/**
 * The log: a column header, then the rows of [LogcatController.visible] newest at the bottom, the paused banner,
 * the "N new lines" pill, the empty-filter message and, before the first play, the start card. While an export runs
 * its bar ([LogcatExportBar]) crosses the top edge and the rows dim to 0.55 (300 ms). Rows are monospace with
 * selectable messages and traces; columns follow compact view and [sheetWidth] ([logcatRowShape]: PID-TID and Package
 * hide under 600 dp, rows take two lines under 420 dp).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LogcatList(controller: LogcatController, sheetWidth: Dp, motion: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val live = remember(controller) { LiveRows(controller::isBacklog) }
    val items = controller.items
    // Before the frame's layout composes the new rows, which read [LiveRows.fresh].
    SideEffect { live.observe(items) }
    val listState = rememberLazyListState()
    val follow = remember(listState) { LogcatFollow(listState) }
    val visible = follow.held ?: controller.visible
    val columns = rememberLogcatColumns(controller.compact, logcatRowShape(sheetWidth), motion)
    val words = controller.parsed.highlightWords
    // `age:` is judged against the clock, which isn't state: re-check it on showing and every second after.
    val ageing = controller.parsed.ageLimits.isNotEmpty()
    LaunchedEffect(controller, ageing) {
        if (!ageing) return@LaunchedEffect
        while (true) {
            controller.tickAge()
            delay(1_000)
        }
    }
    val mine = controller.mine
    val wrap = LocalLogcatWrap.current.wrap
    val run = controller.run
    // The rows dim while an export runs. Derived: progress replaces the export state often, the list need not see it.
    val exporting by remember(controller) { derivedStateOf { controller.export is LogcatExport.Running } }
    val rowsAlpha by animateFloatAsState(
        if (exporting) 0.55f else 1f,
        if (motion) tween(300) else snap(),
    )
    // Entries whose fold the user flipped from the default; kept by the controller, so they move with the panel.
    val flipped = controller.traceFlips
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val actions = remember(controller, clipboard, scope) {
        LogcatRowActions(
            filter = { key, value, exclude ->
                val v = if (value.any { it.isWhitespace() || it == '"' || it == '|' }) "\"${value.replace("\"", "")}\"" else value
                controller.query = withTerm(controller.query, "${if (exclude) "-" else ""}$key:$v", true)
                controller.toast(if (exclude) "Hiding $value" else "Filtering to $value")
            },
            toggle = controller::flipTrace,
            copyFrame = { loc ->
                scope.launch {
                    runCatching { clipboard.setClipEntry(ClipEntry(StringSelection(loc))) }
                    controller.toast("Copied $loc")
                }
            },
        )
    }
    LaunchedEffect(follow, motion) { follow.run({ controller.items }, { controller.visible }, motion) }
    val onSurface = scheme.onSurface
    val barStyle = LocalScrollbarStyle.current.copy(
        thickness = 10.dp,
        unhoverColor = onSurface.copy(alpha = 0.38f),
        hoverColor = onSurface.copy(alpha = 0.7f),
    )
    val barAdapter = rememberScrollbarAdapter(listState)
    // A resize re-wraps the rows: while the width changes, rows land at their new places at once, so the list follows
    // a window drag; a frame after it stops, list changes glide again. Placement also stays off while the rows glide
    // to a new shape (LogcatRow's layout fractions) or to a new wrap (wrapGlide), so the rows below follow a growing row
    // instead of chasing it.
    val resizing = resizing(sheetWidth)
    val reshaping = flipGliding(Triple(logcatRowShape(sheetWidth), controller.compact, wrap))
    val placementOff = resizing || reshaping
    val scrollbar = remember(follow, barAdapter) { follow.scrollbar(barAdapter) }

    Column(modifier.background(scheme.surfaceContainerLowest)) {
        LogcatHeader(columns)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SelectionContainer(
                Modifier.fillMaxSize().holdWhilePressed(follow) { controller.visible }.graphicsLayer { alpha = rowsAlpha },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize().nestedScroll(follow.connection),
                    state = listState,
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(visible, key = { it.key }, contentType = { if (it is LogcatItem.Line) 0 else 1 }) { item ->
                        val itemMotion = Modifier.animateItem(
                            fadeInSpec = if (motion) tween(240) else null,
                            placementSpec = if (motion && !placementOff) layoutSpring() else null,
                            fadeOutSpec = if (motion) tween(240) else null,
                        )
                        when (item) {
                            is LogcatItem.Line -> Box(itemMotion) {
                                // Lines that came while scrolled up are announced by the pill instead.
                                val isNew = remember { item.key in live.fresh && follow.pinned }
                                val flash = remember { motion && isNew && item.entry.isCrash && live.flashOnce(item.key) }
                                val crash = item.entry.isCrash
                                val expanded = if (flipped[item.key] == true) !crash else crash
                                val row = @Composable {
                                    Box(Modifier.wrapGlide(wrap, motion && !resizing)) {
                                        LogcatLineRow(item, columns, words, wrap, expanded, mine, flash, motion, actions)
                                    }
                                }
                                if (motion && isNew) GrowIn(row) else row()
                            }
                            is LogcatItem.Gap -> Box(itemMotion) { LogcatGapRow(item) }
                        }
                    }
                }
            }
            VerticalScrollbar(scrollbar, Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = barStyle)
            LogcatEmptyMessage(run != LogcatRun.NotStarted && controller.query.isNotBlank() && visible.none { it is LogcatItem.Line }, motion)
            LogcatPausedBanner(pausedBannerText(run, controller.pausedAt), motion, Modifier.align(Alignment.TopCenter))
            LogcatNewLinesPill(
                follow.unseen,
                !follow.pinned && follow.unseen > 0,
                motion,
                onClick = { scope.launch { follow.jump(motion) } },
                Modifier.align(Alignment.BottomCenter),
            )
            LogcatStartCard(run == LogcatRun.NotStarted, motion, controller.canPlay, controller::play)
            LogcatExportBar(controller, motion, Modifier.align(Alignment.TopCenter).fillMaxWidth())
        }
    }
}

/** Holds [follow]'s rows at [current] from a primary press in the element until the button is up. */
private fun Modifier.holdWhilePressed(follow: LogcatFollow, current: () -> List<LogcatItem>): Modifier =
    pointerInput(follow) {
        awaitPointerEventScope {
            while (true) {
                // Initial pass: seen before the text under the pointer starts its selection drag.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when {
                    event.type == PointerEventType.Press && event.buttons.isPrimaryPressed ->
                        if (follow.held == null) follow.held = current()
                    event.type == PointerEventType.Release && !event.buttons.isPrimaryPressed -> follow.held = null
                }
            }
        }
    }

/** A live row growing from 0 height and fading in, 300 ms. */
@Composable
private fun GrowIn(content: @Composable () -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        state,
        enter = expandVertically(layoutSpring(), expandFrom = Alignment.Top) +
            fadeIn(tween(300, easing = EmphasizedDecelerate)),
    ) { content() }
}
