package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.programmersbox.scrcpyviewer.bugreport.trace.CpuTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.JankFrame
import com.programmersbox.scrcpyviewer.bugreport.trace.SchedSlice
import com.programmersbox.scrcpyviewer.bugreport.trace.ThreadTrack
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSlice
import kotlin.math.ceil
import kotlin.math.floor

/** One row group of the timeline, in content pixels (0 = top of the scrolling part, under the ruler and jank strip). */
internal sealed interface Lane {
    val top: Float
    val height: Float

    data class Cpu(val cpu: Int, override val top: Float, override val height: Float) : Lane
    data class Process(val name: String, override val top: Float, override val height: Float) : Lane

    /** A thread's slices, one [rowHeight] row per depth. */
    data class Thread(val track: ThreadTrack, override val top: Float, val rowHeight: Float, val rows: Int) : Lane {
        override val height: Float get() = rowHeight * rows
    }
}

/** Row sizes in pixels. */
internal class LaneSizes(val cpu: Float, val row: Float, val header: Float, val gap: Float)

/** CPU lanes first, then each process's header and its threads, in [tracks] order (busiest processes first). */
internal fun layoutLanes(cpus: List<CpuTrack>, tracks: List<ThreadTrack>, s: LaneSizes): Pair<List<Lane>, Float> {
    val lanes = ArrayList<Lane>(cpus.size + tracks.size * 2)
    var y = 0f
    for (c in cpus) {
        lanes += Lane.Cpu(c.cpu, y, s.cpu)
        y += s.cpu + s.gap / 2
    }
    if (cpus.isNotEmpty() && tracks.isNotEmpty()) y += s.gap
    var upid: Long? = Long.MIN_VALUE
    for (t in tracks) {
        if (t.upid != upid) {
            upid = t.upid
            if (lanes.lastOrNull() is Lane.Thread) y += s.gap
            lanes += Lane.Process(threadLabel(t.process ?: if (t.upid == null) "No process" else null, t.pid), y, s.header)
            y += s.header
        }
        lanes += Lane.Thread(t, y, s.row, t.maxDepth + 1)
        y += s.row * (t.maxDepth + 1) + s.gap / 2
    }
    return lanes to y
}

/** The visible time span (doubles, so a glide between two windows is smooth) and where the tracks sit. */
internal class TimeAxis(val start: Double, val end: Double, val left: Float, val width: Float) {
    val span: Double get() = (end - start).coerceAtLeast(1.0)
    fun x(ns: Long): Float = (left + (ns - start) / span * width).toFloat()
    fun ns(x: Float): Double = start + (x - left) / width * span
}

/** The colors the canvas draws with, read from the theme once per composition. */
internal class TimelineColors(
    val palette: List<Color>,
    val dark: Boolean,
    val labelBackground: Color,
    val grid: Color,
    val text: Color,
    val muted: Color,
    val jank: Color,
    val frameLine: Color,
    val selected: Color,
)

/** The data the canvas draws, grouped by lane once per fetch. */
internal class FrameIndex(frame: TimelineFrame) {
    val sched: Map<Int, List<SchedSlice>> = frame.sched.groupBy { it.cpu }
    val slices: Map<Long, List<TraceSlice>> = frame.slices.groupBy { it.trackUtid }
    val instants: Map<Long, List<TraceSlice>> = frame.instants.groupBy { it.trackUtid }
    val jank: List<JankFrame> = frame.jank
}

/** Text styles for the canvas. */
internal class TimelineText(val label: TextStyle, val process: TextStyle, val slice: TextStyle, val ruler: TextStyle)

/** What the pinned header above the lanes holds. */
internal class HeaderSizes(val ruler: Float, val jank: Float)

