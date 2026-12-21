package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.glideHeightOnReflow
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import java.util.Locale
import kotlin.math.roundToInt

const val PERF_BARS_TAG = "perf-bars"
const val PERF_SEGMENT_TAG = "perf-segment"

/** The chart's top: frames this long or longer fill it. */
private const val CHART_TOP_MS = 40.0

/** Janky frames above this share colour their number red. */
internal const val JANK_WARN_PCT = 5.0

private const val DASH = "—"

/** "16.7 ms" for a 60 Hz interval, "8.3 ms" at 120 Hz. */
internal fun intervalLabel(ms: Double): String = String.format(Locale.ROOT, "%.1f ms", ms)

internal fun pctLabel(v: Double): String = String.format(Locale.ROOT, "%.1f%%", v)

/**
 * The Performance tool while on: the app in front, four stat tiles, the frame-time chart, Record trace, and the HUD's
 * mode and corner.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PerformanceSegment(state: InspectState, sheetWidth: Dp, motion: Boolean) {
    val perf = state.perf
    val reading by perf.reading.collectAsState()
    val hud by perf.hud.collectAsState()
    val corner by perf.corner.collectAsState()
    val r = reading
    val app = r?.app
    Column(
        Modifier.testTag(PERF_SEGMENT_TAG).glideHeightOnReflow(enabled = motion),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // "Nothing to measure" and the numbers fade into each other; the column glides to the new height.
        // The numbers fading out keep the last app's reading, not the empty one.
        val lastApp = remember { arrayOfNulls<PerfReading>(1) }
        if (r == null || app != null) lastApp[0] = r
        Crossfade(r != null && app == null, animationSpec = if (motion) tween(150) else snap(), label = "perf-front") { nothing ->
            if (nothing) Note("Nothing to measure: open an app on the phone.") else Numbers(lastApp[0])
        }
        OutlinedButton(onClick = { app?.let(state.onRecordTrace) }, enabled = app != null) { Text("Record trace (10 s)") }
        val size = if (sheetWidth < 300.dp) ControlSize.Menu else ControlSize.Full
        Label("Overlay on the mirror")
        AdaptiveSegmentedButtons(
            options = HudMode.entries.map { SegmentOption(it, it.name) },
            selected = hud,
            onSelect = { perf.hud.value = it },
            size = size,
            fillWidth = true,
        )
        Label("Corner")
        AdaptiveSegmentedButtons(
            options = listOf(SegmentOption(HudCorner.TopRight, "Top right"), SegmentOption(HudCorner.TopLeft, "Top left")),
            selected = corner,
            onSelect = { perf.corner.value = it },
            size = size,
            fillWidth = true,
        )
        Text(
            "The overlay is drawn by Scrcpy Vwr over the mirror, not on the phone, so it never shows in screenshots or recordings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Note(text: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Text(text, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier, warn: Boolean = false) {
    Surface(modifier, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                value,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** The last frames as bars against [CHART_TOP_MS], red over [intervalMs], with a dashed line and label at the interval. */
@Composable
private fun FrameChart(frames: List<Frame>, intervalMs: Double) {
    val ok = MaterialTheme.colorScheme.primary
    val bad = MaterialTheme.colorScheme.error
    val line = MaterialTheme.colorScheme.outline
    Column {
        Text(intervalLabel(intervalMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(110.dp).testTag(PERF_BARS_TAG)) {
            val slot = size.width / CHART_FRAMES
            val gap = (slot * 0.2f).coerceAtMost(2.dp.toPx())
            frames.takeLast(CHART_FRAMES).forEachIndexed { i, f ->
                val h = (f.ms / CHART_TOP_MS).coerceIn(0.0, 1.0).toFloat() * size.height
                drawRect(if (f.janky) bad else ok, Offset(i * slot, size.height - h), Size((slot - gap).coerceAtLeast(1f), h))
            }
            val y = size.height - (intervalMs / CHART_TOP_MS).coerceIn(0.0, 1.0).toFloat() * size.height
            drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        }
    }
}

/** The app in front, its four tiles, the stale and no-frames notes, and the frame chart. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Numbers(r: PerfReading?) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            Text(r?.app ?: "Reading…", style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
            Text(
                "Follows the app in front. Reads frames and CPU every 500 ms.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (r?.stale == true) Note("Not updating. Showing the last reading.")
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val tile = Modifier.weight(1f).widthIn(min = 90.dp)
            Tile(r?.fps?.toString() ?: DASH, "FPS", tile)
            Tile(r?.jankPct?.let(::pctLabel) ?: DASH, "Janky frames", tile, warn = (r?.jankPct ?: 0.0) > JANK_WARN_PCT)
            Tile(r?.cpuPct?.let { "${it.roundToInt()}%" } ?: DASH, "CPU", tile)
            Tile(r?.memMb?.let { "$it MB" } ?: DASH, "Memory (PSS)", tile)
        }
        if (r?.noFrameData == true) {
            Text("This app doesn't report frames to Android", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Frame time, last $CHART_FRAMES frames", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FrameChart(r?.frames.orEmpty(), r?.intervalMs ?: 16.67)
    }
}
