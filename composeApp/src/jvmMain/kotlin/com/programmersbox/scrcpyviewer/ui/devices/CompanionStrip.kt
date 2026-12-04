package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** The Info tab's companion line: its [status], and the button ([action]) that installs [edition], if any. */
data class CompanionStripModel(val status: String, val action: String?, val edition: CompanionEdition?)

/** What the Info tab says about the companion in [state]; null while it is being read, or for no device. */
internal fun companionStrip(state: CompanionCardState?): CompanionStripModel? = when (state) {
    null, CompanionCardState.Loading, CompanionCardState.Unreadable -> null
    is CompanionCardState.NotInstalled -> CompanionStripModel("Not installed", "Install", state.detected)
    is CompanionCardState.Installing -> CompanionStripModel("Installing…", null, null)
    is CompanionCardState.Installed -> {
        val edition = state.info.edition ?: state.info.detected
        when (state.info.status) {
            CompanionStatus.Current -> CompanionStripModel("Up to date · ${edition.label}", "Reinstall", edition)
            CompanionStatus.Outdated -> CompanionStripModel("Older than this Scrcpy Vwr", "Update", edition)
            CompanionStatus.Newer -> CompanionStripModel("Newer than this Scrcpy Vwr: update Scrcpy Vwr", null, null)
            CompanionStatus.Missing -> CompanionStripModel("Not installed", "Install", state.info.detected)
        }
    }
}

/**
 * One line above the Info tab's cards: the companion's status and Install, Update or Reinstall. The status label
 * stacks above the button when the pane is too narrow ([AdaptiveRow]). Changes crossfade while the height springs;
 * without [motion] they land at once. Nothing shows until the companion has been read.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompanionStrip(state: CompanionCardState?, onInstall: (CompanionEdition) -> Unit, motion: Boolean) {
    val model = companionStrip(state) ?: return
    val warn = state is CompanionCardState.Installed && state.info.status != CompanionStatus.Current
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(styledCorner(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PhonelinkSetup, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        AnimatedContent(
            targetState = model,
            transitionSpec = {
                val fade = if (motion) fadeIn(tween(150)) togetherWith fadeOut(tween(120)) else fadeIn(snap()) togetherWith fadeOut(snap())
                fade using SizeTransform(clip = false) { _, _ -> if (motion) layoutSpring<IntSize>() else snap() }
            },
            label = "companion strip",
            modifier = Modifier.weight(1f),
        ) { shown ->
            AdaptiveRow(
                text = {
                    // The status wraps under the name when the pane is narrow.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text("Companion", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            shown.status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (warn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                textMin = 120.dp,
                control = { _ ->
                    Box(Modifier.padding(vertical = 2.dp)) {
                        when {
                            shown.action == null && state is CompanionCardState.Installing ->
                                CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(16.dp), strokeWidth = 2.dp)
                            shown.action == null -> Unit
                            shown.action == "Reinstall" -> TextButton(onClick = { shown.edition?.let(onInstall) }) {
                                Icon(Icons.Filled.SystemUpdateAlt, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(shown.action)
                            }
                            else -> FilledTonalButton(onClick = { shown.edition?.let(onInstall) }) {
                                Icon(
                                    if (shown.action == "Install") Icons.Filled.Download else Icons.Filled.SystemUpdateAlt,
                                    contentDescription = null, Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(shown.action)
                            }
                        }
                    }
                },
            )
        }
    }
}
