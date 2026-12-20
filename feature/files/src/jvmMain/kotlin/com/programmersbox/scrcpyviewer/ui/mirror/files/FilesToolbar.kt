package com.programmersbox.scrcpyviewer.ui.mirror.files

import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Constraints
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.files.DeviceSpace
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.FS_ROOT
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.ui.text.font.FontFamily
import com.programmersbox.scrcpyviewer.files.crumbs
import com.programmersbox.scrcpyviewer.files.formatFree
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Toolbar and search bar trading places: the incoming one slides in from below (search) or above (toolbar). */
internal fun AnimatedContentTransitionScope<Boolean>.searchBarTransform(searching: Boolean, motion: Boolean): ContentTransform {
    if (!motion) return EnterTransition.None togetherWith ExitTransition.None
    val sign = if (searching) 1 else -1
    val enter = slideInVertically(tween(OPEN_MILLIS, delayMillis = NAV_IN_DELAY_MILLIS, easing = EmphasizedDecelerate)) { sign * it / 2 } +
        fadeIn(tween(OPEN_MILLIS, delayMillis = NAV_IN_DELAY_MILLIS, easing = EmphasizedDecelerate))
    val exit = slideOutVertically(tween(NAV_OUT_MILLIS, easing = LinearEasing)) { -sign * it / 2 } +
        fadeOut(tween(NAV_OUT_MILLIS, easing = LinearEasing))
    return (enter togetherWith exit).using(SizeTransform(clip = true) { _, _ -> layoutSpring() })
}

@Composable
internal fun Toolbar(
    browser: FilesBrowser,
    drop: FilesDropState,
    motion: Boolean,
    onPushFiles: () -> Unit,
    onViewMenu: (Offset) -> Unit,
    onSearch: () -> Unit,
) {
    val connected = browser.connected
    val listed = browser.listingPath == browser.path
    val scope = rememberCoroutineScope()
    val spin = remember { Animatable(0f) }
    val layout = LocalFilesLayout.current
    val glide = motion && !LocalReduceMotion.current
    // Each slot after the first carries its own 2 dp gap, so a folding button takes its gap with it.
    val gap = Modifier.padding(start = 2.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", connected && browser.canGoBack, onClick = browser::back)
        Box(gap) { ToolButton(Icons.Filled.ArrowUpward, "Up one folder", connected && browser.canGoUp, onClick = browser::up) }
        Crumbs(browser, drop, motion, gap.weight(1f).widthIn(min = CRUMBS_MIN_WIDTH))
        Box(gap) { ToolButton(Icons.Filled.Search, "Search device", connected, onClick = onSearch) }
        // Folded buttons slide shut and fade; they lead the ⋮ menu instead (see [filesLayout]).
        FoldingSlot(!layout.foldRefreshAndNew, glide) {
            Box(gap) {
                ToolButton(Icons.Filled.Refresh, "Refresh", connected, iconModifier = Modifier.graphicsLayer { rotationZ = spin.value }) {
                    browser.refresh()
                    if (motion) {
                        scope.launch {
                            spin.snapTo(0f)
                            spin.animateTo(360f, tween(SPIN_MILLIS, easing = EmphasizedDecelerate))
                            spin.snapTo(0f)
                        }
                    }
                }
            }
        }
        FoldingSlot(!layout.foldRefreshAndNew, glide) {
            Box(gap) {
                ToolButton(
                    Icons.Filled.CreateNewFolder, "New folder",
                    connected && listed && browser.listing is Listing.Entries && browser.pendingNewFolder == null && !browser.readOnlyHere,
                    onClick = browser::newFolder,
                )
            }
        }
        FoldingSlot(!layout.foldPush, glide) {
            Box(gap) { ToolButton(Icons.Filled.FileUpload, "Push files here", connected && !browser.readOnlyHere, onClick = onPushFiles) }
        }
        val more = remember { arrayOfNulls<LayoutCoordinates>(1) }
        Box(gap.onGloballyPositioned { more[0] = it }) {
            ToolButton(Icons.Filled.MoreVert, "View options", enabled = true) {
                more[0]?.let { onViewMenu(it.localToWindow(Offset(0f, it.size.height.toFloat()))) }
            }
        }
    }
}

/** The crumbs never narrow past this; the buttons fold first. */
private val CRUMBS_MIN_WIDTH = 120.dp

/**
 * A toolbar or bar slot that folds away: its width closes with [layoutSpring] as it fades (snaps when [glide] is
 * false). A slot shown from the start just shows.
 */
