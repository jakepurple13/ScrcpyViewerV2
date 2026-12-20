package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.FrameKind
import com.programmersbox.scrcpyviewer.bugreport.sections.FramePiece
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceBlock
import com.programmersbox.scrcpyviewer.bugreport.sections.foldFrames
import com.programmersbox.scrcpyviewer.bugreport.sections.traceBlocks
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.BarItem
import com.programmersbox.scrcpyviewer.ui.common.BarSpacer
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.PriorityBar
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The badge word for a crash's type. */
val CrashType.badge: String
    get() = when (this) {
        CrashType.Crash -> "CRASH"
        CrashType.Anr -> "ANR"
        CrashType.Native -> "NATIVE"
    }

/** The filter chip's word for a type. */
private val CrashType.chipWord: String
    get() = when (this) {
        CrashType.Crash -> "Crash"
        CrashType.Anr -> "ANR"
        CrashType.Native -> "Native"
    }

/** The word after a count on an app header ("3 crash", "1 ANR"). */
private val CrashType.countWord: String
    get() = when (this) {
        CrashType.Crash -> "crash"
        CrashType.Anr -> "ANR"
        CrashType.Native -> "native"
    }

/** How Crashes groups its cards: under day headers, or under one header per app. */
enum class CrashGrouping { Time, App }

/** The By time / By app control's test tag. */
const val CrashGroupingTag = "crashGrouping"

/** The test tag on a card while its outline flashes after a jump to it. */
const val CrashFlashTag = "crashFlash"

/** How long a jump waits for the list to lay out the card's row. */
private const val JumpWaitMillis = 5_000L

/** A jump to the card at [index] in the crash list; a new one each time, so jumping to the same card again runs again. */
private class CrashJump(val index: Int)

/** A filter chip's test tag; null is the All chip. */
fun crashChipTag(type: CrashType?): String = "crashChip:${type?.name ?: "All"}"

/**
 * The card's open action: the main text for a crash from the log, else the ANR file or tombstone. Null for a crash
 * read only from a protobuf tombstone (`.pb`): the raw text window would show binary, and Copy already has its text.
 */
fun openLabel(e: CrashEvent): String? = when {
    e.source is CrashSource.MainText -> "Open in raw text"
    isProtoSource(e.source) -> null
    e.type == CrashType.Anr -> "Open ANR file"
    e.type == CrashType.Native -> "Open tombstone"
    else -> "Open in raw text"
}

/** True for a crash decoded from a protobuf tombstone, which has no text to open. */
fun isProtoSource(source: CrashSource): Boolean = source is CrashSource.ZipEntry && source.name.endsWith(".pb")

private val TimeFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss", Locale.US)
private val DayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** A By time day header: "Mon, Nov 30". */
internal fun dayLabel(at: LocalDateTime): String = DayFormat.format(at)

/** What Copy puts on the clipboard: the card's header line, its message, then the trace. */
fun crashCopyText(e: CrashEvent): String = buildString {
    append(e.type.badge).append(' ').append(e.pkg).append(' ').append(TimeFormat.format(e.at)).append('\n')
    append(e.message)
    for (line in e.trace) append('\n').append(line)
}

/** One row of the crash list. Cards are keyed by their index in the full list, so they keep identity across filters. */
private sealed interface CrashRow {
    val key: Any

    data class Day(val date: LocalDate) : CrashRow {
        override val key: Any get() = "day:$date"
    }

    data class App(val pkg: String, val counts: List<Pair<CrashType, Int>>) : CrashRow {
        override val key: Any get() = "app:$pkg"
    }

    data class Card(val index: Int, val inApp: Boolean) : CrashRow {
        override val key: Any get() = index
    }
}

/**
 * The list's rows for [filter] (null for every type), newest first: By time, a day header before each day's cards;
 * By app, an app header then that app's cards, apps ordered by their newest event.
 */
