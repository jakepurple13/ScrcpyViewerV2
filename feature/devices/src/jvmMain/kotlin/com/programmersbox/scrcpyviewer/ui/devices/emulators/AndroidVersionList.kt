package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import java.nio.file.Path

/** How many Android versions are listed before "Older versions". */
private const val NEWEST_VERSIONS = 3

/** What the version list shows: [images], and whether some are folded away. [none] is said when there are no images. */
private data class ShownVersions(val images: List<SystemImage>, val folded: Boolean, val none: String?)

/** The version row with keyboard focus. [row] tells apart the ones in a list that comes and in one that goes. */
private class FocusedVersion {
    var row: Any? = null
    var api: ApiLevel? = null
}

/**
 * The Android versions that fit [form]: the newest three and the picked one until [all], then every one. While the
 * versions to download aren't there ([remote]), a line at the end says so, alone when nothing is installed. With
 * [noDownloads] none will come, and that is said when nothing is installed.
 *
 * Unfolding removes the button that had focus, so the first version it reveals takes it. A version keeps focus when the
 * list around it changes.
 */
@Composable
internal fun VersionList(
    form: NewEmulatorForm,
    images: List<SystemImage>,
    all: Boolean,
    onOlder: () -> Unit,
    onPick: (SystemImage) -> Unit,
    remote: RemoteState,
    onLoad: () -> Unit,
    motion: Boolean,
    downloading: Set<Path> = emptySet(),
    noDownloads: String? = null,
) {
    val none = noDownloads ?: noVersions(form).takeIf { remote == RemoteState.Loaded }
    Column(Modifier.fillMaxWidth()) {
        Versions(form, images, all, onOlder, onPick, none, motion, downloading)
        RemoteLine(if (noDownloads == null) remote else RemoteState.Loaded, below = form.choices(images).isNotEmpty(), onLoad, motion)
    }
}

@Composable
private fun Versions(
    form: NewEmulatorForm,
    images: List<SystemImage>,
    all: Boolean,
    onOlder: () -> Unit,
    onPick: (SystemImage) -> Unit,
    none: String?,
    motion: Boolean,
    downloading: Set<Path>,
) {
    val choices = form.choices(images)
    val shown = if (all) choices else choices.filterIndexed { i, image -> i < NEWEST_VERSIONS || image == form.image }
    var revealed by remember { mutableStateOf<SystemImage?>(null) }
    val focused = remember { FocusedVersion() }
    AnimatedContent(
        ShownVersions(shown, folded = shown.size < choices.size, none = none.takeIf { choices.isEmpty() }),
        transitionSpec = { bodyTransform(motion) },
        label = "android versions",
    ) { versions ->
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (versions.none != null) {
                Text(versions.none, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            versions.images.forEach { image ->
                // A list on its way out may still be clicked, on an image that is no longer a choice.
                val focus = remember { FocusRequester() }
                VersionRow(
                    image, needed = needsNewerEmulator(image, form.emulator, form.tools), selected = image == form.image,
                    onClick = { if (image in choices) onPick(image) }, motion,
                    Modifier.focusRequester(focus).onFocusChanged {
                        if (it.isFocused) {
                            focused.row = focus
                            focused.api = image.api
                        } else if (focused.row == focus) {
                            focused.row = null
                            focused.api = null
                        }
                    },
                    downloading = image.isIn(downloading),
                )
                LaunchedEffect(Unit) {
                    if (image == revealed || image.api == focused.api) runCatching { focus.requestFocus() }
                    if (image == revealed) revealed = null
                }
            }
            if (versions.folded) {
                InlineButton(
                    onClick = {
                        revealed = choices.firstOrNull { it !in shown && needsNewerEmulator(it, form.emulator, form.tools) == null }
                        onOlder()
                    },
                ) { Text("Older versions") }
            }
        }
    }
}

/** Whether it is one of the [downloading] folders. An installed one never is. */
internal fun SystemImage.isIn(downloading: Set<Path>): Boolean = download != null && dir in downloading

/** Said once the versions to download are known too, so there is none to wait for. */
private fun noVersions(form: NewEmulatorForm): String = when (form.kind) {
    AvdKind.Watch -> "No Wear OS version for this computer."
    AvdKind.Tv -> "No Android TV version for this computer."
    AvdKind.Phone, AvdKind.Tablet ->
        "No Android version ${if (form.playStore) "with" else "without"} the Play Store for this computer."
}

/** That the versions to download are on their way, or that they couldn't be loaded, with Retry. */
@Composable
private fun RemoteLine(remote: RemoteState, below: Boolean, onLoad: () -> Unit, motion: Boolean) {
    // Opening the dialog starts the load, so one that hasn't started is about to.
    val failed = heldWhileLeaving(remote != RemoteState.Loaded, remote == RemoteState.Failed)
    val gap by layoutDp(if (below) 4.dp else 0.dp, glide = motion)
    val inset by layoutDp(if (below) 12.dp else 0.dp, glide = motion)
    AnimatedVisibility(remote != RemoteState.Loaded, enter = growEnter(motion), exit = shrinkExit(motion)) {
        AnimatedContent(
            failed, Modifier.padding(top = gap.coerceAtLeast(0.dp)), transitionSpec = { bodyTransform(motion) }, label = "versions to download",
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = inset.coerceAtLeast(0.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // As wide as a radio button, so the text lines up with the versions. Without motion the text is enough.
                if (!it && motion) Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                Text(
                    if (it) "Couldn't load the versions to download." else "Loading more versions…",
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (it) TextButton(onLoad, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Retry") }
            }
        }
    }
}

/** [needed] is the emulator version it can't be used without. It is off then. [downloading] is for another emulator. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(
    image: SystemImage,
    needed: Revision?,
    selected: Boolean,
    onClick: () -> Unit,
    motion: Boolean,
    modifier: Modifier = Modifier,
    downloading: Boolean = false,
) {
    val on by animateFloatAsState(if (needed == null) 1f else MENU_ITEM_DISABLED_ALPHA, menuItemAlphaSpec(motion), label = "version on")
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (selected) scheme.secondaryContainer else scheme.surfaceContainer, chipColorSpec(motion), label = "version",
    )
    val content by animateColorAsState(if (selected) scheme.onSecondaryContainer else scheme.onSurface, chipColorSpec(motion), label = "version text")
    Row(
        modifier.fillMaxWidth().clip(styledCorner(10.dp)).background(container)
            .selectable(selected, enabled = needed == null, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(
            selected, onClick = null, Modifier.graphicsLayer { alpha = on },
            // Retro selects in the very color of the button's dot.
            colors = if (currentStyle == ThemeStyle.Retro) RadioButtonDefaults.colors(selectedColor = content) else RadioButtonDefaults.colors(),
        )
        Column(Modifier.weight(1f)) {
            // In a narrow dialog the API level goes under the title.
            FlowRow(Modifier.graphicsLayer { alpha = on }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(image.title, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = content)
                Text(
                    "API ${image.api.label}", Modifier.alignByBaseline(), maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.75f),
                )
            }
            if (needed != null) {
                Text("Needs emulator ${needed.label}", style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.85f))
            }
        }
        if (needed != null) return@Row
        val status = when {
            image.download == null -> "On this computer"
            downloading -> "Downloading"
            else -> formatSize(image.download.size)
        }
        AnimatedContent(status, transitionSpec = { bodyTransform(motion) }, contentAlignment = Alignment.CenterEnd, label = "version status") {
            Text(it, maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.85f))
        }
    }
}
