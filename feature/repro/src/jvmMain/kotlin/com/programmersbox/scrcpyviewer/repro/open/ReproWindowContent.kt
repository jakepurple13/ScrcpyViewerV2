package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportLogcatState
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.TwoPaneMinWindowWidth
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import org.jetbrains.skia.Image as SkiaImage
import java.nio.file.Path

const val NO_VIDEO = "No video in this repro"

/**
 * A repro window's content: the note and what was left out, the [timeline] bar, the video ([frames], per mp4) and the
 * panes. From [TwoPaneMinWindowWidth] the video sits left of the panes under the timeline; narrower, the panes go
 * below the video. The switch glides on the layout spring with [motion]; a drag resize follows in the same frame.
 */
@Composable
fun ReproWindowContent(
    repro: OpenedRepro,
    timeline: ReproTimeline,
    frames: Map<Path, ReproFrames>,
    logcat: ReportLogcatState?,
    onOpenAsMacro: () -> Unit,
    motion: Boolean,
    toast: (String) -> Unit = {},
    /** Opens the repro's bug report in the bug report window; shown only when it holds one. */
    onOpenBugReport: () -> Unit = {},
) {
    // Playback: the playhead moves with the frame clock while playing, stopping at the end.
    LaunchedEffect(timeline, timeline.playing) {
        if (!timeline.playing) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (timeline.playing) {
            withFrameMillis { now ->
                timeline.step(now - last)
                last = now
            }
            if (timeline.playheadMs >= timeline.endMs) timeline.playing = false
        }
    }
    val flips = remember { LayoutFlips() }
    var pane by rememberSaveable { mutableStateOf(ReproPane.Steps) }
    // The window's keys (see reproKey) reach here when nothing under it used them: a text field keeps its own.
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    LookaheadScope {
        Layout(
            content = {
                Header(repro, onOpenBugReport)
                ReproTimelineBar(timeline)
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) { VideoArea(repro, timeline, frames) }
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = motion)) {
                    Panes(repro, timeline, logcat, pane, { pane = it }, onOpenAsMacro, motion, toast)
                }
            },
            // A press anywhere in the window takes the keys back first (a click on the timeline or a log row leaves the
            // logcat filter's focus); a text field pressed after that still takes its own focus.
            modifier = Modifier.fillMaxSize()
                .pointerInput(focus) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.type == PointerEventType.Press) runCatching { focus.requestFocus() }
                        }
                    }
                }
                .focusRequester(focus).focusable().onKeyEvent { reproKey(it, timeline, inField = logcat?.filterFocused == true) },
            measurePolicy = remember(flips) { ReproLayoutPolicy(flips) },
        )
    }
}

/** Header, timeline, video and panes: wide (video left of the panes) from [TwoPaneMinWindowWidth], else stacked. */
private class ReproLayoutPolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val w = constraints.maxWidth
        val h = if (constraints.hasBoundedHeight) constraints.maxHeight else 800.dp.roundToPx()
        val wide = w >= TwoPaneMinWindowWidth.roundToPx()
        noteShape(wide)
        val loose = Constraints(maxWidth = w)
        val header = measurables[0].measure(loose)
        val bar = measurables[1].measure(loose)
        val top = header.height + bar.height
        val rest = (h - top).coerceAtLeast(0)
        val video: androidx.compose.ui.layout.Placeable
        val panes: androidx.compose.ui.layout.Placeable
        if (wide) {
            val vw = (w * 0.42f).toInt()
            video = measurables[2].measure(Constraints.fixed(vw, rest))
            panes = measurables[3].measure(Constraints.fixed(w - vw, rest))
        } else {
            val vh = (rest * 0.4f).toInt()
            video = measurables[2].measure(Constraints.fixed(w, vh))
            panes = measurables[3].measure(Constraints.fixed(w, (rest - vh).coerceAtLeast(0)))
        }
        return layout(w, h) {
            header.place(0, 0)
            bar.place(0, header.height)
            video.place(0, top)
            if (wide) panes.place(video.width, top) else panes.place(0, top + video.height)
        }
    }
}

