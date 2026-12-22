package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.LogBuffer
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.logcat.LogcatEntry
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import com.programmersbox.scrcpyviewer.logcat.SuggestionContext
import com.programmersbox.scrcpyviewer.logcat.queryTerms
import com.programmersbox.scrcpyviewer.logcat.withTerm
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.flipGliding
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.common.wrapGlide
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.Fold
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LevelMix
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LocalLogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.MenuToggle
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.StatusIcon
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatColors
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatColumns
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatFilterField
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatFilterFocus
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatFilterSource
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatHeader
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatItem
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatKey
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatLineRow
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatRowActions
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.logcatKeyAction
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.awt.datatransfer.StringSelection

/** What a filter run depends on. */
private data class FilterInputs(val query: String, val mine: String?, val search: String)

/**
 * A saved report's Logcat section: the filter text ([query], parsed with the report's `buffer:` key), the app
 * `package:mine` means ([mine]) and the window's search ([search], which narrows the list too). Each change filters
 * [log] again off the UI thread, cancelling the run before it; [shown] and [levelCounts] hold the last result. Lives
 * as long as its report window; [close] stops a running filter and waits for it, before the log closes.
 */
@Stable
class ReportLogcatState(
    private val log: ReportLog,
    scope: CoroutineScope,
    initialQuery: String?,
    initialMine: String?,
    initialSearch: String = "",
    /** Runs one filter; tests can make it fail. */
    private val runFilter: suspend (LogcatQuery, String?, String) -> IntArray = log::filter,
) : LogcatFilterSource, AutoCloseable {
    private val inputs = MutableStateFlow(FilterInputs(initialQuery.orEmpty(), initialMine, initialSearch.trim()))

    private var queryText by mutableStateOf(initialQuery.orEmpty())

    override var parsed: LogcatQuery by mutableStateOf(LogcatQuery.parse(initialQuery.orEmpty(), reportKeys = true))
        private set

    override var query: String
        get() = queryText
        set(value) {
            queryText = value
            parsed = parse(value)
            inputs.update { it.copy(query = value) }
        }

    private var mineState by mutableStateOf(initialMine)

    /** The package `package:mine` stands for; picked from the report's [packages]. */
    var mine: String?
        get() = mineState
        set(value) {
            mineState = value
            inputs.update { it.copy(mine = value) }
        }

    private var searchState by mutableStateOf(initialSearch)

    /** "Search whole report": rows must contain it too (in tag, message or trace), and it is highlighted. */
    var search: String
        get() = searchState
        set(value) {
            searchState = value
            inputs.update { it.copy(search = value.trim()) }
        }

    override fun parse(text: String): LogcatQuery = LogcatQuery.parse(text, reportKeys = true)

    /** Every entry in the report. */
    val total: Int get() = log.size

    /** The report's packages, sorted, for the "mine =" menu. */
    val packages: List<String> = log.packages.sorted()

    // Collected off the UI thread when the state is made (see [job]); empty until then.
    @Volatile
    private var processes: Set<String> = emptySet()

    override val suggestionContext: SuggestionContext
        get() = SuggestionContext(log.tags, log.packages, processes, mineState, LogcatQuery.BUFFER_VALUES.toSet())

    /** The filter focus, so the window's ⌘F can reach the field wherever focus is. */
    internal val filterFocus = LogcatFilterFocus()

    /** True while the filter field has focus: its keys (Space, arrows) are its own. */
    val filterFocused: Boolean get() = filterFocus.focused

    private val unfiltered = initialQuery.isNullOrBlank() && initialSearch.isBlank()

    private val _shown = MutableStateFlow(if (unfiltered) IntArray(log.size) { it } else IntArray(0))

    /** Indexes into the log of the entries that pass the filter and the search, in time order. */
    val shown: StateFlow<IntArray> = _shown.asStateFlow()

    private val _levelCounts = MutableStateFlow(countLevels(_shown.value))

    /** Entries in [shown] per level. */
    val levelCounts: StateFlow<Map<LogLevel, Int>> = _levelCounts.asStateFlow()

    private val _settled = MutableStateFlow(unfiltered)

    /** True while [shown] is the result for the current inputs (false while a filter runs). */
    val settled: StateFlow<Boolean> = _settled.asStateFlow()

    /** Entries whose trace fold the user flipped from the default (crashes open, others folded), by index. */
    internal val traceFlips = mutableStateMapOf<Int, Boolean>()

    private val _error = MutableStateFlow<String?>(null)

    /** Why the last filter failed ("Couldn't filter these lines: …"), or null; [shown] is empty while set. */
    val error: StateFlow<String?> = _error.asStateFlow()

    /** The filter loop; internal so tests can see it has ended. */
    internal val job = scope.launch(Dispatchers.Default) {
        processes = (0 until log.size).mapNotNullTo(HashSet()) { log.process(it) }
        inputs.collectLatest { (q, m, s) ->
            _settled.value = false
            var failed: String? = null
            val result = try {
                runFilter(parse(q), m, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Settle on no rows and say why, rather than leave stale rows looking current.
                failed = "Couldn't filter these lines: ${e.message ?: e::class.simpleName}"
                IntArray(0)
            }
            _error.value = failed
            _levelCounts.value = countLevels(result)
            _shown.value = result
            _settled.value = true
        }
    }

    /** Adds [term] to the query (a `level:` term replaces the one there). */
    fun addTerm(term: String) {
        query = withTerm(query, term, true)
    }

    internal fun flipTrace(i: Int) {
        traceFlips[i] = traceFlips[i] != true
    }

    private val rows = object : LinkedHashMap<Int, LogcatItem.Line>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, LogcatItem.Line>?) = size > ROW_CACHE
    }

    /** Entry [i] as a list row, its text read from disk; the last [ROW_CACHE] rows stay cached. */
    /** Entry [i]'s time, ms (the repro window's playhead). */
    fun timeOf(i: Int): Long = log.timeMillis(i)

    internal fun row(i: Int): LogcatItem.Line {
        synchronized(rows) { rows[i] }?.let { return it }
        val entry = try {
            log.entry(i)
        } catch (e: Exception) {
            LogcatEntry(i.toLong(), LogcatLine("", "", log.pid(i), log.tid(i), log.level(i), log.tag(i), ""), log.timeMillis(i))
        }
        val row = LogcatItem.Line(entry, log.pkg(i), log.process(i))
        synchronized(rows) { rows[i] = row }
        return row
    }

    /**
     * The scrollbar mark entry [i] gets: [MarkKind.Error] for an error, assert or crash-buffer line, [MarkKind.Warn]
     * for a warning, else null. Reads only the in-memory index, never the disk.
     */
    internal fun markKind(i: Int): MarkKind? = when {
        log.buffer(i) == LogBuffer.Crash -> MarkKind.Error
        else -> when (log.level(i)) {
            LogLevel.Error, LogLevel.Assert -> MarkKind.Error
            LogLevel.Warn -> MarkKind.Warn
            else -> null
        }
    }

    private fun countLevels(indexes: IntArray): Map<LogLevel, Int> {
        val counts = IntArray(LogLevel.entries.size)
        for (i in indexes) counts[log.level(i).ordinal]++
        return LogLevel.entries.filter { counts[it.ordinal] > 0 }.associateWith { counts[it.ordinal] }
    }

    /** Stops a running filter and waits for it to end, so the log can close under no reader. */
    override fun close() {
        job.cancel()
        runBlocking { job.join() }
    }
}

