package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LevelBadge
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogRowStyle
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatColors
import com.programmersbox.scrcpyviewer.ui.theme.AssistChip
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.FactsSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

/** What the no-data card names when the trace has no logcat. */
const val LogcatMissing = "Logcat"
const val NoMatchingLinesText = "No lines match the filters."
const val AllAppsText = "All apps"
const val LogSearchHint = "Search lines"
const val LogTimelineText = "Timeline"

const val LogSearchFieldTag = "logcatSearch"
const val LogPackageMenuTag = "logcatPackageMenu"
fun logLevelChipTag(level: Char) = "logcatLevel:$level"

/** A package menu item's tag; null is "All apps". */
fun logPackageItemTag(process: String?) = "logcatPackage:${process.orEmpty()}"

/** The "Timeline" link of the line at [index] in the query's order. */
fun logTimelineLinkTag(index: Int) = "logcatTimeline:$index"

/** "Showing the first N lines", over a capped page. */
fun logCapNote(shown: Int): String = String.format(Locale.ROOT, "Showing the first %,d lines", shown)

/** "N lines", or "X of N lines" while a filter hides some. */
fun logCountText(shown: Int, total: Int): String =
    if (shown == total) String.format(Locale.ROOT, "%,d lines", total) else String.format(Locale.ROOT, "%,d of %,d lines", shown, total)

/**
 * The Logcat tab's filters: the [minLevel] shown with every level above it (a letter of [LogLevelLetters], like the
 * app's `level:warn`; a line of an unknown level shows only at V), the [process] whose lines are shown (null: every
 * app), and [search] text matched in memory against the message, tag and process, ignoring case. Kept by the viewer
 * while the trace is loaded, so they survive tab switches.
 */
@Stable
internal class LogcatFilter {
    var minLevel by mutableStateOf(LogLevelLetters.first())
    var process by mutableStateOf<String?>(null)
    var search by mutableStateOf("")
}

/** Whether a line of [level] shows at the minimum [minLevel]: that level and up; an unknown level only at V. */
internal fun levelShown(level: Char, minLevel: Char): Boolean {
    val at = LogLevelLetters.indexOf(level)
    return if (at < 0) minLevel == LogLevelLetters.first() else at >= LogLevelLetters.indexOf(minLevel)
}

/**
 * The [lines] kept by [minLevel], [process] and [words] (as [LogcatFilter] says), with their places in the query's
 * order. [check] runs every few thousand lines, so a pass whose inputs are stale can stop early.
 */
internal inline fun filterLogLines(
    lines: List<TraceLogLine>,
    minLevel: Char,
    process: String?,
    words: String,
    check: () -> Unit = {},
): List<IndexedValue<TraceLogLine>> {
    val out = ArrayList<IndexedValue<TraceLogLine>>()
    for ((i, line) in lines.withIndex()) {
        if (i % 4096 == 0) check()
        val keep = levelShown(line.level, minLevel) &&
            (process == null || line.process == process) &&
            (words.isEmpty() || line.msg.contains(words, true) || line.tag.contains(words, true) || line.process?.contains(words, true) == true)
        if (keep) out += IndexedValue(i, line)
    }
    return out
}

/** [letter]'s level for the app's logcat colors: F is logcat's Assert; an unknown one takes Verbose's. */
private fun logLevel(letter: Char): LogLevel = LogLevel.fromLetter(letter) ?: LogLevel.Verbose

/**
 * Logcat: the lines recorded in the trace, oldest first, with the search field, a chip per level (the chosen level and up) and the package menu
 * above them. Each line has a "Timeline" link that jumps there ([onJump]). A trace without logcat ([load] answered
 * null) shows the no-data card, whose button calls [onRecordAgain]. [startNs] is the trace's start, which the times
 * count from. The filters live in [filter].
 *
 * The lines are a lazy list that fills the tab under the controls (the page doesn't scroll as a whole).
 */
