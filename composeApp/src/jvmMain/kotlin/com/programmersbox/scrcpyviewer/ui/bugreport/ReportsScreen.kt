package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.ShareAnchorRef
import com.programmersbox.scrcpyviewer.ui.common.rememberShareAnchor
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import kotlinx.coroutines.launch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.OpenReport
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.OvershootEasing
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path

/** The main window's toast when a report has been saved. */
const val SAVED_MESSAGE = "Saved to Downloads › Scrcpy Vwr › Bug reports"

/** The main window's toast when the user cancels a report. */
const val CANCELLED_MESSAGE = "Bug report cancelled. Nothing was saved."

/**
 * The main window's toast for a finished job: where it was saved, or why it failed. Null for a job still running, and
 * for the failure of a job started from a mirror tile or the tray (said there).
 */
fun finishedMessage(job: BugReportJob): String? = when (val state = job.state) {
    is JobState.Done -> SAVED_MESSAGE
    // A mirror tile's or the tray's job says its failure where it was started.
    is JobState.Failed -> state.message.takeIf { job.origin == ReportOrigin.MainWindow }
    else -> null
}

/** A running job's step, as its row and the mirror tile say it: "Collecting · 42%", "Copying to this computer". */
internal fun jobStepText(state: JobState): String = when (state) {
    is JobState.Collecting -> state.fraction?.let { "Collecting · ${percent(it)}%" } ?: "Collecting"
    is JobState.Copying -> "Copying to this computer"
    JobState.Opening -> "Opening"
    is JobState.Failed -> state.message
    is JobState.Done -> "Opened"
}

internal fun percent(fraction: Float): Int = (fraction * 100).toInt().coerceIn(0, 100)

/**
 * How far along a job is, for its bar and rings: the phone's fraction while collecting (null until it reports one,
 * shown indeterminate), full once collecting is done. Collecting never moves back ([com.programmersbox.scrcpyviewer.bugreport.BugReportJobs]).
 */
internal fun jobProgress(state: JobState): Float? = when (state) {
    is JobState.Collecting -> state.fraction
    else -> 1f
}

/** The rail ring's value for [jobs]: the job furthest behind among those with a known fraction; null if none has one. */
internal fun railProgress(jobs: Collection<BugReportJob>): Float? = jobs.mapNotNull { jobProgress(it.state) }.minOrNull()

/** Test tag of the expanding wrapper around [serial]'s job row. */
internal fun jobRowTag(serial: String) = "report-job-$serial"

/**
 * The Reports rail destination: Open file… and the drop hint, the reports being taken (a ring, the device, the step
 * and Cancel), the open report windows ("Open now", click to bring one forward) and Recent (click to open). One list
 * at every width, and its rows fill the width: a click opens or focuses a report window, so there is no detail pane.
 * Rows expand in and collapse out.
 */