/** How many rows [ReportLogcatState.row] keeps read. */
private const val ROW_CACHE = 512

/**
 * The package `package:mine` starts on: the app of the newest crash (of [crashes]) that names a package, else
 * null.
 */
internal fun startingMine(crashes: List<CrashEvent>): String? =
    crashes.sortedByDescending { it.at }.firstOrNull { packageName.matches(it.pkg) }?.pkg

private val packageName = Regex("""^[A-Za-z]\w*(\.[A-Za-z_]\w*)+$""")

/**
 * Section widths the row columns change at. With the sidebar beside it the section is about 800 dp in a 1000 dp
 * window, 524 at 700, 376 at 520 and 295 at 360. The live tab's columns are fixed widths, so each one hides where it
 * would leave the message under about 150 dp: Package first, then (with the time and tag columns narrowed) PID-TID,
 * then rows take two lines as in the live tab.
 */
private val PackageMinSection = 700.dp
private val IdsMinSection = 490.dp
private val StackBelow = 420.dp

/** How the rows are laid out at a section width; a change of shape glides. */
private data class RowShape(val pkg: Boolean, val ids: Boolean, val squeezed: Boolean, val stacked: Boolean)

private fun rowShape(sectionWidth: Dp): RowShape {
    val stacked = sectionWidth < StackBelow
    return RowShape(
        pkg = sectionWidth >= PackageMinSection,
        ids = sectionWidth >= IdsMinSection,
        squeezed = sectionWidth < PackageMinSection && !stacked,
        stacked = stacked,
    )
}