/** The note, and what the repro left out (at save, or here because it is from a newer app). */
@Composable
private fun Header(repro: OpenedRepro, onOpenBugReport: () -> Unit) {
    val left = repro.manifest.skipped.keys.toList() + repro.skippedOnOpen
    if (repro.manifest.note == null && left.isEmpty() && !repro.hasBugReport) return Box(Modifier.padding(top = 4.dp))
    // The note beside its button while it fits; a narrow window puts the button under the note.
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).widthIn(min = 200.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            repro.manifest.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (left.isNotEmpty()) {
                Text("Left out: ${left.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (repro.hasBugReport) OutlinedButton(onClick = onOpenBugReport) { Text("Open bug report", maxLines = 1) }
    }
}

/** The video at the playhead: its frame, a spinner while it decodes, or why there is none. */
@Composable
private fun VideoArea(repro: OpenedRepro, timeline: ReproTimeline, frames: Map<Path, ReproFrames>) {
    Box(Modifier.fillMaxSize().padding(8.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest), contentAlignment = Alignment.Center) {
        if (repro.videos.isEmpty()) return@Box Text(NO_VIDEO, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val segment = timeline.segmentAt(timeline.playheadMs)
            ?: return@Box Text(
                if (timeline.cutShortAt(timeline.playheadMs)) "Video shortened to ${shortenedLabel(frames.values.firstOrNull()?.maxSeconds ?: 120)}" else "Reconnecting…",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        val source = frames[segment.path] ?: return@Box CircularProgressIndicator()
        val loaded by source.loaded.collectAsState()
        if (!loaded) return@Box CircularProgressIndicator()
        val bytes = source.frameAt(timeline.playheadMs - segment.startMs)
        // Decoded off the UI thread; the last frame stays up until the next is ready.
        val bitmap by produceState<ImageBitmap?>(null, bytes) {
            bytes?.let { b -> value = withContext(Dispatchers.Default) { runCatching { SkiaImage.makeFromEncoded(b).toComposeImageBitmap() }.getOrNull() } }
        }
        bitmap?.let { Image(it, contentDescription = "Screen video", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun Panes(
    repro: OpenedRepro,
    timeline: ReproTimeline,
    logcat: ReportLogcatState?,
    pane: ReproPane,
    onPane: (ReproPane) -> Unit,
    onOpenAsMacro: () -> Unit,
    motion: Boolean,
    toast: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val options = remember {
            listOf(
                SegmentOption(ReproPane.Steps, ReproPane.Steps.label, Icons.Outlined.TouchApp),
                SegmentOption(ReproPane.Logcat, ReproPane.Logcat.label, Icons.AutoMirrored.Outlined.Notes),
                SegmentOption(ReproPane.Network, ReproPane.Network.label, Icons.Outlined.Language),
                SegmentOption(ReproPane.Device, ReproPane.Device.label, Icons.Outlined.PhoneAndroid),
            )
        }
        val size = if (maxWidth < 420.dp) ControlSize.Icons else ControlSize.Full
        Column(Modifier.fillMaxSize()) {
            AdaptiveSegmentedButtons(
                options, pane, onPane, size,
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fillWidth = true,
            )
            Box(Modifier.fillMaxSize()) {
                when (pane) {
                    ReproPane.Steps -> StepsPane(repro, timeline, onOpenAsMacro, motion)
                    ReproPane.Logcat -> LogcatPane(logcat, timeline, toast, motion)
                    ReproPane.Network -> NetworkPane(repro, timeline, motion)
                    ReproPane.Device -> DevicePane(repro)
                }
            }
        }
    }
}

/** [seconds] as the label's span: "2 min" for whole minutes, else "90 s". */
internal fun shortenedLabel(seconds: Int): String = if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s"
