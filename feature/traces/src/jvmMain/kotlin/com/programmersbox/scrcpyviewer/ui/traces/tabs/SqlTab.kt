package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.AssistChip
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.DataTable
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.TableColumn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.datatransfer.StringSelection
import java.util.Locale

/** Most rows the table shows (and Copy as CSV copies). */
const val SqlRowCap = 10_000

const val RunText = "Run"
const val CancelText = "Cancel"
const val CopyCsvText = "Copy as CSV"
const val NoRowsText = "No rows"
const val RunningText = "Running…"

const val SqlFieldTag = "sqlQuery"
const val SqlRunTag = "sqlRun"
const val SqlCopyTag = "sqlCopy"
const val SqlResultsTag = "sqlResults"
const val SqlNoteTag = "sqlNote"
const val SqlRunningTag = "sqlRunning"
fun sqlExampleTag(index: Int) = "sqlExample:$index"

/** The results' alpha while they fade in (1 once settled). */
val SqlResultsAlpha = SemanticsPropertyKey<Float>("SqlResultsAlpha")

/** How long new results take to fade in. */
private const val ResultsFadeMillis = 200

/** How long the copied note stands in for the row count. */
private const val CopiedNoteMillis = 3_000L

/** The field's hint, naming the platform's run keys. */
fun sqlHint(isMac: Boolean = Os.isMac): String = "SELECT … FROM slice  (${if (isMac) "⌘↩" else "Ctrl+Enter"} runs it)"

/** "Showing the first 10,000 of 123,456 rows". */
fun sqlCapNote(shown: Int, total: Int): String = String.format(Locale.ROOT, "Showing the first %,d of %,d rows", shown, total)

/** What Copy as CSV says it copied: every row, or the first [copied] of [total]. */
fun sqlCopiedText(copied: Int, total: Int): String =
    if (copied == total) {
        String.format(Locale.ROOT, "Copied %,d %s as CSV", copied, if (copied == 1) "row" else "rows")
    } else {
        String.format(Locale.ROOT, "Copied the first %,d of %,d rows as CSV", copied, total)
    }

/** An example query: a chip [label] that fills the box with [sql]. */
data class SqlExample(val label: String, val sql: String)

/** The example chips. Each runs on Perfetto v59.1 (SqlRealTest.examplesAllRunOnA15). */
val SqlExamples = listOf(
    SqlExample(
        "Slices by total time",
        """
        SELECT name, COUNT(*) AS count, SUM(dur) / 1e6 AS total_ms, MAX(dur) / 1e6 AS max_ms
        FROM slice
        GROUP BY name
        ORDER BY SUM(dur) DESC
        LIMIT 100
        """.trimIndent(),
    ),
    SqlExample(
        "Threads by CPU time",
        """
        SELECT thread.tid, thread.name AS thread, process.name AS process, SUM(sched.dur) / 1e6 AS cpu_ms
        FROM sched
        JOIN thread USING (utid)
        LEFT JOIN process USING (upid)
        WHERE sched.utid != 0
        GROUP BY sched.utid
        ORDER BY cpu_ms DESC
        LIMIT 100
        """.trimIndent(),
    ),
    SqlExample(
        "Janky frames",
        """
        SELECT (f.ts - TRACE_START()) / 1e9 AS at_s, f.dur / 1e6 AS dur_ms, f.jank_type, f.layer_name, p.name AS process
        FROM actual_frame_timeline_slice f
        LEFT JOIN process p USING (upid)
        WHERE f.jank_type != 'None'
        ORDER BY f.dur DESC
        LIMIT 100
        """.trimIndent(),
    ),
    SqlExample(
        "Log errors",
        """
        SELECT (l.ts - TRACE_START()) / 1e9 AS at_s, l.tag, l.msg, p.name AS process
        FROM android_logs l
        LEFT JOIN thread t USING (utid)
        LEFT JOIN process p USING (upid)
        WHERE l.prio >= 6
        ORDER BY l.ts
        """.trimIndent(),
    ),
    SqlExample(
        "Processes",
        """
        SELECT p.upid, p.pid, p.name, (SELECT COUNT(*) FROM thread t WHERE t.upid = p.upid) AS threads
        FROM process p
        WHERE p.pid != 0
        ORDER BY p.name IS NULL, p.name
        """.trimIndent(),
    ),
)