/**
 * A report window's handler for Logcat's keys, called before its focused content sees [event]: with [logcat] shown
 * (null when another section is), ⌘F (Ctrl+F) focuses its filter with the text selected and ⌘K (Ctrl+K) clears it,
 * wherever focus is. Other keys pass on, so the window's search keeps typing. True when it took the key.
 */
fun reportLogcatKey(event: KeyEvent, logcat: ReportLogcatState?, isMac: Boolean = Os.isMac): Boolean {
    if (logcat == null) return false
    when (logcatKeyAction(event, isMac, inField = logcat.filterFocus.focused)) {
        LogcatKey.FocusFilter -> logcat.filterFocus.focusAndSelectAll()
        LogcatKey.Clear -> logcat.query = ""
        LogcatKey.TogglePlay, null -> return false
    }
    return true
}

/**
 * A saved report's Logcat: the filter field with its chips and the "mine =" menu, the log, and a status bar with
 * Soft wrap, "X of Y lines" and the level bar. Same field, rows and colors as the live Logcat tab; no Play, Live dot
 * or Clear. Package hides when the section is under 700 dp, PID-TID under 490 (the time and tag narrowing first),
 * and rows take two lines under 420 dp, where Soft wrap folds into a ⋮ menu. A tag or package click adds it to the
 * filter (Alt-click hides it) and says so through [toast]. Its keys (⌘F, ⌘K) are the window's: see [reportLogcatKey].
 */
@Composable
fun ReportLogcatScreen(
    state: ReportLogcatState,
    toast: (String) -> Unit,
    modifier: Modifier = Modifier,
    motion: Boolean = !LocalReduceMotion.current,
    /**
     * The repro window's playhead: the last shown entry at or before it is highlighted and kept in view. A function,
     * read only where the followed row is worked out, so a playhead that moves every frame does not recompose the list.
     */
    followTimeMs: (() -> Long)? = null,
    /** A row was clicked: its entry's time, so the repro window moves its playhead there. */
    onEntryTime: ((Long) -> Unit)? = null,
) {
    val filterFocus = state.filterFocus
    BoxWithConstraints(modifier.fillMaxSize()) {
        val sectionWidth = maxWidth
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LogcatFilterField(state, motion, Modifier.fillMaxWidth(), filterFocus)
                ReportChips(state, motion)
            }
            ReportLogList(state, sectionWidth, motion, toast, Modifier.weight(1f).fillMaxWidth(), followTimeMs, onEntryTime)
            ReportLogcatStatusBar(state, motion, compact = sectionWidth < StackBelow)
        }
    }
}

