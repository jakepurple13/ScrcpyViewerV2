package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

const val TimelineCanvasTag = "traceTimelineCanvas"

/** The span the canvas draws (trace ns, start to end), mid-glide too; read by tests. */
val TimelineShownWindow = SemanticsPropertyKey<Pair<Double, Double>>("TimelineShownWindow")
const val NoTimelineText = "This trace has no CPU scheduling or thread slices to draw. Perfetto UI shows its counters and more."

/** Under this window width the label column folds away and lane names sit inside the tracks. */
private const val LabelsWindowDp = 520

/** Under this window width the zoom buttons drop their labels. */
private const val ButtonLabelsWindowDp = 700

private val ZoomEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** The drawn span as a model window (whole nanoseconds). */
private fun TimeAxis.window() = TimeWindow(start.toLong(), end.toLong())

/**
 * Where a drag or scroll event starts: from the drawn window while the target is one the view glides to (mid-glide
 * the screen isn't there yet, and the input snaps from what is shown); otherwise from the target itself, so several
 * events between two frames add up instead of each starting from the same drawn window.
 */
private fun startFrom(model: TraceTimelineModel, drawn: TimeAxis): TimeWindow? =
    if (model.window.value.glide) drawn.window() else null

/** A window the view is easing from (start, end) to [to]. */
private class Glide(val fromStart: Double, val fromEnd: Double, val to: TimeWindow) {
    val progress = Animatable(0f)
}

/** Values the pointer handlers read: what was last drawn. */
private class Live {
    var axis = TimeAxis(0.0, 1.0, 0f, 1f)
    var lanes: List<Lane> = emptyList()
    var header = HeaderSizes(0f, 0f)
    var index = FrameIndex(TimelineFrame())
    var maxScroll = 0f
}

