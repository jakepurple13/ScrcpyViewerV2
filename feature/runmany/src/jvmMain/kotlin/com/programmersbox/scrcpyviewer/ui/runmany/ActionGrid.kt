package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.actions.ActionIcons
import com.programmersbox.scrcpyviewer.runmany.ActionTile
import com.programmersbox.scrcpyviewer.runmany.TileFilter
import com.programmersbox.scrcpyviewer.runmany.filterTiles
import com.programmersbox.scrcpyviewer.ui.actions.defaultIcon
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import com.programmersbox.scrcpyviewer.ui.mirror.QuickToggle
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.warnColor

/** A tile's height; the grid shows about three rows of them, then scrolls. */
private val TileHeight = 46.dp
private val TileGap = 8.dp
private val GridMaxHeight = TileHeight * 3 + TileGap * 2 + 4.dp

private fun ActionTile.icon(): ImageVector = when (this) {
    is ActionTile.Custom -> ActionIcons.forName(action.icon, action.defaultIcon)
    is ActionTile.BuiltIn -> when (toggle) {
        QuickToggle.DarkMode -> Icons.Filled.DarkMode
        QuickToggle.WiFi -> Icons.Filled.Wifi
        QuickToggle.AirplaneMode -> Icons.Filled.AirplanemodeActive
        QuickToggle.ShowTaps -> Icons.Filled.TouchApp
        QuickToggle.AutoRotate -> Icons.Filled.ScreenRotation
    }
}

/**
 * The Quick action body: past [FIND_PAST] tiles a find box (Enter picks the first match) and the filter chips; the
 * tiles in 2 to 4 columns inside about three rows that scroll, so the card never pushes the console off screen;
 * filtering moves tiles and fades new ones in. A toggle picked shows Turn on | Turn off under the grid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionGrid(state: RunManyUiState, onEvent: (RunManyEvent) -> Unit, motion: Boolean, onOpenActions: () -> Unit) {
    val many = state.tiles.size > FIND_PAST
    val query = if (many) state.tileQuery else ""
    val shown = filterTiles(state.tiles, query, if (many) state.tileFilter else TileFilter.All, state.favorites, state.recentActions)
    Column {
        if (many) {
            FlowRow(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    state.tileQuery, { onEvent(RunManyEvent.TileQuery(it)) }, "Find a quick action",
                    Modifier.widthIn(min = 180.dp).weight(1f).height(34.dp).onPreviewKeyEvent { e ->
                        if (e.key == Key.Enter && e.type == KeyEventType.KeyDown) {
                            shown.firstOrNull()?.let { onEvent(RunManyEvent.PickTile(it.id)) }
                            true
                        } else {
                            false
                        }
                    },
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TileFilter.entries.forEach { f ->
                        FilterChip(
                            selected = state.tileFilter == f,
                            onClick = { onEvent(RunManyEvent.SetTileFilter(f)) },
                            label = { Text(f.label, fontSize = 12.5.sp) },
                            motion = motion,
                        )
                    }
                }
            }
        }
        // Tiles a filter or find change brings into view pop in; the first ones, and tiles scrolled to, do not.
        val ids = shown.map { it.id }
        val lastIds = remember { arrayOfNulls<Set<String>>(1) }
        val fresh = remember(ids) {
            val before = lastIds[0]
            lastIds[0] = ids.toSet()
            if (before == null) emptySet() else ids.toSet() - before
        }
        if (shown.isEmpty()) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                val what = if (query.isNotBlank()) "No quick action matches “${query.trim()}”." else "No quick action here."
                Text(what, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onOpenActions) { Text("Make one in Actions") }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = (maxWidth / 170.dp).toInt().coerceIn(2, 4)
                // A window drag resizes the tiles in the same frame; only a filter change moves them on the spring.
                val placement = if (motion && !resizing(maxWidth)) layoutSpring<androidx.compose.ui.unit.IntOffset>() else null
                LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    Modifier.fillMaxWidth().heightIn(max = GridMaxHeight),
                    horizontalArrangement = Arrangement.spacedBy(TileGap),
                    verticalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    items(shown, key = { it.id }) { tile ->
                        Tile(
                            tile, tile.id == state.tileId, tile.id in state.favorites, motion,
                            Modifier.popIn(motion && tile.id in fresh).animateItem(
                                fadeInSpec = if (motion) tween(260) else null,
                                placementSpec = placement,
                                fadeOutSpec = if (motion) tween(150) else null,
                            ),
                            onPick = { onEvent(RunManyEvent.PickTile(tile.id)) },
                            onStar = { onEvent(RunManyEvent.ToggleFavorite(tile.id)) },
                        )
                    }
                }
            }
        }
        Collapsing(state.tile?.isToggle == true, motion) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Set to", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                AdaptiveSegmentedButtons(
                    listOf(SegmentOption(true, "Turn on"), SegmentOption(false, "Turn off")),
                    selected = state.toggleOn,
                    onSelect = { onEvent(RunManyEvent.SetToggleOn(it)) },
                    size = ControlSize.Full,
                )
            }
        }
    }
}

/** One quick action: its icon, name, "Toggle" / "Runs once" (and "Built-in"), and a star for Favorites. */
@Composable
private fun Tile(
    tile: ActionTile,
    picked: Boolean,
    favorite: Boolean,
    motion: Boolean,
    modifier: Modifier,
    onPick: () -> Unit,
    onStar: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val bg by animateColorAsState(if (picked) colors.secondaryContainer else colors.surfaceContainerLow, if (motion) tween(200) else snap(), label = "tileBg")
    val ring by animateColorAsState(if (picked) colors.primary else Color.Transparent, if (motion) tween(200) else snap(), label = "tileRing")
    Row(
        modifier.fillMaxWidth().height(TileHeight).clip(shape).background(bg).border(2.dp, ring, shape).clickable(onClick = onPick)
            .padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).background(colors.surfaceContainerLowest, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Icon(tile.icon(), contentDescription = null, Modifier.size(18.dp), tint = colors.primary)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(tile.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val kind = when {
                tile.isToggle -> "Toggle"
                tile is ActionTile.Custom && tile.action is com.programmersbox.scrcpyviewer.actions.StepsAction -> {
                    val n = (tile.action as com.programmersbox.scrcpyviewer.actions.StepsAction).steps.size
                    "Macro · $n ${if (n == 1) "step" else "steps"}"
                }
                else -> "Runs once"
            }
            Text(if (tile.builtIn) "$kind · Built-in" else kind, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Star(favorite, motion, onStar)
    }
}

/** The Favorite star: fills with a scale bump when it changes. */
@Composable
private fun Star(on: Boolean, motion: Boolean, onClick: () -> Unit) {
    val scale = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(on) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        if (!motion) return@LaunchedEffect
        scale.snapTo(0.6f)
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
    }
    Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            if (on) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = if (on) "Remove from favorites" else "Add to favorites",
            Modifier.size(18.dp).scale(scale.value),
            tint = if (on) warnColor() else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Scales in from 75 % on the layout spring when [pop] (set when the tile first shows); otherwise nothing. */
@Composable
private fun Modifier.popIn(pop: Boolean): Modifier {
    val scale = remember { Animatable(if (pop) 0.75f else 1f) }
    LaunchedEffect(Unit) { if (scale.value < 1f) scale.animateTo(1f, layoutSpring()) }
    return graphicsLayer {
        val s = scale.value.coerceAtLeast(0f)
        scaleX = s
        scaleY = s
    }
}