/** Draws the ruler, frame guides, jank strip and every lane in view, scrolled by [scrollY]. */
internal fun DrawScope.drawTimeline(
    axis: TimeAxis,
    traceStart: Long,
    header: HeaderSizes,
    lanes: List<Lane>,
    scrollY: Float,
    index: FrameIndex,
    pick: TimelinePick?,
    showFrames: Boolean,
    labelsInline: Boolean,
    colors: TimelineColors,
    text: TimelineText,
    measurer: TextMeasurer,
) {
    val top = header.ruler + header.jank
    val right = axis.left + axis.width
    // Ruler: nice steps, about one label per 90 px.
    val step = rulerStep(axis.span, maxOf(1, (axis.width / 90f).toInt()))
    val first = ceil((axis.start - traceStart) / step).toLong() * step + traceStart
    var t = first
    while (t <= axis.end) {
        val x = axis.x(t)
        drawLine(colors.grid, Offset(x, header.ruler - 4f), Offset(x, size.height), 1f)
        drawLabel(measurer, rulerLabel(t - traceStart, step), text.ruler, Offset(x + 3f, 2f), right - x - 3f)
        t += step
    }
    // Frame deadlines (60 Hz from the trace's start) once they are far enough apart to read.
    if (showFrames && axis.width / axis.span * FrameNs >= 8f) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(2f, 3f))
        var f = floor((axis.start - traceStart) / FrameNs).toLong() * FrameNs + traceStart
        while (f <= axis.end) {
            if (f >= axis.start) drawLine(colors.frameLine, Offset(axis.x(f), header.ruler), Offset(axis.x(f), size.height), 1f, pathEffect = dash)
            f += FrameNs
        }
    }
    if (header.jank > 0f) {
        drawLaneLabel(measurer, "Jank", text.label, colors, 0f, header.ruler, axis.left, header.jank, labelsInline)
        for (j in index.jank) {
            drawSpan(axis, j.ts, j.dur, header.ruler + 2f, header.jank - 4f, colors.jank, pick is TimelinePick.Jank && pick.frame == j, colors)
        }
    }
    clipRect(top = top) {
        val viewTop = scrollY
        val viewBottom = scrollY + size.height - top
        for (lane in lanes) {
            if (lane.top + lane.height < viewTop) continue
            if (lane.top > viewBottom) break
            val y = top + lane.top - scrollY
            when (lane) {
                is Lane.Cpu -> {
                    for (s in index.sched[lane.cpu].orEmpty()) {
                        val c = schedColor(s.utid, s.process, colors.dark)
                        val picked = pick is TimelinePick.Sched && pick.slice == s
                        drawSlice(axis, s.ts, s.dur, y, lane.height, c, s.thread.orEmpty(), picked, colors, text.slice, measurer)
                    }
                    drawLaneLabel(measurer, "CPU ${lane.cpu}", text.label, colors, 0f, y, axis.left, lane.height, labelsInline)
                }
                is Lane.Process -> drawLaneLabel(measurer, lane.name, text.process, colors, 0f, y, axis.left, lane.height, labelsInline)
                is Lane.Thread -> {
                    for (s in index.slices[lane.track.utid].orEmpty()) {
                        val c = paletteColor(colors.palette, s.name)
                        val picked = pick is TimelinePick.Slice && pick.slice == s
                        drawSlice(axis, s.ts, s.dur, y + s.depth * lane.rowHeight, lane.rowHeight - 3f, c, s.name, picked, colors, text.slice, measurer)
                    }
                    for (s in index.instants[lane.track.utid].orEmpty()) {
                        val x = axis.x(s.ts)
                        if (x < axis.left || x > right) continue
                        val iy = y + s.depth * lane.rowHeight
                        drawRect(paletteColor(colors.palette, s.name), Offset(x - 1f, iy), Size(2f, lane.rowHeight - 3f))
                    }
                    drawLaneLabel(measurer, threadLabel(lane.track.name, lane.track.tid), text.label, colors, 0f, y, axis.left, lane.rowHeight, labelsInline)
                }
            }
        }
    }
}

private fun DrawScope.drawSpan(axis: TimeAxis, ts: Long, dur: Long, y: Float, h: Float, color: Color, picked: Boolean, colors: TimelineColors) {
    val right = axis.left + axis.width
    val x0 = axis.x(ts).coerceAtLeast(axis.left)
    val x1 = axis.x(ts + dur).coerceAtMost(right)
    if (x1 < axis.left || x0 > right) return
    val w = (x1 - x0).coerceAtLeast(1f)
    drawRoundRect(color, Offset(x0, y), Size(w, h), CornerRadius(minOf(3f, w / 2)))
    if (picked) drawRoundRect(colors.selected, Offset(x0, y), Size(w, h), CornerRadius(minOf(3f, w / 2)), style = Stroke(2f))
}

