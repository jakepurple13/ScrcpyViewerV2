package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip

/** [text] with every match of [query] (ignoring case) on a [background]; [base] styles the whole text. */
internal fun highlighted(text: String, query: String, background: Color, base: SpanStyle? = null): AnnotatedString =
    buildAnnotatedString {
        if (base != null) pushStyle(base)
        append(text)
        if (base != null) pop()
        if (query.isEmpty()) return@buildAnnotatedString
        var at = text.indexOf(query, ignoreCase = true)
        while (at >= 0) {
            addStyle(SpanStyle(background = background), at, at + query.length)
            at = text.indexOf(query, at + query.length, ignoreCase = true)
        }
    }

/** The background of a search match in a section's rows. */
@Composable
internal fun matchBackground(): Color = MaterialTheme.colorScheme.tertiaryContainer

/**
 * A grid of [count] equal-width cells, as many columns of at least [minCell] as fit (up to [maxColumns]), each row
 * as tall as its tallest cell. The shape ([shapeOf] the content width) is noted in [flips]: [item]s get a modifier
 * that glides them to their new cell when it changes, and lands at once on a plain resize (a window drag). The grid
 * itself glides the same way, so its height (what follows it) moves with its cells on the layout spring, never below
 * 0; a drag or reduced motion sets it at once. Grids that share [flips] in one [LookaheadScope] must return the same
 * shape for the same width.
 */
@Composable
internal fun LookaheadScope.ReflowGrid(
    count: Int,
    flips: LayoutFlips,
    columnsOf: (widthPx: Int, density: Float) -> Int,
    shapeOf: (widthPx: Int, density: Float) -> Any,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    item: @Composable (index: Int, Modifier) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    Layout(
        content = {
            repeat(count) { i ->
                key(i) { item(i, Modifier.glideOnFlip(this@ReflowGrid, flips, enabled = !reduce)) }
            }
        },
        // glideOnFlip springs the grid's size with layoutSpring() and clamps it at 0; it is off under reduced motion.
        modifier = modifier.glideOnFlip(this, flips, enabled = !reduce),
        measurePolicy = remember(flips, gap, columnsOf, shapeOf) { GridPolicy(flips, gap, columnsOf, shapeOf) },
    )
}

private class GridPolicy(
    flips: LayoutFlips,
    private val gap: Dp,
    private val columnsOf: (Int, Float) -> Int,
    private val shapeOf: (Int, Float) -> Any,
) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = constraints.maxWidth
        val gapPx = gap.roundToPx()
        noteShape(shapeOf(width, density))
        val cols = columnsOf(width, density).coerceAtLeast(1)
        val cell = ((width - gapPx * (cols - 1)) / cols).coerceAtLeast(0)
        val rows = measurables.chunked(cols).map { row ->
            val h = row.maxOf { it.minIntrinsicHeight(cell) }
            row.map { it.measure(Constraints.fixed(cell, h)) }
        }
        val height = rows.sumOf { r -> r.maxOf { it.height } } + gapPx * (rows.size - 1).coerceAtLeast(0)
        return layout(width, height) {
            var y = 0
            for (row in rows) {
                row.forEachIndexed { i, p -> p.place(i * (cell + gapPx), y) }
                y += row.maxOf { it.height } + gapPx
            }
        }
    }
}
