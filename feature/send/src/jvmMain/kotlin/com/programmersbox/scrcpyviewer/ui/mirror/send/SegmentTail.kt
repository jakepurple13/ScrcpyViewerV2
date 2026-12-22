package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.send.SendEntry
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendRequest
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator

/**
 * Every segment's foot: the command [request] runs, Send and Copy command (wrapping, Send first), the result of this
 * segment's last send, and this phone's recent sends of [kind] ([detail] is each row's second line).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SegmentTail(
    state: SendState,
    kind: SendKind,
    request: SendRequest,
    canSend: Boolean,
    onSend: () -> Unit,
    motion: Boolean,
    now: () -> Long,
    detail: (SendEntry) -> String,
    /** Save as quick action: the request's name and device command; null hides the button. */
    onSave: ((name: String, command: String) -> Unit)? = null,
) {
    val sending by state.sending.collectAsState()
    val outcome by state.outcome.collectAsState()
    val recent by state.recent.collectAsState()
    val sends by state.sends.collectAsState()
    val preview = state.preview(request)
    CommandPreview(preview, motion)
    FlowRow(
        Modifier.padding(top = 12.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = onSend, enabled = canSend && !sending) {
            AnimatedContent(sending, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) }, label = "sendButton") { busy ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (busy) "Sending…" else "Send")
                }
            }
        }
        CopyButton(text = { preview }, label = "Copy command")
        if (onSave != null) {
            OutlinedButton(onClick = { onSave(request.name, request.deviceCommand()) }, enabled = canSend) {
                Icon(Icons.Filled.BookmarkAdd, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Save as quick action")
            }
        }
    }
    ResultStrip(outcome?.takeIf { it.kind == kind }?.outcome, sends, motion)
    RecentList(
        recent.filter { it.kind == kind }, detail = detail, now = now,
        onFill = state::fill, onSendAgain = state::sendAgain, onClear = state::clearRecent, motion = motion,
    )
}