private fun crashRows(crashes: List<CrashEvent>, filter: CrashType?, grouping: CrashGrouping): List<CrashRow> {
    val shown = crashes.indices.filter { filter == null || crashes[it].type == filter }.sortedByDescending { crashes[it].at }
    return when (grouping) {
        CrashGrouping.Time -> buildList {
            var day: LocalDate? = null
            for (i in shown) {
                val d = crashes[i].at.toLocalDate()
                if (d != day) add(CrashRow.Day(d))
                day = d
                add(CrashRow.Card(i, inApp = false))
            }
        }
        // groupBy keeps first-seen order: the app with the newest event comes first.
        CrashGrouping.App -> shown.groupBy { crashes[it].pkg }.flatMap { (pkg, cards) ->
            val counts = cards.groupingBy { crashes[it].type }.eachCount().toList().sortedBy { it.first.ordinal }
            listOf(CrashRow.App(pkg, counts)) + cards.map { CrashRow.Card(it, inApp = true) }
        }
    }
}

/** An open/closed fold: which card, which block in it, which fold in that block. */
private data class FoldKey(val card: Int, val block: Int, val fold: Int)

/** Below this window width the type chips drop their word. */
private val ChipWordsMinWindow = 520.dp

private val GroupingOptions = listOf(
    SegmentOption(CrashGrouping.Time, "By time", Icons.Outlined.Schedule),
    SegmentOption(CrashGrouping.App, "By app", Icons.Outlined.Apps),
)

/**
 * Crashes & ANRs: filter chips (All and each type in the report, with counts) and a By time / By app control above
 * a card per crash, newest first. A card (type stripe and badge, package, time, the exception in the type's color)
 * expands with height to its trace as blocks (exception, each Caused by), with runs of framework frames folded and
 * [search] matches highlighted. Its actions: Copy, Show in Logcat, and open the crash where it came from
 * ([openLabel]). [filter] and [grouping] belong to the window, so Overview can pick the filter. Under the controls,
 * [summary] (null while it is read) adds why processes ended and the system health log ([CrashSummaryCards]): closed
 * when there are crashes to look at, open when there are none.
 *
 * A [focus] (from Timeline or an app page) opens that crash's card, clears a [filter] that hides it, scrolls the list
 * to it and flashes its outline once (no flash under reduce motion); [onFocusDone] then hands the focus back.
 */
