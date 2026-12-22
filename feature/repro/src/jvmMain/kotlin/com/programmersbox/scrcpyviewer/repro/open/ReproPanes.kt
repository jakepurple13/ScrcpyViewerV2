package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportLogcatScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportLogcatState
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import org.jetbrains.skia.Image as SkiaImage
import java.nio.file.Files

/** A repro window's panes. */
enum class ReproPane(val label: String) { Steps("Steps"), Logcat("Logcat"), Network("Network"), Device("Device") }

/** One row of a pane: [selected] at the playhead (a soft tint), a click seeks. */
@Composable
private fun PaneRow(selected: Boolean, motion: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint by animateColorAsState(
        if (selected) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0f),
        if (motion) tween(150) else snap(), label = "paneRow",
    )
    Box(
        Modifier.fillMaxWidth().semantics { this.selected = selected }.background(tint).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { content() }
}

/** Keeps the row at [index] in view as the playhead moves. */
@Composable
private fun follow(index: Int?, motion: Boolean) = rememberLazyListState().also { list ->
    LaunchedEffect(index) {
        if (index == null) return@LaunchedEffect
        val seen = list.layoutInfo.visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }
        if (!seen) if (motion) list.animateScrollToItem(index) else list.scrollToItem(index)
    }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The taps and keys, each with its time and who sent it, and Open as macro. */
@Composable
internal fun StepsPane(repro: OpenedRepro, timeline: ReproTimeline, onOpenAsMacro: () -> Unit, motion: Boolean) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = onOpenAsMacro, enabled = repro.steps.isNotEmpty()) { Text("Open as macro", maxLines = 1) }
        }
        if (repro.steps.isEmpty()) return@Column Empty("No taps or keys in this repro")
        val current = timeline.stepIndexAt(timeline.playheadMs)
        LazyColumn(Modifier.fillMaxSize(), state = follow(current, motion)) {
            itemsIndexed(repro.steps) { i, step ->
                PaneRow(i == current, motion, onClick = { timeline.seek(step.atMs) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(clock(step.atMs - timeline.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(step.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(step.by, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The log, through the bug report window's logcat view: it follows the playhead, a row click seeks. */
@Composable
internal fun LogcatPane(logcat: ReportLogcatState?, timeline: ReproTimeline, toast: (String) -> Unit, motion: Boolean) {
    if (logcat == null) return Empty("No log in this repro")
    // A function, not the value: only the followed row changing recomposes the log, not every frame of playback.
    val follow = remember(timeline) { { timeline.playheadMs } }
    ReportLogcatScreen(logcat, toast, motion = motion, followTimeMs = follow, onEntryTime = timeline::seek)
}

/** The captured requests, read-only: the list, and the picked one's headers and body below it. */
@Composable
internal fun NetworkPane(repro: OpenedRepro, timeline: ReproTimeline, motion: Boolean) {
    if (repro.requests.isEmpty()) return Empty("No requests in this repro")
    var picked by remember { mutableStateOf<ReproRequest?>(null) }
    val current = timeline.requestIndexAt(timeline.playheadMs)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = follow(current, motion)) {
            itemsIndexed(repro.requests) { i, r ->
                PaneRow(i == current, motion, onClick = { timeline.seek(r.atMs); picked = r }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            r.status?.toString() ?: "—", Modifier.widthIn(min = 32.dp),
                            color = if (r.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(r.method, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        Text(r.url, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        picked?.let { r ->
            Column(
                Modifier.fillMaxWidth().heightIn(max = 260.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("${r.method} ${r.url}", style = MaterialTheme.typography.titleSmall)
                Text(listOfNotNull(r.status?.let { "Status $it" } ?: "No answer", r.durationMs?.let { "$it ms" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (r.requestHeaders.isNotEmpty()) Text("Request headers", style = MaterialTheme.typography.labelMedium)
                r.requestHeaders.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                if (r.responseHeaders.isNotEmpty()) Text("Response headers", style = MaterialTheme.typography.labelMedium)
                r.responseHeaders.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                r.responseBody?.let {
                    Text("Response", style = MaterialTheme.typography.labelMedium)
                    Text(it.take(20_000), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/** Device info, the screenshot and the screen layout, as saved. */
@Composable
internal fun DevicePane(repro: OpenedRepro) {
    if (repro.device.isEmpty() && repro.screenshot == null && repro.layout.isEmpty()) return Empty("No device info in this repro")
    // Read and decoded off the UI thread; the picture appears when it is ready.
    val shot by produceState<ImageBitmap?>(null, repro.screenshot) {
        value = repro.screenshot?.let { p ->
            withContext(Dispatchers.Default) { runCatching { SkiaImage.makeFromEncoded(Files.readAllBytes(p)).toComposeImageBitmap() }.getOrNull() }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        repro.device.forEach { (k, v) ->
            // A long key or value stacks the two rather than squeezing the other.
            AdaptiveRow(
                text = { Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                control = { Text(v, style = MaterialTheme.typography.bodySmall) },
                textMin = 96.dp, gap = 12.dp, packInline = true, verticalAlignment = Alignment.Top,
            )
        }
        shot?.let {
            Text("Screenshot", style = MaterialTheme.typography.labelMedium)
            Image(it, contentDescription = "Screenshot", Modifier.fillMaxWidth().heightIn(max = 420.dp), contentScale = ContentScale.Fit)
        }
        if (repro.layout.isNotEmpty()) {
            Text("Screen layout", style = MaterialTheme.typography.labelMedium)
            repro.layout.forEach { row ->
                Text(
                    listOfNotNull(row.className.substringAfterLast('.'), row.resourceId?.substringAfter(":id/")?.let { "#$it" }, row.text?.let { "“$it”" })
                        .joinToString(" "),
                    Modifier.padding(start = (row.depth * 12).coerceAtMost(240).dp),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
