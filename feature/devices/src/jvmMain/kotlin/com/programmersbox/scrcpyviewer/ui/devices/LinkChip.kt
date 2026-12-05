package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.collapseSpring
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** How long a link badge fades in or out while its width springs. */
private const val LINK_FADE_MILLIS = 150

/**
 * The connection chip after a phone's name. One link (or switching to Wi-Fi): today's [StatusChip]. Two links or more:
 * a badge per link in USB, Wi-Fi, Remote order: a USB icon badge, a Wi-Fi badge that carries the IP address, and a
 * Remote badge. A badge grows in and out on the layout spring as its link comes and goes, and the USB chip narrows to
 * its icon; without [motion] they land at once.
 */
@Composable
internal fun LinkChip(link: LinkedDevice, switching: Boolean, motion: Boolean, modifier: Modifier = Modifier) {
    val multi = link.multi && !switching
    // The Wi-Fi badge keeps its last address while it leaves (the link is already gone then).
    val label = link.wifi?.let(::wifiLabel)
    val shown = remember { arrayOf("") }
    if (label != null) shown[0] = label
    val fadeIn = if (motion) fadeIn(tween(LINK_FADE_MILLIS)) else fadeIn(snap())
    val fadeOut = if (motion) fadeOut(tween(LINK_FADE_MILLIS)) else fadeOut(snap())
    val enter = expandHorizontally(if (motion) layoutSpring() else snap(), expandFrom = Alignment.Start) + fadeIn
    val exit = shrinkHorizontally(if (motion) collapseSpring() else snap(), shrinkTowards = Alignment.Start) + fadeOut
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        AnimatedContent(
            targetState = if (multi) (if (link.usb != null) LeadChip.UsbBadge else LeadChip.None) else LeadChip.Status,
            transitionSpec = {
                fadeIn togetherWith fadeOut using SizeTransform(clip = true) { _, _ -> if (motion) layoutSpring<IntSize>() else snap() }
            },
            contentAlignment = Alignment.CenterStart,
            label = "usb chip",
        ) { lead ->
            when (lead) {
                LeadChip.Status -> StatusChip(chipStatus(link.primary, switching))
                LeadChip.UsbBadge -> UsbBadge()
                LeadChip.None -> Unit
            }
        }
        val description = if (shown[0] == "Wi-Fi") "Wi-Fi" else "Wi-Fi ${shown[0]}"
        AnimatedVisibility(
            visible = multi && link.wifi != null,
            enter = enter,
            exit = exit,
            modifier = Modifier.semantics { contentDescription = description },
            label = "wifi badge",
        ) {
            WifiBadge(shown[0])
        }
        AnimatedVisibility(
            visible = multi && link.remote != null,
            enter = enter,
            exit = exit,
            modifier = Modifier.semantics { contentDescription = "Remote" },
            label = "remote badge",
        ) {
            RemoteBadge()
        }
    }
}

/** What leads the chip: the one-link status chip, the USB icon badge, or nothing (a phone on Wi-Fi and Remote). */
private enum class LeadChip { Status, UsbBadge, None }

@Composable
private fun RemoteBadge() {
    Row(
        Modifier
            .clip(styledCorner(6.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(Icons.Filled.Public, contentDescription = null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
        Text("Remote", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun UsbBadge() {
    Box(
        Modifier
            .clip(styledCorner(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 5.dp, vertical = 2.dp)
            .semantics { contentDescription = "USB" },
    ) {
        Icon(Icons.Filled.Usb, contentDescription = null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WifiBadge(label: String) {
    Row(
        Modifier
            .clip(styledCorner(6.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(Icons.Filled.Wifi, contentDescription = null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, softWrap = false)
    }
}
