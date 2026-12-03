package com.programmersbox.scrcpyviewer.ui.mirror.files

import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.files.DeviceEntry
import com.programmersbox.scrcpyviewer.files.DeviceSpace
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.formatItemCount
import com.programmersbox.scrcpyviewer.files.formatModified
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.files.kindOf
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import kotlin.math.roundToInt
import java.util.Locale

/** A thin used-space meter, filling the size it is given. */
@Composable
internal fun SpaceMeter(space: DeviceSpace, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val used = space.usedFraction
    Box(
        modifier.clip(styledCorner(2.dp)).background(colors.surfaceContainerHighest)
            .semantics { contentDescription = "${(used * 100).roundToInt()}% used" },
    ) {
        Box(Modifier.fillMaxWidth(used).fillMaxHeight().background(colors.primary))
    }
}

/**
 * Name, Size, Modified: a click sorts by the column, a second reverses it; the arrow turns with the direction. Once the
 * rows put their date on a second line ([FilesLayout.modifiedBelow]) the columns no longer line up: one sort chip (the
 * current key and direction) stands in, opening [onSortMenu] at its bottom-left corner (window coordinates). The two
 * forms cross-fade in the header's fixed height.
 */
@Composable
internal fun ColumnHeader(browser: FilesBrowser, motion: Boolean, onSortMenu: (Offset) -> Unit) {
    AnimatedContent(
        LocalFilesLayout.current.modifiedBelow,
        transitionSpec = {
            val fade = if (motion) tween<Float>(150) else snap()
            (fadeIn(fade) togetherWith fadeOut(fade)).using(SizeTransform(clip = false) { _, _ -> snap() })
        },
        contentAlignment = Alignment.TopStart,
    ) { chip ->
        Row(
            Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
        ) {
            Spacer(Modifier.width(ICON_COLUMN))
            if (chip) {
                SortChip(browser, onSortMenu)
            } else {
                HeaderCell("Name", SortKey.Name, browser, motion, Modifier.weight(1f), end = false)
                HeaderCell("Size", SortKey.Size, browser, motion, Modifier.width(SIZE_COLUMN), end = true)
                HeaderCell("Modified", SortKey.Modified, browser, motion, Modifier.width(DATE_COLUMN), end = true)
            }
        }
    }
}

