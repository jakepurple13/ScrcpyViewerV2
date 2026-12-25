package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion

/**
 * The Devices screen's collapsible Emulators section (placement A): a header with the emulator count, New and a fold chevron,
 * then one row per AVD and new emulator, and the SDK line, or a card that says what there is to do. A start that needs a
 * download asks first. While an Android version is unused, a line under the rows offers to review them. [now] is the
 * wall clock the boot timers read.
 */
@Composable
fun EmulatorSection(
    state: EmulatorsUiState,
    onEvent: (EmulatorEvent) -> Unit,
    onChooseSdk: () -> Unit,
    modifier: Modifier = Modifier,
    motion: Boolean = !LocalReduceMotion.current,
    now: () -> Long = System::currentTimeMillis,
) {
    var creating by remember { mutableStateOf(false) }
    val expanded = state.expanded
    // The same ones as long as they are equal, so the open dialog can tell that nothing changed.
    val names = sameWhileEqual(state.takenNames)
    val downloading = sameWhileEqual(state.downloading)
    val onNew = {
        creating = true
        onEvent(EmulatorEvent.LoadVersions)
    }
    NewEmulatorDialog(
        visible = creating,
        images = state.offers,
        names = names,
        emulator = state.emulatorVersion,
        remote = state.remote,
        freeSpace = state.freeSpace,
        licensesToAccept = state.licensesToAccept,
        downloading = downloading,
        onLoad = { onEvent(EmulatorEvent.LoadVersions) },
        tools = state.tools,
        noDownloads = (state.installFolder as? InstallFolder.ReadOnly)?.let { readOnlyFolder(it.root, state.home) },
        onCreate = { new, acceptedLicenses ->
            creating = false
            onEvent(EmulatorEvent.Create(new, acceptedLicenses))
            // The new row shows up in here.
            if (!expanded) onEvent(EmulatorEvent.SetExpanded(true))
        },
        onDismiss = { creating = false },
        motion = motion,
    )
    var reviewing by remember { mutableStateOf(false) }
    AndroidVersionsDialog(
        visible = reviewing,
        versions = state.versions,
        unused = state.unused,
        deleting = state.deletingVersions,
        onDelete = { onEvent(EmulatorEvent.DeleteVersions(it)) },
        onDismiss = { reviewing = false },
        motion = motion,
    )
    var startAsked by remember { mutableStateOf<StartRequest?>(null) }
    val latest by rememberUpdatedState(state)
    val send by rememberUpdatedState(onEvent)
    // The same one each time: a new one would compose every row again.
    val rowEvents = remember {
        { event: EmulatorEvent ->
            val request = latest.askedFirst(event)
            if (request != null) startAsked = request else send(event)
        }
    }
    StartDialog(state, startAsked, onEvent, onDone = { startAsked = null }, motion)
    Column(modifier.fillMaxWidth()) {
        SectionHeader(
            // Each row of the list, so a new emulator counts from when its row is there and not again once it is made.
            count = state.rows.size + state.pending.size,
            expanded = expanded,
            onToggle = { onEvent(EmulatorEvent.SetExpanded(!expanded)) },
            onNew = onNew,
            newEnabled = state.canCreate,
            newReason = state.unsupportedReason,
            motion = motion,
        )
        val visible = remember { MutableTransitionState(expanded) }
        visible.targetState = expanded
        AnimatedVisibility(visible, enter = foldEnter(motion), exit = foldExit(motion)) {
            SectionBody(state, rowEvents, onNew, onChooseSdk, onReview = { reviewing = true }, motion, now)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionHeader(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onNew: () -> Unit,
    newEnabled: Boolean,
    newReason: String?,
    motion: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().clip(styledCorner(8.dp)).clickable(onClick = onToggle).padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Emulators", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CountPill(count, motion)
        Spacer(Modifier.weight(1f))
        Tooltip(newReason) {
            FilledTonalButton(
                onClick = onNew,
                enabled = newEnabled,
                // As tall as the chevron, so the header keeps its height.
                modifier = Modifier.height(28.dp).semantics { contentDescription = "New emulator" },
                contentPadding = PaddingValues(start = 8.dp, end = 12.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("New", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }
        val label = if (expanded) "Collapse" else "Expand"
        val angle by animateFloatAsState(chevronAngle(expanded), chevronSpec(motion), label = "emulators chevron")
        Tooltip(label) {
            IconButton(onClick = onToggle, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Filled.ExpandMore, contentDescription = label,
                    Modifier.size(18.dp).graphicsLayer { rotationZ = angle },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CountPill(count: Int, motion: Boolean) {
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 7.dp),
    ) {
        AnimatedContent(count, transitionSpec = { countTransform(motion) }, label = "emulator count") { n ->
            Text(
                n.toString(), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A start that waits for the answer to "Download Android Emulator?". */
private data class StartRequest(val avdId: String, val cold: Boolean)

/** The start [event] asks for, when its tools have to be downloaded first; null for what can be sent as it is. */
private fun EmulatorsUiState.askedFirst(event: EmulatorEvent): StartRequest? {
    if (toolsNeeded?.isEmpty() == true) return null
    return when (event) {
        is EmulatorEvent.Start -> StartRequest(event.avdId, cold = false)
        is EmulatorEvent.ColdBoot -> StartRequest(event.avdId, cold = true)
        is EmulatorEvent.Retry -> StartRequest(
            event.avdId,
            cold = (rows.firstOrNull { it.avd.id == event.avdId }?.state as? AvdState.Failed)?.cold == true,
        )
        else -> null
    }
}

@Composable
private fun StartDialog(
    state: EmulatorsUiState,
    asked: StartRequest?,
    onEvent: (EmulatorEvent) -> Unit,
    onDone: () -> Unit,
    motion: Boolean,
) {
    val row = state.rows.firstOrNull { it.avd.id == asked?.avdId }
    val open = row != null && !row.deleting && !row.wiping && row.avd.id !in state.installing
    // One that was deleted, or got its download elsewhere, has nothing left to ask.
    LaunchedEffect(open, asked) { if (asked != null && !open) onDone() }
    InstallEmulatorDialog(
        visible = open,
        name = row?.avd?.name.orEmpty(),
        tools = state.toolsNeeded,
        licensesToAccept = state.licensesToAccept,
        remote = state.remote,
        folder = state.installFolder,
        supported = state.supported,
        freeSpace = state.freeSpace,
        home = state.home,
        onLoad = { onEvent(EmulatorEvent.LoadVersions) },
        onStart = { accepted ->
            asked?.let { onEvent(EmulatorEvent.InstallAndStart(it.avdId, it.cold, accepted)) }
            onDone()
        },
        onDismiss = onDone,
        motion = motion,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tooltip(label: String?, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = { if (label != null) LabelTooltip(label) },
    ) { content() }
}
