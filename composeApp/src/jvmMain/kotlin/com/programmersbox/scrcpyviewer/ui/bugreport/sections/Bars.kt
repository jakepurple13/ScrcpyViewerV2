package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import kotlin.math.roundToInt

/** The narrowest a bar's label may get beside its bar; narrower, it goes on its own line above. */
private val BarLabelMin = 120.dp
private val BarValueMin = 64.dp
private val BarGap = 12.dp
private val BarHeight = 8.dp
private val StackGap = 4.dp

/** The label's share of a row's width beside the bar (label 1.4 : bar 2, as in the mockup). */
private const val LabelShare = 1.4f / 3.4f

/** True when bar rows [width] wide would give their labels less than 120 dp beside the bar. */
fun barsStacked(width: Dp): Boolean = (width - BarValueMin - BarGap * 2) * LabelShare < BarLabelMin

/**
 * How far a screen's bars have grown in, 0 to 1: springs up once with [layoutSpring] when the screen first shows
 * (at once under reduced motion). Hoisted per screen so bars scrolled back into a list don't grow again.
 */
@Composable
fun rememberBarGrowth(): State<Float> {
    val reduce = LocalReduceMotion.current
    val grow = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { if (reduce) grow.snapTo(1f) else grow.animateTo(1f, layoutSpring()) }
    return grow.asState()
}

/**
 * One labelled bar: [label], a bar filled to [fraction] and [value] at the row's end. Inline the label sits beside
 * the bar; [stacked] puts the full label on its own wrapping line above it. The label is never cut off. A switch
 * between the two glides with the layout spring (at once under reduced motion); a window drag lays the row out in
 * the same frame. The fill grows in with [growth] (the bar's own grow-in when null); a new [fraction] doesn't
 * grow again. [color] fills the bar (the primary color when unspecified).
 */
@Composable
fun LabeledBar(
    label: String,
    value: String,
    fraction: Float,
    stacked: Boolean,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    growth: State<Float>? = null,
    color: Color = Color.Unspecified,
) {
    val reduce = LocalReduceMotion.current
    val grow = growth ?: rememberBarGrowth()
    val stack = layoutFraction(stacked, glide = !reduce)
    val fill = rememberUpdatedState(fraction)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fillColor = color.takeOrElse { MaterialTheme.colorScheme.primary }
    val labelStyle = if (monospace) {
        MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
    } else {
        MaterialTheme.typography.bodyMedium
    }
    Layout(
        contents = listOf(
            { Text(label, style = labelStyle) },
            {
                Box(
                    Modifier.drawBehind {
                        val r = CornerRadius(size.height / 2)
                        drawRoundRect(trackColor, cornerRadius = r)
                        // Springs overshoot: keep the fill inside its track.
                        val f = fill.value.coerceIn(0f, 1f) * grow.value.coerceIn(0f, 1f)
                        if (f > 0f) drawRoundRect(fillColor, size = Size(size.width * f, size.height), cornerRadius = r)
                    },
                )
            },
            {
                Text(
                    value, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        ),
        modifier = modifier,
    ) { (labelM, trackM, valueM), constraints ->
        val w = constraints.maxWidth
        val gap = BarGap.roundToPx()
        val trackH = BarHeight.roundToPx()
        val small = StackGap.roundToPx()
        val valueMin = BarValueMin.roundToPx().coerceAtMost(w)
        val valueP = valueM.first().measure(Constraints(minWidth = valueMin, maxWidth = maxOf(valueMin, w / 3)))
        val vw = valueP.width
        val inlineLabelW = ((w - vw - 2 * gap) * LabelShare).roundToInt().coerceAtLeast(0)
        val inlineTrackW = (w - vw - 2 * gap - inlineLabelW).coerceAtLeast(0)
        val stackedTrackW = (w - vw - gap).coerceAtLeast(0)
        // The layout spring overshoots; the layout stays between its two shapes.
        val t = stack.value.coerceIn(0f, 1f)
        fun lerp(a: Int, b: Int) = (a + (b - a) * t).roundToInt()

        val labelP = labelM.first().measure(Constraints(maxWidth = lerp(inlineLabelW, w).coerceAtLeast(0)))
        val trackP = trackM.first().measure(Constraints.fixed(lerp(inlineTrackW, stackedTrackW), trackH))

        val inlineH = maxOf(labelP.height, valueP.height, trackH)
        val top = labelP.height + small
        val lowerH = maxOf(trackH, valueP.height)
        val height = lerp(inlineH, top + lowerH)
        layout(w, height.coerceAtLeast(0)) {
            labelP.place(0, lerp((inlineH - labelP.height) / 2, 0))
            trackP.place(lerp(inlineLabelW + gap, 0), lerp((inlineH - trackH) / 2, top + (lowerH - trackH) / 2))
            valueP.place(w - vw, lerp((inlineH - valueP.height) / 2, top + (lowerH - valueP.height) / 2))
        }
    }
}

private val BarCardShape = RoundedCornerShape(12.dp)

/** A [BarCard]'s side padding: bars inside stack by the card's inner width ([barsStacked]). */
internal val BarCardPadH = 14.dp
private val BarCardPadV = 12.dp

/** A card of bars: [title], its [sub] line when there is one, then [content] (bar rows). */
@Composable
internal fun BarCard(title: String, sub: String?, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = BarCardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.padding(horizontal = BarCardPadH, vertical = BarCardPadV),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (sub != null) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}
