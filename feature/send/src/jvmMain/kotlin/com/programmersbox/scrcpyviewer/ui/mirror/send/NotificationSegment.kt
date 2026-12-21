package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.send.NotificationRequest
import com.programmersbox.scrcpyviewer.send.NotificationStyle
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField

/** Under this width the style picker is one menu button. */
private val STYLE_ROW_MIN = 300.dp

/** Post a test notification: title, text and style, the command it runs, Send, and this phone's recent ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationSegment(state: SendState, motion: Boolean, now: () -> Long = System::currentTimeMillis) {
    val form by state.notification.collectAsState()
    val sdk by state.sdk.collectAsState()
    val sending by state.sending.collectAsState()
    val outcome by state.outcome.collectAsState()
    val recent by state.recent.collectAsState()
    val sends by state.sends.collectAsState()
    // Read through sdk so a late answer recomposes.
    val supported = sdk.let { state.notificationsSupported }
    val editable = supported
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        AnimatedVisibility(!supported, enter = stripEnter(motion), exit = stripExit(motion)) { Notice("Needs Android 10 or newer") }
        OutlinedTextField(
            form.title, { state.edit(form.copy(title = it)) }, Modifier.fillMaxWidth(),
            enabled = editable, label = { Text("Title") }, singleLine = true,
        )
        OutlinedTextField(
            form.text, { state.edit(form.copy(text = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            enabled = editable, label = { Text("Text") }, minLines = 2,
        )
        Text("Style", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            AdaptiveSegmentedButtons(
                NotificationStyle.entries.map { SegmentOption(it, it.title) }, form.style, { state.edit(form.copy(style = it)) },
                if (maxWidth >= STYLE_ROW_MIN) ControlSize.Full else ControlSize.Menu, enabled = editable,
            )
        }
        Text(
            "Shows as “Shell” on the phone.", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
        )
        val preview = state.preview(form.request())
        CommandPreview(preview, motion)
        FlowRow(
            Modifier.padding(top = 12.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { state.send() }, enabled = state.canSend(form) && !sending) {
                AnimatedContent(
                    sending,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "sendButton",
                ) { busy ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (busy) "Sending…" else "Send")
                    }
                }
            }
            CopyButton(text = { preview }, label = "Copy command")
        }
        ResultStrip(outcome, sends, motion)
        RecentList(
            recent.filter { it.kind == SendKind.Notification },
            detail = { e -> (e.request.toRequest(e.kind) as? NotificationRequest)?.style?.title.orEmpty() },
            now = now, onFill = state::fill, onSendAgain = state::sendAgain, onClear = state::clearRecent, motion = motion,
        )
    }
}