private fun DrawScope.drawSlice(
    axis: TimeAxis, ts: Long, dur: Long, y: Float, h: Float, color: Color, name: String, picked: Boolean,
    colors: TimelineColors, style: TextStyle, measurer: TextMeasurer,
) {
    drawSpan(axis, ts, dur, y, h, color, picked, colors)
    val x0 = axis.x(ts).coerceAtLeast(axis.left)
    val x1 = axis.x(ts + dur).coerceAtMost(axis.left + axis.width)
    // Names only where they fit a few letters.
    if (x1 - x0 < 40f || name.isEmpty()) return
    val layout = measure(measurer, name, style.copy(color = textOn(color)), x1 - x0 - 8f)
    drawText(layout, topLeft = Offset(x0 + 4f, y + (h - layout.size.height) / 2f))
}

/** A lane's name: in the label column, or (columns collapsed) over the track's left edge on a soft backdrop. */
private fun DrawScope.drawLaneLabel(
    measurer: TextMeasurer, label: String, style: TextStyle, colors: TimelineColors,
    x: Float, y: Float, labelWidth: Float, height: Float, inline: Boolean,
) {
    if (!inline) {
        if (labelWidth < 24f) return
        drawRect(colors.labelBackground, Offset(x, y), Size(labelWidth - 4f, height))
        val layout = measure(measurer, label, style, labelWidth - 16f)
        drawText(layout, topLeft = Offset(x + 8f, y + (height - layout.size.height) / 2f))
    } else {
        val layout = measure(measurer, label, style, size.width / 2f)
        drawRoundRect(
            colors.labelBackground.copy(alpha = 0.85f), Offset(labelWidth + 2f, y + 1f),
            Size(layout.size.width + 8f, minOf(height - 2f, layout.size.height + 2f)), CornerRadius(4f),
        )
        drawText(layout, topLeft = Offset(labelWidth + 6f, y + (height - layout.size.height) / 2f))
    }
}

private fun DrawScope.drawLabel(measurer: TextMeasurer, label: String, style: TextStyle, at: Offset, maxWidth: Float) {
    if (maxWidth < 12f) return
    drawText(measure(measurer, label, style, maxWidth), topLeft = at)
}

private fun measure(measurer: TextMeasurer, text: String, style: TextStyle, maxWidth: Float): TextLayoutResult =
    measurer.measure(
        text, style, overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
        constraints = Constraints(maxWidth = maxWidth.toInt().coerceAtLeast(1)),
    )

/**
 * What is under [at] (canvas pixels): a jank frame, a CPU's running thread, or a thread slice (the deepest one),
 * within 2 px either side. Null on empty space and the label column.
 */
internal fun hitTest(
    at: Offset, axis: TimeAxis, header: HeaderSizes, lanes: List<Lane>, scrollY: Float, index: FrameIndex,
    tracks: Map<Long, ThreadTrack>,
): TimelinePick? {
    if (at.x < axis.left || at.x > axis.left + axis.width) return null
    val tol = 2.0 / axis.width * axis.span
    val t = axis.ns(at.x)
    fun hit(ts: Long, dur: Long) = t >= ts - tol && t <= ts + dur + tol
    if (at.y >= header.ruler && at.y < header.ruler + header.jank) {
        return index.jank.lastOrNull { hit(it.ts, it.dur) }?.let(TimelinePick::Jank)
    }
    val y = at.y - header.ruler - header.jank + scrollY
    if (at.y < header.ruler + header.jank) return null
    val lane = lanes.firstOrNull { y >= it.top && y < it.top + it.height } ?: return null
    return when (lane) {
        is Lane.Cpu -> index.sched[lane.cpu].orEmpty().lastOrNull { hit(it.ts, it.dur) }?.let(TimelinePick::Sched)
        is Lane.Process -> null
        is Lane.Thread -> {
            val depth = ((y - lane.top) / lane.rowHeight).toInt()
            val inRow = { s: TraceSlice -> s.depth == depth && hit(s.ts, s.dur) }
            (index.slices[lane.track.utid].orEmpty().lastOrNull(inRow) ?: index.instants[lane.track.utid].orEmpty().lastOrNull(inRow))
                ?.let { TimelinePick.Slice(it, tracks[it.trackUtid]) }
        }
    }
}
