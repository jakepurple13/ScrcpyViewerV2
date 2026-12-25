package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.isIn
import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.nio.file.Path

internal const val LIST_FAILED = "Couldn't load the list of downloads. Check your connection."

/** The list of downloads may still come: opening the dialog asks for it. */
internal val RemoteState.isComing: Boolean get() = this == RemoteState.NotLoaded || this == RemoteState.Loading

/** What Create will do, or the [problem] that keeps it off. */
internal data class FooterNote(val text: String, val problem: Boolean = false)

/**
 * Null when there is no version to create from. [downloading] are the folders of the versions on their way, and
 * [loading] says that the list of downloads may still come.
 */
internal fun footerNote(
    form: NewEmulatorForm,
    freeSpace: Long?,
    downloading: Set<Path> = emptySet(),
    loading: Boolean = false,
): FooterNote? {
    val image = form.image ?: return null
    val tools = form.tools.forImage(image)
        ?: return FooterNote(LIST_FAILED, problem = true).takeUnless { loading }
    val shared = image.isIn(downloading)
    createProblem(form, freeSpace, shared)?.let { return FooterNote(it, problem = true) }
    if (image.download == null && tools.isEmpty()) return FooterNote("Ready in a few seconds. Nothing to download.")
    if (shared) return FooterNote("Already downloading. Yours is created after it.")
    val size = (image.download?.size ?: 0) + tools.sumOf { it.size }
    val from = "Downloads ${formatSize(size)} from Google first"
    return FooterNote(
        when {
            tools.isEmpty() -> "$from."
            form.tools.emulatorInstalled && tools.any { it.path == EMULATOR } -> "$from, with an update of Android Emulator."
            // Both tools go by the emulator's name: few know platform-tools.
            else -> "$from: Android Emulator" + image.download?.let { " and ${image.title}" }.orEmpty() + "."
        },
    )
}

/**
 * The note, the licenses to accept, Cancel and Create. The buttons are beside the note, or under it when it would get too
 * narrow, and always when there are [licenses], which need the width. [ticked] are the accepted texts, and [onRead]
 * opens one.
 */
@Composable
internal fun NewEmulatorFooter(
    note: FooterNote?,
    licenses: List<License>,
    ticked: Set<String>,
    onTick: (License, Boolean) -> Unit,
    onRead: (License, FocusRequester) -> Unit,
    canCreate: Boolean,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    motion: Boolean,
) {
    val any = licenses.isNotEmpty()
    val asking = remember { MutableTransitionState(any) }
    asking.targetState = any
    val shown = heldWhileLeaving(any, licenses to ticked)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 20.dp)) {
        // The license has all of the width at once, also while the note beside the buttons is still getting it.
        val whole = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(maxWidth)
        AdaptiveRow(
            text = {
                Column {
                    NoteLine(note, motion)
                    AnimatedVisibility(asking, whole, enter = licenseEnter(motion), exit = shrinkExit(motion)) {
                        LicenseBoxes(shown.first, shown.second, onTick, onRead, motion, Modifier.padding(top = 8.dp))
                    }
                }
            },
            control = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onCancel) { Text("Cancel", maxLines = 1) }
                    Button(onCreate, enabled = canCreate) { Text("Create", maxLines = 1) }
                }
            },
            // The buttons come back up once the license is gone, so the two never cross.
            textMin = if (any || asking.currentState) Dp.Infinity else 150.dp,
            fillControlWhenStacked = true,
        )
    }
}

/** How long the license waits before it fades in, for the buttons to get out of its way. */
private const val LICENSE_DELAY_MILLIS = 150

private fun licenseEnter(motion: Boolean): EnterTransition =
    if (motion) {
        expandVertically(layoutSpring(), expandFrom = Alignment.Top) +
            fadeIn(tween(GROW_FADE_MILLIS, LICENSE_DELAY_MILLIS, EmphasizedDecelerate))
    } else {
        growEnter(motion)
    }

@Composable
private fun NoteLine(note: FooterNote?, motion: Boolean) {
    val shown = heldWhileLeaving(note != null, note)
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedVisibility(note != null, enter = growEnter(motion), exit = shrinkExit(motion)) {
        AnimatedContent(shown, transitionSpec = { subtitleTransform(motion, rise) }, label = "footer note") {
            Text(
                it?.text.orEmpty(), style = MaterialTheme.typography.bodySmall,
                color = if (it?.problem == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
