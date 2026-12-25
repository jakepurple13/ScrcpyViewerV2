package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** The size of [versions] on disk; those of unused ones are all measured. */
internal fun totalSize(versions: List<InstalledVersion>): Long = versions.sumOf { it.size ?: 0 }

private fun unusedText(unused: List<InstalledVersion>): String {
    val size = formatSize(totalSize(unused))
    return unused.singleOrNull()?.let { "${it.image.title} isn't used by any emulator. It takes $size." }
        ?: "${unused.size} Android versions aren't used by any emulator. They take $size."
}

/**
 * Says what the [unused] Android versions take, with Review. It comes and goes with them, and keeps its last words while
 * it shrinks away.
 */
@Composable
internal fun UnusedVersionsNotice(unused: List<InstalledVersion>, onReview: () -> Unit, motion: Boolean, modifier: Modifier = Modifier) {
    val any = unused.isNotEmpty()
    val visible = remember { MutableTransitionState(any) }
    visible.targetState = any
    val shown = heldWhileLeaving(any, unused)
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedVisibility(visible, enter = growEnter(motion), exit = shrinkExit(motion)) {
        Box(modifier) {
            AdaptiveRow(
                text = {
                    AnimatedContent(unusedText(shown), transitionSpec = { subtitleTransform(motion, rise) }, label = "unused versions") {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                },
                control = { TextButton(onReview) { Text("Review", maxLines = 1) } },
                modifier = Modifier.fillMaxWidth().clip(styledCorner(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                    .padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
                textMin = 150.dp,
                gap = 8.dp,
            )
        }
    }
}
