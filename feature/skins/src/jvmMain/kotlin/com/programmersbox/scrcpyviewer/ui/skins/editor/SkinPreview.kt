package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.editor.PreviewMode
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.theme.LocalForcedSkinState
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop

/**
 * The draft skin drawn on [AllPartsSheet], in light or [dark]. [looks] null draws Material. The sheet's wrapper
 * consumes every pointer event but the wheel, so nothing in the preview acts on a click and the sheet still scrolls.
 * Its open menu is drawn inside the preview's own box, not in a popup, so it stays clear of the editor around it.
 *
 * The keyboard skips the preview: Tab moving into it goes on to [next], Shift+Tab back to [previous]. Without one (or
 * when it can't take focus), focus stays where it was.
 */
@Composable
internal fun SkinPreview(
    looks: SkinLooks?,
    dark: Boolean,
    userTheme: AppTheme,
    modifier: Modifier = Modifier,
    next: FocusRequester? = null,
    previous: FocusRequester? = null,
    picked: SkinPart = SkinPart.ColorsAndType,
    force: Boolean = false,
    onPick: (SkinPart.Slot) -> Unit = {},
    mode: PreviewMode = PreviewMode.AllParts,
) = SkinPreview(looks, dark, userTheme, modifier, next, previous, picked, force, onPick, mode, onUnconsumedPointer = {})

/** [onUnconsumedPointer] is a test hook: it runs for a press the preview's layer didn't consume. */
@Composable
internal fun SkinPreview(
    looks: SkinLooks?,
    dark: Boolean,
    userTheme: AppTheme,
    modifier: Modifier = Modifier,
    next: FocusRequester? = null,
    previous: FocusRequester? = null,
    picked: SkinPart = SkinPart.ColorsAndType,
    force: Boolean = false,
    onPick: (SkinPart.Slot) -> Unit = {},
    mode: PreviewMode = PreviewMode.AllParts,
    onUnconsumedPointer: () -> Unit,
) {
    val theme = userTheme.copy(
        style = ThemeStyle.Custom,
        skin = looks,
        mode = if (dark) ThemeMode.Dark else ThemeMode.Light,
    )
    val unconsumed by rememberUpdatedState(onUnconsumedPointer)
    val pick by rememberUpdatedState(onPick)
    val tags = remember { PartTags() }
    // The hovered part by owner, so its outline follows it when the sheet scrolls under a still mouse.
    var hovered by remember { mutableStateOf<Any?>(null) }
    // The picked slot and state, shown in the preview when [force] is on.
    val forced = if (force && picked is SkinPart.Slot && picked.state != null) picked.slot to picked.state else null
    CompositionLocalProvider(LocalForcedSkinState provides forced, LocalPartTags provides tags) {
    ScrcpyViewerTheme(theme) {
        Box(
            modifier.clipToBounds().styleBackdrop().onGloballyPositioned { tags.root = it }
                // Sees the press after the layer below had its turn; a consumed press never reaches the count.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.changes.any { it.pressed && !it.previousPressed && !it.isConsumed }) unconsumed()
                        }
                    }
                },
        ) {
            // The sheet's ancestor eats presses and releases before the sheet sees them (it sees them consumed, so
            // no click acts); wheel scrolling is left alone and still moves the sheet. Hover moves are consumed too,
            // but hover looks may still show on the controls. The wrapper is a focus group that sends any move of
            // focus into it on past it (or cancels it), so Tab never lands on a control and Space and Enter have none
            // to act on.
            Box(
                Modifier.fillMaxSize().focusProperties {
                    onEnter = {
                        val target = when (requestedFocusDirection) {
                            FocusDirection.Next -> next
                            FocusDirection.Previous -> previous
                            else -> null
                        }
                        if (target?.requestFocus() != true) cancelFocusChange()
                    }
                }.focusGroup().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull()
                            when (event.type) {
                                PointerEventType.Move, PointerEventType.Enter -> hovered = change?.position?.let(tags::ownerAt)
                                PointerEventType.Exit -> hovered = null
                                PointerEventType.Press -> change?.position?.let(tags::ownerAt)?.let { owner ->
                                    hovered = owner
                                    tags[owner]?.let { pick(SkinPart.Slot(it.slot, it.state)) }
                                }
                            }
                            if (event.type != PointerEventType.Scroll) event.changes.forEach { it.consume() }
                        }
                    }
                },
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    when (mode) {
                        PreviewMode.AllParts -> AllPartsSheet(SampleSnackbarData, popups = false)
                        PreviewMode.DevicesScreen -> DevicesSample(Modifier.fillMaxSize())
                    }
                }
            }
            // Editor chrome, not the draft skin: the user's own theme, above the sheet, drawing only.
            ScrcpyViewerTheme(userTheme.copy(style = ThemeStyle.Material, skin = null, mode = if (dark) ThemeMode.Dark else ThemeMode.Light)) {
                TagOverlay(tags, hovered, picked)
            }
        }
    }
    }
}

/** The hovered part's 2 dp outline and name chip, and a 1 dp outline on the picked part. Takes no pointer input. */
@Composable
private fun TagOverlay(tags: PartTags, hoveredOwner: Any?, picked: SkinPart) {
    val hovered = hoveredOwner?.let { tags[it] }
    val primary = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val pickedTags = if (picked is SkinPart.Slot) tags.all.filter { it.slot == picked.slot && it.state == picked.state } else emptyList()
    Box(
        Modifier.fillMaxSize().drawBehind {
            for (tag in pickedTags) drawOutline(tag.bounds, primary, 1.dp.toPx())
            if (hovered != null) drawOutline(hovered.bounds, primary, 2.dp.toPx())
        },
    ) {
        if (hovered != null) {
            val label = hovered.slot.json + (hovered.state?.let { " · ${it.name}" } ?: "")
            val chipHeight = with(density) { 22.dp.roundToPx() }
            Surface(
                // Placed above the part, then kept inside the overlay: a part at the right edge pulls its chip left.
                Modifier.layout { measurable, constraints ->
                    val chip = measurable.measure(Constraints(maxWidth = constraints.maxWidth))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = hovered.bounds.left.roundToInt().coerceIn(0, (constraints.maxWidth - chip.width).coerceAtLeast(0))
                        val y = (hovered.bounds.top.roundToInt() - chipHeight).coerceIn(0, (constraints.maxHeight - chip.height).coerceAtLeast(0))
                        chip.place(x, y)
                    }
                },
                shape = MaterialTheme.shapes.extraSmall,
                color = primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

private fun DrawScope.drawOutline(bounds: Rect, color: Color, width: Float) {
    drawRect(color, bounds.topLeft, bounds.size, style = Stroke(width))
}
