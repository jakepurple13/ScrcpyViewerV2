package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.REPORT_TAKEN
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The Timeline's scrolling column (strip, chips and event list). */
const val TimelineListTag = "timelineList"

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
 * [data] null: "Not in this report"; nothing but the report time, or no event at all: a line saying so, no strip.
 * The strip, chips and count row stay pinned while the list scrolls (chips scroll away in short windows).
 * When the span crosses midnight every row shows its date.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun TimelineScreen(data: TimelineData?, search: String, onOpenCrash: (CrashEvent) -> Unit, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(TimelineTitle, modifier)
    val sub = "${noteTime(data.startMillis)} to ${endTime(data)} · $SubTail"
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
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).drawBehind {
                        drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }.padding(top = 4.dp),
                ) {
                    TimelineStrip(
                        data, lanes, hidden, range, hovered,
                        onRange = { range = it },
                        onHover = { hovered = it },
                    )
                    if (pinChips) chips()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${shown.size} of ${data.events.size} events", Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        AnimatedVisibility(range != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
                            TextButton(onClick = { range = null }) { Text("Clear range", maxLines = 1) }
                        }
                    }
                }
            }
            items(shown, key = { "event:$it" }) { i ->
                val e = data.events[i]
                EventRow(
                    e, dated, lit = e == hovered, search, match,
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
