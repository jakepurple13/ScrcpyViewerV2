package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlin.math.roundToInt

// The Devices list's select mode: pick phones, then send them to Run on many.

/** A row's part in select mode: [selecting] shows its checkbox; a phone that is not [tickable] has a dashed one. */
internal data class RowPick(
    val selecting: Boolean = false,
    val ticked: Boolean = false,
    val tickable: Boolean = true,
    val onToggle: () -> Unit = {},
)

/** The checkbox slot and the gap after it, at full width. */
private val PickSlotWidth = 30.dp
private val PickBoxSize = 20.dp

/**
 * A row's checkbox, sliding in from the row's start as its slot's width grows from 0 (on the layout spring; at once
 * under reduce motion). The row's toggle carries the semantics, so the box itself takes no clicks.
 */
@Composable
internal fun PickSlot(pick: RowPick, motion: Boolean) {
    val shown by layoutFraction(pick.selecting, motion)
    if (shown <= 0f) return
    Box(
        Modifier.clipToBounds().layout { measurable, constraints ->
            val full = PickSlotWidth.roundToPx()
            val width = (full * shown).roundToInt().coerceIn(0, full)
            val placeable = measurable.measure(Constraints(maxHeight = constraints.maxHeight))
            layout(width, placeable.height) { placeable.place(width - full, 0) }
        },
    ) {
        if (pick.tickable) {
            Checkbox(pick.ticked, null, Modifier.size(PickBoxSize))
        } else {
            // Not ready (unauthorized, offline): a dashed box that can't be ticked; the row's hint says why.
            val outline = MaterialTheme.colorScheme.outline
            Box(
                Modifier.padding(2.dp).size(PickBoxSize - 4.dp).drawBehind {
                    drawRoundRect(
                        outline, cornerRadius = CornerRadius(3.dp.toPx()),
                        style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                    )
                },
            )
        }
    }
}

/** A ticked row's tint, fading in and out. */
@Composable
internal fun Modifier.tickTint(on: Boolean): Modifier {
    val tint by animateColorAsState(
        if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent, tween(180), label = "tickTint",
    )
    return background(tint)
}

/** The header's Select button. */
const val SELECT_LABEL = "Select"

/** The ✕ that leaves select mode. */
const val CANCEL_SELECT_LABEL = "Cancel selection"

/**
 * The list header: [summary] with Select and [trailing] (the restart button), cross-fading in select mode to
 * "✕ · N selected · All". The count bumps when it changes (not under reduce motion).
 */
@Composable
internal fun SelectHeader(
    summary: String,
    ticked: Set<String>?,
    canSelect: Boolean,
    onEvent: (DevicesEvent) -> Unit,
    motion: Boolean,
    trailing: @Composable () -> Unit,
) {
    // The last count, kept while the header fades back.
    val last = remember { intArrayOf(0) }
    if (ticked != null) last[0] = ticked.size
    Crossfade(ticked != null, animationSpec = tween(if (motion) 180 else 120), label = "selectHeader") { selecting ->
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!selecting) {
                Text(
                    summary,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                TextButton({ onEvent(DevicesEvent.StartSelect) }, enabled = canSelect, contentPadding = HeaderButtonPadding) {
                    Icon(Icons.Filled.Checklist, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(SELECT_LABEL, maxLines = 1)
                }
                trailing()
            } else {
                IconButton({ onEvent(DevicesEvent.EndSelect) }, Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = CANCEL_SELECT_LABEL, Modifier.size(20.dp))
                }
                SelectedCount(last[0], motion, Modifier.weight(1f).padding(start = 4.dp))
                TextButton({ onEvent(DevicesEvent.SelectAll) }, contentPadding = HeaderButtonPadding) { Text("All", maxLines = 1) }
            }
        }
    }
}

private val HeaderButtonPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)

/** "N selected", bumping when the number changes. */
@Composable
private fun SelectedCount(count: Int, motion: Boolean, modifier: Modifier) {
    val scale = remember { Animatable(1f) }
    val seen = remember { intArrayOf(count) }
    LaunchedEffect(count) {
        if (seen[0] == count) return@LaunchedEffect
        seen[0] = count
        if (!motion) return@LaunchedEffect
        scale.snapTo(1.25f)
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
    }
    Text(
        "$count selected",
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Grows from its start, where the number is.
        modifier = modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0.5f)
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}

/** What the selection bar's button says for [count] ticked phones. */
fun runOnLabel(count: Int): String = if (count == 1) "Run on 1 phone" else "Run on $count phones"

/** A Run on many mode's name and icon, for the selection bar. */
internal val RunMode.label: String
    get() = when (this) {
        RunMode.Shell -> "Shell"
        RunMode.Adb -> "adb"
        RunMode.Install -> "Install"
        RunMode.Push -> "Push"
        RunMode.Action -> "Quick action"
    }

internal val RunMode.icon: ImageVector
    get() = when (this) {
        RunMode.Shell -> Icons.Filled.Terminal
        RunMode.Adb -> Icons.Filled.Code
        RunMode.Install -> Icons.Filled.InstallMobile
        RunMode.Push -> Icons.Filled.Upload
        RunMode.Action -> Icons.Filled.Bolt
    }

/**
 * The dark bar that slides up from the list's foot while phones are ticked ([shown]): a wide Run on N phones button and
 * one icon per mode. The icons go under the button when the list is too narrow for both on one line.
 */
@Composable
internal fun SelectionBar(count: Int, shown: Boolean, onRun: (RunMode?) -> Unit, motion: Boolean, modifier: Modifier = Modifier) {
    // The last count, kept while the bar slides away.
    val last = remember { intArrayOf(1) }
    if (count > 0) last[0] = count
    AnimatedVisibility(
        shown,
        modifier = modifier,
        enter = if (motion) slideInVertically(layoutSpring()) { it * 3 / 2 } + fadeIn(tween(200)) else fadeIn(tween(120)),
        exit = if (motion) slideOutVertically(layoutSpring()) { it * 3 / 2 } + fadeOut(tween(150)) else fadeOut(tween(120)),
    ) {
        val label = runOnLabel(last[0])
        val colors = MaterialTheme.colorScheme
        Surface(shape = styledCorner(22.dp), color = colors.inverseSurface, contentColor = colors.inverseOnSurface, shadowElevation = 6.dp) {
            AdaptiveRow(
                text = {
                    Button(
                        { onRun(null) },
                        Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Filled.LibraryAdd, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                control = { ModeIcons(label, onRun) },
                modifier = Modifier.padding(8.dp),
                textMin = 150.dp,
                gap = 4.dp,
                fillControlWhenStacked = true,
            )
        }
    }
}

@Composable
private fun ModeIcons(label: String, onRun: (RunMode?) -> Unit) {
    Row(horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        RunMode.entries.forEach { mode -> ModeIcon(mode, label, onRun) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModeIcon(mode: RunMode, label: String, onRun: (RunMode?) -> Unit) {
    TooltipArea(tooltip = { LabelTooltip(mode.label) }) {
        IconButton(
            { onRun(mode) },
            Modifier.size(36.dp).semantics { contentDescription = "$label: ${mode.label}" },
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.inverseOnSurface),
        ) {
            Icon(mode.icon, contentDescription = null, Modifier.size(20.dp))
        }
    }
}
