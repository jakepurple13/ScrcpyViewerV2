package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.REPORT_TAKEN
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** The Timeline's scrolling column (strip, chips and event list). */
const val TimelineListTag = "timelineList"

/** The compact line pinned above the strip once the title has scrolled away. */
const val TimelineCompactHeaderTag = "timelineCompactHeader"

/** The block pinned above the list: the compact line, strip, chips (in tall windows) and count row. */
const val TimelinePinnedTag = "timelinePinned"

/** The compact line's height when open. */
private val CompactHeight = 28.dp

/** Content height from which the lane chips pin too; shorter, only the strip and the count row do. */
private val PinChipsMinHeight = 440.dp

private const val TimelineTitle = "Timeline"
private const val SubTail = "everything with a time, on one strip. Drag across the strip to zoom the list."
private const val OnlyReportTime =
    "Only the report time is known. This report has no event log, crashes, memory kills, battery history or " +
        "dropbox entries to place on a timeline."
private const val NothingTimed = "Nothing in this report has a time."

/**
 * What happened before the bug, on one strip ([TimelineStrip]) above the event list, newest first. Lane chips with
 * counts hide a lane's events; dragging across the strip narrows the list to that time range ("Clear range" undoes
 * it). Hovering a dot lights its row and hovering a row rings its dot. Rows from Crashes & ANRs open it
 * ([onOpenCrash]). Events from before the log starts get a note under the strip. Rows fade in and out as the filter
 * changes (not under reduced motion) and the rest glide, except while the window is dragged. [search] is highlighted.
 * Clicking a dot scrolls its row to just under the pinned block on the layout spring (a jump under reduced motion) and
 * lights it for a second; a dot outside the range clears the range first.
 * [data] null: "Not in this report"; nothing but the report time, or no event at all: a line saying so, no strip.
 * The strip, chips and count row stay pinned while the list scrolls (chips scroll away in short windows). Once the
 * title has scrolled away a compact line opens above the strip: the title, the time range and, with events from
 * before the log, a pill that pops up the before note ([CompactHeader]).
 * When the span crosses midnight every row shows its date.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun TimelineScreen(data: TimelineData?, search: String, onOpenCrash: (CrashEvent) -> Unit, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(TimelineTitle, modifier)
    val sub = "${noteTime(data.startMillis)} to ${endTime(data)} · $SubTail"
    val rangeText = "${noteTime(data.startMillis)} – ${endTime(data)}"
    val onlyReport = data.events.singleOrNull()?.let { it.lane == TimelineLane.Report && it.title == REPORT_TAKEN } == true
    if (data.events.isEmpty() || onlyReport) {
        return SectionList(TimelineTitle, sub, modifier) {
            item(key = "only") { EmptyLine(if (onlyReport) OnlyReportTime else NothingTimed) }
            if (data.before.isNotEmpty()) item(key = "before") { BeforeNote(data.before) }
        }
    }
    // A span that crosses midnight dates every row.
    val dated = remember(data) { localDate(data.startMillis) != localDate(data.endMillis) }
    var hidden by remember(data) { mutableStateOf(emptySet<TimelineLane>()) }
    var range by remember(data) { mutableStateOf<LongRange?>(null) }
    var hovered by remember(data) { mutableStateOf<TimelineEvent?>(null) }
    // The clicked dot's event, lit while its row is scrolled to and for a second after; a new click restarts it.
    var jump by remember(data) { mutableStateOf<Jump?>(null) }
    val lanes = remember(data) { TimelineLane.entries.filter { l -> data.events.any { it.lane == l } } }
    val counts = remember(data) { data.events.groupingBy { it.lane }.eachCount() }
    val shown = remember(data, hidden, range) {
        data.events.indices.reversed().filter { i ->
            val e = data.events[i]
            e.lane !in hidden && range?.contains(e.atMillis) != false
        }
    }
    val reduce = LocalReduceMotion.current
    val match = matchBackground()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val placement = if (reduce || resizing(maxWidth)) null else layoutSpring<IntOffset>()
        val fadeIn = if (reduce) null else tween<Float>(150)
        val fadeOut = if (reduce) null else tween<Float>(120)
        // Short windows keep three rows visible: the chips scroll away and only the strip and count row pin.
        val pinChips = maxHeight >= PinChipsMinHeight
        val listState = rememberLazyListState()
        val headerIndex = 1 + (if (data.before.isNotEmpty()) 1 else 0) + (if (pinChips) 0 else 1)
        // True once rows have scrolled under the pinned block.
        val stuck by remember(listState, headerIndex) {
            derivedStateOf {
                listState.firstVisibleItemIndex > headerIndex ||
                    (listState.firstVisibleItemIndex == headerIndex && listState.firstVisibleItemScrollOffset > 0)
            }
        }
        // True once the title (and the note and chips above the pinned block) have scrolled away.
        val compact by remember(listState, headerIndex) {
            derivedStateOf { listState.firstVisibleItemIndex >= headerIndex }
        }
        // The pinned block's height below the compact line; the line is open once a row is scrolled to, so it adds on.
        var pinnedBody by remember { mutableStateOf(0) }
        val density = LocalDensity.current
        LaunchedEffect(jump) {
            val e = jump?.event ?: return@LaunchedEffect
            // Let the list lay out first: a click that cleared the range has rows still pending, and scrolling the
            // list before they are applied throws inside the lazy layout. It also makes the layout info below current.
            withFrameNanos { }
            // "Clear range" fades out of the count row and the pinned block shrinks with it: scroll once it has.
            if (jump?.clearedRange == true) {
                val cleared = withFrameMillis { it }
                while (withFrameMillis { it } - cleared < ClearRangeFadeMillis) { }
            }
            val pinnedHeight = pinnedBody + with(density) { (CompactHeight + 4.dp).roundToPx() }
            val i = data.events.indexOf(e)
            val pos = shown.indexOf(i)
            if (pos >= 0) {
                val index = headerIndex + 1 + pos
                val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index && it.key == "event:$i" }
                when {
                    reduce -> listState.scrollToItem(index, -pinnedHeight)
                    visible != null -> listState.animateScrollBy((visible.offset - pinnedHeight).toFloat(), layoutSpring())
                    else -> listState.animateScrollToItem(index, -pinnedHeight)
                }
            }
            // Timed on the frame clock, so scene tests (with their virtual clock) see it end too.
            val start = withFrameMillis { it }
            while (withFrameMillis { it } - start < JumpLitMillis) { }
            jump = null
        }
        val divider by animateColorAsState(
            if (stuck) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0f),
            tween(120), label = "pinDivider",
        )
        val chips: @Composable () -> Unit = {
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (lane in lanes) {
                    FilterChip(
                        selected = lane !in hidden,
                        onClick = { hidden = if (lane in hidden) hidden - lane else hidden + lane },
                        label = { Text("${lane.label} ${counts[lane] ?: 0}", maxLines = 1) },
                    )
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag(TimelineListTag),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item(key = "title") { SectionTitle(TimelineTitle, sub, Modifier.padding(top = 16.dp, bottom = 12.dp)) }
            if (data.before.isNotEmpty()) item(key = "before") { BeforeNote(data.before, Modifier.padding(bottom = 8.dp)) }
            if (!pinChips) item(key = "chips") { chips() }
            stickyHeader(key = "pinned") {
                Column(
                    Modifier.fillMaxWidth().testTag(TimelinePinnedTag).background(MaterialTheme.colorScheme.surface).drawBehind {
                        drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }.padding(top = 4.dp),
                ) {
                    CompactHeader(compact, rangeText, data.before, reduce)
                    Column(Modifier.onSizeChanged { pinnedBody = it.height }) {
                        TimelineStrip(
                            data, lanes, hidden, range, hovered,
                            onRange = { range = it },
                            onHover = { hovered = it },
                            onClick = { e ->
                                val outside = range?.contains(e.atMillis) == false
                                if (outside) range = null
                                jump = Jump(e, clearedRange = outside)
                            },
                        )
                        if (pinChips) chips()
                        CountRow(shown.size, data.events.size, range != null) { range = null }
                    }
                }
            }
            items(shown, key = { "event:$it" }) { i ->
                val e = data.events[i]
                EventRow(
                    e, dated, lit = e == hovered || e == jump?.event, search, match,
                    onHover = { over -> if (over) hovered = e else if (hovered == e) hovered = null },
                    onOpen = e.crash?.let { c -> { onOpenCrash(c) } },
                    modifier = Modifier.animateItem(fadeInSpec = fadeIn, fadeOutSpec = fadeOut, placementSpec = placement),
                )
            }
            if (shown.isEmpty()) {
                item(key = "none") {
                    EmptyLine(
                        "No events here.",
                        Modifier.animateItem(fadeInSpec = fadeIn, fadeOutSpec = fadeOut, placementSpec = null).padding(8.dp),
                    )
                }
            }
        }
    }
}

/**
 * "Timeline" and [range] on one 28 dp line, with a "Before the log · N" pill at its end when [before] has events;
 * the pill pops up the before note (outside click or Esc closes it). The line opens while [shown]: its height glides
 * with [layoutSpring] and it fades; under [reduce] the height snaps. Not composed while closed.
 */
