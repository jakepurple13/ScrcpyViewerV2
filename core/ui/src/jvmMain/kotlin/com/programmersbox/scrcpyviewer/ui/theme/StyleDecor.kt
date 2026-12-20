package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.ui.graphics.RectangleShape
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.skin.PartFill
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinPart
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinShape
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinStates

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

/**
 * Lifts this element off the surface in the current style: a light edge and soft shadow (Glass), paired light and
 * dark shadows (Soft), or a raised bevel (Retro). [pressed] shows the pushed-in state. Nothing in Material.
 * Apply it outside any clip, since the Soft shadows fall outside the element.
 */
@Composable
fun Modifier.styleRaised(shape: Shape, pressed: Boolean = false): Modifier {
    val t = LocalStyleTokens.current
    return when (t.style) {
        ThemeStyle.Custom -> skinDecor(SkinSlot.Card, if (pressed) setOf(SkinState.Pressed) else emptySet(), shape)
        ThemeStyle.Material -> this
        ThemeStyle.Glass -> this
            .dropShadow(shape) {
                radius = 18.dp.toPx(); offset = Offset(0f, 6.dp.toPx())
                color = Color.Black.copy(alpha = if (t.dark) 0.35f else 0.12f)
            }
            .border(1.dp, t.edge, shape)
        ThemeStyle.Soft -> if (pressed) softInset(shape, t.softLight, t.softDark) else softLift(shape, t.softLight, t.softDark, 5f)
        ThemeStyle.Retro -> drawWithContent {
            drawContent()
            drawBevel(t.bevel, raised = !pressed)
        }
    }
}

/**
 * Sinks this element into the surface: fields, switch tracks and selected rows. A light edge in Glass, an inner
 * shadow in Soft, a sunken bevel in Retro. Nothing in Material.
 */
@Composable
fun Modifier.styleSunken(shape: Shape): Modifier {
    val t = LocalStyleTokens.current
    return when (t.style) {
        ThemeStyle.Custom -> skinDecor(SkinSlot.Field, emptySet(), shape, withFill = false)
        ThemeStyle.Material -> this
        ThemeStyle.Glass -> border(1.dp, t.edge, shape)
        ThemeStyle.Soft -> softInset(shape, t.softLight, t.softDark)
        ThemeStyle.Retro -> drawWithContent {
            drawContent()
            drawBevel(t.bevel, raised = false)
        }
    }
}

/**
 * Marks a card or grouped section: a light edge (Glass), a broad raised shadow (Soft), or an etched group-box line
 * (Retro). Nothing in Material.
 */
@Composable
fun Modifier.stylePane(shape: Shape): Modifier {
    val t = LocalStyleTokens.current
    return when (t.style) {
        ThemeStyle.Custom -> skinDecor(SkinSlot.Panel, emptySet(), shape)
        ThemeStyle.Material -> this
        ThemeStyle.Glass -> border(1.dp, t.edge, shape)
        ThemeStyle.Soft -> softLift(shape, t.softLight, t.softDark, 7f)
        ThemeStyle.Retro -> drawBehind { drawEtch(t.bevel) }
    }
}

/**
 * Marks the selected row of a list: a primary outline (Material), a brighter frosted fill (Glass), pressed in
 * (Soft), or a sunken white field (Retro). Apply it before any clip, so Soft's shadows aren't cut off.
 */
@Composable
fun Modifier.selectedRow(shape: Shape): Modifier {
    val t = LocalStyleTokens.current
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    return when (t.style) {
        ThemeStyle.Custom if skinHas(SkinSlot.ListRow) ->
            skinDecor(SkinSlot.ListRow, setOf(SkinState.Selected), shape, defaultFill = scheme.secondaryContainer)
        ThemeStyle.Material, ThemeStyle.Custom -> border(2.dp, scheme.primary, shape)
        ThemeStyle.Glass -> styleRaised(shape).background(scheme.surfaceContainerHighest, shape)
        ThemeStyle.Soft -> styleSunken(shape)
        ThemeStyle.Retro -> background(scheme.surfaceContainerLowest).styleSunken(shape)
    }
}

/**
 * A list row's fill, clipped to [shape]: Material's secondary-container highlight when [selected], or the style's
 * [selectedRow] look in the other styles.
 */
@Composable
fun Modifier.listRow(selected: Boolean, shape: Shape, hovered: Boolean = false): Modifier {
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    if (currentStyle == ThemeStyle.Custom && skinHas(SkinSlot.ListRow)) {
        val states = skinStates(enabled = true, hovered, pressed = false, focused = false, selected = selected)
        return skinDecor(SkinSlot.ListRow, states, shape, defaultFill = if (selected) scheme.secondaryContainer else scheme.surface)
            .clip(shape)
    }
    if (currentStyle == ThemeStyle.Material || currentStyle == ThemeStyle.Custom) {
        return clip(shape).background(if (selected) scheme.secondaryContainer else scheme.surface)
    }
    return (if (selected) selectedRow(shape) else this).clip(shape)
}

/**
 * The window's backdrop: Glass paints its wallpaper here unless [transparent] (the OS blurs the desktop behind
 * the window instead). Other styles paint nothing; their surfaces are opaque.
 */