/**
 * The built-in trace timeline (mockup Trace page): Zoom in / Zoom out / Fit and Open in Perfetto UI ([perfetto] false
 * turns it off), then a time ruler, the jank strip, one lane per CPU and each process's thread tracks, then the picked
 * item's details and the controls hint. ⌘/Ctrl-scroll zooms around the pointer, W/S zoom, A/D pan, drag pans, plain
 * scroll scrolls the lanes. The box is sized by the window and follows a resize in the same frame; zooms ease over
 * 260 ms (a snap under reduce motion).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun TraceTimelineView(model: TraceTimelineModel, onOpenInPerfetto: () -> Unit, perfetto: Boolean, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val windowW = with(density) { windowSize.width.toDp() }
    val windowH = with(density) { windowSize.height.toDp() }
    val loading by model.loading.collectAsState()
    val frame by model.frame.collectAsState()
    val error by model.error.collectAsState()
    val picked by model.picked.collectAsState()
    val mac = remember { OpenPlatform.current() == OpenPlatform.Mac }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val labels = windowW >= ButtonLabelsWindowDp.dp
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ZoomButton(Icons.Outlined.ZoomIn, "Zoom in", labels, model::zoomIn)
                ZoomButton(Icons.Outlined.ZoomOut, "Zoom out", labels, model::zoomOut)
                ZoomButton(Icons.Outlined.FitScreen, "Fit", labels, model::fit)
                if (loading) CircularProgressIndicator(Modifier.padding(start = 4.dp, top = 10.dp).size(16.dp), strokeWidth = 2.dp)
            }
            FilledTonalButton(onClick = onOpenInPerfetto, enabled = perfetto) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Open in Perfetto UI", Modifier.padding(start = 8.dp))
            }
        }
        if (frame.truncated) Text(ZoomInNote, style = MaterialTheme.typography.bodySmall, color = muted)
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3) }
        if (model.cpus.isEmpty() && model.tracks.isEmpty()) {
            Text(NoTimelineText, style = MaterialTheme.typography.bodyMedium, color = muted)
        } else {
            TimelineBox(model, frame, picked, windowW >= LabelsWindowDp.dp, windowH.value, reduce)
            TimelineDetails(picked, model)
            Text(timelineHint(mac), style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun ZoomButton(icon: ImageVector, label: String, withLabel: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = label },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (withLabel) 14.dp else 10.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        if (withLabel) Text(label, Modifier.padding(start = 6.dp))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TimelineBox(
    model: TraceTimelineModel,
    frame: TimelineFrame,
    picked: TimelinePick?,
    wide: Boolean,
    windowHeightDp: Float,
    reduce: Boolean,
) {
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val target by model.window.collectAsState()
    val labelWidth by layoutDp(if (wide) 150.dp else 0.dp, glide = !reduce)
    val labelPx = with(density) { labelWidth.coerceAtLeast(0.dp).toPx() }

    // The zoom eases from what is on screen to the new window; a drag (or reduce motion) lands at once.
    val shownNow = remember(model) { doubleArrayOf(target.start.toDouble(), target.end.toDouble()) }
    val glide = remember(target, reduce) { if (target.glide && !reduce) Glide(shownNow[0], shownNow[1], target) else null }
    LaunchedEffect(glide) { glide?.progress?.animateTo(1f, tween(260, easing = ZoomEase)) }
    val start: Double
    val end: Double
    if (glide == null) {
        start = target.start.toDouble(); end = target.end.toDouble()
    } else {
        val p = glide.progress.value.toDouble()
        start = glide.fromStart + (glide.to.start - glide.fromStart) * p
        end = glide.fromEnd + (glide.to.end - glide.fromEnd) * p
    }
    SideEffect { shownNow[0] = start; shownNow[1] = end }

    val sizes = with(density) { LaneSizes(cpu = 16.dp.toPx(), row = 18.dp.toPx(), header = 18.dp.toPx(), gap = 8.dp.toPx()) }
    val (lanes, contentH) = remember(model, sizes.row) { layoutLanes(model.cpus, model.tracks, sizes) }
    val header = with(density) { HeaderSizes(ruler = 22.dp.toPx(), jank = if (model.hasJank) 18.dp.toPx() else 0f) }
    val index = remember(frame) { FrameIndex(frame) }
    val maxBox = (windowHeightDp - 280f).coerceIn(240f, 760f)
    val boxH = with(density) { (header.ruler + header.jank + contentH + 6.dp.toPx()).toDp() }.coerceAtMost(maxBox.dp)
    var widthPx by remember { mutableFloatStateOf(0f) }
    var scrollY by remember(model) { mutableFloatStateOf(0f) }
    var hover by remember { mutableStateOf<Offset?>(null) }
    val live = remember(model) { Live() }
    val axis = TimeAxis(start, end, labelPx, (widthPx - labelPx - with(density) { 8.dp.toPx() }).coerceAtLeast(1f))
    val maxScroll = (contentH - (with(density) { boxH.toPx() } - header.ruler - header.jank)).coerceAtLeast(0f)
    // A taller window (or fewer lanes) may leave the last scroll past the end.
    val shownScroll = scrollY.coerceAtMost(maxScroll)
    live.axis = axis; live.lanes = lanes; live.header = header; live.index = index; live.maxScroll = maxScroll
    LaunchedEffect(axis.width) { model.setWidth(axis.width.roundToInt()) }

    val measurer = rememberTextMeasurer(cacheSize = 512)
    val dark = isDarkScheme(scheme)
    val colors = remember(scheme) {
        TimelineColors(
            palette = timelinePalette(scheme), dark = dark, labelBackground = scheme.surfaceContainerLow,
            grid = scheme.outlineVariant.copy(alpha = 0.6f), text = scheme.onSurface, muted = scheme.onSurfaceVariant,
            jank = scheme.error, frameLine = scheme.primary.copy(alpha = 0.35f), selected = scheme.onSurface,
        )
    }
    val typo = MaterialTheme.typography
    val text = remember(typo, scheme) {
        TimelineText(
            label = typo.labelSmall.copy(color = scheme.onSurface, fontSize = 11.sp),
            process = typo.labelSmall.copy(color = scheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, fontFeatureSettings = "smcp, c2sc"),
            slice = typo.labelSmall.copy(fontSize = 10.sp),
            ruler = typo.labelSmall.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
        )
    }
    val focus = remember { FocusRequester() }
    val hovered = hover?.let { hitTest(it, axis, header, lanes, shownScroll, index, model.trackByUtid) }

    Box(
        Modifier.fillMaxWidth().height(boxH).clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceContainerLowest).border(1.dp, scheme.outlineVariant, RoundedCornerShape(12.dp))
            .onSizeChanged { widthPx = it.width.toFloat() }
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                // ⌘W, Ctrl+S and the like belong to the window, not the timeline.
                if (e.type != KeyEventType.KeyDown || e.isMetaPressed || e.isCtrlPressed || e.isAltPressed) return@onKeyEvent false
                when (e.key) {
                    Key.W -> model.zoom(0.7)
                    Key.S -> model.zoom(1.4)
                    Key.A -> model.pan(-0.2)
                    Key.D -> model.pan(0.2)
                    else -> return@onKeyEvent false
                }
                true
            }
            .pointerInput(model) {
                detectTapGestures { at ->
                    focus.requestFocus()
                    val l = live
                    model.pick(hitTest(at, l.axis, l.header, l.lanes, scrollY.coerceAtMost(l.maxScroll), l.index, model.trackByUtid))
                }
            }
            .pointerInput(model) {
                detectDragGestures(onDragStart = { focus.requestFocus() }) { change, d ->
                    change.consume()
                    val a = live.axis
                    model.panBy((-d.x / a.width * a.span).toLong(), from = startFrom(model, a))
                    scrollY = (scrollY.coerceAtMost(live.maxScroll) - d.y).coerceIn(0f, live.maxScroll)
                }
            }
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val change = e.changes.firstOrNull() ?: return@onPointerEvent
                val d = change.scrollDelta
                val mods = e.keyboardModifiers
                val a = live.axis
                when {
                    mods.isMetaPressed || mods.isCtrlPressed -> {
                        // From the window on screen, landing at once: a trackpad sends many events, and the time
                        // under the pointer must stay under it through all of them.
                        val anchor = ((change.position.x - a.left) / a.width).toDouble()
                        model.zoom(1.2.pow(d.y.toDouble()), anchor, glide = false, from = startFrom(model, a))
                        change.consume()
                    }
                    mods.isShiftPressed || abs(d.x) > abs(d.y) -> {
                        val dx = if (mods.isShiftPressed && d.x == 0f) d.y else d.x
                        model.pan(dx * 0.1, glide = false, from = startFrom(model, a))
                        change.consume()
                    }
                    else -> {
                        val now = scrollY.coerceAtMost(live.maxScroll)
                        val next = (now + d.y * 48f * density.density).coerceIn(0f, live.maxScroll)
                        // At either end the page scrolls instead.
                        if (next != now) {
                            scrollY = next
                            change.consume()
                        }
                    }
                }
            }
            .onPointerEvent(PointerEventType.Move) { e -> hover = e.changes.firstOrNull()?.position }
            .onPointerEvent(PointerEventType.Exit) { hover = null },
    ) {
        Canvas(Modifier.fillMaxSize().testTag(TimelineCanvasTag).semantics { set(TimelineShownWindow, start to end) }) {
            drawTimeline(
                axis, model.bounds.start, header, lanes, shownScroll, index, picked, showFrames = model.hasJank,
                labelsInline = !wide && labelPx < 24f, colors, text, measurer,
            )
        }
        val h = hover
        if (h != null && hovered != null) HoverTip(hovered, h, widthPx)
    }
}

private val TimelinePick.merged: Int get() = when (this) {
    is TimelinePick.Sched -> slice.merged
    is TimelinePick.Slice -> slice.merged
    is TimelinePick.Jank -> 1
}

/** The hovered item's name with its thread and process, beside the pointer. */
@Composable
private fun HoverTip(pick: TimelinePick, at: Offset, boxWidth: Float) {
    val line = when (pick) {
        is TimelinePick.Sched -> listOfNotNull(pick.slice.thread ?: "Thread ${pick.slice.utid}", pick.slice.process).joinToString(" · ")
        is TimelinePick.Slice -> listOfNotNull(pick.slice.name, pick.track?.name, pick.track?.process).joinToString(" · ")
        is TimelinePick.Jank -> pick.frame.type
    } + " · " + if (pick.merged > 1) "${pick.merged} merged" else formatDurationNs(
        when (pick) {
            is TimelinePick.Sched -> pick.slice.dur
            is TimelinePick.Slice -> pick.slice.dur
            is TimelinePick.Jank -> pick.frame.dur
        },
    )
    val density = LocalDensity.current
    val maxW = 280.dp
    val left = with(density) { if (at.x + 12.dp.toPx() + maxW.toPx() > boxWidth) (at.x - 12.dp.toPx() - maxW.toPx()).coerceAtLeast(0f) else at.x + 12.dp.toPx() }
    Surface(
        Modifier.offset { IntOffset(left.roundToInt(), (at.y + 14.dp.toPx()).roundToInt()) }.widthIn(max = maxW),
        shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface, tonalElevation = 2.dp,
    ) {
        Text(line, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.inverseOnSurface, maxLines = 2)
    }
}
