package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import kotlin.math.roundToInt

const val PERF_HUD_TAG = "perf-hud"
const val PERF_HUD_TOGGLE_TAG = "perf-hud-toggle"

private val HUD_BACKGROUND = Color(0xDB0A1615)
private val HUD_TEXT = Color(0xFFE8FFFE)
private val HUD_OK = Color(0xFF7DF0B0)
private val HUD_BAD = Color(0xFFFF9C8F)
private val COMPACT_WIDTH = 112.dp
private val GRAPH_WIDTH = 200.dp
private val INSET = 8.dp
private const val GOOD_FPS = 50
private const val HUD_CHART_TOP_MS = 40.0

/**
 * The performance HUD over the mirror, in [PerfState.corner]: fps, jank, CPU and memory (Compact), plus the frame bars
 * (Graph). The HUD takes no clicks, drags or scrolls itself: they reach the phone beneath it (its top sits over the status
 * bar, which a pull-down starts from). Only its small handle at the bottom switches the two. Its width and corner move with a spring when [motion], and its width never passes
 * the view's.
 */
@Composable
fun BoxScope.PerfHud(state: PerfState, motion: Boolean) {
    val mode by state.hud.collectAsState()
    val corner by state.corner.collectAsState()
    val reading by state.reading.collectAsState()
    if (mode == HudMode.Off) return
    val widthTarget = if (mode == HudMode.Graph) GRAPH_WIDTH else COMPACT_WIDTH
    val animatedWidth by animateDpAsState(widthTarget, if (motion) layoutSpring() else snap())
    val bias by animateFloatAsState(if (corner == HudCorner.TopLeft) -1f else 1f, if (motion) layoutSpring() else snap())
    BoxWithConstraints(Modifier.matchParentSize()) {
        // The spring overshoots: clamped, so the HUD never passes the view's edge.
        val side = bias.coerceIn(-1f, 1f)
        // Capped by the view after the animation, so a window drag narrows it in the same frame.
        val width = animatedWidth.coerceAtLeast(0.dp).coerceAtMost((maxWidth - INSET * 2).coerceAtLeast(0.dp))
        val text = TextStyle(color = HUD_TEXT, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
        Column(
            Modifier.align(BiasAlignment(side, -1f))
                .padding(INSET)
                .testTag(PERF_HUD_TAG)
                .width(width)
                .clipToBounds()
                .background(HUD_BACKGROUND, RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            val r = reading
            // Stale: the phone stopped answering, so the numbers are the last good ones.
            val faded = if (r?.stale == true) Modifier.alpha(0.45f) else Modifier
            if (r != null && r.app == null) {
                Text("No app", style = text, maxLines = 1)
                return@Column
            }
            Column(faded, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val fps = r?.fps
                    Text(
                        fps?.toString() ?: "—",
                        style = text.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (fps == null) HUD_TEXT else if (fps >= GOOD_FPS) HUD_OK else HUD_BAD),
                        maxLines = 1,
                    )
                    Text("fps", style = text, maxLines = 1)
                }
                if (mode == HudMode.Graph) HudBars(r?.frames.orEmpty(), r?.intervalMs ?: 16.67)
                val jank = r?.jankPct
                HudRow("jank", jank?.let(::pctLabel) ?: "—", text, if (jank != null && jank > JANK_WARN_PCT) HUD_BAD else HUD_TEXT)
                HudRow("cpu", r?.cpuPct?.let { "${it.roundToInt()}%" } ?: "—", text)
                HudRow("mem", r?.memMb?.let { "${it}M" } ?: "—", text)
            }
            // The one control: everything else on the HUD passes pointer input through to the phone.
            Box(
                Modifier.fillMaxWidth().testTag(PERF_HUD_TOGGLE_TAG)
                    .clickable { state.hud.value = if (state.hud.value == HudMode.Graph) HudMode.Compact else HudMode.Graph },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (mode == HudMode.Graph) "▴" else "▾", style = text.copy(fontSize = 11.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun HudRow(label: String, value: String, style: TextStyle, color: Color = HUD_TEXT) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = style, maxLines = 1)
        Text(value, style = style.copy(color = color), maxLines = 1)
    }
}

@Composable
private fun HudBars(frames: List<Frame>, intervalMs: Double) {
    Box(Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val slot = size.width / CHART_FRAMES
            frames.takeLast(CHART_FRAMES).forEachIndexed { i, f ->
                val h = (f.ms / HUD_CHART_TOP_MS).coerceIn(0.0, 1.0).toFloat() * size.height
                drawRect(if (f.janky) HUD_BAD else HUD_OK, Offset(i * slot, size.height - h), Size((slot * 0.8f).coerceAtLeast(1f), h))
            }
            val y = size.height - (intervalMs / HUD_CHART_TOP_MS).coerceIn(0.0, 1.0).toFloat() * size.height
            drawLine(HUD_TEXT.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 2f)))
        }
    }
}
