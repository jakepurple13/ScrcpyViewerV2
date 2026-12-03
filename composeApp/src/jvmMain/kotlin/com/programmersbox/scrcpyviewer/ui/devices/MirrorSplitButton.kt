package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.remote.LinkPath
import com.programmersbox.scrcpyviewer.adb.isWifi
import com.programmersbox.scrcpyviewer.adb.Device
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Public
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button

/** The corner (percent of the height) where the Mirror part meets its arrow. */
private const val SPLIT_INNER_CORNER = 12f

/**
 * Mirror, split when the phone has two links or more ([both]): the main part mirrors over the primary link (USB first)
 * and the arrow, which grows out of it on the layout spring, opens the choice of link ([onArrow]; the menu is the
 * caller's, see [MirrorLinkMenu]). Without [motion] the arrow lands at once. [fill] stretches the main part.
 */
@Composable
internal fun MirrorSplitButton(
    both: Boolean,
    enabled: Boolean,
    onMirror: () -> Unit,
    onArrow: () -> Unit,
    motion: Boolean,
    modifier: Modifier = Modifier,
    height: Dp? = null,
    fill: Boolean = false,
    /** The arrow's content description. */
    arrowDescription: String = "Choose how to mirror",
    content: @Composable RowScope.() -> Unit,
) {
    val end by animateFloatAsState(if (both) SPLIT_INNER_CORNER else 50f, if (motion) layoutSpring() else snap(), label = "mirror corner")
    val sized = if (height != null) Modifier.height(height) else Modifier
    Row(modifier.then(sized)) {
        Button(
            onClick = onMirror,
            enabled = enabled,
            shape = RoundedCornerShape(
                topStart = CornerSize(50), bottomStart = CornerSize(50),
                topEnd = CornerSize(end.coerceAtLeast(0f).toInt()), bottomEnd = CornerSize(end.coerceAtLeast(0f).toInt()),
            ),
            modifier = (if (fill) Modifier.weight(1f) else Modifier).then(if (height != null) Modifier.fillMaxHeight() else Modifier),
            content = content,
        )
        AnimatedVisibility(
            visible = both,
            enter = expandHorizontally(if (motion) layoutSpring() else snap()) + fadeIn(if (motion) tween(150) else snap()),
            exit = shrinkHorizontally(if (motion) collapseSpring() else snap()) + fadeOut(if (motion) tween(150) else snap()),
            modifier = if (height != null) Modifier.fillMaxHeight() else Modifier,
            label = "mirror arrow",
        ) {
            Button(
                onClick = onArrow,
                enabled = enabled,
                shape = RoundedCornerShape(
                    topStart = CornerSize(SPLIT_INNER_CORNER.toInt()), bottomStart = CornerSize(SPLIT_INNER_CORNER.toInt()),
                    topEnd = CornerSize(50), bottomEnd = CornerSize(50),
                ),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.padding(start = 2.dp).then(if (height != null) Modifier.fillMaxHeight() else Modifier),
            ) {
                Icon(Icons.Filled.ArrowDropDown, contentDescription = arrowDescription, Modifier.size(24.dp))
            }
        }
    }
}

/**
 * The split Mirror button's menu: mirror [link] over any of its links once, in USB, Wi-Fi, Remote order; the default
 * (the primary link) is checked. Shown only for a phone on two links or more.
 */
@Composable
internal fun MirrorLinkMenu(
    link: LinkedDevice,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onMirrorOver: (String) -> Unit,
    /** Whether a link's serial can mirror now (a USB cable that needs approval cannot): its item is disabled if not. */
    canMirror: (String) -> Boolean = { true },
    /** A link's preset label, by serial: the Remote item names its own. */
    linkPreset: (String) -> String? = { null },
) {
    DropdownMenu(expanded = expanded && link.multi, onDismissRequest = onDismiss) {
        if (!link.multi) return@DropdownMenu
        // The link Mirror uses by default (the primary: USB unless it is not ready).
        val defaultMark = @Composable {
            Icon(Icons.Filled.Check, contentDescription = "Default", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(
            "Mirror ${deviceTitle(link.primary)} over",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        link.links.forEach { device ->
            DropdownMenuItem(
                text = {
                    Column {
                        Text(if (device.isTcp || device.remote != null) linkName(device) else "USB cable")
                        val detail = if (!device.isTcp) "Sharper picture, less lag." else linkDetail(device, linkPreset(device.serial))
                        if (detail != null) {
                            Text(
                                detail, style = MaterialTheme.typography.labelSmall,
                                fontFamily = if (device.isWifi) FontFamily.Monospace else null,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                onClick = { onDismiss(); onMirrorOver(device.serial) },
                enabled = canMirror(device.serial),
                leadingIcon = { Icon(linkIcon(device), contentDescription = null, Modifier.size(18.dp)) },
                trailingIcon = if (link.primary == device) defaultMark else null,
            )
        }
    }
}

/** A link's name in menus: "USB", "Wi-Fi" or "Remote". */
internal fun linkName(device: Device): String = when {
    device.remote != null -> "Remote"
    device.isTcp -> "Wi-Fi"
    else -> "USB"
}

/** A link's second line in menus: none for USB, the Wi-Fi serial, or the remote path and its preset. */
internal fun linkDetail(device: Device, preset: String?): String? {
    val remote = device.remote
    return when {
        remote != null -> listOfNotNull(
            when (remote.path) {
                LinkPath.Direct -> "Direct link"
                LinkPath.Relay -> "Through a relay"
                else -> null
            },
            preset,
        ).joinToString(" · ").ifEmpty { null }
        device.isTcp -> device.serial
        else -> null
    }
}

internal fun linkIcon(device: Device): ImageVector = when {
    device.remote != null -> Icons.Filled.Public
    device.isTcp -> Icons.Filled.Wifi
    else -> Icons.Filled.Usb
}