/** Columns for rows of [shape]; each switch glides on the layout spring with [motion] (see [rowShape]). */
@Composable
private fun rememberReportColumns(shape: RowShape, motion: Boolean): LogcatColumns {
    val glide = motion && !LocalReduceMotion.current
    val ids = layoutFraction(shape.ids, glide)
    val pkgs = layoutFraction(shape.pkg, glide)
    val squeeze = layoutFraction(shape.squeezed, glide)
    val narrow = layoutFraction(!shape.pkg, glide)
    val stack = layoutFraction(shape.stacked, glide)
    return remember(shape.squeezed, ids, pkgs, squeeze, narrow, stack) {
        LogcatColumns(shape.squeezed, ids, squeeze, narrow, stack, pkgs)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ReportLogList(
    state: ReportLogcatState,
    sectionWidth: Dp,
    motion: Boolean,
    toast: (String) -> Unit,
    modifier: Modifier,
    followTimeMs: (() -> Long)? = null,
    onEntryTime: ((Long) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    // A plain value, not a delegate: the list's count, keys and items must all read the same array, while a
    // delegate would re-read the newest one inside the key lambda.
    val shown = state.shown.collectAsState().value
    val settled by state.settled.collectAsState()
    val shape = rowShape(sectionWidth)
    val columns = rememberReportColumns(shape, motion)
    val parsed = state.parsed
    val search = state.search.trim()
    val words = remember(parsed, search) { if (search.isEmpty()) parsed.highlightWords else parsed.highlightWords + search }
    val mine = state.mine
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val actions = remember(state, clipboard, scope, toast) {
        LogcatRowActions(
            filter = { key, value, exclude ->
                val v = if (value.any { it.isWhitespace() || it == '"' || it == '|' }) "\"${value.replace("\"", "")}\"" else value
                state.addTerm("${if (exclude) "-" else ""}$key:$v")
                toast(if (exclude) "Hiding $value" else "Filtering to $value")
            },
            toggle = { state.flipTrace(it.toInt()) },
            copyFrame = { loc ->
                scope.launch {
                    runCatching { clipboard.setClipEntry(ClipEntry(StringSelection(loc))) }
                    toast("Copied $loc")
                }
            },
        )
    }
    val listState = rememberLazyListState()
    val wrap = LocalLogcatWrap.current.wrap
    // While the window is dragged, rows land at their new places in the same frame; a frame after it stops, filter
    // changes glide again. Also off while rows glide to a new shape or wrap, so rows below follow a growing row.
    val dragging = resizing(sectionWidth)
    val placementOff = dragging || flipGliding(shape to wrap)
    val wrapGlide = motion && !LocalReduceMotion.current && !dragging
    val jumpGlide = motion && !LocalReduceMotion.current
    // The shown row at the playhead: the last at or before it (the log is in time order), or none before the first.
    // A derived state: the playhead moves every frame, the followed row only now and then, and only a change of the
    // row recomposes (the rows read it below, the effect keys on it).
    val currentRow = remember(shown, state, followTimeMs) {
        derivedStateOf {
            val at = followTimeMs?.invoke() ?: return@derivedStateOf -1
            var lo = 0
            var hi = shown.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (state.timeOf(shown[mid]) <= at) { found = mid; lo = mid + 1 } else hi = mid - 1
            }
            found
        }
    }
    val current by currentRow
    LaunchedEffect(current) {
        if (current >= 0) {
            val seen = listState.layoutInfo.visibleItemsInfo
            if (seen.none { it.index == current && it.offset >= 0 && it.offset + it.size <= listState.layoutInfo.viewportEndOffset }) {
                if (jumpGlide) listState.animateScrollToItem(current) else listState.scrollToItem(current)
            }
        }
    }
    val onSurface = scheme.onSurface
    val barStyle = LocalScrollbarStyle.current.copy(
        thickness = 10.dp,
        unhoverColor = onSurface.copy(alpha = 0.38f),
        hoverColor = onSurface.copy(alpha = 0.7f),
    )
    Column(modifier.background(scheme.surfaceContainerLowest)) {
        LogcatHeader(columns)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Rows end where the marks strip starts; the scrollbar sits past it at the edge.
            SelectionContainer(Modifier.fillMaxSize().padding(end = MarkStripWidth + barStyle.thickness)) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(shown.size, key = { shown[it] }, contentType = { 0 }) { k ->
                        val i = shown[k]
                        val item = remember(i) { state.row(i) }
                        val crash = item.entry.isCrash
                        val expanded = if (state.traceFlips[i] == true) !crash else crash
                        Box(
                            Modifier.animateItem(
                                fadeInSpec = if (motion) tween(240) else null,
                                placementSpec = if (motion && !placementOff) layoutSpring() else null,
                                fadeOutSpec = if (motion) tween(240) else null,
                            ),
                        ) {
                            val follow = followTimeMs != null
                            val here = follow && k == current
                            val tint by animateColorAsState(
                                if (here) scheme.primaryContainer.copy(alpha = 0.55f) else scheme.primaryContainer.copy(alpha = 0f),
                                if (motion) tween(150) else snap(), label = "followRow",
                            )
                            Box(
                                Modifier.wrapGlide(wrap, wrapGlide)
                                    .then(if (follow) Modifier.semantics { selected = here }.background(tint) else Modifier)
                                    .then(
                                        if (onEntryTime != null) {
                                            Modifier.pointerInput(i) { detectTapGestures { onEntryTime(state.timeOf(i)) } }
                                        } else Modifier,
                                    ),
                            ) {
                                LogcatLineRow(item, columns, words, wrap, expanded, mine, flash = false, motion, actions)
                            }
                        }
                    }
                }
            }
            LogcatMarksStrip(
                shown,
                kindOf = state::markKind,
                motion = jumpGlide,
                onJump = { row -> scope.launch { if (jumpGlide) listState.animateScrollToItem(row) else listState.scrollToItem(row) } },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = barStyle.thickness).width(MarkStripWidth).fillMaxHeight(),
            )
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = barStyle)
            val error by state.error.collectAsState()
            EmptyMessage(error, settled && shown.isEmpty() && (error != null || state.query.isNotBlank() || search.isNotEmpty()), motion)
        }
    }
}

