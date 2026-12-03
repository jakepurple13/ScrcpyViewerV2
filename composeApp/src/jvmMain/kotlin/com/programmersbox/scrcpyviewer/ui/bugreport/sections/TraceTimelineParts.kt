package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceBounds
import com.programmersbox.scrcpyviewer.ui.theme.goodColor
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** One frame at 60 Hz: longer than this, a slice gets the "over a frame" pill. */
const val FrameNs = 16_666_667L

const val OverFrameText = "over a frame"
const val PickHintText = "Click a slice"
const val ZoomInNote = "Zoom in to see everything: this view hit its limit."
const val TimelineDetailsTag = "traceTimelineDetails"

/** The keyboard and mouse hint under the timeline; ⌘ on macOS, Ctrl elsewhere. */
fun timelineHint(mac: Boolean) = "W/S zoom · A/D pan · drag to pan · ${if (mac) "⌘" else "Ctrl"}-scroll zooms around the pointer"

/** [ns] as a short duration: "820 ns", "12.5 µs", "16.7 ms", "1.25 s". */
fun formatDurationNs(ns: Long): String {
    val a = abs(ns)
    return when {
        a < 1_000 -> "$ns ns"
        a < 1_000_000 -> String.format(Locale.US, "%.1f µs", ns / 1e3)
        a < 1_000_000_000 -> String.format(Locale.US, "%.1f ms", ns / 1e6)
        else -> String.format(Locale.US, "%.2f s", ns / 1e9)
    }
}

/**
 * The ruler's step for [spanNs] across [ticks] ticks: 1, 2 or 5 times a power of ten nanoseconds, the smallest that
 * fits.
 */
fun rulerStep(spanNs: Double, ticks: Int): Long {
    if (spanNs <= 0 || ticks <= 0) return 1
    val raw = spanNs / ticks
    val pow = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * pow >= raw } * pow
    return maxOf(1L, step.toLong())
}

/** A ruler label: [offsetNs] from the trace's start, with as many decimals as [stepNs] needs. */
fun rulerLabel(offsetNs: Long, stepNs: Long): String {
    val (unit, div) = when {
        stepNs >= 1_000_000_000 -> "s" to 1e9
        stepNs >= 1_000_000 -> "ms" to 1e6
        stepNs >= 1_000 -> "µs" to 1e3
        else -> "ns" to 1.0
    }
    val decimals = when {
        stepNs / div >= 1 -> 0
        stepNs / div >= 0.1 -> 1
        else -> 2
    }
    return String.format(Locale.US, "%.${decimals}f %s", offsetNs / div, unit)
}

/** Slice colors, from the theme: primary, tertiary, amber, purple, secondary, green and two mixes. */
fun timelinePalette(scheme: ColorScheme): List<Color> {
    val dark = isDarkScheme(scheme)
    val purple = if (dark) Color(0xFFD7B4F5) else Color(0xFF7A4E9A)
    return listOf(
        scheme.primary, scheme.tertiary, warnColor(scheme), purple, scheme.secondary, goodColor(scheme),
        lerp(scheme.primary, scheme.tertiary, 0.5f), lerp(warnColor(scheme), purple, 0.5f),
    )
}

/** [key]'s color from [palette]: the same name always gets the same color. */
fun paletteColor(palette: List<Color>, key: String): Color = palette[Math.floorMod(key.hashCode(), palette.size)]

/**
 * A stable color for a thread on a CPU lane: the hue comes from its process (so one app's threads match), the
 * lightness shifts a little per thread.
 */
fun schedColor(utid: Long, process: String?, dark: Boolean): Color {
    val hue = Math.floorMod((process ?: "utid$utid").hashCode(), 360).toFloat()
    val shift = (Math.floorMod(utid, 5L) - 2) * 0.04f
    val light = (if (dark) 0.66f else 0.42f) + shift
    return Color.hsl(hue, 0.5f, light.coerceIn(0.2f, 0.85f))
}

/** Black or white text, whichever reads on [background]. */
fun textOn(background: Color): Color = if (background.luminanceApprox() > 0.5f) Color(0xE6000000) else Color.White

private fun Color.luminanceApprox() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** A thread's label: "name 1234" (or "Thread 1234" without a name). */
internal fun threadLabel(name: String?, tid: Long?): String = when {
    name.isNullOrBlank() -> "Thread ${tid ?: "?"}"
    tid == null -> name
    else -> "$name $tid"
}

/** A merged stand-in's count: "[n] in this pixel · zoom in". */
fun mergedText(n: Int) = "$n in this pixel · zoom in"

/** One fact in the details card: a small caption over its value. */
private class Fact(val label: String, val value: String, val pill: String? = null)

private fun facts(pick: TimelinePick, bounds: TraceBounds): List<Fact> {
    fun start(ts: Long) = "+" + formatDurationNs(ts - bounds.start)
    fun duration(dur: Long) = Fact("Duration", formatDurationNs(dur), OverFrameText.takeIf { dur > FrameNs })
    return when (pick) {
        is TimelinePick.Slice -> {
            val t = pick.track
            listOfNotNull(
                Fact("Slice", pick.slice.name.ifEmpty { "(no name)" }),
                when {
                    pick.slice.merged > 1 -> Fact("Slices", mergedText(pick.slice.merged))
                    pick.slice.dur > 0 -> duration(pick.slice.dur)
                    else -> Fact("Duration", "instant")
                },
                Fact("Start", start(pick.slice.ts)),
                Fact("Thread", threadLabel(t?.name, t?.tid)),
                Fact("Process", threadLabel(t?.process, t?.pid).takeIf { t?.upid != null } ?: "—"),
            )
        }
        is TimelinePick.Sched -> listOf(
            Fact("Running", pick.slice.thread ?: "Thread ${pick.slice.utid}"),
            if (pick.slice.merged > 1) Fact("Runs", mergedText(pick.slice.merged)) else duration(pick.slice.dur),
            Fact("Start", start(pick.slice.ts)),
            Fact("CPU", "CPU ${pick.slice.cpu}"),
            Fact("Process", pick.slice.process ?: "—"),
        )
        is TimelinePick.Jank -> listOf(
            Fact("Janky frame", pick.frame.type),
            duration(pick.frame.dur),
            Fact("Start", start(pick.frame.ts)),
            Fact("Layer", pick.frame.layer ?: "—"),
        )
    }
}

/**
 * The picked item's facts (name, duration with an "over a frame" pill past 16.7 ms, start, thread, process), or a hint
 * to click one. A new pick flashes the card: a short color fade, so it stays under reduce motion.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineDetails(pick: TimelinePick?, model: TraceTimelineModel, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val base = scheme.surfaceContainer
    val flash = remember { Animatable(base) }
    LaunchedEffect(pick, base) {
        if (pick == null) return@LaunchedEffect flash.snapTo(base)
        flash.snapTo(lerp(base, scheme.primaryContainer, 0.8f))
        flash.animateTo(base, tween(400))
    }
    FlowRow(
        modifier.fillMaxWidth().testTag(TimelineDetailsTag)
            .background(flash.value, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val shown = pick?.let { facts(it, model.bounds) } ?: listOf(Fact("Slice", PickHintText))
        for (f in shown) {
            Column(Modifier.widthIn(min = 110.dp)) {
                Text(f.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(f.value, style = MaterialTheme.typography.bodyMedium)
                    if (f.pill != null) {
                        Text(
                            f.pill, style = MaterialTheme.typography.labelSmall, color = scheme.onErrorContainer,
                            modifier = Modifier.background(scheme.errorContainer, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }
    }
}