@Composable
fun CrashesScreen(
    crashes: List<CrashEvent>,
    search: String,
    filter: CrashType?,
    onFilter: (CrashType?) -> Unit,
    grouping: CrashGrouping,
    onGrouping: (CrashGrouping) -> Unit,
    onCopy: (CrashEvent) -> Unit,
    onShowInLogcat: () -> Unit,
    onOpen: (CrashEvent) -> Unit,
    modifier: Modifier = Modifier,
    summary: CrashSummary? = null,
    focus: CrashEvent? = null,
    onFocusDone: () -> Unit = {},
    /** When given, each expanded card offers Share. */
    onShare: ((CrashEvent) -> Unit)? = null,
) {
    // Kept here, not in the cards: a card scrolled out of the list keeps its open state.
    val summaryOpen = remember(crashes) { mutableStateMapOf<String, Boolean>() }
    val onSummaryOpen = { tag: String, open: Boolean -> summaryOpen[tag] = open }
    if (crashes.isEmpty()) {
        // Nothing to jump to: hand the focus straight back.
        if (focus != null) LaunchedEffect(focus) { onFocusDone() }
        Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("No crashes, ANRs or native crashes in this report.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (summary != null) CrashSummaryCards(summary, summaryOpen, onSummaryOpen, defaultOpen = true)
        }
        return
    }
    val counts = remember(crashes) { crashes.groupingBy { it.type }.eachCount() }
    // A filter on a type this report doesn't have shows everything.
    val active = filter?.takeIf { (counts[it] ?: 0) > 0 }
    val rows = remember(crashes, active, grouping) { crashRows(crashes, active, grouping) }
    val expanded = remember(crashes) { mutableStateMapOf<Int, Boolean>() }
    val folds = remember(crashes) { mutableStateMapOf<FoldKey, Boolean>() }
    val reduce = LocalReduceMotion.current
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    // The cards are a list item only when they have something to show, so a report without them keeps its layout.
    // Cards that arrive while the list is at its top show above it (CrashSummarySceneTest checks this).
    val shownSummary = summary?.takeIf { it.hasCards }
    val listState = rememberLazyListState()
    var jump by remember(crashes) { mutableStateOf<CrashJump?>(null) }
    var flashing by remember(crashes) { mutableStateOf<Int?>(null) }
    val flash = remember { Animatable(0f) }
    val focusDone by rememberUpdatedState(onFocusDone)
    val filterTo by rememberUpdatedState(onFilter)
    val currentRows by rememberUpdatedState(rows)
    val currentActive by rememberUpdatedState(active)
    val summaryItems by rememberUpdatedState(if (shownSummary != null) 1 else 0)
    LaunchedEffect(focus, crashes) {
        if (focus == null) return@LaunchedEffect
        val i = crashes.indexOf(focus)
        focusDone()
        if (i < 0) return@LaunchedEffect
        // Opened before the scroll: the card comes into the list already open, so the scroll lands on its full height.
        expanded[i] = true
        jump = CrashJump(i)
    }
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        try {
            // Starts on the next frame: this effect can start while a composition's changes are applied, and a scroll
            // to a card already laid out then measures the list there (a Compose runtime error).
            withFrameNanos { }
            val rowOf = { currentRows.indexOfFirst { it is CrashRow.Card && it.index == j.index } }
            if (rowOf() < 0 && currentActive != null) filterTo(null)
            // Waits for the list to lay out the new rows too: a scroll past its old end would stop there.
            // Cut off after JumpWaitMillis: a list that never lays the row out must not hold the jump forever.
            val item = withTimeoutOrNull(JumpWaitMillis) {
                snapshotFlow { rowOf().let { if (it < 0) -1 else it + summaryItems } to listState.layoutInfo.totalItemsCount }
                    .first { (row, count) -> row in 0 until count }.first
            }
            if (item == null) {
                // Not laid out in time: leave the list where it is.
            } else if (reduce) {
                listState.scrollToItem(item)
            } else {
                listState.animateScrollToItem(item)
                flashing = j.index
                flash.snapTo(0f)
                flash.animateTo(1f, tween(200))
                flash.animateTo(0f, tween(450))
            }
        } finally {
            flashing = null
        }
        jump = null
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val dragging = resizing(maxWidth)
        Column(Modifier.fillMaxSize()) {
            CrashControls(
                counts, active, onFilter, grouping, onGrouping, compact = windowWidth < ChipWordsMinWindow,
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (shownSummary != null) {
                    item(key = "summary", contentType = "summary") {
                        CrashSummaryCards(shownSummary, summaryOpen, onSummaryOpen, defaultOpen = false)
                    }
                }
                items(rows, key = { it.key }, contentType = { it::class }) { row ->
                    // Filtered-out cards fade, the rest glide to their new slots; a window drag places them at once.
                    val motion = Modifier.animateItem(
                        fadeInSpec = tween(150), fadeOutSpec = tween(150),
                        placementSpec = if (reduce || dragging) null else layoutSpring(),
                    )
                    when (row) {
                        is CrashRow.Day -> DayHeader(row.date, motion)
                        is CrashRow.App -> AppHeader(row.pkg, row.counts, search, motion)
                        is CrashRow.Card -> {
                            val i = row.index
                            val e = crashes[i]
                            CrashCard(
                                e, expanded[i] == true, search, row.inApp,
                                onToggle = { expanded[i] = expanded[i] != true },
                                foldOpen = { block, fold ->
                                    folds[FoldKey(i, block, fold.id)]
                                        ?: (search.isNotEmpty() && fold.lines.any { it.contains(search, ignoreCase = true) })
                                },
                                onFold = { block, fold, open -> folds[FoldKey(i, block, fold.id)] = open },
                                onCopy = { onCopy(e) }, onShowInLogcat = onShowInLogcat, onOpen = { onOpen(e) },
                                onShare = onShare?.let { share -> { share(e) } },
                                flash = if (flashing == i) ({ flash.value }) else null,
                                modifier = motion,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The filter chips, and the grouping control at the row's end (under the chips when they need the room). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CrashControls(
    counts: Map<CrashType, Int>,
    filter: CrashType?,
    onFilter: (CrashType?) -> Unit,
    grouping: CrashGrouping,
    onGrouping: (CrashGrouping) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val types = CrashType.entries.filter { (counts[it] ?: 0) > 0 }
    AdaptiveRow(
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CrashChip(null, "All", counts.values.sum(), filter == null, compact = false) { onFilter(null) }
                for (t in types) {
                    CrashChip(t, t.chipWord, counts.getValue(t), filter == t, compact) { onFilter(if (filter == t) null else t) }
                }
            }
        },
        control = { size ->
            AdaptiveSegmentedButtons(GroupingOptions, grouping, onGrouping, size, Modifier.testTag(CrashGroupingTag))
        },
        modifier = modifier,
        // About what the chips take on one line.
        textMin = (84 + types.size * if (compact) 60 else 96).dp,
        gap = 12.dp,
    )
}

/** A filter chip: [word] and [count]; a type chip has a dot in its accent and drops the word when [compact]. */
@Composable
private fun CrashChip(type: CrashType?, word: String, count: Int, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val reduce = LocalReduceMotion.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.testTag(crashChipTag(type)),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (type != null) {
                    Box(Modifier.size(8.dp).background(crashTypeColors(type).accent, CircleShape))
                    Spacer(Modifier.size(6.dp))
                }
                AnimatedContent(
                    compact,
                    transitionSpec = {
                        (fadeIn(tween(150)) togetherWith fadeOut(tween(150)))
                            .using(SizeTransform(clip = false) { _, _ -> if (reduce) snap() else layoutSpring() })
                    },
                    label = "chipWord",
                ) { c ->
                    Text(if (c) "$count" else "$word $count", maxLines = 1)
                }
            }
        },
    )
}

@Composable
private fun DayHeader(date: LocalDate, modifier: Modifier = Modifier) {
    Text(
        dayLabel(date.atStartOfDay()),
        modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** By app: a letter tile, the package (with [search] highlighted), and a count chip per type in the type's colors. */
@Composable
private fun AppHeader(pkg: String, counts: List<Pair<CrashType, Int>>, search: String, modifier: Modifier = Modifier) {
    val match = matchBackground()
    AdaptiveRow(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.size(24.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (pkg.substringAfterLast('.').firstOrNull() ?: '?').uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Text(highlighted(pkg, search, match), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        control = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((type, n) in counts) {
                    val colors = crashTypeColors(type)
                    Surface(color = colors.container, contentColor = colors.onContainer, shape = RoundedCornerShape(4.dp)) {
                        Text("$n ${type.countWord}", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        },
        modifier = modifier.fillMaxWidth().padding(top = 4.dp),
        textMin = 140.dp,
        gap = 8.dp,
    )
}

private val CardShape = RoundedCornerShape(12.dp)
private val BlockShape = RoundedCornerShape(8.dp)

/** By app, cards sit this far in, behind the connecting line. */
private val AppIndent = 13.dp

/** A [width] bar of [color] down the start edge. */
private fun Modifier.startBar(color: Color, width: Dp): Modifier = drawBehind {
    val w = width.toPx()
    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
    drawRect(color, topLeft = Offset(x, 0f), size = Size(w, size.height))
}

/**
 * The exception's simple name at the head of [message] ("IllegalStateException: …"), the whole message when it is a
 * bare name ("NullPointerException"), or null when there is none.
 */
internal fun exceptionHead(message: String): String? =
    (if (": " in message) message.substringBefore(": ") else message).takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }

@Composable
private fun CrashCard(
    e: CrashEvent,
    open: Boolean,
    search: String,
    inApp: Boolean,
    onToggle: () -> Unit,
    foldOpen: (block: Int, fold: FramePiece.Fold) -> Boolean,
    onFold: (block: Int, fold: FramePiece.Fold, open: Boolean) -> Unit,
    onCopy: () -> Unit,
    onShowInLogcat: () -> Unit,
    onOpen: () -> Unit,
    onShare: (() -> Unit)? = null,
    flash: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, if (reduce) snap() else tween(200), label = "crashChevron")
    // Switching grouping slides the card in behind the app's connecting line, or back out.
    val indent by animateDpAsState(if (inApp) AppIndent else 0.dp, if (reduce) snap() else layoutSpring(), label = "crashIndent")
    val match = matchBackground()
    val colors = crashTypeColors(e.type)
    val line = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier.fillMaxWidth().drawBehind {
            val shown = (indent / AppIndent).coerceIn(0f, 1f)
            if (shown > 0f) {
                // Up through the gap above, so the line runs unbroken from the app header.
                val gap = 8.dp.toPx()
                val x = 5.dp.toPx()
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - x - 2.dp.toPx() else x
                drawRect(line.copy(alpha = line.alpha * shown), Offset(left, -gap), Size(2.dp.toPx(), size.height + gap))
            }
        }.padding(start = indent.coerceAtLeast(0.dp)),
    ) {
        val flashColor = MaterialTheme.colorScheme.primary
        // After a jump to this card: its outline in primary, read at draw time so the pulse doesn't recompose.
        val outline = if (flash == null) Modifier else Modifier.testTag(CrashFlashTag).drawWithContent {
            drawContent()
            val a = flash().coerceIn(0f, 1f)
            if (a > 0f) {
                drawOutline(CardShape.createOutline(size, layoutDirection, this), flashColor.copy(alpha = a), style = Stroke(3.dp.toPx()))
            }
        }
        Surface(Modifier.fillMaxWidth().then(outline), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.startBar(colors.accent, 4.dp)) {
                Column(
                    Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AdaptiveRow(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TypeBadge(e.type)
                                // By app, the header above names the package.
                                if (!inApp) {
                                    Text(
                                        highlighted(e.pkg, search, match), style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        control = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(TimeFormat.format(e.at), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(Icons.Outlined.ExpandMore, contentDescription = null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn })
                            }
                        },
                        textMin = 140.dp,
                        gap = 8.dp,
                    )
                    val head = exceptionHead(e.message)
                    val summary = remember(e.message, search, match, colors.accent) {
                        buildAnnotatedString {
                            append(highlighted(e.message, search, match))
                            if (head != null) addStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.Medium), 0, head.length)
                        }
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AnimatedVisibility(
                    open,
                    enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                    exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring()) + fadeOut(tween(120)),
                ) {
                    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 8.dp)) {
                        Trace(e, search, foldOpen, onFold)
                        PriorityBar(
                            listOf(
                                BarSpacer,
                                BarItem("copy", priority = 2, menuLabel = "Copy", onMenuClick = onCopy) {
                                    Action("Copy", Icons.Outlined.ContentCopy, onCopy)
                                },
                            ) + listOfNotNull(
                                onShare?.let { share ->
                                    BarItem("share", priority = 3, menuLabel = "Share", onMenuClick = share) {
                                        Action("Share", Icons.Outlined.Share, share)
                                    }
                                },
                            ) + listOf(
                                BarItem("logcat", priority = 1, menuLabel = "Show in Logcat", onMenuClick = onShowInLogcat) {
                                    Action("Show in Logcat", Icons.AutoMirrored.Outlined.Article, onShowInLogcat)
                                },
                            ) + listOfNotNull(
                                openLabel(e)?.let { label ->
                                    BarItem("open", priority = 0, menuLabel = label, onMenuClick = onOpen) {
                                        Action(label, Icons.Outlined.Description, onOpen)
                                    }
                                },
                            ),
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            gap = 4.dp,
                        )
                    }
                }
            }
        }
    }
}

