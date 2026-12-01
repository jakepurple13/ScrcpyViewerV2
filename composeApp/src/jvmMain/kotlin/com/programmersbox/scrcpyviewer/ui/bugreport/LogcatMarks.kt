package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What a mark beside the logcat scrollbar stands for: an error, assert or crash line, or a warning. */
enum class MarkKind { Error, Warn }

/** One tick on the marks strip: its strip row ([bucket]), its [kind] and the first such line's position in `shown`. */
data class LogcatMark(val bucket: Int, val kind: MarkKind, val firstRow: Int)

/** How many rows [logcatMarks] goes through between calls to its check. */
internal const val MarksCheckEvery = 4096

/**
 * The marks for [shown] (log indexes in list order) on a strip of [buckets] rows: row `r` falls in bucket
 * `r * buckets / shown.size`, and each bucket holding an error or a warning gets one mark. Errors win over warnings in
 * a bucket; [LogcatMark.firstRow] is the first row of the winning kind. Empty when [shown] is empty or [buckets] <= 0.
 * [kindOf] gets a log index. [check] runs every [MarksCheckEvery] rows; the strip passes `ensureActive()`, so a newer
 * pass (a drag, a new filter) cancels a stale one partway through a long log.
 */
fun logcatMarks(shown: IntArray, buckets: Int, kindOf: (Int) -> MarkKind?, check: () -> Unit = {}): List<LogcatMark> {
    if (shown.isEmpty() || buckets <= 0) return emptyList()
    val out = ArrayList<LogcatMark>()
    var bucket = -1
    var firstError = -1
    var firstWarn = -1
    fun flush() {
        when {
            firstError >= 0 -> out += LogcatMark(bucket, MarkKind.Error, firstError)
            firstWarn >= 0 -> out += LogcatMark(bucket, MarkKind.Warn, firstWarn)
        }
    }
    val n = shown.size.toLong()
    for (r in shown.indices) {
        if (r > 0 && r % MarksCheckEvery == 0) check()
        val b = (r.toLong() * buckets / n).toInt()
        if (b != bucket) {
            flush()
            bucket = b
            firstError = -1
            firstWarn = -1
        }
        when (kindOf(shown[r])) {
            MarkKind.Error -> if (firstError < 0) firstError = r
            MarkKind.Warn -> if (firstWarn < 0) firstWarn = r
            null -> {}
        }
    }
    flush()
    return out
}

/** The mark of [marks] (sorted by bucket) nearest [bucket], at most [reach] buckets away; the earlier on a tie. */
fun markNear(marks: List<LogcatMark>, bucket: Int, reach: Int): LogcatMark? {
    var best: LogcatMark? = null
    for (m in marks) {
        val d = kotlin.math.abs(m.bucket - bucket)
        if (d <= reach && (best == null || d < kotlin.math.abs(best.bucket - bucket))) best = m
    }
    return best
}

/**
 * The marks a click may use: [marks] when they were worked out for [current] itself (the same array), else none. While
 * a new filter's marks are worked out the old ones still show, but their rows index the old `shown`.
 */
fun clickableMarks(computedFor: IntArray?, marks: List<LogcatMark>, current: IntArray): List<LogcatMark> =
    if (computedFor != null && computedFor === current) marks else emptyList()

/** The strip's width; the list leaves it free beside the scrollbar. */
internal val MarkStripWidth = 12.dp

private val TickHeight = 3.dp
private val TickInset = 2.dp

/** A click this many 1 dp buckets from a tick still lands on it (a tick is 3 dp tall). */
private const val TickReach = 3

/** Marks for one `shown` array on a strip of [buckets] rows. */
private class MarksFor(val shown: IntArray, val buckets: Int, val marks: List<LogcatMark>)

