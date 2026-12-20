package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.zIndex
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.RawRequest
import com.programmersbox.scrcpyviewer.bugreport.RawTarget
import com.programmersbox.scrcpyviewer.bugreport.Section
import com.programmersbox.scrcpyviewer.bugreport.TextLineIndex
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.highlighted
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.matchBackground
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.openExternally
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatFilterFocus
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import dev.nucleusframework.application.LocalNucleusApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.nio.file.Path
import java.util.Locale
import kotlin.math.abs

/** A raw text window's size, every time it opens. */
val RawTextWindowSize = DpSize(900.dp, 640.dp)

/** The smallest a raw text window can be dragged to. */
val RawTextWindowMinSize = DpSize(360.dp, 360.dp)

/** Under this window width the jump list becomes the toolbar's "Sections" menu and the file name hides. */
private val RawFoldWindow = 520.dp

/** Under this window width the jump list and Find narrow. */
private val RawNarrowWindow = 700.dp

/** A file a raw text window shows: where it is on disk and, for the report's main text, its sections. */
data class RawSource(val path: Path, val sections: List<Section>)

/** A jump list entry: section [title], whose header is line [line] (from 0). */
data class RawSection(val title: String, val line: Int)

/**
 * A request to show line [line] (from 0) with [rowsAbove] lines above it; [onlyIfHidden] leaves the list where it is
 * when the line is already in full view. [flash] highlights it briefly. Each request is new ([id]).
 */
data class RawJump(val line: Int, val rowsAbove: Int, val flash: Boolean, val onlyIfHidden: Boolean, val id: Int)

/**
 * One raw text window's state: [locate]s its file, indexes it ([TextLineIndex], off the UI thread with [progress]),
 * then opens at [start] ([goTo] moves later). Find ([find]) runs off the UI thread a short pause after each change,
 * cancelling the last search. Created and closed with its window: [close] stops the work and closes the index.
 */
