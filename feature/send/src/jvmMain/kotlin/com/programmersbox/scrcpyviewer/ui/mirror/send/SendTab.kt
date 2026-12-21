package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/** From this width the segments show their labels; above [SEGMENT_ICONS_FROM] icons only; below, one menu button. */
private val SEGMENT_LABELS_FROM = 440.dp
private val SEGMENT_ICONS_FROM = 220.dp

private val SendSegment.icon
    get() = when (this) {
        SendSegment.Link -> Icons.Filled.Link
        SendSegment.Notification -> Icons.Filled.Notifications
        SendSegment.Broadcast -> Icons.Filled.CellTower
        SendSegment.Activity -> Icons.AutoMirrored.Filled.OpenInNew
    }

/**
 * The Send tab: Link (today's Links tab, passed in as [link]), Notification, Broadcast and Activity. A segment slides
 * in from the side it is on; reduce motion cross-fades. Without [state] (no adb) only [link] shows.
 */
@Composable
fun SendTab(state: SendState?, motion: Boolean, link: @Composable () -> Unit) {
    if (state == null) {
        link()
        return
    }
    val segment by state.segment.collectAsState()
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            val size = when {
                maxWidth >= SEGMENT_LABELS_FROM -> ControlSize.Full
                maxWidth >= SEGMENT_ICONS_FROM -> ControlSize.Icons
                else -> ControlSize.Menu
            }
            AdaptiveSegmentedButtons(
                SendSegment.entries.map { SegmentOption(it, it.title, it.icon) }, segment, state::pick, size, fillWidth = true,
            )
        }
        AnimatedContent(
            targetState = segment,
            transitionSpec = {
                if (motion) {
                    val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(layoutSpring()) { sign * it / 3 } + fadeIn(tween(200)) togetherWith
                        slideOutHorizontally(layoutSpring()) { -sign * it / 3 } + fadeOut(tween(120)))
                        .using(SizeTransform(clip = true))
                } else {
                    fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "sendSegment",
        ) { s ->
            when (s) {
                SendSegment.Link -> link()
                SendSegment.Notification -> NotificationSegment(state, motion)
                SendSegment.Broadcast -> ComingNext(s, "Send a broadcast to an app's receiver, with extras.")
                SendSegment.Activity -> ComingNext(s, "Start one of an app's activities, with a data URI, flags and extras.")
            }
        }
    }
}

/** Broadcast and Activity until they arrive: what they'll do. */
@Composable
private fun ComingNext(s: SendSegment, what: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(s.icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Coming next", style = MaterialTheme.typography.titleMedium)
            Text(what, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