@Composable
internal fun LogcatTab(
    load: FactsLoad<LogPage?>,
    filter: LogcatFilter,
    startNs: Long,
    onJump: (Long) -> Unit,
    onRecordAgain: ((TraceSource) -> Unit)?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier) {
        val pageHeight = maxHeight
        val width = maxWidth
        FactsSwitch(load, Modifier.fillMaxSize()) { page ->
            if (page == null) {
                NoDataCard(LogcatMissing, recordsText(TraceSource.Logcat), TraceSource.Logcat, onRecordAgain, Modifier.padding(16.dp))
                return@FactsSwitch
            }
            val reduce = LocalReduceMotion.current
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            val processes = remember(page) { page.lines.mapNotNull { it.process }.distinct().sorted() }
            val words = filter.search.trim()
            val minLevel = filter.minLevel
            val process = filter.process
            // The filters as the tab opened: filtered here once, so kept filters show at once after a tab switch.
            val opened = remember(page) { listOf(words, minLevel, process) }
            val first = remember(page) { filterLogLines(page.lines, minLevel, process, words) }
            // Each change filters off the UI thread (up to LogLinesLimit lines per keystroke). A newer change cancels
            // the pass in flight, so only the newest inputs' lines are published; the old list stays until then.
            val shown by produceState(first, page, words, minLevel, process) {
                if (value === first && listOf(words, minLevel, process) == opened) return@produceState
                value = withContext(Dispatchers.Default) { filterLogLines(page.lines, minLevel, process, words) { ensureActive() } }
            }
            // Exactly the page's height: the list scrolls, not the page around it.
            Column(Modifier.fillMaxWidth().height(pageHeight)) {
                OutlinedTextField(
                    filter.search, { filter.search = it },
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag(LogSearchFieldTag),
                    placeholder = { Text(LogSearchHint, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                )
                // One row that scrolls sideways when narrow, so the chips never reflow.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // A minimum level: the chosen chip and every chip above it are selected, so the choice reads as a range.
                    for (l in LogLevelLetters) {
                        FilterChip(
                            selected = levelShown(l, minLevel),
                            onClick = { filter.minLevel = l },
                            label = { Text(l.toString(), maxLines = 1) },
                            modifier = Modifier.testTag(logLevelChipTag(l)),
                        )
                    }
                    PackageMenu(processes, process, reduce) { filter.process = it }
                }
                if (page.capped) {
                    Text(logCapNote(page.lines.size), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium, color = muted)
                }
                Text(
                    logCountText(shown.size, page.lines.size), Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = muted,
                )
                if (shown.isEmpty()) {
                    Text(NoMatchingLinesText, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
                } else {
                    // Rows glide to their places when a filter changes; a window drag moves them at once.
                    val place = if (reduce || resizing(width)) null else layoutSpring<IntOffset>()
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(shown, key = { it.index }) { (index, line) ->
                            LogRow(
                                line, index, startNs, onJump,
                                Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(120), placementSpec = place),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The package menu: "All apps" or the picked process, opening a menu of the processes in the trace. */
@Composable
private fun PackageMenu(processes: List<String>, picked: String?, reduce: Boolean, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = {
                Text(
                    picked ?: AllAppsText,
                    // The label's width change rides the layout spring; under reduce motion it lands at once.
                    Modifier.widthIn(max = 220.dp).animateContentSize(if (reduce) snap() else layoutSpring()),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag(LogPackageMenuTag),
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (p in listOf<String?>(null) + processes) {
                DropdownMenuItem(
                    text = {
                        Text(
                            p ?: AllAppsText,
                            style = if (p == null) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 1,
                        )
                    },
                    onClick = {
                        open = false
                        onPick(p)
                    },
                    modifier = Modifier.testTag(logPackageItemTag(p)),
                    leadingIcon = {
                        Box(Modifier.size(18.dp)) { if (p == picked) Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(18.dp)) }
                    },
                )
            }
        }
    }
}

/**
 * One line in the app's logcat look: the time, the level badge, the tag in its hue and the process on the first
 * line, with the "Timeline" link at the end; the message under them in the level's color (at most 4 lines).
 */
@Composable
private fun LogRow(line: TraceLogLine, index: Int, startNs: Long, onJump: (Long) -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val level = logLevel(line.level)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(formatSeconds(line.tsNs - startNs), style = LogRowStyle, color = scheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            LevelBadge(level, line.level)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    line.tag, Modifier.weight(1f, fill = false), style = LogRowStyle, color = LogcatColors.tag(line.tag),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    line.process ?: "pid ${line.pid}", Modifier.weight(1f, fill = false), style = LogRowStyle,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                LogTimelineText,
                Modifier.clip(styledCorner(6.dp)).pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button, onClickLabel = "Show on the timeline") { onJump(line.tsNs) }
                    .testTag(logTimelineLinkTag(index)).padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium, color = scheme.primary, maxLines = 1,
            )
        }
        Text(
            line.msg, style = LogRowStyle, color = LogcatColors.message(level), maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
    }
}
