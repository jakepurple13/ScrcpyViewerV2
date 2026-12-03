package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.bugreport.BUG_REPORT_SDK_REASON
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.bugreport.bugReportSdkTooOld
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalBarProbe
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import com.programmersbox.scrcpyviewer.ui.common.rememberPickerGuard
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.DropHint
import com.programmersbox.scrcpyviewer.ui.mirror.DropOverlay
import com.programmersbox.scrcpyviewer.ui.mirror.acceptAsCopy
import com.programmersbox.scrcpyviewer.ui.mirror.dropPaths
import com.programmersbox.scrcpyviewer.ui.mirror.readDragData
import com.programmersbox.scrcpyviewer.ui.mirror.files.shortcutLabel
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import java.nio.file.Path
import com.programmersbox.scrcpyviewer.bugreport.sections.traceExtensions
import com.programmersbox.scrcpyviewer.ui.traces.record.canRecordTrace
import com.programmersbox.scrcpyviewer.ui.traces.record.phoneUnavailableReason

// Where a bug report starts from (other than the Reports screen): the device detail button, the main title bar's ⋮
// menu and ⌘⇧O in every window, and a report .zip dropped on the main window or a report window.

/** The menu item and picker title for opening a report file. */
const val OPEN_BUG_REPORT_LABEL = "Open bug report…"

/** The picker's title. */
private const val OPEN_BUG_REPORT_TITLE = "Open bug report"

/** The entry points' label for starting a report. */
const val TAKE_BUG_REPORT_LABEL = "Take bug report"

/** The drop overlay over a window while a report .zip is dragged over it. */
const val DROP_REPORT_LABEL = "Drop to open as a bug report"

/** The drop overlay while what is dragged holds no .zip. */
const val DROP_NOT_A_REPORT_LABEL = "Only a bug report .zip opens here"

/** The main window's drop overlay while trace files (and no report .zip) are dragged over it. */
const val DROP_TRACE_LABEL = "Drop to open in Traces"

/** The main window's drop overlay while what is dragged holds neither a report .zip nor a trace. */
const val DROP_NOT_A_REPORT_OR_TRACE_LABEL = "Only a bug report .zip or a trace file opens here"

/**
 * A running job's step in the few words a tile or a popup row has room for: "[collecting] · 42%" (or "[collecting]…"
 * before the phone reports a fraction), "Copying…", "Opening…".
 */
internal fun shortJobStep(state: JobState, collecting: String): String = when (state) {
    is JobState.Collecting -> state.fraction?.let { "$collecting · ${percent(it)}%" } ?: "$collecting…"
    is JobState.Copying -> "Copying…"
    JobState.Opening -> "Opening…"
    is JobState.Failed -> "Failed"
    is JobState.Done -> "Opened"
}

/**
 * [event] is the Open bug report shortcut (⌘⇧O on macOS, Ctrl+Shift+O elsewhere), down or up: a window that opens the
 * picker on the press also keeps the release from its content (a mirror window would send it to the phone).
 */
