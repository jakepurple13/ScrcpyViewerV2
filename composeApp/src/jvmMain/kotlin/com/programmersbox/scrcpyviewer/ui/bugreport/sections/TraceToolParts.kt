package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.util.Locale
import kotlin.math.ceil

/** A step's circle: waiting (outline), current (pulsing outline), done (filled, a check draws in) or failed (✕). */
enum class StepMark { Waiting, Current, Done, Failed }

/** The three steps, in order. */
val ToolSteps = listOf("Download", "Check the file (SHA-256)", "Read the trace")

/** Steps 14 dp apart (user feedback on the mockup). */
@Composable
internal fun StepList(marks: List<StepMark>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ToolSteps.zip(marks).forEach { (label, mark) -> StepRow(label, mark) }
    }
}

@Composable
private fun StepRow(label: String, mark: StepMark) {
    val scheme = MaterialTheme.colorScheme
    val color by animateColorAsState(
        when (mark) {
            StepMark.Waiting -> scheme.onSurfaceVariant
            StepMark.Failed -> scheme.error
            else -> scheme.onSurface
        },
        tween(250), label = "stepText",
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StepCircle(mark)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun StepCircle(mark: StepMark) {
    val reduce = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        when (mark) {
            StepMark.Done -> scheme.primary
            StepMark.Failed -> scheme.error
            else -> Color.Transparent
        },
        tween(250), label = "stepFill",
    )
    val ring by animateColorAsState(
        when (mark) {
            StepMark.Waiting -> scheme.outline
            StepMark.Current, StepMark.Done -> scheme.primary
            StepMark.Failed -> scheme.error
        },
        tween(250), label = "stepRing",
    )
    val glyph = if (mark == StepMark.Failed) scheme.onError else scheme.onPrimary
    // The check (or ✕) draws in once per mark; under reduce motion it is there at once.
    val draw = remember(mark) { Animatable(if (reduce || (mark != StepMark.Done && mark != StepMark.Failed)) 1f else 0f) }
    LaunchedEffect(draw) { if (draw.value < 1f) draw.animateTo(1f, tween(350, delayMillis = 50)) }
    val pulse = if (mark == StepMark.Current && !reduce) {
        val t = rememberInfiniteTransition(label = "stepPulse")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "stepPulseValue").value
    } else {
        0f
    }
    Canvas(Modifier.size(18.dp)) {
        val r = size.minDimension / 2
        if (pulse > 0f) drawCircle(ring.copy(alpha = 0.2f * pulse), radius = r + 4.dp.toPx() * pulse)
        drawCircle(fill, radius = r)
        drawCircle(ring, radius = r - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        if (mark != StepMark.Done && mark != StepMark.Failed) return@Canvas
        val path = Path().apply {
            if (mark == StepMark.Done) {
                moveTo(size.width * 0.28f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.68f)
                lineTo(size.width * 0.73f, size.height * 0.36f)
            } else {
                moveTo(size.width * 0.33f, size.height * 0.33f)
                lineTo(size.width * 0.67f, size.height * 0.67f)
                moveTo(size.width * 0.67f, size.height * 0.33f)
                lineTo(size.width * 0.33f, size.height * 0.67f)
            }
        }
        val shown = if (draw.value >= 1f) path else Path().also { out ->
            val measure = PathMeasure().apply { setPath(path, false) }
            measure.getSegment(0f, measure.length * draw.value, out, true)
        }
        drawPath(shown, glyph, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The bar with "[left]" and "[right]" under it; [fraction] null is an indeterminate bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgressBlock(fraction: Float?, left: String, right: String) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val modifier = Modifier.fillMaxWidth()
        if (fraction == null) {
            LinearProgressIndicator(modifier)
        } else {
            LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = modifier)
        }
        if (left.isNotEmpty() || right.isNotEmpty()) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(left, style = MaterialTheme.typography.bodySmall, color = muted)
                Text(right, style = MaterialTheme.typography.bodySmall, color = muted, textAlign = TextAlign.End)
            }
        }
    }
}

/** Small pills, wrapping; a pill wider than the row wraps its own text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FactChips(facts: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (fact in facts) {
            Surface(shape = styledCorner(999.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(
                    fact, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** A box standing in for the timeline (Task 5 draws it). */
@Composable
internal fun TimelineSlot(facts: List<String>) {
    Surface(
        Modifier.fillMaxWidth(), shape = styledCorner(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(TimelineSlotText, style = MaterialTheme.typography.titleSmall)
            FactChips(facts)
        }
    }
}

/** "1.2 of 14.4 MB". */
internal fun megabytesOf(bytes: Long, total: Long): String =
    String.format(Locale.US, "%.1f of %.1f MB", bytes / 1e6, total / 1e6)

/** "14.4 MB". */
internal fun megabytes(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1e6)

/** "4.2 MB/s · about 6 s left", or "" before the speed is known. */
internal fun speedAndTimeLeft(bytes: Long, total: Long, bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0) return ""
    val seconds = ceil((total - bytes).coerceAtLeast(0) / bytesPerSecond.toDouble()).toLong().coerceAtLeast(1)
    val left = if (seconds < 60) "about $seconds s left" else "about ${ceil(seconds / 60.0).toLong()} min left"
    return String.format(Locale.US, "%.1f MB/s · %s", bytesPerSecond / 1e6, left)
}

/** "10.2 s recorded", "2 min 5 s recorded". */
internal fun recordedFor(durationNs: Long): String {
    val s = durationNs / 1e9
    return if (s < 60) String.format(Locale.US, "%.1f s recorded", s) else "${(s / 60).toLong()} min ${(s % 60).toLong()} s recorded"
}

/** "1 thread", "1,906 threads". */
internal fun counted(n: Int, one: String, many: String): String = String.format(Locale.US, "%,d %s", n, if (n == 1) one else many)

/** The title and body for a failed download (not Unsupported), shared by the Trace card and Settings › Tools. */
internal fun downloadFailureText(reason: com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure, bytes: Long): Pair<String, String> = when (reason) {
    com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure.ChecksumMismatch -> MismatchTitle to MismatchBody
    com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure.DiskFull -> DiskFullTitle to diskFullBody(bytes)
    com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure.Offline -> OfflineTitle to OfflineBody
    else -> OfflineTitle to OtherBody
}