@Stable
class RawTextState(
    val fileName: String,
    parentScope: CoroutineScope,
    start: RawTarget = RawTarget.Top,
    private val locate: suspend () -> RawSource,
) : AutoCloseable {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val lock = Any()
    private var closed = false
    private var built: TextLineIndex? = null
    private var pending: RawTarget? = start
    private var jumps = 0

    private val _index = MutableStateFlow<TextLineIndex?>(null)

    /** The file's line index once it is built. */
    val index: StateFlow<TextLineIndex?> = _index.asStateFlow()

    private val _progress = MutableStateFlow(0f)

    /** How far indexing has read, 0 to 1. */
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)

    /** Why the file couldn't be read, or null. */
    val error: StateFlow<String?> = _error.asStateFlow()

    /** The file on disk, once found (for Open in default app). */
    @Volatile
    var path: Path? = null
        private set

    private val _jumpList = MutableStateFlow<List<RawSection>>(emptyList())

    /** The main text's sections, by header line; empty for a file without sections. */
    val jumpList: StateFlow<List<RawSection>> = _jumpList.asStateFlow()

    private val _jump = MutableStateFlow<RawJump?>(null)

    /** The latest place the list was asked to show. */
    val jump: StateFlow<RawJump?> = _jump.asStateFlow()

    /** The first line on screen (from 0), written by the list. */
    @Volatile
    var firstVisible: Int = 0

    private var findText by mutableStateOf("")
    private val findQuery = MutableStateFlow("")

    /** Find's text; each change searches again after a short pause. Case is ignored. */
    var find: String
        get() = findText
        set(value) {
            findText = value
            if (value != findQuery.value) {
                _finding.value = value.isNotEmpty()
                findQuery.value = value
            }
        }

    private val _matches = MutableStateFlow(IntArray(0))

    /** Lines (from 0) holding [matchedQuery]. */
    val matches: StateFlow<IntArray> = _matches.asStateFlow()

    private val _matchedQuery = MutableStateFlow("")

    /** The text [matches] were found for (highlighted in the lines). */
    val matchedQuery: StateFlow<String> = _matchedQuery.asStateFlow()

    private val _current = MutableStateFlow(-1)

    /** The match Find is on, as an index into [matches]; -1 for none. */
    val current: StateFlow<Int> = _current.asStateFlow()

    private val _finding = MutableStateFlow(false)

    /** True from a change of [find] until its search has finished. */
    val finding: StateFlow<Boolean> = _finding.asStateFlow()

    private val _findProgress = MutableStateFlow(0f)

    /** How far the running search has read, 0 to 1. */
    val findProgress: StateFlow<Float> = _findProgress.asStateFlow()

    internal val findFocus = LogcatFilterFocus()

    /** Whether Find has keyboard focus. */
    val findFocused: Boolean get() = findFocus.focused

    init {
        scope.launch { load() }
        scope.launch { searchOnChange() }
    }

    private suspend fun load() {
        try {
            val source = withContext(Dispatchers.IO) { locate() }
            path = source.path
            // Cancellable while it reads; the index opens no file until a line is read, so a cut-short build leaks
            // nothing. Handed over without cancellation: a close() meanwhile closes it here.
            val index = TextLineIndex.build(source.path) { _progress.value = it }
            val kept = withContext(NonCancellable) { keep(index) } ?: return
            _jumpList.value = jumpEntries(source.sections, kept)
            val target = synchronized(lock) {
                _index.value = kept
                pending.also { pending = null }
            }
            if (target != null) jumpTo(target, kept)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = "Couldn't read $fileName: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun keep(index: TextLineIndex): TextLineIndex? {
        val kept = synchronized(lock) { if (closed) false else true.also { built = index } }
        if (!kept) index.close()
        return index.takeIf { kept }
    }

    @OptIn(FlowPreview::class)
    private suspend fun searchOnChange() {
        val index = _index.filterNotNull().first()
        findQuery.debounce { if (it.isEmpty()) 0L else FIND_DEBOUNCE_MILLIS }.collectLatest { q ->
            if (q.isEmpty()) {
                _matches.value = IntArray(0)
                _matchedQuery.value = ""
                _current.value = -1
                _finding.value = false
                return@collectLatest
            }
            _finding.value = true
            _findProgress.value = 0f
            val found = try {
                index.find(q) { _findProgress.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                IntArray(0)
            }
            // From where the reader is: the first match on or after the top line, else the first one.
            val at = found.indexOfFirst { it >= firstVisible }.let { if (it < 0 && found.isNotEmpty()) 0 else it }
            _matches.value = found
            _matchedQuery.value = q
            _current.value = at
            _finding.value = false
            if (at >= 0) request(found[at], rowsAbove = FIND_ROWS_ABOVE, flash = true, onlyIfHidden = true)
        }
    }

    /** Shows [target]: the top, or a line highlighted briefly near the top. Before the index is built, once it is. */
    fun goTo(target: RawTarget) {
        val index = synchronized(lock) {
            _index.value ?: run {
                pending = target
                return
            }
        }
        jumpTo(target, index)
    }

    private fun jumpTo(target: RawTarget, index: TextLineIndex) = when (target) {
        RawTarget.Top -> request(0, rowsAbove = 0, flash = false, onlyIfHidden = false)
        is RawTarget.Byte -> request(index.lineAt(target.offset), rowsAbove = 1, flash = true, onlyIfHidden = false)
        is RawTarget.Line -> request((target.n - 1).coerceIn(0, index.lineCount - 1), rowsAbove = 1, flash = true, onlyIfHidden = false)
    }

    /** Opens [section] on its header line, at the top. */
    fun goToSection(section: RawSection) = request(section.line, rowsAbove = 0, flash = false, onlyIfHidden = false)

    private fun request(line: Int, rowsAbove: Int, flash: Boolean, onlyIfHidden: Boolean) {
        _jump.value = RawJump(line, rowsAbove, flash, onlyIfHidden, synchronized(lock) { ++jumps })
    }

    /** The next match (after the last, the first), scrolled into view. */
    fun next() = step(1)

    /** The previous match (before the first, the last), scrolled into view. */
    fun previous() = step(-1)

    private fun step(by: Int) {
        val found = _matches.value
        if (found.isEmpty()) return
        val now = _current.value
        val next = if (now < 0) (if (by > 0) 0 else found.size - 1) else Math.floorMod(now + by, found.size)
        _current.value = next
        request(found[next], rowsAbove = FIND_ROWS_ABOVE, flash = true, onlyIfHidden = true)
    }

    /** The jump list entry holding [line]: the last one starting on or before it. */
    fun sectionAt(line: Int): RawSection? {
        val entries = _jumpList.value
        var lo = 0
        var hi = entries.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (entries[mid].line <= line) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return entries.getOrNull(found)
    }

    /** The section holding the first line on screen. */
    fun currentSection(): RawSection? = sectionAt(firstVisible)

    /** Whether [close] has run. */
    internal val isClosed: Boolean get() = synchronized(lock) { closed }

    /** Stops indexing and searching and closes the index; one still building closes as soon as it is built. */
    override fun close() {
        val index = synchronized(lock) {
            closed = true
            built
        }
        scope.cancel()
        index?.close()
    }

    private companion object {
        const val FIND_DEBOUNCE_MILLIS = 150L

        /** A match scrolled into view gets this many lines above it. */
        const val FIND_ROWS_ABOVE = 3

        /** Each section's header line, after "dumpstate header" for the lines above the first. */
        fun jumpEntries(sections: List<Section>, index: TextLineIndex): List<RawSection> {
            if (sections.isEmpty()) return emptyList()
            // A section starts after its header line: the byte before is the header's own line break.
            val entries = sections.map { RawSection(it.title, index.lineAt(it.start - 1)) }.sortedBy { it.line }
            return if (entries.first().line > 0) listOf(RawSection("dumpstate header", 0)) + entries else entries
        }
    }
}

/**
 * The raw text window's keys, seen before its focused content: ⌘F / Ctrl+F focuses Find; ⌘G / Ctrl+G and ⇧⌘G /
 * Ctrl+Shift+G step to the next and previous match anywhere, Enter and ⇧Enter while Find has focus; Esc clears Find.
 * True when the key was the window's.
 */
fun rawTextKey(event: KeyEvent, state: RawTextState, isMac: Boolean = Os.isMac): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val ctrl = event.isCtrlPressed
    val meta = event.isMetaPressed
    val shift = event.isShiftPressed
    val cmd = (if (isMac) meta && !ctrl else ctrl && !meta) && !event.isAltPressed
    val plain = !ctrl && !meta && !event.isAltPressed
    when {
        cmd && !shift && event.key == Key.F -> state.findFocus.focusAndSelectAll()
        cmd && event.key == Key.G -> if (shift) state.previous() else state.next()
        plain && (event.key == Key.Enter || event.key == Key.NumPadEnter) && state.findFocused ->
            if (shift) state.previous() else state.next()
        plain && !shift && event.key == Key.Escape && state.find.isNotEmpty() -> state.find = ""
        else -> return false
    }
    return true
}

