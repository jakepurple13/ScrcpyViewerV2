package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import com.programmersbox.scrcpyviewer.remote.ParkReason
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.emulators.foldEnter
import com.programmersbox.scrcpyviewer.ui.devices.emulators.foldExit
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** True for a phone whose only connection is its remote link, parked or turned off: it waits in "Not connected". */
private fun LinkedDevice.notConnected(): Boolean {
    if (usb != null || wifi != null) return false
    val info = remote?.remote ?: return false
    return info.parked != null || !info.enabled
}

/**
 * Splits the device rows into the ones the list shows and the ones the "Not connected" section holds: a phone goes to
 * the section only when its only link is its remote one and that is parked (a disconnect someone chose) or turned off.
 * A phone also on USB or Wi-Fi keeps its row; a link that dropped by itself stays in the list, redialing.
 */
internal fun notConnected(links: List<LinkedDevice>): Pair<List<LinkedDevice>, List<LinkedDevice>> =
    links.partition { !it.notConnected() }

/**
 * A "Not connected" entry's second line: "Remote access off" when it is turned off here (even beside a stale park);
 * the failure copy after a Connect that didn't reach it; else why it was disconnected and when.
 */
internal fun notConnectedLine(info: RemoteInfo, now: Long): String {
    val parked = info.parked
    return when {
        !info.enabled -> "Remote access off"
        parked == null -> "Not reachable · seen ${seenAgo(info.lastSeen, now)}"
        parked.failed -> "Couldn't connect. Check that remote access is on on the phone, then Connect."
        else -> "${parkReasonText(parked.reason)} · ${seenAgo(parked.since, now)}"
    }
}

private fun parkReasonText(reason: ParkReason): String = when (reason) {
    ParkReason.TurnedOffOnPhone -> "Turned off on the phone"
    ParkReason.EndedOnPhone -> "Session ended on the phone"
    ParkReason.Disconnected -> "Disconnected"
}

/**
 * The collapsed "Not connected (n)" section under the device list (spec 5.11): phones whose only link is a parked or
 * turned-off remote one. Each entry shows its reason and when, Connect (dials once, by hardware serial) and ✕ (forget,
 * after a confirmation). Hidden while [links] is empty; it folds open and shut on the layout spring.
 */
@Composable
internal fun NotConnectedSection(
    links: List<LinkedDevice>,
    onConnect: (String) -> Unit,
    onForget: (String) -> Unit,
    modifier: Modifier = Modifier,
    motion: Boolean = !LocalReduceMotion.current,
    now: () -> Long = System::currentTimeMillis,
) {
    // The last non-empty list, so the section keeps its content while it folds away.
    val last = remember { arrayOf(links) }
    if (links.isNotEmpty()) last[0] = links
    val shown = remember { MutableTransitionState(links.isNotEmpty()) }
    shown.targetState = links.isNotEmpty()
    var expanded by remember { mutableStateOf(false) }
    AnimatedVisibility(shown, modifier, enter = foldEnter(motion), exit = foldExit(motion)) {
        val items = last[0]
        Column(Modifier.fillMaxWidth()) {
            SectionHeader(items.size, expanded, onToggle = { expanded = !expanded }, motion = motion)
            val open = remember { MutableTransitionState(expanded) }
            open.targetState = expanded
            AnimatedVisibility(open, enter = foldEnter(motion), exit = foldExit(motion)) {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    // Entries come and go like device rows: a phone that connects leaves, one that disconnects arrives.
                    val entries = rememberDeviceEntries(items.flatMap { it.links }, live = true)
                    entries.entries.forEach { entry ->
                        AnimatedDeviceItem(entry, onExited = entries::exited) {
                            NotConnectedEntry(
                                entry.link, onConnect, onForget, motion, now,
                                Modifier.padding(bottom = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionHeader(count: Int, expanded: Boolean, onToggle: () -> Unit, motion: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(styledCorner(8.dp)).clickable(onClick = onToggle)
            .padding(start = 4.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val angle by animateFloatAsState(
            if (expanded) 0f else -90f, if (motion) layoutSpring() else snap(), label = "not connected chevron",
        )
        Icon(
            Icons.Filled.ExpandMore, contentDescription = null,
            Modifier.size(18.dp).graphicsLayer { rotationZ = angle },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Not connected ($count)",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One phone in the section: a dashed outline, its name and line, Connect, and ✕ to forget it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotConnectedEntry(
    link: LinkedDevice,
    onConnect: (String) -> Unit,
    onForget: (String) -> Unit,
    motion: Boolean,
    now: () -> Long,
    modifier: Modifier = Modifier,
) {
    val info = link.remote?.remote ?: return
    val serial = link.hardwareSerial
    // Connecting until the park changes: it clears (the phone leaves the section) or says the dial failed.
    var connecting by remember(info.parked, info.enabled) { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val outline = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.fillMaxWidth()
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    outline,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                info.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                notConnectedLine(info, now()),
                style = MaterialTheme.typography.bodySmall,
                color = if (info.parked?.failed == true && info.enabled) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                // No line cap: the failure copy ends with what to do, so it wraps in full at any width.
            )
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = {
                connecting = true
                onConnect(serial)
            },
            enabled = !connecting,
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            AnimatedContent(
                connecting,
                transitionSpec = {
                    // The button's width follows its label on the layout spring; it snaps under reduce motion.
                    val fade = if (motion) {
                        fadeIn(tween(220, easing = EmphasizedDecelerate)) togetherWith fadeOut(tween(90))
                    } else {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    }
                    fade using SizeTransform(clip = false) { _, _ -> if (motion) layoutSpring() else snap() }
                },
                label = "connect button",
            ) { busy ->
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Connecting…", maxLines = 1)
                    }
                } else {
                    Text("Connect", maxLines = 1)
                }
            }
        }
        TooltipArea(tooltip = { LabelTooltip("Forget") }) {
            IconButton(onClick = { confirming = true }, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.Close, contentDescription = "Forget", Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Forget ${info.name}?") },
            text = { Text("You'll need to link it again to connect.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onForget(serial)
                }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}
