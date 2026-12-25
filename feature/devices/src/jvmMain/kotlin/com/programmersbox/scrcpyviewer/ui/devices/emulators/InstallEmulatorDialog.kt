package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.NOT_SUPPORTED
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.installSpace
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.nio.file.Path

/** What the dialog goes by. */
private data class Download(
    val name: String,
    val tools: List<RemotePackage>?,
    val licensesToAccept: Map<String, License>,
    val remote: RemoteState,
    val folder: InstallFolder?,
    val supported: Boolean,
    val freeSpace: Long?,
    val home: Path?,
) {
    /** The tools turned out to be there: nothing to download, so nothing stands in the way. */
    val there: Boolean get() = tools?.isEmpty() == true

    /** The list may still come. */
    val loading: Boolean get() = tools == null && remote.isComing

    /** What keeps the download from starting, or null. */
    val problem: String?
        get() = when {
            there -> null
            folder is InstallFolder.NotAnSdk -> wrongFolder(folder.root, home)
            folder is InstallFolder.ReadOnly -> readOnlyFolder(folder.root, home)
            folder !is InstallFolder.Ready -> "No folder for the Android SDK."
            !supported -> NOT_SUPPORTED
            tools == null -> LIST_FAILED.takeUnless { loading }
            else -> shortOfSpace(installSpace(tools), freeSpace)
        }

    val sentence: String
        get() {
            val needs = "$name needs it to start."
            return when {
                there -> needs
                tools != null -> "$needs Downloads ${formatSize(tools.sumOf { it.size })} from Google."
                loading && problem == null -> "$needs Loading its size…"
                else -> needs
            }
        }
}

/**
 * Asks before [name]'s start downloads [tools]: the emulator, and platform-tools. Null tools are still loading, or could
 * not be: [onLoad] is called as it opens, and again by Retry. Empty ones turned out to be there, which leaves only Start.
 * The button is off until each license in [licensesToAccept] is accepted, and [onStart] gets those. Moves and closes like
 * [DeleteEmulatorDialog], and keeps what it showed while it closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstallEmulatorDialog(
    visible: Boolean,
    name: String,
    tools: List<RemotePackage>?,
    licensesToAccept: Map<String, License>,
    remote: RemoteState,
    folder: InstallFolder?,
    supported: Boolean,
    freeSpace: Long?,
    home: Path?,
    onLoad: () -> Unit,
    onStart: (Set<License>) -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
) {
    val shown = heldWhileLeaving(visible, Download(name, tools, licensesToAccept, remote, folder, supported, freeSpace, home))
    val load by rememberUpdatedState(onLoad)
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(400.dp), motion) { close ->
        LaunchedEffect(Unit) { load() }
        val licenses = licensesAsked(shown.tools.orEmpty(), shown.licensesToAccept)
        val ticks = rememberLicenseTicks(licenses)
        val reader = remember { LicenseReader() }
        val problem = shown.problem
        val ready = shown.there || (shown.tools != null && problem == null && ticks.covers(licenses))
        val cancelFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
        val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
        Column(Modifier.padding(24.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    "Download Android Emulator?", Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
                )
                AnimatedContent(shown.sentence, transitionSpec = { subtitleTransform(motion, rise) }, label = "download size") {
                    Text(
                        it, Modifier.fillMaxWidth().padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val said = heldWhileLeaving(problem != null, problem)
                AnimatedVisibility(problem != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
                    Column {
                        Text(
                            said.orEmpty(), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        )
                        if (said == LIST_FAILED) InlineButton(onClick = load) { Text("Retry") }
                    }
                }
                val asked = heldWhileLeaving(licenses.isNotEmpty(), licenses to ticks.texts)
                AnimatedVisibility(licenses.isNotEmpty(), enter = growEnter(motion), exit = shrinkExit(motion)) {
                    LicenseBoxes(asked.first, asked.second, ticks::tick, reader::read, motion, Modifier.padding(top = 12.dp))
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton({ close(onDismiss) }, Modifier.focusRequester(cancelFocus)) { Text("Cancel") }
                Button(
                    onClick = {
                        val accepted = licenses.toSet()
                        close { onStart(accepted) }
                    },
                    enabled = ready,
                ) {
                    AnimatedContent(
                        if (shown.there) "Start" else "Download and start",
                        transitionSpec = { subtitleTransform(motion, rise) }, label = "download button",
                    ) { Text(it) }
                }
            }
        }
        reader.Text(motion)
    }
}
