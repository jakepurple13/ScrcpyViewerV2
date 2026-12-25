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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.io.File
import java.nio.file.Path
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion

/**
 * The Devices screen's collapsible Emulators section (placement A): a header with the emulator count, New and a fold chevron,
 * then one row per AVD and new emulator, and the SDK line, or the empty / error state. [now] is the wall clock the boot timers read.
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
    val found = state.sdk is SdkLookup.Found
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
        onCreate = { new, acceptedLicenses ->
            creating = false
            onEvent(EmulatorEvent.Create(new, acceptedLicenses))
            // The new row shows up in here.
            if (!expanded) onEvent(EmulatorEvent.SetExpanded(true))
        },
        onDismiss = { creating = false },
        motion = motion,
    )
    Column(modifier.fillMaxWidth()) {
        SectionHeader(
            // Each row of the list, so a new emulator counts from when its row is there and not again once it is made.
            count = if (found) state.rows.size + state.pending.size else 0,
            expanded = expanded,
            onToggle = { onEvent(EmulatorEvent.SetExpanded(!expanded)) },
            onNew = onNew,
            // Any version can be downloaded, so the SDK is all it takes.
            newEnabled = found,
            motion = motion,
        )
        val visible = remember { MutableTransitionState(expanded) }
        visible.targetState = expanded
        AnimatedVisibility(visible, enter = foldEnter(motion), exit = foldExit(motion)) {
            SectionBody(state, onEvent, onNew, onChooseSdk, motion, now)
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

private enum class BodyKind { Loading, NoSdk, NoEmulator, NoAvds, Rows }

private fun bodyKind(state: EmulatorsUiState): BodyKind = when (state.sdk) {
    null -> BodyKind.Loading
    is SdkLookup.NotFound -> BodyKind.NoSdk
    is SdkLookup.NoEmulator -> BodyKind.NoEmulator
    is SdkLookup.Found -> if (state.rows.isEmpty() && state.pending.isEmpty()) BodyKind.NoAvds else BodyKind.Rows
}

@Composable
private fun SectionBody(
    state: EmulatorsUiState,
    onEvent: (EmulatorEvent) -> Unit,
    onNew: () -> Unit,
    onChooseSdk: () -> Unit,
    motion: Boolean,
    now: () -> Long,
) {
    // Keyed by the kind, so an outgoing state keeps the lookup it was drawn with while it fades.
    AnimatedContent(
        targetState = bodyKind(state) to state.sdk,
        contentKey = { it.first },
        transitionSpec = { bodyTransform(motion) },
        label = "emulators body",
    ) { (kind, sdk) ->
        Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (kind) {
                BodyKind.Loading -> Spacer(Modifier.height(1.dp))
                BodyKind.NoSdk -> EmptyCard(
                    title = "No Android SDK found",
                    body = "Scrcpy Vwr looked in ANDROID_HOME, ANDROID_SDK_ROOT and " +
                        "${(sdk as? SdkLookup.NotFound)?.defaultPath ?: "the default folder"}. " +
                        "Install Android Studio, or choose the SDK folder.",
                    button = "Choose SDK folder", icon = Icons.Filled.Folder, onClick = onChooseSdk,
                )
                BodyKind.NoEmulator -> EmptyCard(
                    title = "Android Emulator isn't installed",
                    body = "Found the SDK at ${(sdk as? SdkLookup.NoEmulator)?.root?.let { displayPath(it, state.home) } ?: "its folder"}, " +
                        "but not its emulator. Install Android Emulator in Android Studio's SDK Manager, or choose another SDK folder.",
                    button = "Choose SDK folder", icon = Icons.Filled.Folder, onClick = onChooseSdk,
                )
                BodyKind.NoAvds -> {
                    EmptyCard(
                        title = "No emulators yet",
                        body = "Create a virtual phone, tablet, watch or TV to use without a real device.",
                        button = "New emulator", icon = Icons.Filled.Add, onClick = onNew,
                    )
                    (sdk as? SdkLookup.Found)?.let { SdkLine(it, state.home, onChooseSdk) }
                }
                BodyKind.Rows -> Column {
                    AnimatedEmulatorRows(listedRows(state.rows, state.pending, state.rowKeys), motion) { listed ->
                        val image = (listed as? ListedRow.Real)?.let { state.deletableImages[it.row.avd.id] }
                        EmulatorRowItem(listed, onEvent, motion = motion, now = now, image = image, imageSize = image?.let { state.imageSizes[it.sysdir] })
                    }
                    (sdk as? SdkLookup.Found)?.let { SdkLine(it, state.home, onChooseSdk) }
                }
            }
        }
    }
}

/** [path] with the user's [home] shown as `~`. */
internal fun displayPath(path: Path, home: Path?): String {
    if (home == null || !path.startsWith(home) || path == home) return path.toString()
    return "~" + File.separator + home.relativize(path).toString()
}

/** What stands in for the rows: a dashed box that says why there are none, with one button. */
@Composable
private fun EmptyCard(title: String, body: String, button: String, icon: ImageVector, onClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    outline,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(start = 12.dp, end = 16.dp)) {
            Icon(icon, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(button)
        }
    }
}

/** Folder icon, the SDK path (home as `~`), "· emulator 37.3.9", and Change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SdkLine(found: SdkLookup.Found, home: Path?, onChooseSdk: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.Folder, contentDescription = null, Modifier.size(16.dp).align(Alignment.CenterVertically), tint = muted)
        Text(
            displayPath(found.sdk.root, home), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically),
        )
        found.sdk.emulatorVersion?.let {
            Text("· emulator $it", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.align(Alignment.CenterVertically))
        }
        TextButton(
            onClick = onChooseSdk, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.height(28.dp).align(Alignment.CenterVertically),
        ) { Text("Change", style = MaterialTheme.typography.labelMedium) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tooltip(label: String?, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = { if (label != null) LabelTooltip(label) },
    ) { content() }
}
