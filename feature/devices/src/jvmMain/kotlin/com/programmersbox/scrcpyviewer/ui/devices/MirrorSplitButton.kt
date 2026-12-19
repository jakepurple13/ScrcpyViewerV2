package com.programmersbox.scrcpyviewer.ui.devices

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
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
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
 * Mirror, split when the phone is on USB and Wi-Fi ([both]): the main part mirrors over the primary link (USB first)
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
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose how to mirror", Modifier.size(24.dp))
            }
        }
    }
}

/**
 * The split Mirror button's menu: mirror [link] over its USB cable (the default, checked) or over Wi-Fi once. Shown
 * only for a phone on both links.
 */
@Composable
internal fun MirrorLinkMenu(
    link: LinkedDevice,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onMirrorOver: (String) -> Unit,
    /** Whether a link's serial can mirror now (a USB cable that needs approval cannot): its item is disabled if not. */
    canMirror: (String) -> Boolean = { true },
) {
    val usb = link.usb
    val wifi = link.wifi
    DropdownMenu(expanded = expanded && usb != null && wifi != null, onDismissRequest = onDismiss) {
        if (usb == null || wifi == null) return@DropdownMenu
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
        DropdownMenuItem(
            text = {
                Column {
                    Text("USB cable")
                    Text("Sharper picture, less lag.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            onClick = { onDismiss(); onMirrorOver(usb.serial) },
            enabled = canMirror(usb.serial),
            leadingIcon = { Icon(Icons.Filled.Usb, contentDescription = null, Modifier.size(18.dp)) },
            trailingIcon = if (link.primary == usb) defaultMark else null,
        )
        DropdownMenuItem(
            text = {
                Column {
                    Text("Wi-Fi")
                    Text(
                        wifi.serial, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            onClick = { onDismiss(); onMirrorOver(wifi.serial) },
            enabled = canMirror(wifi.serial),
            leadingIcon = { Icon(Icons.Filled.Wifi, contentDescription = null, Modifier.size(18.dp)) },
            trailingIcon = if (link.primary == wifi) defaultMark else null,
        )
    }
}
