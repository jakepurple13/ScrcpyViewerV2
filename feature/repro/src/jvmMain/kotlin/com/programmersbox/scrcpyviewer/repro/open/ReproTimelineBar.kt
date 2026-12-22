package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.theme.IconButton

/** The timeline's label, for screen readers and tests. */
const val TIMELINE_LABEL = "Timeline"

/** "m:ss" for [ms]. */
internal fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/**
 * Play or pause, the time, and the timeline with its [ReproTimeline.marks]: a click or a drag moves the playhead and
 * follows the pointer in the same frame.
 */
@Composable
fun ReproTimelineBar(timeline: ReproTimeline, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val span = (timeline.endMs - timeline.startMs).coerceAtLeast(1)
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = timeline::togglePlay) {
            Icon(if (timeline.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (timeline.playing) "Pause" else "Play")
        }
        Text(
            "${clock(timeline.playheadMs - timeline.startMs)} / ${clock(span)}",
            style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, softWrap = false,
        )
        fun seekTo(x: Float, width: Int) {
            timeline.seek(timeline.startMs + (x / width.coerceAtLeast(1) * span).toLong())
        }
        Canvas(
            Modifier.weight(1f).height(36.dp)
                .semantics { contentDescription = TIMELINE_LABEL }
                .pointerInput(timeline) { detectTapGestures { seekTo(it.x, size.width) } }
                .pointerInput(timeline) {
                    detectHorizontalDragGestures(
                        onDragStart = { timeline.beginScrub(); seekTo(it.x, size.width) },
                        onDragEnd = timeline::endScrub,
                        onDragCancel = timeline::endScrub,
                    ) { change, _ -> seekTo(change.position.x, size.width) }
                },
        ) {
            val track = 6.dp.toPx()
            val mid = size.height / 2
            drawRoundRect(scheme.surfaceVariant, Offset(0f, mid - track / 2), Size(size.width, track), CornerRadius(track / 2))
            fun xOf(ms: Long) = ((ms - timeline.startMs).toFloat() / span * size.width).coerceIn(0f, size.width)
            for (m in timeline.marks) {
                val color = when (m.kind) {
                    MarkKind.Step -> scheme.primary
                    MarkKind.LogError -> Color(0xFFE8A33D)
                    MarkKind.Crash, MarkKind.FailedRequest -> scheme.error
                    MarkKind.Reconnected -> scheme.outline
                }
                val h = if (m.kind == MarkKind.Step) size.height * 0.35f else size.height * 0.6f
                drawRect(color, Offset(xOf(m.atMs) - 1.dp.toPx(), mid - h / 2), Size(2.dp.toPx(), h))
            }
            val x = xOf(timeline.playheadMs)
            drawRect(scheme.onSurface, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
            drawCircle(scheme.onSurface, 5.dp.toPx(), Offset(x, mid))
        }
    }
}