fun isOpenReportKey(event: KeyEvent, isMac: Boolean = Os.isMac): Boolean {
    if (event.key != Key.O || !event.isShiftPressed || event.isAltPressed) return false
    return if (isMac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
}

/**
 * Opens a report the user picks, from any window: the native picker off the UI thread (one at a time), then
 * [BugReportWindows.open]. A picker that can't show and a file that isn't a report go to [onError] (the window's
 * toast).
 */
@Composable
fun rememberOpenReportPicker(windows: BugReportWindows, onError: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val guard = rememberPickerGuard()
    val currentOnError by rememberUpdatedState(onError)
    val dialogs = remember { nativeFileDialogs { currentOnError(it) } }
    return remember(windows, scope) {
        {
            guard.launch(scope) {
                onPickerThread { dialogs.open(OPEN_BUG_REPORT_TITLE, listOf("zip"), multiple = false) }
                    .firstOrNull()?.let { windows.open(it, onError = { message -> currentOnError(message) }) }
            }
        }
    }
}

/**
 * Take bug report from the main window (device detail, title bar menu): the take-report dialog shows for the new job,
 * or again for one already running on [device]; a refusal goes to the main window's snackbar.
 */
fun takeBugReportInMainWindow(jobs: BugReportJobs, device: Device, requests: MainWindowRequests) {
    if (device.serial in jobs.jobs.value) return requests.showBugReportDialog(device.serial)
    when (val result = jobs.start(device)) {
        StartResult.Started -> requests.showBugReportDialog(device.serial)
        is StartResult.Refused -> requests.notify(result.message)
    }
}

/** A device can take a report: adb lists it ready and it isn't older than Android 7. */
fun canTakeBugReport(device: Device): Boolean = device.state == DeviceState.Device && !bugReportSdkTooOld(device.info?.sdk)

/**
 * The main window's ⋮ title bar menu: Open bug report… with its shortcut, "Take bug report on" each connected device
 * (one older than Android 7 off), "Record trace on" each connected device (one older than Android 9 off, with the
 * reason; none without [onRecordTrace]), then Settings…. The menu sits beside its button, never in a bar item.
 */
@Composable
fun MainMenuButton(
    devices: List<Device>,
    onOpenReport: () -> Unit,
    onTakeReport: (Device) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    isMac: Boolean = Os.isMac,
    onRecordTrace: ((Device) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }, Modifier.size(32.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Menu", Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(OPEN_BUG_REPORT_LABEL, maxLines = 1) },
                onClick = { open = false; onOpenReport() },
                leadingIcon = { Icon(Icons.Outlined.FileOpen, contentDescription = null, Modifier.size(18.dp)) },
                trailingIcon = {
                    Text(shortcutLabel("O", isMac, shift = true), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                },
            )
            Text(
                "Take bug report on",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            )
            val connected = devices.filter { it.state == DeviceState.Device }
            if (connected.isEmpty()) {
                DropdownMenuItem(text = { Text("No device connected", maxLines = 1) }, onClick = {}, enabled = false)
            }
            connected.forEach { device ->
                DropdownMenuItem(
                    text = { Text(deviceTitle(device), maxLines = 1) },
                    onClick = { open = false; onTakeReport(device) },
                    enabled = canTakeBugReport(device),
                    leadingIcon = { Icon(Icons.Filled.PhoneAndroid, contentDescription = null, Modifier.size(18.dp)) },
                )
            }
            if (onRecordTrace != null) {
                Text(
                    "Record trace on",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                )
                if (connected.isEmpty()) {
                    DropdownMenuItem(text = { Text("No device connected", maxLines = 1) }, onClick = {}, enabled = false)
                }
                connected.forEach { device ->
                    // A phone older than Android 9 is listed, off, with the reason under its name.
                    val reason = phoneUnavailableReason(device)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(deviceTitle(device), maxLines = 1)
                                if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        },
                        onClick = { open = false; onRecordTrace(device) },
                        enabled = canRecordTrace(device),
                        leadingIcon = { Icon(Icons.Outlined.Timeline, contentDescription = null, Modifier.size(18.dp)) },
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(text = { Text("Settings…", maxLines = 1) }, onClick = { open = false; onSettings() })
        }
    }
}

/**
 * The device detail's Take bug report button: the bug icon, or while a report runs on [device] its ring and step
 * ("Collecting · 42%"; a click then shows its dialog again). Off for a device that isn't ready, and for one older than
 * Android 7 with the reason as its tooltip (none without [tooltip]: a bar's measuring copy). With [fill] the button
 * fills the size [modifier] gives it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TakeBugReportButton(
    device: Device,
    job: BugReportJob?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    tooltip: Boolean = true,
) {
    val tooOld = bugReportSdkTooOld(device.info?.sdk)
    val button = @Composable { buttonModifier: Modifier ->
        OutlinedButton(onClick = onClick, enabled = job != null || canTakeBugReport(device), modifier = buttonModifier) {
            // A bar's measuring copy (LocalBarProbe) runs no effects: the plain icon, the ring's size, stands in.
            if (job != null && !LocalBarProbe.current) {
                JobRing(jobProgress(job.state), size = 18.dp, stroke = 2.dp, color = LocalContentColor.current)
            } else {
                Icon(Icons.Outlined.BugReport, contentDescription = null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(job?.let { shortJobStep(it.state, "Collecting") } ?: TAKE_BUG_REPORT_LABEL, maxLines = 1)
        }
    }
    if (tooltip && tooOld && job == null) {
        TooltipArea(tooltip = { LabelTooltip(BUG_REPORT_SDK_REASON) }, modifier = modifier) {
            button(if (fill) Modifier.fillMaxSize() else Modifier)
        }
    } else {
        button(modifier)
    }
}

/** What the drop overlay says: [allowed] when the drag holds a report .zip. */
data class ReportDropHint(val label: String, val allowed: Boolean)

/** The `.zip` files of [paths], in order. */
fun zipsIn(paths: List<Path>): List<Path> = paths.filter { it.fileName?.toString()?.endsWith(".zip", ignoreCase = true) == true }

/** The Perfetto trace files of [paths] (.perfetto-trace, .pftrace, .trace), in order. */
fun tracesIn(paths: List<Path>): List<Path> =
    paths.filter { p -> val n = p.fileName?.toString()?.lowercase().orEmpty(); traceExtensions.any { n.endsWith(it) } }

/**
 * A window's drop target for report files (the main window, report windows): files dragged over it show [hint];
 * a drop of any `.zip` gives them to [onZips], copying (never moving) them. With [onTraces] (the main window), the
 * drop's trace files go there too. Runs on the UI thread.
 */
@Stable
@OptIn(ExperimentalComposeUiApi::class)
class ReportZipDropTarget internal constructor(
    private val onZips: (List<Path>) -> Unit,
    private val onTraces: ((List<Path>) -> Unit)? = null,
    /** Reads the drag's data (tests pass their own). */
    private val read: (DragAndDropEvent) -> DragData?,
) : DragAndDropTarget {
    constructor(onZips: (List<Path>) -> Unit) : this(onZips, null, ::readDragData)

    /** The overlay to show; null when nothing is dragged over the window. */
    var hint by mutableStateOf<ReportDropHint?>(null)
        private set

    /** `shouldStartDragAndDrop`: only drags that carry files. */
    fun accepts(event: DragAndDropEvent): Boolean = runCatching { read(event) is DragData.FilesList }.getOrDefault(false)

    override fun onStarted(event: DragAndDropEvent) = track(event)

    override fun onEntered(event: DragAndDropEvent) = track(event)

    override fun onExited(event: DragAndDropEvent) {
        hint = null
    }

    override fun onEnded(event: DragAndDropEvent) {
        hint = null
    }

    override fun onDrop(event: DragAndDropEvent): Boolean {
        hint = null
        val paths = dropPaths(event, read).orEmpty()
        val zips = zipsIn(paths)
        val traces = if (onTraces != null) tracesIn(paths) else emptyList()
        if (zips.isEmpty() && traces.isEmpty()) return false
        event.acceptAsCopy()
        if (zips.isNotEmpty()) onZips(zips)
        if (traces.isNotEmpty()) onTraces?.invoke(traces)
        return true
    }

    private fun track(event: DragAndDropEvent) {
        // Some platforms tell the files only at the drop: then the overlay offers it.
        val paths = dropPaths(event, read)
        hint = when {
            paths == null || zipsIn(paths).isNotEmpty() -> ReportDropHint(DROP_REPORT_LABEL, allowed = true)
            onTraces == null -> ReportDropHint(DROP_NOT_A_REPORT_LABEL, allowed = false)
            tracesIn(paths).isNotEmpty() -> ReportDropHint(DROP_TRACE_LABEL, allowed = true)
            else -> ReportDropHint(DROP_NOT_A_REPORT_OR_TRACE_LABEL, allowed = false)
        }
    }
}

/** The main window's drop target: report zips go to [onZips], trace files to [onTraces]. */
@OptIn(ExperimentalComposeUiApi::class)
fun mainWindowDropTarget(onZips: (List<Path>) -> Unit, onTraces: (List<Path>) -> Unit): ReportZipDropTarget =
    ReportZipDropTarget(onZips, onTraces, ::readDragData)

/** Makes this a drop target for report files through [target]; show [ReportDropOverlay] over the same area. */
fun Modifier.reportZipDrop(target: ReportZipDropTarget): Modifier =
    dragAndDropTarget(shouldStartDragAndDrop = target::accepts, target = target)

/** The overlay while files are dragged over the window: it fades in and out, keeping its last words as it leaves. */
@Composable
fun ReportDropOverlay(target: ReportZipDropTarget, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val hint = target.hint
    val last = remember { arrayOfNulls<ReportDropHint>(1) }
    if (hint != null) last[0] = hint
    AnimatedVisibility(
        hint != null,
        modifier = modifier,
        enter = fadeIn(tween(if (reduceMotion) 120 else 180)),
        exit = fadeOut(tween(if (reduceMotion) 120 else 150)),
    ) {
        val shown = last[0] ?: return@AnimatedVisibility
        DropOverlay(DropHint(shown.label, kind = null, allowed = shown.allowed))
    }
}
