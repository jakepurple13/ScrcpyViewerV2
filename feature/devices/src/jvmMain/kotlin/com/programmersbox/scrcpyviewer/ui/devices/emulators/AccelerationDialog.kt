package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.common.openWebUrl
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

internal const val RESTART_WINDOWS = "Restart Windows to finish."

/** To run as it is: the shell fills in the user. */
private const val JOIN_KVM = "sudo gpasswd -a \$USER kvm"
private const val KVM_HELP = "https://developer.android.com/studio/run/emulator-acceleration"

/** Whether the app can help with it. Only the user can get into the computer's BIOS. */
internal val AccelProblem.hasFix: Boolean get() = this != AccelProblem.FirmwareOff

/**
 * Helps with [problem], which keeps this computer from running emulators. For Windows it offers to turn the feature on:
 * [onTurnOn] is only called by that button, and [status] says how it goes. It stays open meanwhile, and closing it stops
 * nothing. For Linux it only says what to do. Moves and closes like [DeleteEmulatorDialog], and keeps what it showed
 * while it closes.
 */
@Composable
fun AccelerationDialog(
    visible: Boolean,
    problem: AccelProblem,
    status: TurnOnStatus,
    onTurnOn: () -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
    openLink: (String) -> Unit = { openWebUrl(it) },
) {
    val (shown, at) = heldWhileLeaving(visible, problem to status)
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(400.dp), motion) { close ->
        val closeFocus = remember { FocusRequester() }
        // Also as it begins to wait: Turn on, which had the focus, is off then.
        LaunchedEffect(at == TurnOnStatus.Waiting) { runCatching { closeFocus.requestFocus() } }
        Column(Modifier.padding(24.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                when (shown) {
                    AccelProblem.WindowsFeatureOff -> TurnOnFeature(at, motion)
                    AccelProblem.KvmNoAccess -> {
                        Title(shown.sentence)
                        Body("Your account isn't allowed to. Run this in a terminal:")
                        CommandLine(JOIN_KVM)
                        Body("Then log out and in again.")
                    }
                    AccelProblem.KvmMissing -> {
                        Title(shown.sentence)
                        Body("KVM has to be installed, or virtualization turned on in this computer's BIOS.")
                        InlineButton({ openLink(KVM_HELP) }, Modifier.padding(top = 4.dp)) { Text("How to set up KVM") }
                    }
                    AccelProblem.FirmwareOff -> Title(shown.sentence)
                }
            }
            val asks = shown == AccelProblem.WindowsFeatureOff
            Buttons(
                // Closing cancels nothing once Windows was asked.
                closeLabel = if (asks && (at == TurnOnStatus.NotAsked || at == TurnOnStatus.Failed)) "Cancel" else "Close",
                closeFocus = closeFocus,
                onClose = { close(onDismiss) },
                offersTurnOn = asks && at != TurnOnStatus.RestartNeeded,
                canTurnOn = at != TurnOnStatus.Waiting,
                onTurnOn = onTurnOn,
                motion = motion,
            )
        }
    }
}

@Composable
private fun TurnOnFeature(status: TurnOnStatus, motion: Boolean) {
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    val restart = status == TurnOnStatus.RestartNeeded
    AnimatedContent(restart, transitionSpec = { subtitleTransform(motion, rise) }, label = "turn on title") {
        Title(if (it) RESTART_WINDOWS else "Turn on Windows Hypervisor Platform?", Modifier.fillMaxWidth())
    }
    AnimatedVisibility(!restart, enter = growEnter(motion), exit = shrinkExit(motion)) {
        Body("Emulators need this Windows feature. Windows asks for permission, then needs a restart.")
    }
    AnimatedContent(status, transitionSpec = { subtitleTransform(motion, rise) }, label = "turn on status") {
        when (it) {
            TurnOnStatus.Waiting -> Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Said("Waiting for Windows…", MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TurnOnStatus.Failed -> Said(
                "Windows couldn't turn it on, but you can do it in \"Turn Windows features on or off\".",
                MaterialTheme.colorScheme.error, Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            TurnOnStatus.NotAsked, TurnOnStatus.RestartNeeded -> Spacer(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.semantics { heading() },
    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
)

@Composable
private fun Body(text: String) = Text(
    text, Modifier.padding(top = 12.dp),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** It comes on its own, so it is spoken. */
@Composable
private fun Said(text: String, color: Color, modifier: Modifier = Modifier) = Text(
    text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = color,
)

/** [command] to select or copy. The app never runs it. */
@Composable
private fun CommandLine(command: String) {
    SelectionContainer(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(styledCorner(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            command, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    CopyButton(text = { command }, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(
    closeLabel: String,
    closeFocus: FocusRequester,
    onClose: () -> Unit,
    offersTurnOn: Boolean,
    canTurnOn: Boolean,
    onTurnOn: () -> Unit,
    motion: Boolean,
) {
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 20.dp),
        horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClose, Modifier.focusRequester(closeFocus)) {
            AnimatedContent(closeLabel, transitionSpec = { subtitleTransform(motion, rise) }, label = "close button") { Text(it) }
        }
        AnimatedVisibility(offersTurnOn, enter = chipEnter(motion, 0), exit = chipExit(motion)) {
            Button(onTurnOn, Modifier.padding(start = 8.dp), enabled = canTurnOn) { Text("Turn on") }
        }
    }
}
