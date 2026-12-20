package com.programmersbox.scrcpyviewer.ui.mirror.files

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.mimeFor
import com.programmersbox.scrcpyviewer.ui.common.rememberShareAnchor
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.findRootCoordinates
import com.programmersbox.scrcpyviewer.files.DragCache
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.ui.mirror.LocalMirrorWindowHandle
import com.programmersbox.scrcpyviewer.ui.mirror.readDragData
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import java.awt.datatransfer.StringSelection
import java.nio.file.Path
import java.nio.file.Paths
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.crumbs
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.math.roundToInt
import java.util.Locale

/** Test tag of the breadcrumb bar. */
const val CRUMBS_TAG = "files-crumbs"

/** Opening a folder: the old list leaves this far toward the back side, the new one enters from the forward side. */
internal val NAV_SHIFT = 32.dp
internal const val NAV_OUT_MILLIS = 150
internal const val NAV_IN_DELAY_MILLIS = 50

/** The first rows of a folder rise into place one after another. */
internal const val STAGGER_ROWS = 14
internal const val STAGGER_STEP_MILLIS = 16

internal val CRUMB_SHIFT = 10.dp
internal const val SPIN_MILLIS = 500

/** The list while the session is down. */
internal const val DISCONNECTED_ALPHA = 0.38f

/**
 * The Files tab: toolbar (Back, Up, breadcrumbs, Refresh, New folder, Push files here, ⋮), the filter field and free
 * space, the column header, and the open folder's rows or its state, with the selection bar, menus, dialogs and the
 * snackbar over them. Dates format in [zone] and [locale]; [motion] false (the OS asks for less motion) drops every
 * animation here. [onPushFiles] opens the push picker for the open folder, [onPullTo] the folder picker for a pull of
 * the given names; "Pull to Downloads" pulls into [downloads].
 *
 * Esc goes to the innermost thing that can use it: an open menu, the dialog, the rename field, the filter, the
 * selection. Only an Esc none of them used goes on to the sheet.
 *
 * Files dragged in from the computer push into the folder row, breadcrumb or open folder under the pointer; selected
 * rows dragged onto a folder row or breadcrumb move there (see [FilesDropState]); dragged out past the tab, they are
 * pulled and handed to the computer's own drag (see [DragOutController]).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FilesTab(
    browser: FilesBrowser,
    modifier: Modifier = Modifier,
    onPushFiles: () -> Unit = {},
    onPullTo: (List<String>) -> Unit = {},
    downloads: Path = Paths.get(System.getProperty("user.home"), "Downloads"),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    motion: Boolean = !LocalReduceMotion.current,
    isMac: Boolean = Os.isMac,
    isLinux: Boolean = Os.isLinux,
) = FilesTab(browser, modifier, onPushFiles, onPullTo, downloads, zone, locale, motion, isMac, ::readDragData, isLinux = isLinux)

/**
 * The macOS file-promise drag for this window (the drop target asks for the files after the drop), or null elsewhere:
 * then rows dragged out are pulled before the OS drag starts.
 */
@Composable
private fun rememberPromiseDragStarter(isMac: Boolean): PromiseDragStarter? {
    val handle = LocalMirrorWindowHandle.current
    return remember(isMac, handle) { if (isMac && handle != null) MacFilePromiseDragStarter { handle.nsWindow } else null }
}

/**
 * The Windows virtual-file drag for this window (Explorer reads each file from the device after the drop), or null
 * elsewhere.
 */
@Composable
private fun rememberVirtualDragStarter(): VirtualDragStarter? {
    val handle = LocalMirrorWindowHandle.current
    return remember(handle) { if (Os.isWindows && handle != null) WindowsVirtualFileDragStarter { handle.hwnd } else null }
}