@Composable
fun Modifier.styleBackdrop(transparent: Boolean = false): Modifier {
    val t = LocalStyleTokens.current
    if (t.style == ThemeStyle.Custom && skinHas(SkinSlot.Window)) {
        // A see-through window fill would show the desktop: the skin's background stands in for it.
        val background = androidx.compose.material3.MaterialTheme.colorScheme.background
        val (look, _) = skinLook(SkinSlot.Window, emptySet())
        val fill = look.fill.takeUnless { it is PartFill.Solid && it.color.alpha < 1f }
        return background(background).skinPart(look.copy(fill = fill), RectangleShape, background)
    }
    if (t.style != ThemeStyle.Glass || transparent || t.wallpaper.size < 4) return this
    val (base, a, b, c) = t.wallpaper
    return background(base).drawBehind {
        fun blob(color: Color, cx: Float, cy: Float, r: Float) = drawRect(
            Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset(size.width * cx, size.height * cy), r),
        )
        val r = maxOf(size.width, size.height)
        blob(a, 0.12f, 0.2f, r * 0.55f)
        blob(b, 0.9f, 0.15f, r * 0.5f)
        blob(c, 0.6f, 1.0f, r * 0.6f)
    }
}

internal fun Modifier.softLift(shape: Shape, light: Color, dark: Color, distance: Float): Modifier = this
    .dropShadow(shape) {
        radius = (distance * 2).dp.toPx(); offset = Offset(distance.dp.toPx(), distance.dp.toPx()); color = dark
    }
    .dropShadow(shape) {
        radius = (distance * 2).dp.toPx(); offset = Offset(-distance.dp.toPx(), -distance.dp.toPx()); color = light
    }

internal fun Modifier.softInset(shape: Shape, light: Color, dark: Color): Modifier = this
    .innerShadow(shape) { radius = 6.dp.toPx(); offset = Offset(3.dp.toPx(), 3.dp.toPx()); color = dark }
    .innerShadow(shape) { radius = 6.dp.toPx(); offset = Offset(-3.dp.toPx(), -3.dp.toPx()); color = light }

/** Two 1px rings like Windows 95: raised is light top-left and dark bottom-right; sunken is the reverse. */
fun DrawScope.drawBevel(bevel: Bevel, raised: Boolean, topLeft: Offset = Offset.Zero, area: Size = size) {
    val px = 1.dp.toPx().coerceAtLeast(1f)
    val (outerTl, outerBr, innerTl, innerBr) = if (raised) {
        listOf(bevel.light, bevel.dark, bevel.highlight, bevel.shadow)
    } else {
        listOf(bevel.shadow, bevel.highlight, bevel.dark, bevel.light)
    }
    ring(topLeft, area, 0f, px, outerTl, outerBr)
    ring(topLeft, area, px, px, innerTl, innerBr)
}

/** A group box's etched line: a shadow ring with a highlight ring just inside-below it. */
internal fun DrawScope.drawEtch(bevel: Bevel) {
    val px = 1.dp.toPx().coerceAtLeast(1f)
    ring(Offset.Zero, size, 0f, px, bevel.shadow, bevel.highlight)
    ring(Offset.Zero, size, px, px, bevel.highlight, bevel.shadow)
}

/** A sunken field's thin edge, like a Windows 95 status-bar box: one ring, shadow top-left and highlight bottom-right. */
internal fun DrawScope.drawFieldEdge(bevel: Bevel) {
    ring(Offset.Zero, size, 0f, 1.dp.toPx().coerceAtLeast(1f), bevel.shadow, bevel.highlight)
}

/**
 * Soft's raised and pressed looks blended, under a [fill] in [shape]: at [depth] 0 the element is lifted (4 dp paired
 * shadows), at 1 it is pressed in (inner shadows); between, the outer shadows fade and close in as the inner ones grow,
 * so an animated [depth] shows the element sinking into the surface. Apply it outside any clip.
 */
@Composable
internal fun Modifier.softPress(shape: Shape, fill: Color, depth: () -> Float): Modifier {
    val t = LocalStyleTokens.current
    return this
        .dropShadow(shape) {
            val k = 1f - depth()
            radius = 9.dp.toPx(); offset = Offset(4.dp.toPx() * k, 4.dp.toPx() * k); color = t.softDark; alpha = k
        }
        .dropShadow(shape) {
            val k = 1f - depth()
            radius = 9.dp.toPx(); offset = Offset(-4.dp.toPx() * k, -4.dp.toPx() * k); color = t.softLight; alpha = k
        }
        .background(fill, shape)
        .innerShadow(shape) {
            val k = depth()
            radius = 6.dp.toPx(); offset = Offset(3.dp.toPx() * k, 3.dp.toPx() * k); color = t.softDark; alpha = k
        }
        .innerShadow(shape) {
            val k = depth()
            radius = 6.dp.toPx(); offset = Offset(-3.dp.toPx() * k, -3.dp.toPx() * k); color = t.softLight; alpha = k
        }
}

private fun DrawScope.ring(origin: Offset, area: Size, inset: Float, px: Float, topLeft: Color, bottomRight: Color) {
    val w = area.width - inset * 2
    val h = area.height - inset * 2
    if (w <= 0f || h <= 0f) return
    val x = origin.x + inset
    val y = origin.y + inset
    drawRect(bottomRight, Offset(x, y + h - px), Size(w, px))
    drawRect(bottomRight, Offset(x + w - px, y), Size(px, h))
    drawRect(topLeft, Offset(x, y), Size(w - px, px))
    drawRect(topLeft, Offset(x, y), Size(px, h - px))
}

/**
 * [slot]'s recipe in [states] on this element, or nothing when the skin has none (as Material). [withFill] false
 * draws only the border and shadows.
 */
@Composable
private fun Modifier.skinDecor(
    slot: SkinSlot,
    states: Set<SkinState>,
    shape: Shape,
    withFill: Boolean = true,
    defaultFill: Color? = null,
): Modifier {
    if (!skinHas(slot)) return this
    val (look, _) = skinLook(slot, states)
    val partShape = look.corner?.let(::skinShape) ?: shape
    return skinPart(if (withFill) look else look.copy(fill = null), partShape, if (withFill) defaultFill else null)
}