/** The trace as blocks ([traceBlocks]), selectable. */
@Composable
private fun Trace(
    e: CrashEvent,
    search: String,
    foldOpen: (block: Int, fold: FramePiece.Fold) -> Boolean,
    onFold: (block: Int, fold: FramePiece.Fold, open: Boolean) -> Unit,
) {
    val blocks = remember(e) { traceBlocks(e).map { it to foldFrames(it.frames, e) } }
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEachIndexed { b, (block, pieces) ->
                TraceBlockView(
                    e, block, pieces, search,
                    foldOpen = { foldOpen(b, it) },
                    onFold = { fold, open -> onFold(b, fold, open) },
                )
            }
        }
    }
}

private val Mono: FontFamily = FontFamily.Monospace

/**
 * One block: a header (label tag in the type's container colors, "Caused by" in a neutral one; the exception in the
 * type accent; the message on its own line), then its frames with framework runs folded.
 */
@Composable
private fun TraceBlockView(
    e: CrashEvent,
    block: TraceBlock,
    pieces: List<FramePiece>,
    search: String,
    foldOpen: (FramePiece.Fold) -> Boolean,
    onFold: (FramePiece.Fold, Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = crashTypeColors(e.type)
    val match = matchBackground()
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
    Column(
        Modifier.fillMaxWidth().clip(BlockShape).background(scheme.surfaceContainerLowest).border(1.dp, scheme.outlineVariant, BlockShape),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val causedBy = block.label == "Caused by"
            Surface(
                color = if (causedBy) scheme.surfaceContainerHighest else colors.container,
                contentColor = if (causedBy) scheme.onSurface else colors.onContainer,
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(block.label, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = mono, fontWeight = FontWeight.Medium)
            }
            // An ANR block has no header: its label is the thread line.
            if (block.header.isNotEmpty()) {
                Text(highlighted(block.header, search, match), style = mono, color = colors.accent, fontWeight = FontWeight.Medium)
            }
            block.message?.let { Text(highlighted(it, search, match), style = mono, color = scheme.onSurface) }
        }
        if (pieces.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                for (piece in pieces) {
                    when (piece) {
                        is FramePiece.Line -> FrameLine(piece.text, piece.kind, search)
                        is FramePiece.Fold -> FoldRun(piece, foldOpen(piece), { onFold(piece, it) }, search)
                    }
                }
            }
        }
    }
}

