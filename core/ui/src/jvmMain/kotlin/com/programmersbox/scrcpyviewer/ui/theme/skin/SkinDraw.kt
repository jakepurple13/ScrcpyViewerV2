package com.programmersbox.scrcpyviewer.ui.theme.skin

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.LineStyle
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.LocalStyleTokens
import com.programmersbox.scrcpyviewer.ui.theme.drawBevel
import com.programmersbox.scrcpyviewer.ui.theme.softInset
import com.programmersbox.scrcpyviewer.ui.theme.softLift

/** The states a control is in, for [ResolvedSkin.look]. Disabled hides every other state. */
fun skinStates(
    enabled: Boolean,
    hovered: Boolean,
    pressed: Boolean,
    focused: Boolean,
    selected: Boolean = false,
    checked: Boolean = false,
): Set<SkinState> {
    if (!enabled) return setOf(SkinState.Disabled)
    return buildSet {
        if (hovered) add(SkinState.Hover)
        if (pressed) add(SkinState.Pressed)
        if (focused) add(SkinState.Focus)
        if (selected) add(SkinState.Selected)
        if (checked) add(SkinState.Checked)
    }
}

/**
 * Draws [look] on this part in [shape]: offset (drawn only), outer shadows, the fill ([defaultFill] when the look has
 * none), inner shadows, the border, then brightness over everything. Never changes layout.
 */
@Composable
fun Modifier.skinPart(look: PartLook, shape: Shape, defaultFill: Color?): Modifier {
    val tokens = LocalStyleTokens.current
    val outline = MaterialTheme.colorScheme.outline
    val brush: Brush? = when (val f = look.fill) {
        is PartFill.Solid -> SolidColor(f.color)
        is PartFill.Gradient -> AngleGradient(f.colors, f.angle)
        is PartFill.Pattern -> rememberPatternBrush(f.kind, f.color, f.on, f.size)
        is PartFill.Image -> null
        null -> defaultFill?.let { SolidColor(it) }
    }
    val image = (look.fill as? PartFill.Image)?.let { it to rememberSkinImage(it) }
    // A pattern with no second color, and an image that is still loading or failed, sit on the default fill.
    val under = when (val f = look.fill) {
        is PartFill.Pattern -> f.takeIf { it.on == null }?.let { defaultFill }
        is PartFill.Image -> if (image?.second == null) defaultFill else null
        else -> null
    }
    var m = this
    if (look.offset.x != 0.dp || look.offset.y != 0.dp) {
        m = m.graphicsLayer { translationX = look.offset.x.toPx(); translationY = look.offset.y.toPx() }
    }
    for (s in look.shadows.filter { !it.inset }) {
        m = m.dropShadow(shape) {
            radius = s.blur.toPx(); spread = s.spread.toPx(); color = s.color
            offset = Offset(s.offset.x.toPx(), s.offset.y.toPx())
        }
    }
    // Soft's outer lift is a drop shadow: it must sit under the fill like the recipe's own outer shadows.
    if (look.border?.kind == BorderKind.Soft) m = m.softLift(shape, tokens.softLight, tokens.softDark, 5f)
    if (under != null) m = m.background(under, shape)
    if (brush != null) m = m.background(brush, shape)
    if (image != null) {
        val (fill, bitmap) = image
        if (bitmap != null) {
            // The clip path is built once per size, not on every draw.
            m = m.drawWithCache {
                val clip = shape.createOutline(size, layoutDirection, this).toPath()
                onDrawBehind {
                    clipPath(clip) { drawNineSlice(bitmap, fill.slice, fill.repeat, fill.pixelated, fill.alpha) }
                }
            }
        }
    }
    for (s in look.shadows.filter { it.inset }) {
        m = m.innerShadow(shape) {
            radius = s.blur.toPx(); spread = s.spread.toPx(); color = s.color
            offset = Offset(s.offset.x.toPx(), s.offset.y.toPx())
        }
    }
    val border = look.border
    m = when (border?.kind) {
        null, BorderKind.None -> m
        BorderKind.Soft -> m
        BorderKind.SoftIn -> m.softInset(shape, tokens.softLight, tokens.softDark)
        BorderKind.Bevel, BorderKind.BevelIn -> m.drawWithContent {
            drawContent()
            drawBevel(tokens.bevel, raised = border.kind == BorderKind.Bevel)
        }
        BorderKind.Outline -> {
            val color = look.borderColor ?: outline
            val width = (border.widthDp ?: 1f).dp
            val style = border.style ?: LineStyle.Solid
            m.drawWithContent {
                drawContent()
                outlineRing(shape, color, width.toPx(), style)
            }
        }
    }
    if (look.brightness != 1f) {
        val b = look.brightness
        m = m.drawWithContent {
            drawContent()
            val veil = if (b > 1f) Color.White.copy(alpha = (b - 1f).coerceAtMost(1f)) else Color.Black.copy(alpha = (1f - b).coerceAtMost(1f))
            drawOutline(shape.createOutline(size, layoutDirection, this), veil)
        }
    }
    return m
}

private fun Outline.toPath(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Rectangle -> Path().apply { addRect(rect) }
}

/** A ring of [width] px inside the part's edge; `Double` draws two rings a third of [width] each. */
private fun ContentDrawScope.outlineRing(shape: Shape, color: Color, width: Float, style: LineStyle) {
    fun ring(inset: Float, w: Float, effect: PathEffect?) {
        val area = Size(size.width - 2 * inset - w, size.height - 2 * inset - w)
        if (area.width <= 0f || area.height <= 0f) return
        val outline = shape.createOutline(area, layoutDirection, this)
        drawContext.transform.translate(inset + w / 2, inset + w / 2)
        drawOutline(outline, color, style = Stroke(w, pathEffect = effect))
        drawContext.transform.translate(-(inset + w / 2), -(inset + w / 2))
    }
    when (style) {
        LineStyle.Solid -> ring(0f, width, null)
        LineStyle.Dashed -> ring(0f, width, PathEffect.dashPathEffect(floatArrayOf(width * 3, width * 2)))
        LineStyle.Dotted -> ring(0f, width, PathEffect.dashPathEffect(floatArrayOf(width, width)))
        LineStyle.Double -> {
            val third = (width / 3).coerceAtLeast(1f)
            ring(0f, third, null)
            ring(width - third, third, null)
        }
    }
}