/** "No lines match this filter.", or why the filter failed ([error]), fading in (250 ms). */
@Composable
private fun BoxScope.EmptyMessage(error: String?, visible: Boolean, motion: Boolean) {
    // Kept while it fades out, so the text doesn't change under the fade.
    val held = remember { arrayOf("") }
    if (visible) held[0] = error ?: "No lines match this filter."
    AnimatedVisibility(
        visible,
        Modifier.align(Alignment.Center).padding(20.dp),
        enter = if (motion) fadeIn(tween(250)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(200)) else ExitTransition.None,
    ) {
        Text(
            held[0],
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 19.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private val Chips = listOf("Picked app" to "package:mine", "Warnings and up" to "level:warn", "Crashes" to "is:crash")

/**
 * Picked app, Warnings and up, Crashes (each checked while its term is in the query, and toggling it), then the
 * "mine =" menu, wrapping onto more lines when they don't fit. When the lines break differently each glides to its
 * new place and the height follows, on the layout spring; a resize that keeps the lines lands at once.
 */
@Composable
private fun ReportChips(state: ReportLogcatState, motion: Boolean) {
    val terms = queryTerms(state.query)
    val glide = motion && !LocalReduceMotion.current
    val flips = remember { LayoutFlips() }
    LookaheadScope {
        Layout(
            content = {
                for ((label, term) in Chips) {
                    val on = term in terms
                    Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = glide)) {
                        FilterChip(
                            selected = on,
                            onClick = { state.query = withTerm(state.query, term, !on) },
                            label = { Text(label, maxLines = 1) },
                            motion = motion,
                        )
                    }
                }
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = glide)) { MineMenu(state, motion) }
            },
            modifier = Modifier.fillMaxWidth().glideOnFlip(this, flips, enabled = glide),
            measurePolicy = remember(flips) { ChipFlowPolicy(flips) },
        )
    }
}

/** Rows like `FlowRow`: start-aligned, 6 dp apart, each item centred in its row; notes the breaks for the glide. */
private class ChipFlowPolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = 6.dp.roundToPx()
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val starts = mutableListOf(0)
        var used = 0
        placeables.forEachIndexed { i, p ->
            if (i > starts.last() && used + gap + p.width > maxWidth) {
                starts += i
                used = p.width
            } else {
                used += if (i == starts.last()) p.width else gap + p.width
            }
        }
        noteShape(starts.toList())
        val rows = starts.mapIndexed { r, from -> from until (starts.getOrNull(r + 1) ?: placeables.size) }
        val heights = rows.map { row -> row.maxOf { placeables[it].height } }
        val width = if (constraints.hasBoundedWidth) maxWidth else rows.maxOf { row -> row.sumOf { placeables[it].width } + gap * (row.count() - 1) }
        val height = heights.sum() + gap * (rows.size - 1)
        return layout(width, constraints.constrainHeight(height)) {
            var y = 0
            rows.forEachIndexed { r, row ->
                var x = 0
                row.forEach { i ->
                    val p = placeables[i]
                    p.placeRelative(x, y + Alignment.CenterVertically.align(p.height, heights[r]))
                    x += p.width + gap
                }
                y += heights[r] + gap
            }
        }
    }
}

