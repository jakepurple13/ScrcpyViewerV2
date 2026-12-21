package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.send.ActivityFlags
import com.programmersbox.scrcpyviewer.send.ActivityRequest
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedTextField

/** Under this width the flags are one menu button. */
private val FLAGS_ROW_MIN = 360.dp

/** Start an activity: component (typed or picked), action, data URI, flags, extras, then the shared foot. */
@Composable
fun ActivitySegment(
    state: SendState,
    motion: Boolean,
    now: () -> Long = System::currentTimeMillis,
    onSave: ((name: String, command: String) -> Unit)? = null,
) {
    val form by state.activity.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        ComponentField(form.component, { state.edit(state.activity.value.copy(component = it)) }, PickKind.Activity, state.apps, state::components, motion)
        OutlinedTextField(
            form.action, { state.edit(form.copy(action = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Action") }, singleLine = true,
        )
        OutlinedTextField(
            form.data, { state.edit(form.copy(data = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Data URI") }, singleLine = true,
        )
        Text("Flags", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            AdaptiveSegmentedButtons(
                ActivityFlags.entries.map { SegmentOption(it, it.title) }, form.flags, { state.edit(state.activity.value.copy(flags = it)) },
                if (maxWidth >= FLAGS_ROW_MIN) ControlSize.Full else ControlSize.Menu, wholeLabels = true,
            )
        }
        ExtrasEditor(form.extras, { state.edit(state.activity.value.copy(extras = it)) }, motion)
        Spacer(Modifier.height(12.dp))
        SegmentTail(
            state, SendKind.Activity, form.request(), canSend = state.canSend(form), onSend = state::sendActivity, motion = motion, now = now,
            detail = { e -> (e.request.toRequest(e.kind) as? ActivityRequest)?.packageName.orEmpty() },
            onSave = onSave,
        )
    }
}
