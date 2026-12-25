package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** How many Android versions are listed before "Older versions". */
private const val NEWEST_VERSIONS = 3

/** What the version list shows: [images], and whether some are folded away. */
private data class ShownVersions(val images: List<SystemImage>, val folded: Boolean, val none: String)

/**
 * The installed Android versions that fit [form]: the newest three and the picked one until [all], then every one.
 * Unfolding removes the button that had focus, so the first version it reveals takes it.
 */
@Composable
internal fun VersionList(
    form: NewEmulatorForm,
    images: List<SystemImage>,
    all: Boolean,
    onOlder: () -> Unit,
    onPick: (SystemImage) -> Unit,
    motion: Boolean,
) {
    val choices = form.choices(images)
    val shown = if (all) choices else choices.filterIndexed { i, image -> i < NEWEST_VERSIONS || image == form.image }
    var revealed by remember { mutableStateOf<SystemImage?>(null) }
    AnimatedContent(
        ShownVersions(shown, folded = shown.size < choices.size, none = noVersions(form)),
        transitionSpec = { bodyTransform(motion) },
        label = "android versions",
    ) { versions ->
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (versions.images.isEmpty()) {
                Text(versions.none, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            versions.images.forEach { image ->
                // A list on its way out may still be clicked, on an image that is no longer a choice.
                val focus = remember { FocusRequester() }
                VersionRow(
                    image, selected = image == form.image, onClick = { if (image in choices) onPick(image) }, motion,
                    Modifier.focusRequester(focus),
                )
                if (image == revealed) {
                    LaunchedEffect(Unit) {
                        runCatching { focus.requestFocus() }
                        revealed = null
                    }
                }
            }
            if (versions.folded) {
                InlineButton(
                    onClick = {
                        revealed = choices.firstOrNull { it !in shown }
                        onOlder()
                    },
                ) { Text("Older versions") }
            }
        }
    }
}

private fun noVersions(form: NewEmulatorForm): String = when (form.kind) {
    AvdKind.Watch -> "No Wear OS version on this computer yet."
    AvdKind.Tv -> "No Android TV version on this computer yet."
    AvdKind.Phone, AvdKind.Tablet ->
        "No Android version ${if (form.playStore) "with" else "without"} the Play Store on this computer yet."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(image: SystemImage, selected: Boolean, onClick: () -> Unit, motion: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (selected) scheme.secondaryContainer else scheme.surfaceContainer, chipColorSpec(motion), label = "version",
    )
    val content by animateColorAsState(if (selected) scheme.onSecondaryContainer else scheme.onSurface, chipColorSpec(motion), label = "version text")
    Row(
        modifier.fillMaxWidth().clip(styledCorner(10.dp)).background(container)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(
            selected, onClick = null,
            // Retro selects in the very color of the button's dot.
            colors = if (currentStyle == ThemeStyle.Retro) RadioButtonDefaults.colors(selectedColor = content) else RadioButtonDefaults.colors(),
        )
        // In a narrow dialog the API level goes under the title.
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(image.title, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = content)
            Text(
                "API ${image.api.label}", Modifier.alignByBaseline(), maxLines = 1, softWrap = false,
                style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.75f),
            )
        }
        Text("On this computer", maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.85f))
    }
}