@Composable
private fun CompactHeader(shown: Boolean, range: String, before: List<TimelineEvent>, reduce: Boolean) {
    val fraction by layoutFraction(shown, glide = !reduce)
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 150 else 120), label = "compactAlpha")
    if (!shown && fraction <= 0f && alpha <= 0f) return
    val pop = remember { MutableTransitionState(false) }
    LaunchedEffect(shown) { if (!shown) pop.targetState = false }
    Layout(
        content = {
            Row(
                Modifier.fillMaxWidth().height(CompactHeight),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(TimelineTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    range, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (before.isNotEmpty()) BeforePill(before, pop, reduce)
            }
        },
        modifier = Modifier.fillMaxWidth().testTag(TimelineCompactHeaderTag).clipToBounds().alpha(alpha),
    ) { measurables, constraints ->
        val p = measurables.single().measure(constraints.copy(minHeight = 0))
        val h = (p.height * fraction).roundToInt().coerceIn(0, p.height)
        layout(p.width, h) { p.place(0, 0) }
    }
}

/** "Before the log · N", popping up the full [BeforeNote] from its top-end corner while [pop] is on. */
@Composable
private fun BeforePill(before: List<TimelineEvent>, pop: MutableTransitionState<Boolean>, reduce: Boolean) {
    Box {
        Surface(
            // Opens only: a click on the pill while open first dismisses the popup as an outside click.
            onClick = { pop.targetState = true },
            shape = styledCorner(50),
            color = warnContainerColor(),
            contentColor = onWarnContainerColor(),
        ) {
            Text(
                "Before the log · ${before.size}", Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium, maxLines = 1,
            )
        }
        if (pop.currentState || pop.targetState) {
            val origin = TransformOrigin(1f, 0f)
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(LocalDensity.current) { 28.dp.roundToPx() }),
                onDismissRequest = { pop.targetState = false },
                properties = PopupProperties(focusable = true),
                onKeyEvent = { e ->
                    (e.key == Key.Escape && e.type == KeyEventType.KeyDown).also { if (it) pop.targetState = false }
                },
            ) {
                AnimatedVisibility(
                    visibleState = pop,
                    enter = if (reduce) fadeIn(tween(120)) else fadeIn(tween(150)) + scaleIn(layoutSpring(), 0.9f, origin),
                    exit = if (reduce) fadeOut(tween(100)) else fadeOut(tween(120)) + scaleOut(tween(120), 0.9f, origin),
                ) {
                    Surface(
                        shape = styledCorner(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 3.dp,
                        shadowElevation = 6.dp,
                    ) {
                        BeforeNote(before, Modifier.widthIn(max = 320.dp).padding(12.dp))
                    }
                }
            }
        }
    }
}

