package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.flipGliding
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** The strip's plot (the Canvas the dots are drawn on). */
const val TimelineStripTag = "timelineStrip"

/** The height of one lane of the strip. */
internal val TimelineLaneHeight = 20.dp

/** The plot's inset on each side, so a dot at the first or last moment is drawn whole. */
internal val TimelinePlotPad = 8.dp

private val AxisHeight = 18.dp
private val DotColumn = 12.dp
private val LabelGap = 6.dp

/** Under this window width the lane labels give way to lane color dots, so the plot keeps at least 200 dp. */
private val LabelsMinWindow = 520.dp

/** The label column for a [window] wide window: dots under 520 dp, labels cut short under 700, whole above. */
private fun labelColumn(window: Dp): Dp = when {
    window < LabelsMinWindow -> DotColumn
    window < 700.dp -> 124.dp
    else -> 150.dp
}

/** Each lane's color from the theme; a hot event's dot is drawn in error instead. */
@Composable
internal fun laneColor(lane: TimelineLane): Color {
    val scheme = MaterialTheme.colorScheme
    return when (lane) {
        TimelineLane.Screen -> scheme.primary
        TimelineLane.AppsEnded -> scheme.tertiary
        TimelineLane.Crashes -> scheme.error
        TimelineLane.Warnings -> warnColor()
        TimelineLane.Battery -> scheme.secondary
        TimelineLane.Report -> scheme.outline
    }
}

/**
 * [data] on one strip: a row per [lanes] entry (labels at the start, or color dots in a window under 520 dp), hour
 * ticks under them, and one dot per event (hot ones in error). Dots of [hidden] lanes fade out; dots outside [range]
 * dim, and the range shows as a translucent primary band. Dragging across the plot selects a range ([onRange]); only
 * horizontal drags are taken. Hovering a dot reports it ([onHover]) with a hand pointer, and [hovered] gets a ring.
 * A press released on a dot without passing the touch slop clicks it ([onClick]).
 * The plot is sized by the window, so a window drag redraws it in the same frame.
 */
