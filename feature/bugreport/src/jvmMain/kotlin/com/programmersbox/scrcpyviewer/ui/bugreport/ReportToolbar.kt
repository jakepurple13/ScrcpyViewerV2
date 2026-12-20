package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor

/**
 * One ⋮ menu action of a report window. A [toolbar] item also shows as its own button beside the search from
 * [ToolbarFoldWindow] up (Show in Finder); under it, it is only in the menu.
 */
class ReportMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val toolbar: Boolean = false,
    val onClick: () -> Unit,
)

/** Under this window width the search folds to an icon, the file name hides and toolbar items move into ⋮. */
val ToolbarFoldWindow = 520.dp

/** Under this window width the search field narrows. */
private val ToolbarNarrowWindow = 700.dp

/** The label of the search field and of its folded icon. */
const val SearchWholeReport = "Search whole report"

/**
 * A report window's toolbar in a [width] window: the [source] badge, the [fileName], "Search whole report" (Enter
 * calls [onEnter]), the toolbar items of [menu], and ⋮ with every item of [menu]. Under [ToolbarFoldWindow] the file
 * name hides, toolbar items fold into ⋮ and the search becomes an icon that opens the field (it folds again when it
 * loses focus while empty). The field's width springs between the width tiers ([layoutSpring]). With [healthProblems],
 * an amber chip before the search counts them and calls [onHealth].
 */
@Composable
fun ReportToolbar(
    source: ReportSource,
    fileName: String,
    search: String,
    onSearch: (String) -> Unit,
    onEnter: () -> Unit,
    menu: List<ReportMenuItem>,
    width: Dp,
    modifier: Modifier = Modifier,
    healthProblems: Int = 0,
    onHealth: () -> Unit = {},
) {
    val reduceMotion = LocalReduceMotion.current
    val narrow = width < ToolbarFoldWindow
    val fade = tween<Float>(150)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceBadge(source)
        // The name fades out and leaves the layout; the space stays, so the search keeps its place.
        val nameAlpha by animateFloatAsState(if (narrow) 0f else 1f, fade, label = "reportFileName")
        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            if (nameAlpha > 0f) {
                Text(
                    fileName, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { alpha = nameAlpha },
                )
            }
        }
        HealthChip(healthProblems, showLabel = width >= HealthChipLabelWindow, onHealth, Modifier.padding(end = 6.dp))
        SearchBox(search, onSearch, onEnter, narrow, fieldWidth = if (narrow) 160.dp else if (width < ToolbarNarrowWindow) 170.dp else 220.dp)
        for (item in menu.filter { it.toolbar }) {
            AnimatedVisibility(
                !narrow,
                enter = if (reduceMotion) fadeIn(fade) else fadeIn(fade) + expandHorizontally(layoutSpring()),
                exit = if (reduceMotion) fadeOut(fade) else fadeOut(fade) + shrinkHorizontally(layoutSpring()),
            ) {
                ToolbarIcon(item.icon ?: Icons.Filled.MoreVert, item.label, Modifier.padding(start = 4.dp), item.onClick)
            }
        }
        MoreMenu(menu, Modifier.padding(start = 4.dp))
    }
}

/** The health chip's test tag. */
const val HealthChipTag = "reportHealthChip"

/** Under this window width the health chip drops its "missing" label. */
private val HealthChipLabelWindow = 420.dp

/**
 * "[problems] missing" in an amber pill with a warning icon; [onClick] opens Report health. It pops in and out with a
 * fade and a scale on [layoutSpring] and grows to 1.04 on hover (a fade, and no growth, under reduced motion). Without
 * [showLabel] only the icon and the count show; the label folds away on the same spring.
 */