/**
 * Zip entry [request] of a report in its own window, "<file name> · [deviceName]", 900 × 640 and at least 360 × 360.
 * It reads the report's extracted main text, or copies another entry out to the report's `extracted` folder first,
 * then shows it through a line index (see [RawTextContent]). It fades in and out; the title bar has the pin for always
 * on top; asked to open again ([BugReportWindows.rawFocusRequests]) it comes forward, flashes and moves to the new
 * spot. Its keys are [rawTextKey].
 */
@Composable
fun RawTextWindow(
    request: RawRequest,
    deviceName: String,
    theme: AppTheme,
    windows: BugReportWindows = koinInject(),
    onClose: () -> Unit,
) {
    val motion = remember { !systemReducesMotion() }
    val scope = rememberCoroutineScope()
    val fileName = request.entry.substringAfterLast('/')
    val state = remember(request.zip, request.entry) {
        RawTextState(fileName, scope, request.target) {
            // The report window has opened the report before anything asks for its raw text.
            val report = windows.loaded.mapNotNull { it[request.zip] }.first()
            if (request.entry == report.mainName) {
                RawSource(report.mainPath, report.sections)
            } else {
                RawSource(BugReportFile.extractOnce(request.zip, request.entry, report.mainPath.parent.resolve("extracted")), emptyList())
            }
        }
    }
    DisposableEffect(state) { onDispose { state.close() } }
    val title = "$fileName · $deviceName"
    val windowState = rememberWindowState(size = RawTextWindowSize)
    var shown by remember { mutableStateOf(!motion) }
    var closing by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val close by rememberUpdatedState(onClose)
    fun toast(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }
    val openReport = rememberOpenReportPicker(windows, onError = ::toast)
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = { if (motion) closing = true else close() },
        title = title,
        theme = theme,
        state = windowState,
        visible = shown,
        alwaysOnTop = pinned,
        minSize = RawTextWindowMinSize,
        reduceMotion = !motion,
        // ⌘⇧O opens another report from here too.
        onPreviewKeyEvent = { event ->
            if (isOpenReportKey(event)) {
                if (event.type == KeyEventType.KeyDown) openReport()
                true
            } else {
                rawTextKey(event, state)
            }
        },
        titleBar = {
            ReportTitleBar(title, pinned, motion) {
                pinned = !pinned
                toast(if (pinned) "Raw text window stays on top" else "Raw text window no longer stays on top")
            }
        },
    ) {
        val window = nucleusWindow
        LaunchedEffect(window) {
            if (shown) return@LaunchedEffect
            setWindowAlpha(window, 0f)
            shown = true
            withFrameNanos { }
            fadeWindow(window, from = 0f, to = 1f)
        }
        LaunchedEffect(window, closing) {
            if (!closing) return@LaunchedEffect
            fadeWindow(window, from = 1f, to = 0f)
            close()
        }
        val flash = remember { Animatable(0f) }
        LaunchedEffect(windows, request.zip, request.entry) {
            windows.rawFocusRequests.collect { r ->
                if (r.zip != request.zip || r.entry != request.entry) return@collect
                bringToFront(window)
                state.goTo(r.target)
                repeat(if (motion) 2 else 1) {
                    flash.animateTo(1f, tween(if (motion) 175 else 120))
                    flash.animateTo(0f, tween(if (motion) 175 else 120))
                }
            }
        }
        CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
            Box(Modifier.fillMaxSize()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    RawTextContent(state, onOpenExternally = {
                        val file = state.path
                        scope.launch {
                            val opened = file != null && withContext(Dispatchers.IO) { openExternally(file.toString()) }
                            if (!opened) toast("Couldn't open $fileName")
                        }
                    })
                }
                FlashOutline(flash.value)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
    }
}

