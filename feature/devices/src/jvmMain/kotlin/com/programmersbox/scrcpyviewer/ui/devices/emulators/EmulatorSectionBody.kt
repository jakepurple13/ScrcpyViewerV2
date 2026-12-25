package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.io.File
import java.nio.file.Path

// What is under the Emulators section's header: the rows and the SDK line, or a card that stands in for the rows.

internal const val NOT_SUPPORTED = "Google has no Android Emulator for this computer."

internal fun wrongFolder(root: Path, home: Path?) = "${displayPath(root, home)} has other files in it, so nothing is installed there."

internal fun readOnlyFolder(root: Path, home: Path?) = "Scrcpy Vwr can't write to ${displayPath(root, home)}."

private val EmulatorsUiState.toolsThere: Boolean get() = toolsNeeded?.isEmpty() == true

/** Why nothing can be downloaded for this computer, or null when something can or nothing has to be. */
internal val EmulatorsUiState.unsupportedReason: String? get() = NOT_SUPPORTED.takeUnless { supported || toolsThere }

/** Whether New has somewhere to create in. A folder that can't be written does for what downloads no tools. */
internal val EmulatorsUiState.canCreate: Boolean
    get() = unsupportedReason == null &&
        (installFolder is InstallFolder.Ready || (installFolder is InstallFolder.ReadOnly && toolsThere))

/** The folder that keeps anything from being installed, when that matters. */
private val EmulatorsUiState.folderProblem: InstallFolder?
    get() = when (val folder = installFolder) {
        is InstallFolder.NotAnSdk -> folder
        is InstallFolder.ReadOnly -> folder.takeUnless { toolsThere }
        else -> null
    }

private enum class BodyKind { Loading, Folder, NoAvds, Rows }

/** What a body is drawn with, so an outgoing one keeps it while it fades. */
private data class Body(
    val kind: BodyKind,
    val sdk: SdkLookup?,
    val folder: InstallFolder?,
    val problem: InstallFolder?,
    val downloads: Boolean,
    val canCreate: Boolean,
    val unsupported: String?,
)

private fun body(state: EmulatorsUiState) = Body(
    kind = when {
        state.sdk == null -> BodyKind.Loading
        state.rows.isNotEmpty() || state.pending.isNotEmpty() -> BodyKind.Rows
        state.folderProblem != null -> BodyKind.Folder
        else -> BodyKind.NoAvds
    },
    sdk = state.sdk,
    folder = state.installFolder,
    problem = state.folderProblem,
    downloads = !state.toolsThere,
    canCreate = state.canCreate,
    unsupported = state.unsupportedReason,
)

@Composable
internal fun SectionBody(
    state: EmulatorsUiState,
    onEvent: (EmulatorEvent) -> Unit,
    onNew: () -> Unit,
    onChooseSdk: () -> Unit,
    onReview: () -> Unit,
    motion: Boolean,
    now: () -> Long,
) {
    AnimatedContent(
        targetState = body(state),
        contentKey = { it.kind },
        transitionSpec = { bodyTransform(motion) },
        label = "emulators body",
    ) { body ->
        Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (body.kind) {
                BodyKind.Loading -> Spacer(Modifier.height(1.dp))
                BodyKind.Folder -> {
                    body.problem?.let { FolderCard(it, state.home, onChooseSdk, motion) }
                    SdkLine(body, state.home, onChooseSdk)
                }
                BodyKind.NoAvds -> {
                    NoEmulatorsCard(body, onNew, onChooseSdk, motion)
                    UnusedVersionsNotice(state.unused, onReview, motion)
                    SdkLine(body, state.home, onChooseSdk)
                }
                BodyKind.Rows -> Column {
                    val rows = listedRows(state.rows, state.pending, state.rowKeys, state.installing)
                    AnimatedEmulatorRows(rows, motion) { listed ->
                        val image = (listed as? ListedRow.Real)?.let { state.deletableImages[it.row.avd.id] }
                        EmulatorRowItem(listed, onEvent, motion = motion, now = now, image = image, imageSize = image?.let { state.imageSizes[it.sysdir] })
                    }
                    val problem = heldWhileLeaving(body.problem != null, body.problem)
                    AnimatedVisibility(body.problem != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
                        Column(Modifier.padding(bottom = 6.dp)) { problem?.let { FolderCard(it, state.home, onChooseSdk, motion) } }
                    }
                    UnusedVersionsNotice(state.unused, onReview, motion, Modifier.padding(bottom = 6.dp))
                    SdkLine(body, state.home, onChooseSdk)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoEmulatorsCard(body: Body, onNew: () -> Unit, onChooseSdk: () -> Unit, motion: Boolean) {
    val create = "Create a virtual phone, tablet, watch or TV to use without a real device."
    EmptyCard(
        title = "No emulators yet",
        body = body.unsupported ?: if (body.downloads) "$create Scrcpy Vwr downloads what it needs from Google." else create,
        motion = motion,
    ) {
        // With no folder there is nowhere to create in: only choosing one helps.
        if (body.folder != InstallFolder.None) {
            Tooltip(body.unsupported) { CardButton("New emulator", Icons.Filled.Add, onNew, enabled = body.canCreate) }
        }
        if (body.downloads) {
            TextButton(onChooseSdk, Modifier.align(Alignment.CenterVertically)) { Text("I already have the Android SDK") }
        }
    }
}

/** A wrong folder, or one that can't be written. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderCard(folder: InstallFolder, home: Path?, onChooseSdk: () -> Unit, motion: Boolean) {
    val wrong = folder as? InstallFolder.NotAnSdk
    EmptyCard(
        title = "This isn't an Android SDK".takeIf { wrong != null },
        body = when {
            wrong != null -> wrongFolder(wrong.root, home)
            folder is InstallFolder.ReadOnly -> readOnlyFolder(folder.root, home)
            else -> return
        },
        motion = motion,
    ) { CardButton("Choose another folder", Icons.Filled.Folder, onChooseSdk) }
}

/** What stands in for the rows: a dashed box that says why there are none, with what can be done. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyCard(title: String?, body: String, motion: Boolean, buttons: @Composable FlowRowScope.() -> Unit) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier.fillMaxWidth()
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
            .then(if (motion) Modifier.animateHeight() else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        title?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
    }
}

@Composable
private fun CardButton(label: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled, contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

/**
 * Folder icon, the SDK path (home as `~`), "· emulator 37.3.9" when it has one, and Change. Nothing where there is no
 * SDK folder yet, or where the folder isn't one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SdkLine(body: Body, home: Path?, onChooseSdk: () -> Unit) {
    if (body.folder is InstallFolder.NotAnSdk) return
    val (root, version) = when (val sdk = body.sdk) {
        is SdkLookup.Found -> sdk.sdk.root to sdk.sdk.emulatorVersion
        is SdkLookup.NoEmulator -> sdk.root to null
        else -> return
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.Folder, contentDescription = null, Modifier.size(16.dp).align(Alignment.CenterVertically), tint = muted)
        Text(
            displayPath(root, home), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically),
        )
        version?.let {
            Text("· emulator $it", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.align(Alignment.CenterVertically))
        }
        TextButton(
            onClick = onChooseSdk, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.height(28.dp).align(Alignment.CenterVertically),
        ) { Text("Change", style = MaterialTheme.typography.labelMedium) }
    }
}