/**
 * A frame: the app's own on a 10% primary wash with a primary start bar and the method in primary; lock lines in the
 * warn color; the rest in onSurfaceVariant.
 */
@Composable
private fun FrameLine(text: String, kind: FrameKind, search: String) {
    val scheme = MaterialTheme.colorScheme
    val match = matchBackground()
    val warn = warnColor()
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
    val styled = remember(text, kind, search, match, scheme.primary) {
        buildAnnotatedString {
            append(highlighted(text, search, match))
            if (kind == FrameKind.Own) {
                val start = if (text.startsWith("at ")) 3 else 0
                val end = text.indexOf('(').takeIf { it > start } ?: text.length
                addStyle(SpanStyle(color = scheme.primary, fontWeight = FontWeight.Medium), start, end)
            }
        }
    }
    val color = when (kind) {
        FrameKind.Own -> scheme.onSurface
        FrameKind.Lock -> warn
        FrameKind.Other -> scheme.onSurfaceVariant
    }
    val row = if (kind == FrameKind.Own) {
        Modifier.fillMaxWidth().background(scheme.primary.copy(alpha = 0.1f)).startBar(scheme.primary, 3.dp)
    } else {
        Modifier.fillMaxWidth()
    }
    Text(styled, row.padding(horizontal = 10.dp, vertical = 1.dp), style = mono, color = color)
}

/** A folded run: "N framework frames" with a chevron; it opens with height. */
@Composable
private fun FoldRun(fold: FramePiece.Fold, open: Boolean, onOpen: (Boolean) -> Unit, search: String) {
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, if (reduce) snap() else tween(200), label = "foldChevron")
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(!open) }.padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.ExpandMore, contentDescription = null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, tint = muted)
            Text(
                "${fold.lines.size} framework frames", Modifier.padding(start = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = muted,
            )
        }
        AnimatedVisibility(
            open,
            enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring()) + fadeIn(tween(150)),
            exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring()) + fadeOut(tween(120)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                for (line in fold.lines) FrameLine(line, FrameKind.Other, search)
            }
        }
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Icon(icon, contentDescription = null, Modifier.size(16.dp))
        Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
    }
}