/** Whether [event] runs the query: ⌘↩ on macOS ([isMac]), Ctrl+Enter elsewhere; the other platform's key never does. */
fun isSqlRunKey(event: KeyEvent, isMac: Boolean): Boolean {
    if (event.type != KeyEventType.KeyDown || (event.key != Key.Enter && event.key != Key.NumPadEnter)) return false
    val cmd = if (isMac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
    return cmd && !event.isAltPressed && !event.isShiftPressed
}

/** A result row: its place in the query's order (the table's key) and its cells. */
private class SqlRow(val index: Int, val cells: List<Any?>)

/** A cell's sort key: NULL first, then numbers by value, then text, then blobs. */
private class CellKey(val v: Any?) : Comparable<CellKey> {
    private val rank = when (v) {
        null -> 0
        is Long, is Double -> 1
        is String -> 2
        else -> 3
    }

    override fun compareTo(other: CellKey): Int {
        if (rank != other.rank) return rank.compareTo(other.rank)
        return when {
            v is Long && other.v is Long -> v.compareTo(other.v)
            v is Number && other.v is Number -> v.toDouble().compareTo(other.v.toDouble())
            v is String && other.v is String -> v.compareTo(other.v)
            v is ByteArray && other.v is ByteArray -> v.size.compareTo(other.v.size)
            else -> 0
        }
    }
}

/** The table's columns for [rows]: one per result column, a repeated name numbered, sized to its text. */
private fun sqlColumns(rows: QueryRows, shown: List<SqlRow>): List<TableColumn<SqlRow>> {
    val seen = mutableMapOf<String, Int>()
    val sample = shown.take(200)
    return rows.columns.mapIndexed { i, name ->
        val n = (seen[name] ?: 0) + 1
        seen[name] = n
        val title = if (n == 1) name else "$name ($n)"
        val numeric = sample.any { it.cells[i] != null } && sample.all { it.cells[i].let { c -> c == null || c is Number } }
        val chars = maxOf(title.length, sample.maxOfOrNull { sqlCellText(it.cells[i]).length } ?: 0).coerceAtMost(48)
        TableColumn(
            title, { r: SqlRow -> sqlCellText(r.cells[i]).replace('\n', ' ') }, { r: SqlRow -> CellKey(r.cells[i]) },
            numeric = numeric, minWidth = (chars * 7 + 16).dp.coerceIn(64.dp, 360.dp),
        )
    }
}

/**
 * SQL: a query box, the example chips that fill it, Run (Cancel while running; ⌘↩ or Ctrl+Enter runs too) and Copy
 * as CSV, then the row count and time above the results table, which fades in (at once under reduce motion). The text
 * and the last result live in [state]. [copy] puts text on the clipboard (the app's clipboard when null).
 *
 * The results fill the tab under the controls but keep at least [SqlResultsMinHeight]: a short page scrolls, and a new
 * result scrolls it down to the results. The table scrolls sideways.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SqlTab(state: SqlState, modifier: Modifier, copy: ((String) -> Unit)? = null) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val put: (String) -> Unit = copy ?: { t -> scope.launch { runCatching { clipboard.setClipEntry(ClipEntry(StringSelection(t))) } } }
    val text by state.text.collectAsState()
    val result by state.result.collectAsState()
    val note by state.note.collectAsState()
    val reduce = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val muted = scheme.onSurfaceVariant
    // The result already there when the tab opened (a switch back to it): shown at once, not faded in again.
    val atOpen = remember { state.result.value }
    BoxWithConstraints(modifier) {
        val pageHeight = maxHeight
        val page = rememberScrollState()
        val r = result
        val rows = (r as? SqlResult.Rows)?.rows
        val shown = remember(rows) { rows?.rows?.asSequence()?.take(SqlRowCap)?.mapIndexed { i, c -> SqlRow(i, c) }?.toList().orEmpty() }
        // A new result in a short page: scroll down so the results' header and first rows come into view.
        LaunchedEffect(r) {
            if (r !is SqlResult.Rows || r === atOpen) return@LaunchedEffect
            withFrameNanos { }
            val target = page.maxValue
            if (target <= page.value) return@LaunchedEffect
            if (reduce) page.scrollTo(target) else page.animateScrollTo(target, layoutSpring())
        }
        // The controls, then the results in what is left of the page but never less than SqlResultsMinHeight: a
        // short page scrolls; a tall one never needs to.
        SqlPage(pageHeight, Modifier.fillMaxWidth().verticalScroll(page), controls = {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                text, state::setText,
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)
                    .onPreviewKeyEvent { e -> isSqlRunKey(e, Os.isMac).also { if (it) state.run() } }
                    .testTag(SqlFieldTag),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                placeholder = { Text(sqlHint(), style = MaterialTheme.typography.bodySmall) },
                minLines = 3,
                maxLines = 8,
            )
            // One row that scrolls sideways when narrow, so the chips never reflow.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SqlExamples.forEachIndexed { i, ex ->
                    AssistChip(
                        onClick = { state.setText(ex.sql) },
                        label = { Text(ex.label, maxLines = 1) },
                        modifier = Modifier.testTag(sqlExampleTag(i)),
                    )
                }
            }
            // What Copy as CSV copied, in place of the row count for a few seconds.
            var copied by remember(r) { mutableStateOf<String?>(null) }
            LaunchedEffect(copied) {
                if (copied != null) {
                    delay(CopiedNoteMillis)
                    copied = null
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (r == SqlResult.Running) {
                    OutlinedButton(onClick = state::cancel, modifier = Modifier.testTag(SqlRunTag)) {
                        Icon(Icons.Filled.Stop, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(CancelText, maxLines = 1)
                    }
                } else {
                    Button(onClick = state::run, enabled = text.isNotBlank(), modifier = Modifier.testTag(SqlRunTag)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(RunText, maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        if (rows != null) {
                            put(QueryRows(rows.columns, shown.map { it.cells }).toCsv())
                            copied = sqlCopiedText(shown.size, rows.rows.size)
                        }
                    },
                    enabled = shown.isNotEmpty(),
                    modifier = Modifier.testTag(SqlCopyTag),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(CopyCsvText, maxLines = 1)
                }
            }
            // The reload note opens out on the layout spring (a fade under reduce motion).
            AnimatedVisibility(
                note != null,
                enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring()) + fadeOut(tween(120)),
            ) {
                Text(
                    note ?: StuckReloadedText, Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp).testTag(SqlNoteTag),
                    style = MaterialTheme.typography.bodySmall, color = scheme.tertiary,
                )
            }
            // Running, an error or the row count: each fades in and out (at once under reduce motion), and what is
            // below glides on the layout spring as the line's height changes. A window drag resizes it at once.
            AnimatedContent(
                targetState = r,
                modifier = Modifier.fillMaxWidth(),
                contentKey = { it?.let { x -> x::class } },
                transitionSpec = {
                    val change = if (reduce) EnterTransition.None togetherWith ExitTransition.None else fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                    change.using(SizeTransform(clip = true) { from, to -> if (reduce || from.width != to.width) snap() else layoutSpring() })
                },
                label = "sqlStatus",
            ) { status ->
                when (status) {
                    null -> Box(Modifier.fillMaxWidth())
                    SqlResult.Running -> Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(SqlRunningTag),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(RunningText, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
                    }
                    is SqlResult.Error -> SelectionContainer(
                        Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(status.message, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = scheme.error)
                    }
                    is SqlResult.Rows -> Text(
                        (if (status === r) copied else null) ?: sqlCountText(status.rows.rows.size, status.ms),
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        }, results = {
            if (r is SqlResult.Rows) {
                SqlResults(r, shown, fade = !reduce && r !== atOpen, Modifier.fillMaxSize())
            }
        })
    }
}

/** The least height the results get; a page shorter than the controls plus this scrolls. */
internal val SqlResultsMinHeight = 200.dp

/**
 * [controls] at their own height, then [results] in what is left of [pageHeight], but at least [SqlResultsMinHeight]
 * (at most the page). One measure pass, so it follows a window drag in the same frame.
 */
@Composable
private fun SqlPage(pageHeight: Dp, modifier: Modifier, controls: @Composable () -> Unit, results: @Composable () -> Unit) {
    Layout(listOf(controls, results), modifier) { (top, bottom), constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val tops = top.map { it.measure(loose) }
        val topH = tops.maxOfOrNull { it.height } ?: 0
        val page = pageHeight.roundToPx()
        val resH = maxOf(page - topH, minOf(SqlResultsMinHeight.roundToPx(), page)).coerceAtLeast(0)
        val bottoms = bottom.map { it.measure(loose.copy(minHeight = resH, maxHeight = resH)) }
        val h = topH + if (bottoms.isEmpty()) 0 else resH
        layout(constraints.maxWidth, h) {
            tops.forEach { it.place(0, 0) }
            bottoms.forEach { it.place(0, topH) }
        }
    }
}

/** [result]'s rows ([shown]: the first [SqlRowCap]) in a table, or "No rows"; with [fade], they fade in. */
@Composable
private fun SqlResults(result: SqlResult.Rows, shown: List<SqlRow>, fade: Boolean, modifier: Modifier) {
    val anim = remember(result) { Animatable(if (fade) 0f else 1f) }
    LaunchedEffect(anim) { anim.animateTo(1f, tween(ResultsFadeMillis)) }
    val alpha = anim.value
    Box(modifier.alpha(alpha).semantics { set(SqlResultsAlpha, alpha) }.testTag(SqlResultsTag)) {
        if (shown.isEmpty()) {
            Text(NoRowsText, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val columns = remember(result) { sqlColumns(result.rows, shown) }
            val total = result.rows.rows.size
            DataTable(
                shown, columns, key = { it.index }, Modifier.fillMaxSize().padding(horizontal = 8.dp),
                capNote = if (total > shown.size) sqlCapNote(shown.size, total) else null,
            )
        }
    }
}