/**
 * One event: its time (with its date when [dated]), its lane's dot (error when hot), its title over its detail
 * ([query] highlighted). [lit] while its dot or the row itself is hovered (the row's selected state). With [onOpen] it
 * is a button with a chevron.
 */
@Composable
private fun EventRow(
    e: TimelineEvent,
    dated: Boolean,
    lit: Boolean,
    query: String,
    match: Color,
    onHover: (Boolean) -> Unit,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shape = styledCorner(8.dp)
    val bg by animateColorAsState(
        if (lit) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0f),
        tween(120), label = "lit",
    )
    Row(
        modifier.fillMaxWidth().clip(shape).background(bg)
            .semantics { selected = lit }
            .pointerInput(e) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> onHover(true)
                            PointerEventType.Exit -> onHover(false)
                        }
                    }
                }
            }
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (dated) datedTime(e.atMillis) else clockTime(e.atMillis), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        )
        Spacer(
            Modifier.size(8.dp).background(if (e.hot) MaterialTheme.colorScheme.error else laneColor(e.lane), CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(highlighted(e.title, query, match), style = MaterialTheme.typography.bodyMedium)
            if (e.detail.isNotEmpty()) {
                Text(
                    highlighted(e.detail, query, match), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onOpen != null) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * "Before the log starts", then a line per lane: "System warnings: 32 SYSTEM_TOMBSTONE_PROTO at Nov 30 06:46", one
 * part per title (most first, at its latest time), the first [BeforeParts] of them and "N more".
 */
@Composable
private fun BeforeNote(before: List<TimelineEvent>, modifier: Modifier = Modifier) {
    val lines = remember(before) {
        before.groupBy { it.lane }.toSortedMap().map { (lane, es) ->
            val parts = es.groupBy { it.title }.entries
                .sortedWith(compareByDescending<Map.Entry<String, List<TimelineEvent>>> { it.value.size }.thenBy { it.key })
                .map { (title, of) -> "${of.size} $title at ${noteTime(of.maxOf { it.atMillis })}" }
            val more = (parts.size - BeforeParts).takeIf { it > 0 }?.let { listOf("$it more") }.orEmpty()
            "${lane.label}: " + (parts.take(BeforeParts) + more).joinToString(", ")
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Before the log starts", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (line in lines) {
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "N of M events" and, while [ranged], a "Clear range" button ([onClear]) that fades in and out. */
@Composable
private fun CountRow(shown: Int, total: Int, ranged: Boolean, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$shown of $total events", Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(ranged, enter = fadeIn(tween(150)), exit = fadeOut(tween(ClearRangeFadeMillis.toInt()))) {
            TextButton(onClick = onClear) { Text("Clear range", maxLines = 1) }
        }
    }
}

/**
 * A click on [event]'s dot; a new instance per click, so clicking the same dot again scrolls again. [clearedRange] when
 * the click cleared the range to bring the row back.
 */
private class Jump(val event: TimelineEvent, val clearedRange: Boolean)

/** How long "Clear range" takes to fade out. */
private const val ClearRangeFadeMillis = 120L

/** How long a jumped-to row stays lit after the scroll. */
private const val JumpLitMillis = 1000L

/** Titles listed per lane in the before note. */
private const val BeforeParts = 4

private fun noteTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(reportZone()).format(NoteFormat)

private fun localDate(millis: Long) = Instant.ofEpochMilli(millis).atZone(reportZone()).toLocalDate()

/** A row's time with its date: "Dec 1 03:42:01". */
private fun datedTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(reportZone()).format(DatedFormat)

private val DatedFormat = DateTimeFormatter.ofPattern("MMM d HH:mm:ss", Locale.US)

/** The end time for the sub line: only its clock time when it falls on the start's day. */
private fun endTime(data: TimelineData): String {
    val start = Instant.ofEpochMilli(data.startMillis).atZone(reportZone()).toLocalDate()
    val end = Instant.ofEpochMilli(data.endMillis).atZone(reportZone())
    return if (end.toLocalDate() == start) clockMinute(data.endMillis) else end.format(NoteFormat)
}

private val NoteFormat = DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.US)