@Composable
private fun HealthChip(problems: Int, showLabel: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val fade = tween<Float>(150)
    // The last count stays while the chip leaves.
    var shown by remember { mutableStateOf(problems) }
    if (problems > 0) shown = problems
    AnimatedVisibility(
        problems > 0,
        modifier = modifier,
        enter = if (reduceMotion) fadeIn(fade) else fadeIn(fade) + scaleIn(layoutSpring(), initialScale = 0.6f),
        exit = if (reduceMotion) fadeOut(fade) else fadeOut(fade) + scaleOut(layoutSpring(), targetScale = 0.6f),
    ) {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val scale by animateFloatAsState(
            if (hovered && !reduceMotion) 1.04f else 1f,
            if (reduceMotion) snap() else layoutSpring(),
            label = "healthChipHover",
        )
        // No 48 dp touch target: the chip keeps the toolbar's height.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Surface(
                onClick = onClick,
                shape = styledCorner(999.dp),
                color = warnContainerColor(),
                contentColor = onWarnContainerColor(),
                interactionSource = interaction,
                modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
                    .pointerHoverIcon(PointerIcon.Hand).testTag(HealthChipTag),
            ) {
                Row(
                    Modifier.height(28.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        "$shown", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, modifier = Modifier.padding(start = 6.dp),
                    )
                    AnimatedVisibility(
                        showLabel,
                        enter = if (reduceMotion) fadeIn(fade) else fadeIn(fade) + expandHorizontally(layoutSpring()),
                        exit = if (reduceMotion) fadeOut(fade) else fadeOut(fade) + shrinkHorizontally(layoutSpring()),
                    ) {
                        Text(" missing", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceBadge(source: ReportSource) {
    Surface(
        shape = styledCorner(6.dp), color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(
            if (source == ReportSource.FromDevice) "From device" else "Imported",
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/**
 * "Search whole report": a pill field [fieldWidth] wide, or, [narrow] and empty, an icon that opens it and focuses it.
 * The icon and the field cross-fade while the width springs (snaps under reduced motion).
 */
@Composable
private fun SearchBox(search: String, onSearch: (String) -> Unit, onEnter: () -> Unit, narrow: Boolean, fieldWidth: Dp) {
    val reduceMotion = LocalReduceMotion.current
    var open by remember { mutableStateOf(false) }
    val folded = narrow && !open && search.isEmpty()
    AnimatedContent(
        targetState = folded,
        transitionSpec = {
            (fadeIn(tween(150)) togetherWith fadeOut(tween(100)))
                .using(SizeTransform(clip = true) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
        },
        label = "reportSearch",
    ) { isFolded ->
        if (isFolded) {
            ToolbarIcon(Icons.Filled.Search, SearchWholeReport) { open = true }
        } else {
            val width by layoutDp(fieldWidth, glide = !reduceMotion)
            SearchField(
                search, onSearch, onEnter,
                focusNow = open,
                onBlur = { if (search.isEmpty()) open = false },
                modifier = Modifier.width(width.coerceAtLeast(0.dp)),
            )
        }
    }
}

@Composable
private fun SearchField(
    search: String,
    onSearch: (String) -> Unit,
    onEnter: () -> Unit,
    focusNow: Boolean,
    onBlur: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focusNow) { if (focusNow) runCatching { focus.requestFocus() } }
    BasicTextField(
        value = search,
        onValueChange = onSearch,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onEnter() }),
        modifier = modifier.height(32.dp).focusRequester(focus)
            .onFocusChanged {
                if (focused && !it.isFocused) onBlur()
                focused = it.isFocused
            }
            .onPreviewKeyEvent { e ->
                val enter = e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)
                if (enter) onEnter()
                enter
            },
        decorationBox = { inner ->
            Row(
                Modifier.background(scheme.surfaceContainerHigh, styledCorner(999.dp)).padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                    if (search.isEmpty()) {
                        Text(
                            SearchWholeReport, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
                if (search.isNotEmpty()) {
                    IconButton(onClick = { onSearch("") }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                    }
                } else {
                    Spacer(Modifier.width(4.dp))
                }
            }
        },
    )
}

/** ⋮ with every [items] action; it opens under the button. */
@Composable
private fun MoreMenu(items: List<ReportMenuItem>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        ToolbarIcon(Icons.Filled.MoreVert, "More options") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (item in items) {
                DropdownMenuItem(
                    text = { Text(item.label) },
                    onClick = {
                        open = false
                        item.onClick()
                    },
                    leadingIcon = item.icon?.let { icon -> { Icon(icon, contentDescription = null, Modifier.size(18.dp)) } },
                )
            }
        }
    }
}

/** A 32 dp icon button named by its tooltip and description. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolbarIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TooltipArea(tooltip = { LabelTooltip(label) }, modifier = modifier) {
        IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
            Icon(icon, contentDescription = label, tint = LocalContentColor.current, modifier = Modifier.size(20.dp))
        }
    }
}