/**
 * [FilesTab] reading a computer drag's data through [dragData], handing drags out of the window to [dragOutStarter]
 * through the drag folders of [dragCache] (tests).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun FilesTab(
    browser: FilesBrowser,
    modifier: Modifier = Modifier,
    onPushFiles: () -> Unit = {},
    onPullTo: (List<String>) -> Unit = {},
    downloads: Path = Paths.get(System.getProperty("user.home"), "Downloads"),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    motion: Boolean = !LocalReduceMotion.current,
    isMac: Boolean = Os.isMac,
    dragData: (DragAndDropEvent) -> DragData?,
    dragOutStarter: OutboundDragStarter = remember { ComposeDragOutStarter() },
    dragCache: DragCache = remember { DragCache() },
    promiseStarter: PromiseDragStarter? = rememberPromiseDragStarter(isMac),
    virtualStarter: VirtualDragStarter? = rememberVirtualDragStarter(),
    isLinux: Boolean = Os.isLinux,
) {
    var menu by remember { mutableStateOf<FilesMenu?>(null) }
    val drop = remember(browser) { FilesDropState(browser) }
    val dragScope = rememberCoroutineScope()
    val dragOut = remember(browser, dragOutStarter, dragCache, promiseStarter, virtualStarter) {
        DragOutController(
            browser.serial, dragCache,
            pull = { names, dir ->
                val from = drop.movingFrom ?: browser.path
                browser.pullForDrag(from, drop.movingEntries.filter { it.name in names }, dir)
            },
            cancelJob = browser::cancelTransfer,
            dismissJob = browser::dismissTransfer,
            starter = dragOutStarter,
            scope = dragScope,
            // Deletes outlive the tab: switching tabs or closing the sheet must not keep a drag folder forever.
            cleanupScope = browser.backgroundScope,
            currentJobs = browser.queueJobsNow,
            // While the OS drag runs, letting go over this window (mirror or tab) pushes nothing back.
            onOsDrag = browser::setDraggingOut,
            promises = promiseStarter,
            promisedEntries = { names ->
                // Read now: the move is gone by the time the drop target asks for the files.
                val from = drop.movingFrom ?: browser.path
                drop.movingEntries.filter { it.name in names }.map { entry ->
                    PromisedEntry(entry.name, entry.isDir, entry.size.takeUnless { entry.isDir }) { target -> browser.pullPromised(from, entry, target) }
                }
            },
            jobUpdates = browser.queueJobUpdates,
            virtual = virtualStarter,
            virtualDrag = { names ->
                // Read now, before the listing suspends.
                val from = drop.movingFrom ?: browser.path
                val rows = drop.movingEntries.filter { it.name in names }
                browser.virtualDrags?.build(from, rows)
            },
        ).also { it.onFinished = drop::cancelMove }
    }
    LaunchedEffect(dragOut) { snapshotFlow { browser.transferJobs }.collect(dragOut::onJobs) }
    // The tab going away mid-pull: the pulls stop (the window's close deletes the folder).
    DisposableEffect(dragOut) { onDispose { dragOut.cancel() } }
    // The device went away: a drag out of the window ends with it (nothing more can be pulled).
    LaunchedEffect(dragOut, browser.connected) {
        if (!browser.connected && dragOut.active) {
            logDragOut("cancel: device disconnected, phase=${dragOut.phase}")
            dragOut.cancel()
            drop.cancelMove()
        }
    }
    val currentDragData by rememberUpdatedState(dragData)
    val pushTarget = remember(browser, drop) { FilesPushDropTarget(browser, drop) { currentDragData } }
    // Holding a drag over a folder row: the line fills its bottom edge, then the folder opens and the drag goes on.
    val springDir = drop.hover?.takeIf { it.row != null }?.target?.dir
    LaunchedEffect(springDir) {
        drop.spring.snapTo(0f)
        if (springDir == null) return@LaunchedEffect
        drop.spring.animateTo(1f, tween(SPRING_OPEN_MILLIS, easing = LinearEasing))
        browser.open(springDir)
        drop.sprung()
    }
    val listFocus = remember { FocusRequester() }
    var filterFocused by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    // Bumped by ⌘F while search is open: the field takes focus again.
    val searchFocusAgain = remember { mutableStateOf(0) }
    var listFocused by remember { mutableStateOf(false) }
    val search = browser.search
    // The transfers tray's height in px: the snackbar sits above it.
    var trayHeight by remember { mutableStateOf(0) }
    // The tab's own coordinates and the last pointer position in them, for menus opened at the pointer. Plain holders.
    val tabCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pointer = remember { arrayOf(Offset.Zero) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val currentPullTo by rememberUpdatedState(onPullTo)
    val currentPushFiles by rememberUpdatedState(onPushFiles)
    val actions = remember(browser, clipboard, downloads) {
        MenuActions(
            pullToDownloads = { names -> browser.pull(names, downloads) },
            pullTo = { names -> currentPullTo(names) },
            pushFiles = { currentPushFiles() },
            copy = { text -> scope.launch { runCatching { clipboard.setClipEntry(ClipEntry(StringSelection(text))) } } },
            pullHitsToDownloads = { hits -> browser.pullHits(hits, downloads) },
        )
    }
    val shareLauncher = rememberShareLauncher(onFailed = browser::showMessage)
    val shareAnchor = rememberShareAnchor()
    // Leaving the tab ends a share wait: there is no sheet to open from a dead scope.
    DisposableEffect(browser) { onDispose { browser.cancelShareWait() } }
    fun openSearch() {
        menu = null
        browser.clearSelection()
        // Already open: the field takes focus again (its own effect runs only when it appears).
        if (search.active) searchFocusAgain.value++ else search.open()
    }
    fun closeSearch() {
        search.close()
        runCatching { listFocus.requestFocus() }
    }
    fun revealCurrent() {
        (search.current ?: search.shown.firstOrNull())?.let(browser::reveal)
    }
    // A menu opened for a selection that has since changed, another folder, or a dropped session closes.
    val selected = browser.selection.names
    LaunchedEffect(selected, browser.connected) {
        val m = menu
        if (!browser.connected || (m is FilesMenu.Item && m.names != selected)) menu = null
    }
    LaunchedEffect(browser.path) { menu = null }
    // When a menu, dialog or rename ends, keys go back to the list (unless the filter has them).
    val modal = menu != null || browser.dialog != null || browser.renaming != null
    val wasModal = remember { BooleanArray(1) }
    LaunchedEffect(modal) {
        if (!modal && wasModal[0] && !filterFocused) runCatching { listFocus.requestFocus() }
        wasModal[0] = modal
    }
    fun escape(): Boolean {
        when {
            menu != null -> menu = null
            browser.dialog != null -> browser.dismissDialog()
            browser.renaming != null -> browser.cancelRename()
            search.active -> closeSearch()
            browser.filter.isNotEmpty() -> browser.setFilter("")
            browser.selection.names.isNotEmpty() -> browser.clearSelection()
            else -> return false
        }
        return true
    }
    fun toTab(window: Offset): Offset = tabCoords[0]?.windowToLocal(window) ?: window
    // The tab's own width sets what folds and what moves to a second line (see [filesLayout]).
    BoxWithConstraints(
        modifier.fillMaxSize()
            .onGloballyPositioned { tabCoords[0] = it }
            .dragAndDropTarget(shouldStartDragAndDrop = pushTarget::accepts, target = pushTarget)
            .dragOutSource(dragOutStarter)
            .filesMoveGesture(
                browser, drop, dragOut,
                tabBounds = { tabCoords[0]?.takeIf { it.isAttached }?.boundsInRoot() },
                inWindow = { root ->
                    val size = tabCoords[0]?.takeIf { it.isAttached }?.findRootCoordinates()?.size
                    size == null || root.x >= 0 && root.y >= 0 && root.x < size.width && root.y < size.height
                },
            ) { local -> tabCoords[0]?.localToRoot(local) ?: local }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.firstOrNull()?.let { pointer[0] = it.position }
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) return@onPreviewKeyEvent false
                // A row drag in progress takes Esc before anything else: it ends, nothing moves.
                if (drop.moving != null) {
                    logDragOut("Esc: cancel row drag, phase=${dragOut.phase}")
                    dragOut.cancel()
                    drop.cancelMove()
                    true
                } else {
                    escape()
                }
            }
            .onKeyEvent { event ->
                val key = filesKeyAction(event, isMac) ?: return@onKeyEvent false
                when {
                    key == FilesKey.Escape || menu != null || browser.dialog != null || browser.renaming != null -> false
                    key == FilesKey.Search -> {
                        if (browser.connected) openSearch()
                        browser.connected
                    }
                    // While searching, the arrows move through the matches; Enter shows one in its folder, ⌘↓ opens it.
                    search.active -> when {
                        searchFocused -> false
                        key == FilesKey.Up || key == FilesKey.ExtendUp -> { search.moveCursor(-1); true }
                        key == FilesKey.Down || key == FilesKey.ExtendDown -> { search.moveCursor(1); true }
                        key == FilesKey.Enter -> { revealCurrent(); true }
                        key == FilesKey.Open -> { search.current?.let(browser::openHit); true }
                        else -> false
                    }
                    // The filter field keeps its own keys; only the tab-wide shortcuts reach the tab from it.
                    filterFocused && key != FilesKey.Refresh && key != FilesKey.NewFolder -> false
                    else -> browser.onKey(key)
                }
            },
    ) {
        val tabWidth = maxWidth
        val layout = filesLayout(tabWidth)
        CompositionLocalProvider(LocalFilesLayout provides layout) {
        // A press above the list (toolbar, filter, header) during a rename moves focus off the field first, so its
        // blur commits the name before the button acts.
        val commitOnPress = Modifier.pointerInput(browser) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press && event.buttons.isPrimaryPressed && browser.renaming != null) {
                        runCatching { listFocus.requestFocus() }
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Column(commitOnPress) {
                // Search and the toolbar trade places on the vertical axis: search rises in from below.
                AnimatedContent(
                    search.active,
                    transitionSpec = { searchBarTransform(targetState, motion) },
                    contentAlignment = Alignment.TopStart,
                ) { searching ->
                    if (searching) {
                        SearchBar(
                            search,
                            onFocus = { searchFocused = it },
                            onDown = {
                                if (search.cursor == null) search.moveCursor(1)
                                runCatching { listFocus.requestFocus() }
                            },
                            onEnter = ::revealCurrent,
                            onClose = ::closeSearch,
                            motion = motion,
                            focusKey = searchFocusAgain.value,
                        )
                    } else {
                        Toolbar(
                            browser, drop, motion, onPushFiles,
                            onViewMenu = { at -> menu = FilesMenu.View(toTab(at), layout.foldRefreshAndNew, layout.foldPush) },
                            onSearch = ::openSearch,
                        )
                    }
                }
                // Fully qualified: the Column's ColumnScope.AnimatedVisibility would otherwise win.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !search.active && browser.listingPath == browser.path && (browser.listing as? Listing.Entries)?.writable == false,
                    enter = if (motion) expandFadeIn() else EnterTransition.None,
                    exit = if (motion) shrinkFadeOut() else ExitTransition.None,
                ) {
                    ReadOnlyStrip()
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !search.active,
                    enter = if (motion) expandFadeIn() else EnterTransition.None,
                    exit = if (motion) shrinkFadeOut() else ExitTransition.None,
                ) {
                    Column {
                        FilterRow(
                            browser, motion,
                            onFocus = { filterFocused = it },
                            onDown = {
                                if (browser.selection.names.isEmpty()) browser.moveSelection(1, extend = false)
                                runCatching { listFocus.requestFocus() }
                            },
                        )
                        ColumnHeader(browser, motion, onSortMenu = { at -> menu = FilesMenu.Sort(toTab(at)) })
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = search.active,
                    enter = if (motion) expandFadeIn() else EnterTransition.None,
                    exit = if (motion) shrinkFadeOut() else ExitTransition.None,
                ) {
                    Column {
                        SearchChips(search, motion)
                        SearchStatus(search, motion)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            // Fully qualified: the Column's ColumnScope.AnimatedVisibility would otherwise win.
            androidx.compose.animation.AnimatedVisibility(
                visible = !browser.connected,
                enter = if (motion) expandFadeIn() else EnterTransition.None,
                exit = if (motion) shrinkFadeOut() else ExitTransition.None,
            ) {
                DisconnectedBanner()
            }
            val colors = MaterialTheme.colorScheme
            // The whole list outlined and tinted while a drop would go to the open folder.
            val listLit by animateFloatAsState(
                if (drop.hover?.target is FilesDropTarget.Current) 1f else 0f,
                if (motion) tween(150) else snap(),
            )
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .onGloballyPositioned { drop.listBounds = it.boundsInRoot() }
                    .drawWithContent {
                        drawContent()
                        if (listLit > 0f) {
                            val inset = 3.dp.toPx()
                            val at = Offset(inset, inset)
                            val box = Size(size.width - 2 * inset, size.height - 2 * inset)
                            val r = CornerRadius(10.dp.toPx())
                            drawRoundRect(colors.primary.copy(alpha = 0.06f * listLit), at, box, r)
                            drawRoundRect(colors.primary.copy(alpha = listLit), at, box, r, style = Stroke(1.5.dp.toPx()))
                        }
                    }
                    .focusRequester(listFocus)
                    .onFocusChanged { listFocused = it.isFocused }
                    .focusable()
                    // A press no row took landed on empty space: a click clears the selection, a right-click opens
                    // the empty-space menu.
                    .pointerInput(browser) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type != PointerEventType.Press || event.changes.any { it.isConsumed }) continue
                                if (event.buttons.isSecondaryPressed) {
                                    menu = FilesMenu.Space(pointer[0])
                                } else if (event.buttons.isPrimaryPressed) {
                                    // During a rename the click only takes focus: the field's blur commits it.
                                    if (browser.renaming == null) browser.clearSelection()
                                    runCatching { listFocus.requestFocus() }
                                }
                            }
                        }
                    },
            ) {
                // Into search the folder slides back and the results come in from the forward side; out, the reverse.
                val density = LocalDensity.current
                AnimatedContent(
                    search.active,
                    Modifier.fillMaxSize(),
                    transitionSpec = { navTransform(if (targetState) 1 else -1, motion, density) },
                    contentAlignment = Alignment.TopStart,
                ) { searching ->
                    if (searching) {
                        SearchResults(
                            browser, search, motion, zone, locale, listFocused,
                            onRowPress = { runCatching { listFocus.requestFocus() } },
                            onMenu = { hit ->
                                runCatching { listFocus.requestFocus() }
                                menu = FilesMenu.Hit(pointer[0], hit)
                            },
                        )
                    } else {
                        ListHost(
                            browser, drop, motion, onPushFiles, zone, locale, listFocused,
                            onCopyPath = { actions.copy(browser.path) },
                            onRowPress = { runCatching { listFocus.requestFocus() } },
                            onRowMenu = { name ->
                                // Rows of the folder before, while the open one loads, take no action.
                                if (browser.listingPath != browser.path) return@ListHost
                                if (name !in browser.selection.names) browser.click(name)
                                runCatching { listFocus.requestFocus() }
                                menu = FilesMenu.Item(pointer[0], browser.selection.names)
                            },
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = browser.loading && !search.active,
                    enter = fadeIn(if (motion) tween(150) else snap()),
                    exit = fadeOut(if (motion) tween(150) else snap()),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                SelectionBar(
                    browser, motion,
                    onPull = { actions.pullToDownloads(browser.visible.map { it.name }.filter { it in browser.selection.names }) },
                    onMore = { at -> menu = FilesMenu.Item(toTab(at), browser.selection.names, renameDeleteFirst = layout.foldRenameDelete) },
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onShare = if (shareLauncher.supported) {
                        {
                            val names = browser.visible.map { it.name }.filter { it in browser.selection.names }
                            browser.pullForShare(names) { paths ->
                                shareLauncher.share(shareAnchor) { paths.forEach { file(it.toString(), mimeFor(it)) } }
                            }
                        }
                    } else null,
                    shareEnabled = browser.visible.none { it.isDir && it.name in browser.selection.names },
                    shareBusy = browser.sharePulling || shareLauncher.busy,
                    shareAnchor = shareAnchor.modifier,
                    platform = when {
                        isLinux -> OpenPlatform.Linux
                        isMac -> OpenPlatform.Mac
                        else -> OpenPlatform.Windows
                    },
                )
                DropChip(
                    drop.hover?.label, motion,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = if (browser.selection.names.isNotEmpty()) 72.dp else 14.dp)
                        // Never wider than the list: a long folder name ellipsizes.
                        .widthIn(max = (tabWidth - 24.dp).coerceAtLeast(0.dp)),
                )
            }
            TransfersTray(
                // Drag-out pulls show on the drag ghost instead.
                browser.transferJobs.filterNot { it.request.dragOut }, browser.pushTarget, downloads,
                onCancel = browser::cancelTransfer, onDismiss = browser::dismissTransfer,
                modifier = Modifier.onSizeChanged { trayHeight = it.height },
                motion = motion,
            )
        }
        // Once the OS drag runs, the platform shows its own file icon instead.
        if (drop.moving != null && dragOut.phase != DragOutPhase.OsDrag) {
            // The ghost follows the pointer, a little below and right of it. Out of the tab (a drag-out pulling) it
            // stays at the tab's edge, where the sheet still shows it, with the pull's progress.
            val pulling = dragOut.phase == DragOutPhase.Pulling || dragOut.phase == DragOutPhase.Ready
            var ghostSize by remember { mutableStateOf(IntSize.Zero) }
            DragGhost(
                drop.movingLabel,
                Modifier.onSizeChanged { ghostSize = it }.offset {
                    val at = drop.pointer - (tabCoords[0]?.positionInRoot() ?: Offset.Zero)
                    val tab = tabCoords[0]?.size ?: IntSize.Zero
                    val x = (at.x + 14.dp.toPx()).roundToInt()
                    val y = (at.y + 10.dp.toPx()).roundToInt()
                    if (!pulling) return@offset IntOffset(x, y)
                    IntOffset(
                        x.coerceIn(0, (tab.width - ghostSize.width).coerceAtLeast(0)),
                        y.coerceIn(0, (tab.height - ghostSize.height).coerceAtLeast(0)),
                    )
                },
                pulling = pulling,
                progress = dragOut.progress,
                motion = motion,
            )
        }
        FilesSnackbar(browser, motion, Modifier.align(Alignment.BottomCenter).padding(bottom = with(LocalDensity.current) { trayHeight.toDp() }))
        FilesDialogHost(browser, motion)
        FilesMenuHost(menu, browser, actions, isMac, motion, onDismiss = { menu = null })
        }
    }
}