@Composable
internal fun RowScope.FoldingSlot(visible: Boolean, glide: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = if (glide) expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) + fadeIn(tween(150)) else EnterTransition.None,
        exit = if (glide) shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) + fadeOut(tween(150)) else ExitTransition.None,
    ) { content() }
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, Modifier.size(30.dp), enabled = enabled) {
        Icon(icon, contentDescription = description, iconModifier.size(18.dp))
    }
}

/** "Internal storage" and each folder below it; kept scrolled to its end. A crumb added later slides in. */
/** The crumb bar's start fade width (as the mockup), shown once scrolled. */
internal val CRUMB_START_FADE = 10.dp

/** The crumb bar's end fade width, shown while crumbs lie past the end. */
internal val CRUMB_END_FADE = 4.dp

/**
 * Fades the content out over [CRUMB_START_FADE] at the start and [CRUMB_END_FADE] at the end, each by its strength
 * (0 to 1, read at draw time). Composited offscreen so the mask cuts only this content.
 */
private fun Modifier.edgeFades(start: () -> Float, end: () -> Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val s = start()
        val e = end()
        val rtl = layoutDirection == LayoutDirection.Rtl
        // Keeps the content at full alpha inward and at 1 - strength right at the edge.
        fun fade(strength: Float, width: Float, atLeft: Boolean) {
            if (strength <= 0f || width <= 0f) return
            val edge = Color.Black.copy(alpha = 1f - strength)
            val x0 = if (atLeft) 0f else size.width - width
            val colors = if (atLeft) listOf(edge, Color.Black) else listOf(Color.Black, edge)
            drawRect(
                Brush.horizontalGradient(colors, startX = x0, endX = x0 + width),
                topLeft = Offset(x0, 0f), size = Size(width, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        fade(s, CRUMB_START_FADE.toPx(), atLeft = !rtl)
        fade(e, CRUMB_END_FADE.toPx(), atLeft = rtl)
    }

@Composable
private fun Crumbs(browser: FilesBrowser, drop: FilesDropState, motion: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val path = browser.path
    val realPaths = browser.realPaths
    val items = remember(path, realPaths) { crumbs(path, realPaths) }
    val scroll = rememberScrollState()
    LaunchedEffect(items, scroll.maxValue) {
        if (motion) scroll.animateScrollTo(scroll.maxValue) else scroll.scrollTo(scroll.maxValue)
    }
    // Crumbs composed with the bar itself just show; only later ones animate in. A plain holder.
    val settled = remember { BooleanArray(1) }
    SideEffect { settled[0] = true }
    // Crumbs scrolled out of view fade at the edge instead of being cut mid-word: the start edge once scrolled, the
    // end edge while more lies past it. Each fade eases in and out with the scroll.
    val startFade by animateFloatAsState(if (scroll.value > 0) 1f else 0f, if (motion) tween(150) else snap())
    val endFade by animateFloatAsState(if (scroll.value < scroll.maxValue) 1f else 0f, if (motion) tween(150) else snap())
    Row(
        modifier.edgeFades({ startFade }, { endFade }).horizontalScroll(scroll).testTag(CRUMBS_TAG).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, (label, dir) ->
            // Keyed by the style too: switching it brings the crumbs back in, in the new style.
            key(dir, realPaths) {
                val appear = remember { Animatable(if (settled[0] && motion) 0f else 1f) }
                LaunchedEffect(Unit) { appear.animateTo(1f, tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) }
                Row(
                    Modifier.graphicsLayer {
                        alpha = appear.value
                        translationX = (1f - appear.value) * CRUMB_SHIFT.toPx()
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (index > 0) {
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, Modifier.size(14.dp), tint = colors.outline)
                    }
                    val last = index == items.lastIndex
                    // Lights up while a drop on it would push or move there.
                    val litColor by animateColorAsState(
                        colors.primaryContainer.copy(alpha = if (drop.hover?.crumb == dir) 1f else 0f),
                        if (motion) tween(150) else snap(),
                    )
                    DisposableEffect(dir) { onDispose { drop.removeCrumb(dir) } }
                    Box(
                        Modifier.height(28.dp)
                            .onGloballyPositioned { drop.placeCrumb(dir, label, it.boundsInRoot()) }
                            .clip(styledCorner(8.dp))
                            .background(litColor)
                            .clickable(enabled = browser.connected, role = Role.Button) { browser.open(dir) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val tint = if (last) colors.onSurface else colors.onSurfaceVariant
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            // The friendly root crumb: "Device" with a phone.
                            if (!realPaths && dir == FS_ROOT) {
                                Icon(Icons.Filled.PhoneAndroid, contentDescription = null, Modifier.size(15.dp), tint = tint)
                            }
                            Text(
                                label, maxLines = 1,
                                fontSize = if (realPaths) 12.5.sp else 13.sp,
                                fontFamily = if (realPaths) FontFamily.Monospace else null,
                                fontWeight = if (last) FontWeight.SemiBold else null,
                                color = tint,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The filter pill ("Filter in Download"; Esc clears it) and the device's free space: beside the pill, or (narrow, see
 * [FilesLayout.spaceBelowFilter]) on a line of its own under it, the meter filling the line and "41.2 GB free" at its
 * end. The move glides with [layoutSpring].
 */
@Composable
internal fun FilterRow(browser: FilesBrowser, motion: Boolean, onFocus: (Boolean) -> Unit, onDown: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val filter = browser.filter
    val below = LocalFilesLayout.current.spaceBelowFilter
    val glide = motion && !LocalReduceMotion.current
    val t = layoutFraction(below, glide)
    val space = browser.free
    // The last space shown, so the meter keeps its content while it fades out. A plain holder.
    val shown = remember { arrayOfNulls<DeviceSpace>(1) }
    if (space != null) shown[0] = space
    val spaceAlpha = animateFloatAsState(
        if (space != null) 1f else 0f,
        if (motion) tween(if (space != null) OPEN_MILLIS else 150) else snap(),
    )
    // Below the filter, the free space's line opens and closes with the layout spring as the space comes and goes.
    val present = layoutFraction(space != null, glide)
    val composed by remember(browser) {
        derivedStateOf { browser.free != null || spaceAlpha.value > 0f || present.value > 0f }
    }
    val kept = shown[0]
    Layout(
        content = {
            Row(
                Modifier.height(32.dp).clip(styledCorner(16.dp)).background(colors.surfaceContainerHighest)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
                    if (filter.isEmpty()) {
                        Text("Filter in ${folderLabel(browser.path)}", fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                    BasicTextField(
                        value = filter,
                        onValueChange = browser::setFilter,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier.fillMaxWidth()
                            .semantics { contentDescription = "Filter this folder" }
                            .onFocusChanged { onFocus(it.isFocused) }
                            // ↓ moves to the list; Esc is the tab's (it clears the filter in its turn).
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                                    onDown()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
            }
            if (kept != null && composed) {
                val fade = Modifier.graphicsLayer { alpha = spaceAlpha.value }
                SpaceMeter(kept, fade)
                Text(formatFree(kept.free), fade, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1)
            }
        },
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp).clipToBounds(),
    ) { measurables, constraints ->
        val f = t.value.coerceIn(0f, 1f)
        val p = present.value.coerceIn(0f, 1f)
        // Beside the pill the space keeps its room until it has faded out, as before.
        val inline = browser.free != null || spaceAlpha.value > 0f
        val width = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val meterGap = 6.dp.roundToPx()
        val lineGap = 6.dp.roundToPx()
        val meterInline = 54.dp.roundToPx()
        val text = measurables.getOrNull(2)?.measure(Constraints())
        val textW = text?.width ?: 0
        val textH = text?.height ?: 0
        // Beside the pill: 10 dp, the meter, 6 dp, the text. Below: the meter fills the line up to the text.
        val pillInline = if (text == null || !inline) width else (width - gap - meterInline - meterGap - textW).coerceAtLeast(0)
        val pillW = lerpPx(pillInline, width, f)
        val pill = measurables[0].measure(Constraints.fixed(pillW, 32.dp.roundToPx()))
        val meterW = lerpPx(meterInline, (width - meterGap - textW).coerceAtLeast(0), f)
        val meter = measurables.getOrNull(1)?.measure(Constraints.fixed(meterW, 4.dp.roundToPx()))
        // The free space's own row, as the Row it was: the meter and the text centred in it.
        val spaceH = maxOf(meter?.height ?: 0, textH)
        val oneLineH = maxOf(pill.height, spaceH)
        val twoLineH = pill.height + if (text == null) 0 else ((lineGap + spaceH) * p).roundToInt()
        val height = lerpPx(oneLineH, twoLineH, f)
        layout(width, height) {
            pill.placeRelative(0, lerpPx(Alignment.CenterVertically.align(pill.height, oneLineH), 0, f))
            if (meter != null && text != null) {
                val rowY = lerpPx(Alignment.CenterVertically.align(spaceH, oneLineH), pill.height + lineGap, f)
                val inlineX = pillInline + gap
                meter.placeRelative(lerpPx(inlineX, 0, f), rowY + Alignment.CenterVertically.align(meter.height, spaceH))
                text.placeRelative(lerpPx(inlineX + meterInline + meterGap, width - textW, f), rowY + Alignment.CenterVertically.align(textH, spaceH))
            }
        }
    }
}

/** [from] toward [to] by [fraction], in whole pixels. */
internal fun lerpPx(from: Int, to: Int, fraction: Float): Int = from + ((to - from) * fraction).roundToInt()
