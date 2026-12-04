package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.CompanionEdition

/** The main part's label: install or update [edition]. */
internal fun installLabel(edition: CompanionEdition, update: Boolean): String = when {
    update -> "Update companion app"
    edition == CompanionEdition.Wear -> "Install companion app (Wear OS)"
    else -> "Install companion app"
}

/**
 * The companion's split install button (spec 5.2): the main part installs (or updates) the [detected] edition; the arrow
 * opens what was detected and one item to install the other edition, with why you would. Shared by the Simple view's
 * companion card and the mirror window's Network tab.
 */
@Composable
internal fun CompanionInstallButton(
    detected: CompanionEdition,
    update: Boolean,
    busy: Boolean,
    onInstall: (CompanionEdition) -> Unit,
    motion: Boolean,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    /** The main part's text, in place of [installLabel] (the Network tab's short "Install" and "Update"). */
    label: String? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val other = if (detected == CompanionEdition.Wear) CompanionEdition.PhoneTablet else CompanionEdition.Wear
    Box(modifier) {
        MirrorSplitButton(
            both = true,
            enabled = !busy,
            onMirror = { onInstall(detected) },
            onArrow = { menu = true },
            motion = motion,
            fill = fill,
            arrowDescription = "Choose which companion to install",
        ) {
            Icon(if (update) Icons.Filled.SystemUpdateAlt else Icons.Filled.Download, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(label ?: installLabel(detected, update), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.BottomEnd)) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Text(
                    "DETECTED: " + (if (detected == CompanionEdition.Wear) "WATCH (WEAR OS)" else "PHONE OR TABLET"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                DropdownMenuItem(
                    text = {
                        Column(Modifier.widthIn(max = 300.dp)) {
                            Text(if (other == CompanionEdition.Wear) "Install the Wear OS version" else "Install the phone & tablet version")
                            Text(
                                if (other == CompanionEdition.Wear) "For a watch that reports itself as a phone. Installs the round-screen app."
                                else "For a watch without Wear OS, or one set up like a phone.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = { menu = false; onInstall(other) },
                    enabled = !busy,
                )
            }
        }
    }
}
