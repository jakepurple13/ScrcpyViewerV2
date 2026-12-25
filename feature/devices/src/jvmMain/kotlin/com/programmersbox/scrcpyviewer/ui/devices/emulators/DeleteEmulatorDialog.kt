package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

private data class DeleteTarget(val row: EmulatorRow, val image: SystemImage?, val imageSize: Long?)

/**
 * Confirms deleting [row]'s emulator. [image] is its Android version when no other emulator uses it: a checkbox, off at
 * first, offers to delete that too, and [onDelete] gets its value. [imageSize] is null until measured. Moves and
 * closes like [WipeDialog], and keeps showing the emulator while it closes.
 */
@Composable
fun DeleteEmulatorDialog(
    visible: Boolean,
    row: EmulatorRow,
    image: SystemImage?,
    imageSize: Long?,
    onDelete: (withImage: Boolean) -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
) {
    val target = heldWhileLeaving(visible, DeleteTarget(row, image, imageSize))
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(400.dp), motion) { close ->
        // Keyed: an image that goes and comes back, or another one, has to be ticked again.
        var ticked by remember(target.image) { mutableStateOf(false) }
        val withImage = ticked && target.image != null
        Column(Modifier.padding(24.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    "Delete ${target.row.avd.name}?",
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "This deletes the emulator with its apps, accounts and files. It can't be undone.",
                    Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val offered = heldWhileLeaving(target.image != null, target)
                AnimatedVisibility(target.image != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
                    offered.image?.let { ImageCheckbox(it, offered.imageSize, ticked, onChange = { ticked = it }) }
                }
                FreesLine(freedBytes(target.row.size, target.imageSize, withImage), motion)
            }
            DangerButtons(
                "Delete", onConfirm = { close { onDelete(withImage) } }, onCancel = { close(onDismiss) },
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
            )
        }
    }
}

/** What a delete frees, or null while a part of it isn't measured. */
internal fun freedBytes(emulator: Long?, image: Long?, withImage: Boolean): Long? = when {
    emulator == null || (withImage && image == null) -> null
    withImage -> emulator + image!!
    else -> emulator
}

@Composable
private fun ImageCheckbox(image: SystemImage, size: Long?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(styledCorner(6.dp))
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null)
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull("Also delete ${image.title}", size?.let(::formatSize)).joinToString(", "),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "No other emulator uses it. You can download it again.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Frees 5.6 GB". Left out while [bytes] is unknown, or too small to show as more than "0.0 MB". */
@Composable
private fun FreesLine(bytes: Long?, motion: Boolean) {
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedContent(
        bytes?.takeIf { it >= MIN_SHOWN_SIZE }?.let { "Frees ${formatSize(it)}" },
        transitionSpec = { subtitleTransform(motion, rise) },
        label = "frees",
    ) { text ->
        if (text != null) {
            Text(
                text, Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