/**
 * The strip of error (red) and warning (amber) ticks beside the report Logcat's scrollbar: one per 1 dp row holding
 * such a line of [shown], at `index / shown.size` of its height ([logcatMarks], worked out off the UI thread whenever
 * [shown] or the height changes). Ticks fade in (150 ms) when a new [shown] arrives, at once under reduced motion
 * ([motion] false). Clicking a tick calls [onJump] with its first line's position in [shown]; hovering one says
 * "Jump to error" or "Jump to warning".
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun LogcatMarksStrip(
    shown: IntArray,
    kindOf: (Int) -> MarkKind?,
    motion: Boolean,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    var heightPx by remember { mutableIntStateOf(0) }
    val buckets = with(density) { heightPx.toDp().value.toInt() }
    val latestKind by rememberUpdatedState(kindOf)
    // Keeps the last marks while new ones are worked out, so a resize doesn't blank the strip.
    val result by produceState<MarksFor?>(null, shown, buckets) {
        value = withContext(Dispatchers.Default) { MarksFor(shown, buckets, logcatMarks(shown, buckets, latestKind, check = { ensureActive() })) }
    }
    // With motion off ticks show on the first frame; with it they start hidden and fade in.
    val alpha = remember { Animatable(if (motion) 0f else 1f) }
    val forShown = result?.shown
    LaunchedEffect(forShown) {
        if (forShown == null) return@LaunchedEffect
        if (motion) {
            alpha.snapTo(0f)
            alpha.animateTo(1f, tween(150))
        } else {
            alpha.snapTo(1f)
        }
    }
    val current by rememberUpdatedState(result)
    // pointerInput(Unit) keeps its first lambda, so it reads the newest shown through this.
    val latestShown by rememberUpdatedState(shown)
    val jump by rememberUpdatedState(onJump)
    var hoverY by remember { mutableStateOf<Float?>(null) }

    /** The mark under a pointer at [y] px, if any. */
    fun markAt(y: Float): LogcatMark? {
        val r = current ?: return null
        if (heightPx <= 0 || r.buckets <= 0) return null
        val bucket = (y / heightPx * r.buckets).toInt().coerceIn(0, r.buckets - 1)
        return markNear(clickableMarks(r.shown, r.marks, latestShown), bucket, TickReach)
    }
    val hovered = hoverY?.let { markAt(it) }
    val error = LogcatColors.level(LogLevel.Error).first
    val warn = LogcatColors.level(LogLevel.Warn).first
    val border = scheme.outlineVariant
    TooltipArea(
        tooltip = {
            when (hovered?.kind) {
                MarkKind.Error -> LabelTooltip("Jump to error")
                MarkKind.Warn -> LabelTooltip("Jump to warning")
                null -> {}
            }
        },
        modifier = modifier,
    ) {
        Canvas(
            Modifier.fillMaxSize()
                .background(scheme.surfaceContainerLow)
                .onSizeChanged { heightPx = it.height }
                .semantics { contentDescription = "Error and warning marks" }
                .pointerHoverIcon(if (hovered != null) PointerIcon.Hand else PointerIcon.Default)
                .onPointerEvent(PointerEventType.Move) { hoverY = it.changes.first().position.y }
                .onPointerEvent(PointerEventType.Exit) { hoverY = null }
                .pointerInput(Unit) { detectTapGestures { p -> markAt(p.y)?.let { jump(it.firstRow) } } },
        ) {
            drawRect(border, size = Size(1.dp.toPx(), size.height))
            val r = result ?: return@Canvas
            if (r.buckets <= 0 || r.marks.isEmpty()) return@Canvas
            val tick = TickHeight.toPx()
            val inset = TickInset.toPx()
            // Ticks start right of the 1 dp border.
            val left = 1.dp.toPx() + inset
            val width = (size.width - left - inset).coerceAtLeast(0f)
            val a = alpha.value
            for (m in r.marks) {
                val y = (m.bucket.toFloat() / r.buckets * size.height).coerceIn(0f, (size.height - tick).coerceAtLeast(0f))
                drawRect(if (m.kind == MarkKind.Error) error else warn, Offset(left, y), Size(width, tick), alpha = a)
            }
        }
    }
}
