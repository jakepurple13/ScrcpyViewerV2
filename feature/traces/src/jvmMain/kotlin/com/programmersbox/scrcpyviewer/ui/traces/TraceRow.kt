package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.settingsKey
import com.programmersbox.scrcpyviewer.ui.bugreport.JobRing
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.traces.record.recordProgress
import com.programmersbox.scrcpyviewer.ui.traces.record.recordStepText
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The rename field's test tag. */
const val TraceRenameFieldTag = "traceRenameField"

/** A row's test tag. */
fun traceRowTag(key: TraceKey) = "traceRow:${key.settingsKey()}"

/**
 * ⌘↩ on macOS, Ctrl+Enter elsewhere (down or up): the focused row's trace opens in its own window. (⌘⇧O stays the
 * main window's Open bug report; its window-level handler sees keys before any row.)
 */
internal fun isOpenInWindowKey(event: KeyEvent, mac: Boolean = Os.isMac): Boolean =
    (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed && !event.isAltPressed &&
        (if (mac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed)

/** The shortcut as the menu shows it. */
internal fun openInWindowShortcut(mac: Boolean = Os.isMac): String = if (mac) "⌘↩" else "Ctrl+Enter"

/** When a row's trace was made: the time today, the day this year, else the day and year. */
internal fun traceWhen(at: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = at.atZone(zone)
    val today = now.atZone(zone)
    val pattern = when {
        day.toLocalDate() == today.toLocalDate() -> "HH:mm"
        day.year == today.year -> "MMM d"
        else -> "MMM d, yyyy"
    }
    return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(day)
}

internal val TraceGroup.icon: ImageVector
    get() = when (this) {
        TraceGroup.Recorded -> Icons.Outlined.Timeline
        TraceGroup.Opened -> Icons.AutoMirrored.Outlined.InsertDriveFile
        TraceGroup.InReports -> Icons.Outlined.BugReport
    }

/**
 * One trace in the list: its group's icon, the name, the [TraceEntry.detail] line and the date. Click opens it;
 * a right click calls [onMenu] (the menu lives in [menu], beside the row); ⌘↩ (Ctrl+Enter) while it has focus
 * calls [onOpenWindow]. While [renaming] the name is a text field: Enter (or leaving it) saves, Esc cancels.
 * [modifier] carries the selection look (the sliding highlight or the style's selected row).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TraceRow(
    entry: TraceEntry,
    renaming: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    onOpenWindow: () -> Unit,
    onRename: (String) -> Unit,
    onRenameCancel: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier.fillMaxWidth()
            .testTag(traceRowTag(entry.key))
            .onPointerEvent(PointerEventType.Press) { event -> if (event.buttons.isSecondaryPressed) onMenu() },
    ) {
        Row(
            modifier
                .fillMaxWidth()
                // Before clickable, so it sees the key first: the row's own Enter click never fires with ⌘ (Ctrl).
                // Up and down are both taken; the window opens on the down.
                .onPreviewKeyEvent { event ->
                    isOpenInWindowKey(event).also { if (it && event.type == KeyEventType.KeyDown) onOpenWindow() }
                }
                .clickable(enabled = !renaming, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(entry.group.icon, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                if (renaming) {
                    RenameField(entry.name, onRename, onRenameCancel)
                } else {
                    Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(traceWhen(entry.modified), style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
        }
        menu()
    }
}

/** The name as a one-line field, all of it selected, focused at once. Enter saves, Esc cancels, leaving it saves. */
@Composable
private fun RenameField(name: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    // Only one of Enter, Esc or the focus leaving ends it.
    val done = remember { booleanArrayOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    fun save() {
        if (done[0]) return
        done[0] = true
        onSave(value.text)
    }
    fun cancel() {
        if (done[0]) return
        done[0] = true
        onCancel()
    }
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth()
            .testTag(TraceRenameFieldTag)
            .focusRequester(focus)
            .onFocusChanged {
                if (it.isFocused) hadFocus = true else if (hadFocus) save()
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { save(); true }
                    Key.Escape -> { cancel(); true }
                    else -> false
                }
            }
            .border(1.dp, colors.primary, styledCorner(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** The recording row's menu item. */
const val StopNowRowText = "Stop now"

/** A recording row's test tag. */
fun recordingRowTag(serial: String) = "recordingRow:$serial"

/**
 * A trace still being recorded, at the top of Recorded: a small ring (elapsed of total, then bytes copied; spinning
 * for "Until I stop" and while opening), the phone's name and the step ([recordStepText]). It doesn't open the viewer;
 * a right click calls [onMenu] (Stop now lives in [menu], beside the row).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun RecordingRow(
    job: TraceRecordJob,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val ringColor by animateColorAsState(if (job.state is RecordState.Recording) colors.error else colors.primary, tween(250), label = "rowRing")
    Box(
        Modifier.fillMaxWidth()
            .testTag(recordingRowTag(job.serial))
            .onPointerEvent(PointerEventType.Press) { event -> if (event.buttons.isSecondaryPressed) onMenu() },
    ) {
        Row(
            modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                JobRing(recordProgress(job.state, job.options), size = 18.dp, stroke = 2.5.dp, color = ringColor)
            }
            Column(Modifier.weight(1f)) {
                Text(job.deviceName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    recordStepText(job.state, job.options),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        menu()
    }
}

/** The recording row's right-click menu: Stop now (while it records), which keeps what was recorded. */
@Composable
internal fun RecordingRowMenu(expanded: Boolean, onDismiss: () -> Unit, job: TraceRecordJob, onStop: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(StopNowRowText, maxLines = 1) },
            onClick = {
                onDismiss()
                onStop()
            },
            enabled = job.state is RecordState.Recording,
        )
    }
}
