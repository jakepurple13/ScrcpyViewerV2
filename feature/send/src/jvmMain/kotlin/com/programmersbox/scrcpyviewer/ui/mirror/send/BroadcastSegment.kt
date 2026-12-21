package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.send.BroadcastRequest
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField

const val BROADCAST_COMPONENT_HINT = "Since Android 8, most apps only receive a broadcast sent to their component."

/** Send a broadcast: action, an optional receiver component (typed or picked), extras, then the shared foot. */
@Composable
fun BroadcastSegment(
    state: SendState,
    motion: Boolean,
    now: () -> Long = System::currentTimeMillis,
    onSave: ((name: String, command: String) -> Unit)? = null,
) {
    val form by state.broadcast.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        OutlinedTextField(
            form.action, { state.edit(form.copy(action = it)) }, Modifier.fillMaxWidth(),
            label = { Text("Action") }, singleLine = true,
        )
        ComponentField(
            form.component, { state.edit(state.broadcast.value.copy(component = it)) }, PickKind.Receiver, state.apps, state::components, motion,
            supporting = BROADCAST_COMPONENT_HINT, modifier = Modifier.padding(top = 8.dp),
        )
        ExtrasEditor(form.extras, { state.edit(state.broadcast.value.copy(extras = it)) }, motion)
        Spacer(Modifier.height(12.dp))
        SegmentTail(
            state, SendKind.Broadcast, form.request(), canSend = state.canSend(form), onSend = state::sendBroadcast, motion = motion, now = now,
            detail = { e -> (e.request.toRequest(e.kind) as? BroadcastRequest)?.component?.takeIf { it.isNotBlank() } ?: "Any receiver" },
            onSave = onSave,
        )
    }
}