@Composable
fun ReportsScreen(
    jobs: Map<String, BugReportJob>,
    open: List<OpenReport>,
    recent: List<Path>,
    onOpenFile: () -> Unit,
    onOpen: (Path) -> Unit,
    onFocus: (Path) -> Unit,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val launcher = rememberShareLauncher(onFailed = { message ->
        scope.launch {
            snackbar?.currentSnackbarData?.dismiss()
            snackbar?.showSnackbar(message)
        }
    })
    // One Share per row; each row hands its own zip and its own button to the sheet.
    val shareOf: (Path) -> ((ShareAnchorRef) -> Unit)? = { zip ->
        if (launcher.supported) { anchor -> launcher.share(anchor) { file(zip.toString(), "application/zip") } } else null
    }
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(ScreenPadding)) {
            AdaptiveRow(
                text = {
                    Text(
                        "Bug reports",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                control = {
                    FilledTonalButton(onClick = onOpenFile) {
                        Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open file…", maxLines = 1)
                    }
                },
                textMin = 110.dp,
            )
            Text(
                "Or drop a bug report .zip here or on a report window.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )

            // One ticker for every row; it only runs while a job does.
            val now = rememberTickingNow(jobs.isNotEmpty(), jobs.values.minOfOrNull { it.startedAtMillis } ?: 0L)
            ExpandingRows(jobs.values.sortedBy { it.deviceName }, key = { it.serial }, tag = { jobRowTag(it as String) }) { job ->
                JobRow(job, now, onCancel = { onCancel(job.serial) }, modifier = Modifier.padding(bottom = RowGap))
            }

            AnimatedVisibility(
                open.isNotEmpty(),
                enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
                exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
            ) {
                SectionLabel("Open now")
            }
            ExpandingRows(open, key = { it.zip }) { report ->
                FileRow(
                    name = report.zip.fileName.toString(),
                    detail = if (report.source == ReportSource.FromDevice) "From device" else "Imported",
                    leading = {
                        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    },
                    onClick = { onFocus(report.zip) },
                    onShare = shareOf(report.zip),
                    shareBusy = launcher.busy,
                )
            }

            SectionLabel("Recent")
            AnimatedVisibility(
                recent.isEmpty(),
                enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
                exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
            ) {
                Text(
                    "Reports you open show up here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            ExpandingRows(recent, key = { it }) { zip ->
                FileRow(
                    name = zip.fileName.toString(),
                    detail = zip.parent?.toString().orEmpty(),
                    leading = {
                        Icon(
                            Icons.AutoMirrored.Outlined.InsertDriveFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = { onOpen(zip) },
                    onShare = shareOf(zip),
                    shareBusy = launcher.busy,
                )
            }
        }
    }
}

private val ScreenPadding = 16.dp
private val RowGap = 8.dp

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

/** A report being taken: its ring, the device and step, and Cancel. */
@Composable
private fun JobRow(job: BugReportJob, now: State<Long>, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(styledCorner(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JobRing(jobProgress(job.state), size = 26.dp, stroke = 3.dp, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Column(Modifier.weight(1f)) {
            Text(
                job.deviceName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The step gives way (ellipsis) so the time always shows.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    jobStepText(job.state),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ElapsedText(
                    now, job.startedAtMillis, prefix = "· ",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        TextButton(onClick = onCancel) { Text("Cancel", maxLines = 1) }
    }
}

/** An open or recent report file: [leading] mark, the file name and a [detail] line. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun FileRow(
    name: String,
    detail: String,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
    onShare: ((ShareAnchorRef) -> Unit)? = null,
    shareBusy: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(styledCorner(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { leading() }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onShare != null) {
            val anchor = rememberShareAnchor()
            // 36 dp, the row's own content height: Share never makes a row taller.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                TooltipArea(tooltip = { LabelTooltip("Share") }) {
                    IconButton(
                        onClick = { onShare(anchor) },
                        modifier = Modifier.size(36.dp).then(anchor.modifier),
                        enabled = !shareBusy,
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share", Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/**
 * A job's progress ring: determinate at [progress], gliding to each new value (at once under reduce motion), or
 * spinning when [progress] is null. The value is read only while drawing.
 */
@Composable
internal fun JobRing(progress: Float?, size: Dp, stroke: Dp, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    if (progress == null) {
        CircularProgressIndicator(modifier.size(size), color = color, strokeWidth = stroke)
    } else {
        val reduceMotion = LocalReduceMotion.current
        val shown by animateFloatAsState(progress, if (reduceMotion) snap() else tween(PROGRESS_MILLIS, easing = LinearEasing))
        CircularProgressIndicator(
            progress = { shown },
            modifier = modifier.size(size),
            color = color,
            strokeWidth = stroke,
            trackColor = color.copy(alpha = 0.2f),
        )
    }
}

/** Progress values glide this long to each new reading. */
internal const val PROGRESS_MILLIS = 300

/**
 * The Reports rail item's ring: scales in while any report is being taken and scales away when the last one ends
 * (fades under reduce motion), keeping its last value as it leaves.
 */
@Composable
internal fun ReportsRailRing(running: Boolean, progress: Float?) {
    val reduceMotion = LocalReduceMotion.current
    val last = remember { LastProgress() }
    if (running) last.value = progress
    AnimatedVisibility(
        running,
        enter = if (reduceMotion) fadeIn(tween(120)) else scaleIn(tween(OPEN_MILLIS, easing = OvershootEasing)) + fadeIn(),
        exit = if (reduceMotion) fadeOut(tween(120)) else scaleOut(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) + fadeOut(),
    ) {
        Box(
            Modifier.size(18.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            JobRing(if (running) progress else last.value, size = 14.dp, stroke = 2.dp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** The rail ring's value while it runs, kept for its exit. Plain field: read only in the same composition. */
private class LastProgress {
    var value: Float? = null
}

/**
 * [items] in a column, each row expanding in when it arrives and collapsing out when it leaves (fading under reduce
 * motion). A leaving row keeps its last value until its collapse ends. Rows there on the first frame don't animate.
 */
@Composable
private fun <T> ExpandingRows(
    items: List<T>,
    key: (T) -> Any,
    tag: ((Any) -> String)? = null,
    row: @Composable (T) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    var shown by remember { mutableStateOf(items.map { key(it) to it }) }
    val live = items.mapTo(HashSet(), key)
    val rows = mergeRows(shown, items, key)
    SideEffect { if (shown != rows) shown = rows }
    val composed = remember { BooleanArray(1) }
    SideEffect { composed[0] = true }
    Column {
        rows.forEach { (k, item) ->
            key(k) {
                val visible = remember { MutableTransitionState(!composed[0]) }
                visible.targetState = k in live
                AnimatedVisibility(
                    visible,
                    modifier = if (tag != null) Modifier.testTag(tag(k)) else Modifier,
                    enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
                    exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
                ) {
                    row(item)
                }
                if (visible.isIdle && !visible.currentState && k !in live) {
                    SideEffect { shown = shown.filterNot { it.first == k } }
                }
            }
        }
    }
}

/**
 * The rows to show: [shown] in its order with live values from [items], rows that left kept (they are collapsing),
 * and new items inserted after the item before them in [items].
 */
internal fun <T> mergeRows(shown: List<Pair<Any, T>>, items: List<T>, key: (T) -> Any): List<Pair<Any, T>> {
    val live = items.associateBy(key)
    val out = shown.map { (k, v) -> k to (live[k] ?: v) }.toMutableList()
    var previous = -1
    for (item in items) {
        val k = key(item)
        val at = out.indexOfFirst { it.first == k }
        if (at >= 0) {
            previous = at
            continue
        }
        out.add(previous + 1, k to item)
        previous += 1
    }
    return out
}