/**
 * What a raw text window shows, laid out for its own width: the toolbar (file name, Find with its count, the first
 * line's number, Open in default app → [onOpenExternally]), then the jump list (main text only) beside the lines.
 * Under 520 dp the jump list becomes a "Sections" menu in the toolbar and the file name hides; under 700 the jump
 * list and Find narrow. Those switches glide on the layout spring; a window drag is followed in the same frame.
 */
@Composable
fun RawTextContent(state: RawTextState, onOpenExternally: () -> Unit, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val index by state.index.collectAsState()
    val error by state.error.collectAsState()
    val jumpList by state.jumpList.collectAsState()
    val listState = rememberLazyListState()
    val firstVisible by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    LaunchedEffect(listState) { snapshotFlow { listState.firstVisibleItemIndex }.collect { state.firstVisible = it } }
    val current = remember(jumpList, firstVisible) { state.sectionAt(firstVisible)?.let(jumpList::indexOf) ?: -1 }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        val folded = width < RawFoldWindow
        Column(Modifier.fillMaxSize()) {
            RawToolbar(
                state, width, line = if (index != null) firstVisible + 1 else null,
                sections = jumpList, current = current, onOpenExternally = onOpenExternally,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (jumpList.isNotEmpty()) {
                    val target = when {
                        folded -> 0.dp
                        width < RawNarrowWindow -> JumpListNarrowWidth
                        else -> JumpListWidth
                    }
                    val listWidth by layoutDp(target, glide = !reduceMotion)
                    if (listWidth > 0.dp) {
                        // Laid out at its narrow width at least and cut off while it closes, so its rows never squeeze.
                        Box(Modifier.width(listWidth.coerceAtLeast(0.dp)).fillMaxHeight().clipToBounds()) {
                            JumpList(
                                jumpList, current, state::goToSection,
                                Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                                    .width(listWidth.coerceAtLeast(JumpListNarrowWidth)),
                            )
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val shownIndex = index
                    when {
                        error != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(error.orEmpty(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        shownIndex == null -> Indexing(state)
                        else -> RawLines(state, shownIndex, listState)
                    }
                }
            }
        }
    }
}

private val JumpListWidth = 200.dp
private val JumpListNarrowWidth = 150.dp
private val JumpRowHeight = 28.dp
private val LineHeight = 18.dp

/** "Reading <file>…" with a bar that moves smoothly with indexing progress. */
@Composable
private fun Indexing(state: RawTextState) {
    val progress by state.progress.collectAsState()
    val shown by animateFloatAsState(progress, tween(200), label = "rawIndexProgress")
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Reading ${state.fileName}…", color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        LinearProgressIndicator(progress = { shown }, modifier = Modifier.width(200.dp))
    }
}

/**
 * The toolbar for a [width] window. From 520 dp: the file name, Find, previous and next, "Line N" ([line], the first
 * line on screen) and Open in default app. Under it: Find across the row, "Sections" (a menu of [sections], when the
 * file has them) and Open in default app. Find's width follows the window in the same frame and glides between
 * the two forms on the layout spring.
 */
@Composable
private fun RawToolbar(
    state: RawTextState,
    width: Dp,
    line: Int?,
    sections: List<RawSection>,
    current: Int,
    onOpenExternally: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val folded = width < RawFoldWindow
    val fade = tween<Float>(150)
    val gap = 6.dp
    val fold by layoutFraction(folded, glide = !reduceMotion)
    val wideFind by layoutDp(if (width < RawNarrowWindow) 180.dp else 240.dp, glide = !reduceMotion)
    // Folded, Find takes what the buttons leave.
    val foldedFind = width - ToolbarPadding * 2 - (ToolbarIconSize + gap) * (if (sections.isNotEmpty()) 2 else 1)
    val findWidth = lerp(wideFind, foldedFind, fold).coerceAtLeast(0.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ToolbarPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val nameAlpha by animateFloatAsState(if (folded) 0f else 1f, fade, label = "rawFileName")
        Box(Modifier.weight(1f).padding(end = gap)) {
            if (nameAlpha > 0f) {
                Text(
                    state.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { alpha = nameAlpha },
                )
            }
        }
        FindField(state, Modifier.width(findWidth))
        FoldingSlot(!folded, reduceMotion) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToolbarIcon(Icons.Filled.KeyboardArrowUp, "Previous match", Modifier.padding(start = 2.dp), small = true) { state.previous() }
                ToolbarIcon(Icons.Filled.KeyboardArrowDown, "Next match", small = true) { state.next() }
                if (line != null) {
                    Text(
                        String.format(Locale.US, "Line %,d", line),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
        if (sections.isNotEmpty()) {
            FoldingSlot(folded, reduceMotion) {
                SectionsMenu(sections, current, state::goToSection, Modifier.padding(start = gap))
            }
        }
        ToolbarIcon(Icons.AutoMirrored.Outlined.OpenInNew, "Open in default app", Modifier.padding(start = gap), onClick = onOpenExternally)
    }
}

/**
 * Toolbar items shown on one side of the 520 dp fold: they grow in and shrink out on the layout spring with Find's
 * width. Under reduced motion Find's width snaps, so they come and go in the same frame too (not even an exit
 * transition's one held frame): anything still holding space would push Open in default app out of the window.
 */
@Composable
private fun FoldingSlot(visible: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    if (reduceMotion) {
        if (visible) content()
        return
    }
    val fade = tween<Float>(150)
    AnimatedVisibility(
        visible,
        enter = fadeIn(fade) + expandHorizontally(layoutSpring()),
        exit = fadeOut(fade) + shrinkHorizontally(layoutSpring()),
    ) { content() }
}

private val ToolbarPadding = 10.dp
private val ToolbarIconSize = 32.dp

/**
 * Find: a pill field with the match count ("2 of 14", "No matches") or a progress ring while it searches, and a clear
 * button. ⌘F focuses it and selects its text ([rawTextKey]).
 */
@Composable
private fun FindField(state: RawTextState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val focus = state.findFocus
    var value by remember { mutableStateOf(TextFieldValue(state.find)) }
    if (value.text != state.find) value = TextFieldValue(state.find, TextRange(state.find.length))
    val selectAll = focus.selectAllRequests
    LaunchedEffect(selectAll) {
        if (selectAll == 0) return@LaunchedEffect
        value = TextFieldValue(state.find, TextRange(0, state.find.length))
        runCatching { focus.requester.requestFocus() }
    }
    val matches by state.matches.collectAsState()
    val current by state.current.collectAsState()
    val finding by state.finding.collectAsState()
    val matched by state.matchedQuery.collectAsState()
    val progress by state.findProgress.collectAsState()
    val shownProgress by animateFloatAsState(progress, tween(150), label = "rawFindProgress")
    BasicTextField(
        value = value,
        onValueChange = {
            value = it
            state.find = it.text
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions.Default,
        modifier = modifier.height(32.dp).focusRequester(focus.requester)
            .onFocusChanged { focus.focused = it.isFocused }
            .semantics { contentDescription = "Find" },
        decorationBox = { inner ->
            Row(
                Modifier.background(scheme.surfaceContainerHigh, styledCorner(999.dp)).padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) {
                        Text("Find", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                    }
                    inner()
                }
                if (value.text.isNotEmpty()) {
                    if (finding) {
                        CircularProgressIndicator(progress = { shownProgress }, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else if (matched == state.find) {
                        Text(
                            if (matches.isEmpty()) "No matches" else String.format(Locale.US, "%,d of %,d", current + 1, matches.size),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = if (matches.isEmpty()) scheme.error else scheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                    IconButton(onClick = { state.find = "" }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear Find", modifier = Modifier.size(16.dp))
                    }
                } else {
                    Spacer(Modifier.width(4.dp))
                }
            }
        },
    )
}

/** "Sections": the jump list as a menu, the [current] section checked. */
@Composable
private fun SectionsMenu(sections: List<RawSection>, current: Int, onPick: (RawSection) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        ToolbarIcon(Icons.AutoMirrored.Filled.List, "Sections") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            sections.forEachIndexed { i, s ->
                DropdownMenuItem(
                    text = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        open = false
                        onPick(s)
                    },
                    trailingIcon = if (i == current) ({ Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
                )
            }
        }
    }
}

/**
 * The jump list: every section by header line, the [current] one (holding the first line on screen) highlighted. In
 * the Material style the highlight slides between rows on the layout spring (snaps under reduced motion); other
 * styles keep their own selected-row look. The current row is kept in view.
 */
@Composable
private fun JumpList(entries: List<RawSection>, current: Int, onPick: (RawSection) -> Unit, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val material = materialRows
    val shape = styledCorner(8.dp)
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val rowPx = with(density) { JumpRowHeight.toPx() }
    val padPx = with(density) { JumpListPadding.toPx() }
    val at = remember { Animatable(current.toFloat()) }
    LaunchedEffect(current, reduceMotion) {
        if (current < 0) return@LaunchedEffect
        if (reduceMotion || at.value < 0f) at.snapTo(current.toFloat()) else at.animateTo(current.toFloat(), layoutSpring())
    }
    LaunchedEffect(current) {
        if (current < 0) return@LaunchedEffect
        val info = listState.layoutInfo
        val inView = info.visibleItemsInfo.any {
            it.index == current && it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset
        }
        if (!inView) listState.scrollToItem((current - 2).coerceAtLeast(0))
    }
    val highlight = scheme.secondaryContainer
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxHeight().background(scheme.surfaceContainerLow).clipToBounds()
            .then(
                if (material && current >= 0) {
                    Modifier.drawBehind {
                        val scrolled = listState.firstVisibleItemIndex * rowPx + listState.firstVisibleItemScrollOffset
                        val inset = padPx
                        val outline = shape.createOutline(Size(size.width - inset * 2, rowPx), layoutDirection, this)
                        translate(inset, padPx + at.value * rowPx - scrolled) { drawOutline(outline, highlight) }
                    }
                } else {
                    Modifier
                },
            ),
        contentPadding = PaddingValues(JumpListPadding),
    ) {
        itemsIndexed(entries) { i, entry ->
            val selected = i == current
            val tint by animateColorAsState(if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant, tween(150), label = "rawJumpColor")
            Box(
                Modifier.fillMaxWidth().height(JumpRowHeight)
                    .then(if (material) Modifier.clip(shape) else Modifier.listRow(selected, shape))
                    .clickable { onPick(entry) }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    entry.title, style = MaterialTheme.typography.labelMedium, color = tint,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val JumpListPadding = 6.dp

/**
 * The file's lines: line numbers (tabular, right-aligned, as wide as the largest number needs, staying put while the
 * text scrolls sideways) and monospace text without wrapping. Each row reads its line from disk as it shows. A jump
 * ([RawTextState.jump]) scrolls with the layout spring when it is near (at once when far or under reduced motion),
 * and its line's highlight fades over 1.2 s. Find's matches are highlighted, the current match's line tinted.
 */
@Composable
private fun RawLines(state: RawTextState, index: TextLineIndex, listState: LazyListState) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val charPx = remember(style, measurer) { measurer.measure("0", style).size.width }
    val digits = index.lineCount.toString().length
    val gutter = with(density) { (charPx * digits).toDp() } + GutterStart + GutterEnd
    val textWidth = with(density) { (charPx * minOf(index.maxLineBytes, TextLineIndex.MAX_LINE_BYTES + 2)).toDp() } + TextEnd
    val rowPx = with(density) { LineHeight.toPx() }
    val matches by state.matches.collectAsState()
    val matched by state.matchedQuery.collectAsState()
    val current by state.current.collectAsState()
    val jump by state.jump.collectAsState()
    val currentLine = matches.getOrNull(current) ?: -1
    var flashLine by remember { mutableIntStateOf(-1) }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        val info = listState.layoutInfo
        val inView = info.visibleItemsInfo.any {
            it.index == j.line && it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset
        }
        if (!(j.onlyIfHidden && inView)) {
            val target = (j.line - j.rowsAbove).coerceAtLeast(0)
            val rows = target - listState.firstVisibleItemIndex
            if (!reduceMotion && info.visibleItemsInfo.isNotEmpty() && abs(rows) <= SpringScrollRows) {
                listState.animateScrollBy(rows * rowPx - listState.firstVisibleItemScrollOffset, layoutSpring())
            } else {
                listState.scrollToItem(target)
            }
        }
        if (j.flash) {
            flashLine = j.line
            flash.snapTo(1f)
            flash.animateTo(0f, tween(FlashMillis))
        }
    }
    val hScroll = rememberScrollState()
    val gutterColor = scheme.surfaceContainerLow
    val flashColor = scheme.primaryContainer
    val currentColor = scheme.tertiaryContainer.copy(alpha = 0.45f)
    val match = matchBackground()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val contentWidth = maxOf(maxWidth, gutter + textWidth)
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(state = listState, modifier = Modifier.width(contentWidth).fillMaxHeight()) {
                items(index.lineCount) { n ->
                    val text = remember(index, n) { runCatching { index.line(n) }.getOrDefault("") }
                    val header = remember(text) { isHeaderLine(text) }
                    Row(
                        Modifier.fillMaxWidth().height(LineHeight)
                            .then(if (n == currentLine) Modifier.background(currentColor) else Modifier)
                            .drawBehind { if (n == flashLine && flash.value > 0f) drawRect(flashColor.copy(alpha = flash.value)) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Drawn above the text, and held at the left edge while the text scrolls sideways.
                        Text(
                            (n + 1).toString(),
                            Modifier.zIndex(1f).offset { IntOffset(hScroll.value, 0) }.width(gutter).fillMaxHeight()
                                .background(gutterColor).padding(start = GutterStart, end = GutterEnd),
                            style = style, color = scheme.outline, textAlign = TextAlign.End, maxLines = 1,
                        )
                        Text(
                            highlighted(text, if (matched.isNotEmpty()) matched else "", match),
                            Modifier.padding(start = 10.dp),
                            style = style,
                            color = if (header) scheme.primary else scheme.onSurface,
                            fontWeight = if (header) FontWeight.Medium else null,
                            maxLines = 1, softWrap = false,
                        )
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        HorizontalScrollbar(rememberScrollbarAdapter(hScroll), Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = gutter))
    }
}

private val GutterStart = 8.dp
private val GutterEnd = 10.dp
private val TextEnd = 24.dp

/** A jump within this many rows scrolls with the spring; a farther one lands at once. */
private const val SpringScrollRows = 300

/** How long a jumped-to line's highlight takes to fade. */
private const val FlashMillis = 1200

/** A dumpstate section header (`------ TITLE (cmd) ------`) or a `DUMP OF SERVICE name:` line. */
private fun isHeaderLine(line: String): Boolean =
    (line.startsWith("------ ") && line.endsWith(" ------")) || line.startsWith("DUMP OF SERVICE ")

/** A 32 dp icon button (28 when [small]) named by its tooltip and description. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolbarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier, small: Boolean = false, onClick: () -> Unit) {
    TooltipArea(tooltip = { LabelTooltip(label) }, modifier = modifier) {
        IconButton(onClick = onClick, modifier = Modifier.size(if (small) 28.dp else ToolbarIconSize)) {
            Icon(icon, contentDescription = label, tint = LocalContentColor.current, modifier = Modifier.size(20.dp))
        }
    }
}