private val MineShape = RoundedCornerShape(6.dp)

/** "mine = <package> ▾" ("Pick an app ▾" before one is picked), opening a menu of the report's packages. */
@Composable
private fun MineMenu(state: ReportLogcatState, motion: Boolean) {
    val scheme = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val mine = state.mine
    Box {
        Row(
            Modifier.clip(MineShape).clickable(role = Role.Button) { open = true }.padding(horizontal = 6.dp, vertical = 4.dp)
                .semantics { contentDescription = if (mine == null) "Pick an app" else "mine = $mine" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                mine,
                transitionSpec = {
                    // The label's width change rides the layout spring; under reduced motion it lands at once.
                    if (motion) {
                        fadeIn(tween(220, delayMillis = 60)).togetherWith(fadeOut(tween(120)))
                            .using(SizeTransform(clip = false) { _, _ -> layoutSpring() })
                    } else {
                        EnterTransition.None.togetherWith(ExitTransition.None).using(SizeTransform(clip = false) { _, _ -> snap() })
                    }
                },
            ) { pkg ->
                val style = MaterialTheme.typography.bodySmall
                if (pkg == null) {
                    Text("Pick an app", style = style, color = scheme.onSurfaceVariant, maxLines = 1)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(LogcatColors.level(LogLevel.Info).first, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text("mine =", style = style, color = scheme.onSurfaceVariant, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            pkg,
                            Modifier.widthIn(max = 260.dp),
                            style = style.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (p in state.packages) {
                DropdownMenuItem(
                    text = { Text(p, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), maxLines = 1) },
                    onClick = {
                        open = false
                        state.mine = p
                    },
                    leadingIcon = {
                        Box(Modifier.size(18.dp)) { if (p == mine) Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(18.dp)) }
                    },
                )
            }
        }
    }
}

/**
 * The Soft wrap toggle, "X of Y lines" (X tweens to each new count, 300 ms) and the bar of the shown lines by level.
 * When [compact] (a section under 420 dp) the toggle folds into a ⋮ menu at the end, as in the live tab; folds open
 * and close on the layout spring with [motion], else they only fade.
 */
@Composable
private fun ReportLogcatStatusBar(state: ReportLogcatState, motion: Boolean, compact: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val counts by state.levelCounts.collectAsState()
    val shown = counts.values.sum()
    val x by animateIntAsState(shown, if (motion) tween(300) else snap())
    val wrap = LocalLogcatWrap.current
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Gaps are spacers inside the folds, so each fold takes its gap with it.
        Fold(!compact, vertical = false, motion) {
            Row {
                StatusIcon(Icons.AutoMirrored.Filled.WrapText, "Soft wrap", wrap.wrap, motion) { wrap.toggle() }
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(
            buildAnnotatedString {
                val num = SpanStyle(color = scheme.onSurface, fontWeight = FontWeight.Medium)
                withStyle(num) { append("%,d".format(x)) }
                append(" of ")
                withStyle(num) { append("%,d".format(state.total)) }
                append(" lines")
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            LevelMix(counts, shown, motion, Modifier.widthIn(max = 220.dp).fillMaxWidth())
        }
        Fold(compact, vertical = false, motion) {
            Row {
                Spacer(Modifier.width(8.dp))
                ReportStatusMenu(wrap, motion)
            }
        }
    }
}

/** ⋮ with Wrap lines, checked while on; it opens under the button. */
@Composable
private fun ReportStatusMenu(wrap: LogcatWrap, motion: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        StatusIcon(Icons.Filled.MoreVert, "More status options", checked = null, motion) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuToggle("Wrap lines", wrap.wrap) {
                open = false
                wrap.toggle()
            }
        }
    }
}