/** The current sort key with its direction arrow and a drop-down mark; a click opens the sort items. */
@Composable
private fun SortChip(browser: FilesBrowser, onSortMenu: (Offset) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val label = when (browser.sort) {
        SortKey.Name -> "Name"
        SortKey.Size -> "Size"
        SortKey.Modified -> "Modified"
    }
    Row(
        Modifier.onGloballyPositioned { at[0] = it }.clip(styledCorner(4.dp))
            .clickable(role = Role.Button) { at[0]?.let { onSortMenu(it.localToWindow(Offset(0f, it.size.height.toFloat()))) } }
            .semantics { contentDescription = "Sort by" }
            .padding(end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant, maxLines = 1)
        Icon(
            if (browser.descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
            contentDescription = if (browser.descending) "Descending" else "Ascending",
            Modifier.size(12.dp), tint = colors.onSurfaceVariant,
        )
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun HeaderCell(label: String, key: SortKey, browser: FilesBrowser, motion: Boolean, modifier: Modifier, end: Boolean) {
    val colors = MaterialTheme.colorScheme
    val active = browser.sort == key
    val spec = if (motion) tween<Float>(200) else snap()
    val arrowAlpha by animateFloatAsState(if (active) 1f else 0f, spec)
    val turn by animateFloatAsState(if (active && browser.descending) 180f else 0f, spec)
    Row(modifier, horizontalArrangement = if (end) Arrangement.End else Arrangement.Start) {
        Row(
            Modifier.clip(styledCorner(4.dp)).clickable(role = Role.Button) { browser.setSort(key) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant, maxLines = 1)
            Icon(
                Icons.Filled.ArrowUpward, contentDescription = null,
                Modifier.size(12.dp).graphicsLayer {
                    alpha = arrowAlpha
                    rotationZ = turn
                },
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

/** One folder's content as shown: kept as it was while a newer folder replaces it. */
private class Page(val listing: Listing?, val rows: List<DeviceEntry>, val filter: String)

/**
 * The listed folder (which lags [FilesBrowser.path] while the next one loads, so its rows stay until the new ones are
 * ready). Moving to another folder slides along the shared X axis by [FilesBrowser.navDirection].
 */
@Composable
internal fun ListHost(
    browser: FilesBrowser,
    drop: FilesDropState,
    motion: Boolean,
    onPushFiles: () -> Unit,
    zone: ZoneId,
    locale: Locale,
    listFocused: Boolean,
    onCopyPath: () -> Unit,
    onRowPress: () -> Unit,
    onRowMenu: (String) -> Unit,
) {
    val density = LocalDensity.current
    val dim by animateFloatAsState(if (browser.connected) 1f else DISCONNECTED_ALPHA, if (motion) tween(OPEN_MILLIS) else snap())
    AnimatedContent(
        targetState = browser.listingPath,
        modifier = Modifier.fillMaxSize().alpha(dim),
        transitionSpec = { navTransform(browser.navDirection, motion, density) },
        contentAlignment = Alignment.TopStart,
    ) { dir ->
        // The current folder follows the browser; one on its way out keeps its last rows. A plain holder.
        val kept = remember { arrayOfNulls<Page>(1) }
        if (dir == browser.listingPath) kept[0] = Page(browser.listing, browser.visible, browser.filter)
        val page = kept[0] ?: return@AnimatedContent
        if (dir == null) return@AnimatedContent
        when (val listing = page.listing) {
            null -> Unit
            is Listing.Blocked -> BlockedState(
                dir, listing.message, browser.connected, browser.canGoUp, motion,
                onUp = browser::up, onOpen = browser::open, onCopyPath = onCopyPath,
            )
            is Listing.Failed -> ListingFailedState(listing.reason, browser.connected, browser::refresh)
            is Listing.Entries -> when {
                page.rows.isNotEmpty() -> Rows(browser, drop, dir, page.rows, motion, zone, locale, listFocused, onRowPress, onRowMenu)
                page.filter.isNotBlank() -> NoMatchState(page.filter)
                else -> EmptyFolderState(folderLabel(dir), browser.connected, onPushFiles, readOnly = !listing.writable)
            }
        }
    }
}

internal fun <T> AnimatedContentTransitionScope<T>.navTransform(direction: Int, motion: Boolean, density: Density): ContentTransform {
    if (!motion) return EnterTransition.None togetherWith ExitTransition.None
    val sign = if (direction < 0) -1 else 1
    val shift = with(density) { NAV_SHIFT.roundToPx() }
    val inSpec = tween<Float>(OPEN_MILLIS, delayMillis = NAV_IN_DELAY_MILLIS, easing = EmphasizedDecelerate)
    val enter = slideInHorizontally(tween(OPEN_MILLIS, delayMillis = NAV_IN_DELAY_MILLIS, easing = EmphasizedDecelerate)) { sign * shift } +
        fadeIn(inSpec)
    val exit = slideOutHorizontally(tween(NAV_OUT_MILLIS, easing = LinearEasing)) { -sign * shift } +
        fadeOut(tween(NAV_OUT_MILLIS, easing = LinearEasing))
    return enter togetherWith exit
}

@Composable
private fun Rows(
    browser: FilesBrowser,
    drop: FilesDropState,
    dir: String,
    rows: List<DeviceEntry>,
    motion: Boolean,
    zone: ZoneId,
    locale: Locale,
    listFocused: Boolean,
    onRowPress: () -> Unit,
    onRowMenu: (String) -> Unit,
) {
    val state = rememberLazyListState()
    // The folder's stagger-in, as elapsed time; each of the first rows starts STAGGER_STEP_MILLIS after the last.
    val total = (STAGGER_ROWS - 1) * STAGGER_STEP_MILLIS + OPEN_MILLIS
    val elapsed = remember { Animatable(if (motion) 0f else total.toFloat()) }
    LaunchedEffect(Unit) {
        elapsed.animateTo(total.toFloat(), tween(total, delayMillis = NAV_IN_DELAY_MILLIS, easing = LinearEasing))
    }
    val leaving = browser.leaving
    val leavingOrder = if (leaving.isEmpty()) emptyList() else rows.map { it.name }.filter { it in leaving }
    val selection = browser.selection.names
    val arriving = browser.arriving
    val cursor = browser.selection.cursor
    val renaming = browser.renaming
    val hoverRow = drop.hover?.row?.takeIf { dir == browser.path }
    val moving = drop.moving?.takeIf { drop.movingFrom == dir }.orEmpty()
    // The arrow keys move the cursor and New folder adds a row in rename, maybe off screen: scroll it into view, or
    // the typing would go to a field that is not there (it focuses once composed).
    val currentRows by rememberUpdatedState(rows)
    LaunchedEffect(cursor, renaming) {
        val target = renaming ?: cursor ?: return@LaunchedEffect
        if (dir != browser.path) return@LaunchedEffect
        val index = currentRows.indexOfFirst { it.name == target }
        if (index >= 0) state.bringIntoView(index, motion)
    }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 64.dp)) {
        itemsIndexed(rows, key = { _, e -> e.name }) { index, entry ->
            val sizeText = when {
                entry.locked -> "No access"
                entry.isDir -> entry.itemCount?.let(::formatItemCount)
                else -> formatSize(entry.size)
            }
            DisposableEffect(dir, entry.name) { onDispose { drop.removeRow(dir, entry.name) } }
            val target = entry.name == hoverRow
            FileRow(
                name = entry.name,
                kind = kindOf(entry),
                sizeText = sizeText,
                dateText = remember(entry.mtimeMillis, zone, locale) { formatModified(entry.mtimeMillis, zone, locale) },
                hidden = entry.hidden,
                locked = entry.locked,
                selected = entry.name in selection,
                arriving = entry.name in arriving || entry.name == browser.pendingNewFolder,
                leavingIndex = leavingOrder.indexOf(entry.name),
                motion = motion,
                onPress = { event, double ->
                    // A row of the folder before, still shown while the open one loads (or on its way out), takes
                    // no press: its name is not the open folder's.
                    if (dir != browser.path || browser.listingPath != dir) {
                        drop.deferClick(null)
                    } else if (browser.renaming != entry.name) {
                        // Presses inside the rename field are the field's.
                        // A plain press on one of several selected rows may start dragging them all: it selects just
                        // this row on release, if no drag started.
                        val several = browser.selection.names.size > 1 && entry.name in browser.selection.names
                        if (!double && several && event.isPlain()) {
                            drop.deferClick(entry.name)
                        } else {
                            drop.deferClick(null)
                            browser.press(entry.name, event, double)
                        }
                        onRowPress()
                    }
                },
                dropTarget = target,
                spring = { if (target) drop.spring.value else 0f },
                moving = entry.name in moving,
                flash = entry.name == browser.revealed && dir == browser.path,
                match = browser.filter,
                onSecondaryPress = { if (dir == browser.path && browser.renaming != entry.name) onRowMenu(entry.name) },
                focused = listFocused && entry.name == cursor,
                renaming = entry.name == renaming,
                renameError = if (entry.name == renaming) browser.renameError else null,
                onRenameCommit = { text ->
                    // A field already committed or cancelled (focus leaving as it goes) does nothing.
                    if (browser.renaming != entry.name) {
                        false
                    } else {
                        browser.commitRename(text)
                        browser.renaming == entry.name && browser.renameError != null
                    }
                },
                modifier = Modifier.onGloballyPositioned { drop.placeRow(dir, entry.name, entry.isDir, it.boundsInRoot()) }.then(
                    if (motion) {
                        Modifier.animateItem(
                            fadeInSpec = tween(OPEN_MILLIS),
                            placementSpec = layoutSpring(),
                            fadeOutSpec = tween(NAV_OUT_MILLIS),
                        )
                    } else {
                        Modifier
                    },
                ),
                enter = if (index < STAGGER_ROWS) {
                    { staggerFraction(elapsed.value - index * STAGGER_STEP_MILLIS) }
                } else {
                    { 1f }
                },
            )
        }
    }
}

/**
 * Scrolls the row at [index] fully into view (above the bottom padding the tray and snackbar sit over), by as little as
 * it takes; nothing when it already is. A row far off screen comes in at the top.
 */
internal suspend fun LazyListState.bringIntoView(index: Int, animate: Boolean) {
    // Before the first layout there is nothing to measure against.
    val info = snapshotFlow { layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        if (animate) animateScrollToItem(index) else scrollToItem(index)
        return
    }
    val bottom = info.viewportEndOffset - info.afterContentPadding
    val delta = when {
        item.offset < 0 -> item.offset
        item.offset + item.size > bottom -> minOf(item.offset + item.size - bottom, item.offset)
        else -> return
    }
    if (animate) animateScrollBy(delta.toFloat()) else scrollBy(delta.toFloat())
}

/** A row's eased progress [elapsed] milliseconds into its own stagger-in. */
private fun staggerFraction(elapsed: Float): Float =
    EmphasizedDecelerate.transform((elapsed / OPEN_MILLIS).coerceIn(0f, 1f))

/** No Shift, ⌘ or Ctrl held. */
private fun PointerEvent.isPlain(): Boolean {
    val mods = keyboardModifiers
    return !mods.isShiftPressed && !mods.isMetaPressed && !mods.isCtrlPressed
}

/** Click selects, Shift extends, ⌘ (Ctrl off macOS) toggles; a plain double-click opens. */
private fun FilesBrowser.press(name: String, event: PointerEvent, double: Boolean) {
    val mods = event.keyboardModifiers
    when {
        mods.isShiftPressed -> shiftClick(name)
        if (Os.isMac) mods.isMetaPressed else mods.isCtrlPressed -> toggle(name)
        double -> openEntry(name)
        else -> click(name)
    }
}