@Composable
internal fun TimelineStrip(
    data: TimelineData,
    lanes: List<TimelineLane>,
    hidden: Set<TimelineLane>,
    range: LongRange?,
    hovered: TimelineEvent?,
    onRange: (LongRange) -> Unit,
    onHover: (TimelineEvent?) -> Unit,
    onClick: (TimelineEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val window = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val narrow = window < LabelsMinWindow
    val target = labelColumn(window)
    // Discrete switches: the column glides on the layout spring, never below 0; a drag between them moves nothing.
    val column by layoutDp(target, glide = !reduce && flipGliding(target))
    val colors = TimelineLane.entries.associateWith { laneColor(it) }
    val alphas = TimelineLane.entries.associateWith { lane ->
        animateFloatAsState(if (lane in hidden) 0f else 1f, tween(150), label = "lane").value
    }
    val hot = MaterialTheme.colorScheme.error
    val primary = MaterialTheme.colorScheme.primary
    val band = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val tickStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()

    val current by rememberUpdatedState(Plot(data, lanes, hidden))
    val hover by rememberUpdatedState(onHover)
    val select by rememberUpdatedState(onRange)
    val click by rememberUpdatedState(onClick)
    var overDot by remember { mutableStateOf(false) }

    Row(modifier.fillMaxWidth()) {
        Box(Modifier.width(column.coerceAtLeast(0.dp)).clipToBounds()) {
            Crossfade(narrow, animationSpec = tween(150), label = "laneLabels") { dots ->
                Column {
                    for (lane in lanes) {
                        Box(Modifier.height(TimelineLaneHeight), contentAlignment = Alignment.CenterStart) {
                            if (dots) {
                                Box(Modifier.size(8.dp).background(colors.getValue(lane), CircleShape))
                            } else {
                                Text(
                                    lane.label, Modifier.requiredWidth(maxOf(target, 124.dp) - LabelGap),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        Canvas(
            Modifier.weight(1f).height(TimelineLaneHeight * lanes.size + AxisHeight).testTag(TimelineStripTag)
                .pointerHoverIcon(if (overDot) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var last: TimelineEvent? = null
                        while (true) {
                            val e = awaitPointerEvent()
                            val hit = if (e.type == PointerEventType.Exit) null else current.hit(e.changes.first().position, this)
                            overDot = hit != null
                            if (hit != last) hover(hit)
                            last = hit
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val first = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                        if (first == null) {
                            // Raised before a horizontal drag began: a click, if it stayed within the slop on a dot.
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (up != null && !up.pressed && (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                                current.hit(down.position, this)?.let { click(it) }
                            }
                            return@awaitEachGesture
                        }
                        fun emit(x: Float) {
                            val a = current.timeAt(down.position.x, size.width.toFloat(), TimelinePlotPad.toPx())
                            val b = current.timeAt(x, size.width.toFloat(), TimelinePlotPad.toPx())
                            select(minOf(a, b)..maxOf(a, b))
                        }
                        emit(first.position.x)
                        horizontalDrag(first.id) { c ->
                            emit(c.position.x)
                            c.consume()
                        }
                    }
                },
        ) {
            val pad = TimelinePlotPad.toPx()
            val laneH = TimelineLaneHeight.toPx()
            val lanesH = laneH * lanes.size
            val plot = Plot(data, lanes, hidden)
            lanes.indices.filter { it % 2 == 0 }.forEach { i ->
                drawRect(band, Offset(0f, i * laneH), Size(size.width, laneH))
            }
            for ((x, label) in plot.ticks(size.width, pad, 56.dp.toPx())) {
                drawLine(grid, Offset(x, 0f), Offset(x, lanesH), strokeWidth = 1f)
                val text = measurer.measure(label, tickStyle)
                val left = (x - text.size.width / 2f).coerceIn(0f, (size.width - text.size.width).coerceAtLeast(0f))
                drawText(text, topLeft = Offset(left, lanesH + 2.dp.toPx()))
            }
            if (range != null) {
                val l = plot.xOf(range.first, size.width, pad)
                val r = plot.xOf(range.last, size.width, pad)
                drawRect(primary.copy(alpha = 0.14f), Offset(l, 0f), Size((r - l).coerceAtLeast(1f), lanesH))
                drawLine(primary, Offset(l, 0f), Offset(l, lanesH), strokeWidth = 1.dp.toPx())
                drawLine(primary, Offset(r, 0f), Offset(r, lanesH), strokeWidth = 1.dp.toPx())
            }
            for (e in data.events) {
                val row = lanes.indexOf(e.lane)
                val alpha = alphas.getValue(e.lane)
                if (row < 0 || alpha <= 0f) continue
                val dim = if (range != null && e.atMillis !in range) 0.3f else 1f
                val c = Offset(plot.xOf(e.atMillis, size.width, pad), row * laneH + laneH / 2)
                val color = if (e.hot) hot else colors.getValue(e.lane)
                drawCircle(color.copy(alpha = alpha * dim), radius = (if (e.hot) 5 else 4).dp.toPx(), center = c)
                if (e == hovered) drawCircle(color.copy(alpha = alpha), radius = 8.dp.toPx(), center = c, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** The strip's geometry: times to x and back, the ticks, and which dot is under the pointer. */
private class Plot(val data: TimelineData, val lanes: List<TimelineLane>, val hidden: Set<TimelineLane>) {
    private val span = (data.endMillis - data.startMillis).coerceAtLeast(1L)

    fun xOf(millis: Long, width: Float, pad: Float): Float =
        pad + (width - 2 * pad).coerceAtLeast(0f) * (millis - data.startMillis) / span

    fun timeAt(x: Float, width: Float, pad: Float): Long {
        val inner = (width - 2 * pad).coerceAtLeast(1f)
        return data.startMillis + (((x - pad) / inner).coerceIn(0f, 1f) * span).toLong()
    }

    /** The shown dot nearest [at] within 6 dp along its lane, or null. */
    fun hit(at: Offset, scope: androidx.compose.ui.input.pointer.AwaitPointerEventScope): TimelineEvent? = with(scope) {
        val laneH = TimelineLaneHeight.toPx()
        val row = (at.y / laneH).toInt()
        if (at.y < 0 || row !in lanes.indices || lanes[row] in hidden) return null
        val lane = lanes[row]
        val width = size.width.toFloat()
        val pad = TimelinePlotPad.toPx()
        val reach = 6.dp.toPx()
        data.events.filter { it.lane == lane }
            .minByOrNull { abs(xOf(it.atMillis, width, pad) - at.x) }
            ?.takeIf { abs(xOf(it.atMillis, width, pad) - at.x) <= reach }
    }

    /** Tick positions and labels: the smallest step that keeps labels [minGap] apart, aligned to the clock. */
    fun ticks(width: Float, pad: Float, minGap: Float): List<Pair<Float, String>> {
        val inner = (width - 2 * pad).coerceAtLeast(1f)
        val fit = (inner / minGap).coerceAtLeast(1f)
        val stepMinutes = TickSteps.firstOrNull { span / (it * 60_000L) <= fit } ?: TickSteps.last()
        val step = stepMinutes * 60_000L
        val offset = reportZone().rules.getOffset(Instant.ofEpochMilli(data.startMillis)).totalSeconds * 1000L
        var t = (ceil((data.startMillis + offset).toDouble() / step).toLong() * step) - offset
        val format = if (stepMinutes >= 1440) DayFormat else MinuteFormat
        val out = ArrayList<Pair<Float, String>>()
        while (t <= data.endMillis) {
            out += xOf(t, width, pad) to Instant.ofEpochMilli(t).atZone(reportZone()).format(format)
            t += step
        }
        return out
    }
}

private val TickSteps = listOf(1L, 2, 5, 10, 15, 30, 60, 120, 180, 360, 720, 1440, 2880, 10080)
private val MinuteFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val DayFormat = DateTimeFormatter.ofPattern("MMM d", Locale.US)
