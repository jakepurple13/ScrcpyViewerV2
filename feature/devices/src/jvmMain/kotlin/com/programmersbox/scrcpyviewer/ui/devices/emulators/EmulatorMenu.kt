package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MenuDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion

/** The ⋮ button and its [menu]. */
@Composable
internal fun MoreButton(enabled: Boolean, initiallyOpen: Boolean, motion: Boolean, menu: @Composable (onDismiss: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(initiallyOpen) }
    val alpha by animateFloatAsState(if (enabled) 1f else MENU_ITEM_DISABLED_ALPHA, menuItemAlphaSpec(motion), label = "more button")
    Box {
        Tooltip("More") {
            IconButton(onClick = { open = !open }, enabled = enabled, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Filled.MoreVert, contentDescription = "More", Modifier.size(18.dp).graphicsLayer { this.alpha = alpha },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) { menu { open = false } }
    }
}

/**
 * Wipe data… and Delete emulator… are offered only for an AVD that is not running (Stopped or Failed), whose emulator
 * process has exited, and that is not being wiped or deleted already.
 */
internal fun canWipe(row: EmulatorRow): Boolean =
    (row.state is AvdState.Stopped || row.state is AvdState.Failed) && !row.wiping && !row.exiting && !row.deleting

/**
 * The ⋮ menu's items: the AVD id, Cold boot (Stopped or Failed only), Dismiss ([installFailed] only), the Mirror when ready and Show emulator window
 * checkboxes (which leave the menu open), a divider, Show in Finder / Show in folder, Wipe data… and Delete emulator…
 * ([onWipe] and [onDelete] open their confirm dialogs; both enabled only when [canWipe]). Cold boot comes and goes, and
 * the last two's enabled state changes, with a crossfade. Internal for screenshots (popups do not render offscreen).
 */
@Composable
fun EmulatorMenu(
    row: EmulatorRow,
    onEvent: (EmulatorEvent) -> Unit,
    onDismiss: () -> Unit,
    onWipe: () -> Unit = {},
    onDelete: () -> Unit = {},
    motion: Boolean = !LocalReduceMotion.current,
    platform: OpenPlatform = OpenPlatform.current(),
    /** While its tools are on their way, which starts it: no other start is offered. */
    installing: Boolean = false,
    /** Those couldn't be downloaded: Dismiss drops that, and leaves the emulator as it was. */
    installFailed: Boolean = false,
) {
    val id = row.avd.id
    Text(
        id, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
    val canColdBoot =
        (row.state is AvdState.Stopped || row.state is AvdState.Failed) && !row.wiping && !row.deleting && !installing
    val coldBoot = remember { MutableTransitionState(canColdBoot) }
    coldBoot.targetState = canColdBoot
    AnimatedVisibility(coldBoot, enter = menuItemEnter(motion), exit = menuItemExit(motion)) {
        DropdownMenuItem(
            text = { Text("Cold boot") },
            onClick = { onDismiss(); onEvent(EmulatorEvent.ColdBoot(id)) },
            leadingIcon = { Icon(Icons.Filled.AcUnit, contentDescription = null, Modifier.size(18.dp)) },
        )
    }
    val dismiss = remember { MutableTransitionState(installFailed) }
    dismiss.targetState = installFailed
    AnimatedVisibility(dismiss, enter = menuItemEnter(motion), exit = menuItemExit(motion)) {
        DropdownMenuItem(
            text = { Text("Dismiss") },
            onClick = { onDismiss(); onEvent(EmulatorEvent.CancelInstall(id)) },
            leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null, Modifier.size(18.dp)) },
        )
    }
    DropdownMenuItem(
        text = { Text("Mirror when ready") },
        onClick = { onEvent(EmulatorEvent.ToggleMirror(id)) },
        leadingIcon = { Checkbox(checked = row.prefs.mirrorWhenReady, onCheckedChange = null) },
    )
    DropdownMenuItem(
        text = { Text("Show emulator window") },
        onClick = { onEvent(EmulatorEvent.ToggleWindow(id)) },
        leadingIcon = { Checkbox(checked = row.prefs.showWindow, onCheckedChange = null) },
    )
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    DropdownMenuItem(
        text = { Text(revealLabel(platform)) },
        onClick = { onDismiss(); onEvent(EmulatorEvent.Reveal(id)) },
        leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null, Modifier.size(18.dp)) },
    )
    val stopped = canWipe(row)
    DangerMenuItem("Wipe data…", Icons.Filled.Replay, stopped, onClick = { onDismiss(); onWipe() }, motion)
    DangerMenuItem(
        "Delete emulator…", Icons.Filled.Delete, stopped, onClick = { onDismiss(); onDelete() }, motion,
        hint = "Stop it first".takeIf { row.state is AvdState.Running || row.state is AvdState.Booting },
    )
}

/** Always error-colored; disabled, it fades to 38 % rather than switching color in one frame. */
@Composable
internal fun DangerMenuItem(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit, motion: Boolean, hint: String? = null) {
    val alpha by animateFloatAsState(if (enabled) 1f else MENU_ITEM_DISABLED_ALPHA, menuItemAlphaSpec(motion), label = "danger item")
    val error = MaterialTheme.colorScheme.error
    DropdownMenuItem(
        text = {
            Column {
                Text(label)
                val shown = heldWhileLeaving(hint != null, hint)
                AnimatedVisibility(hint != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
                    Text(shown.orEmpty(), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = { Icon(icon, contentDescription = null, Modifier.size(18.dp)) },
        colors = MenuDefaults.itemColors(
            textColor = error, leadingIconColor = error, disabledTextColor = error, disabledLeadingIconColor = error,
        ),
        modifier = Modifier.graphicsLayer { this.alpha = alpha },
    )
}

/**
 * Confirms Wipe data for [name]: "Wipe <name>?", what it erases, Cancel and an error-colored Wipe data, in the shell of
 * [EmulatorDialog]. Esc, a click on the scrim and Cancel close it without wiping; focus starts on Cancel, so Enter there
 * cancels, and Enter on Wipe data confirms.
 */
@Composable
fun WipeDialog(
    visible: Boolean,
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
) = EmulatorDialog(visible, onDismiss, Modifier.padding(24.dp).widthIn(max = 400.dp), motion) { close ->
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Wipe $name?", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "This erases apps, accounts and files on the emulator. It can't be undone.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DangerButtons("Wipe data", onConfirm = { close(onConfirm) }, onCancel = { close(onDismiss) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}
