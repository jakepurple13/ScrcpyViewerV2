package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.remote.SetupProgress
import com.programmersbox.scrcpyviewer.remote.SetupStep
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

private const val CARD_FADE_MILLIS = 150

/** What the companion card's buttons do: install an edition, set up (and Try again, Turn on), turn off. */
internal data class CompanionActions(
    val onInstall: (com.programmersbox.scrcpyviewer.capture.CompanionEdition) -> Unit = {},
    val onSetUp: () -> Unit = {},
    val onTurnOff: () -> Unit = {},
    val onRecheck: () -> Unit = {},
)

/**
 * The Scrcpy Vwr Companion card under the Simple view's buttons (spec 5.2, 5.3; mockup "Desktop"): install the right
 * edition, then the Remote access row (set up in three steps, on, off) and the Network capture row. Each change of
 * state crossfades while the card's height springs to fit; without [motion] it lands at once.
 */
@Composable
internal fun CompanionCard(
    state: CompanionCardState,
    onInstall: (com.programmersbox.scrcpyviewer.capture.CompanionEdition) -> Unit,
    onSetUp: () -> Unit,
    onRetry: () -> Unit,
    onTurnOff: () -> Unit,
    onTurnOn: () -> Unit,
    motion: Boolean,
    modifier: Modifier = Modifier,
    onRecheck: () -> Unit = {},
) {
    Surface(
        modifier.semantics { contentDescription = "Scrcpy Vwr Companion card" },
        shape = styledCorner(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PhonelinkSetup, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Scrcpy Vwr Companion", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                (state as? CompanionCardState.Installed)?.info?.edition?.let { edition ->
                    Text(
                        "Installed · ${edition.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier.clip(styledCorner(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Switching(state::class, motion) {
                when (state) {
                    CompanionCardState.Loading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Checking the companion app…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    CompanionCardState.Unreadable -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Body("Couldn't check the companion app on this device.")
                        OutlinedButton(onClick = onRecheck, modifier = Modifier.fillMaxWidth().height(40.dp)) { Text("Check again") }
                    }
                    is CompanionCardState.NotInstalled -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Body(
                            "A small app for this ${state.kind.word}. With it you can reach the ${state.kind.word} from anywhere once it " +
                                "is unplugged, and see its network requests.",
                        )
                        CompanionInstallButton(state.detected, update = false, busy = false, onInstall, motion, Modifier.fillMaxWidth(), fill = true)
                    }
                    is CompanionCardState.Installing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Body("Installing the ${state.edition.label} edition…")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is CompanionCardState.Installed -> Installed(state, onInstall, onSetUp, onRetry, onTurnOff, onTurnOn, motion)
                }
            }
        }
    }
}

/** Crossfades [content] when [key] changes, springing the size to fit; without [motion] it lands at once. */
@Composable
private fun <K> Switching(key: K, motion: Boolean, content: @Composable () -> Unit) {
    AnimatedContent(
        targetState = key,
        transitionSpec = {
            val inSpec = if (motion) fadeIn(tween(CARD_FADE_MILLIS)) else fadeIn(snap())
            val outSpec = if (motion) fadeOut(tween(CARD_FADE_MILLIS)) else fadeOut(snap())
            inSpec togetherWith outSpec using SizeTransform(clip = true) { _, _ -> if (motion) layoutSpring<IntSize>() else snap() }
        },
        contentAlignment = Alignment.TopStart,
        label = "companion card",
    ) { _ -> content() }
}

@Composable
private fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun RowTitle(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)

@Composable
private fun Installed(
    state: CompanionCardState.Installed,
    onInstall: (com.programmersbox.scrcpyviewer.capture.CompanionEdition) -> Unit,
    onSetUp: () -> Unit,
    onRetry: () -> Unit,
    onTurnOff: () -> Unit,
    onTurnOn: () -> Unit,
    motion: Boolean,
) {
    val info = state.info
    val kind = info.kind.word
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // The update line comes and goes with its height springing (Outdated to Current once updated).
        Unfolding(info.status == CompanionStatus.Outdated, motion) {
            CompanionInstallButton(
                info.edition ?: info.detected, update = true, busy = false, onInstall, motion, Modifier.fillMaxWidth(), fill = true,
            )
        }
        Unfolding(info.status == CompanionStatus.Newer, motion) {
            Body("A newer companion app is installed. Update Scrcpy Vwr to match it.")
        }
        val row = state.remote
        if (row != RemoteRow.None) {
            Switching(row::class, motion) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (row) {
                        RemoteRow.None -> Unit
                        RemoteRow.Available -> {
                            RowTitle("Remote access")
                            Body("Mirror and use this $kind when it is unplugged, over Wi-Fi or mobile data, from anywhere.")
                            Button(onClick = onSetUp, enabled = info.status != CompanionStatus.Outdated, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Public, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Set up remote access")
                            }
                        }
                        is RemoteRow.SettingUp -> Steps(row.progress, onRetry, motion)
                        is RemoteRow.On -> {
                            RowTitle(if (row.unplugged) "Connected over the internet" else "Remote access is on")
                            Body(
                                if (row.unplugged) "Mirroring uses the Remote (low data) preset. The $kind shows a notification while you are connected."
                                else "You can unplug it now. It stays reachable over Wi-Fi or mobile data.",
                            )
                            OutlinedButton(onClick = onTurnOff, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.PublicOff, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Turn off remote access")
                            }
                        }
                        is RemoteRow.Off -> {
                            RowTitle("Remote access is off")
                            Body(
                                if (row.canTurnOn) "This computer stays linked, so turning it back on needs no new link."
                                else "Plug the $kind in, or connect it over Wireless Debugging, to turn it back on.",
                            )
                            Button(onClick = onTurnOn, enabled = row.canTurnOn, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Public, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Turn on remote access")
                            }
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RowTitle("Network capture")
            Body(
                // The Wear OS edition has no capture screen yet (sub-PR 7); the phone & tablet edition runs it.
                if (info.edition == com.programmersbox.scrcpyviewer.capture.CompanionEdition.Wear)
                    "Needs the phone & tablet edition. Install it from the mirror window's Network tab."
                else "Ready. Start it from the mirror window's Network tab.",
            )
        }
        // Same version: a new Scrcpy Vwr build can still carry a changed companion, so it can be pushed again.
        Unfolding(info.status == CompanionStatus.Current, motion) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = { onInstall(info.edition ?: info.detected) }) {
                    Icon(Icons.Filled.SystemUpdateAlt, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Reinstall companion app")
                }
            }
        }
    }
}

private enum class StepMark { Done, Running, Failed, Waiting }

/** The three setup steps (spec 5.3), each with its mark; a failed step's reason and Try again under it. */
@Composable
private fun Steps(progress: SetupProgress, onRetry: () -> Unit, motion: Boolean) {
    val (at, failed) = when (progress) {
        is SetupProgress.Running -> progress.step to null
        is SetupProgress.Failed -> progress.step to progress.message
        is SetupProgress.Done -> SetupStep.Testing to null
    }
    val wireless = when (progress) {
        is SetupProgress.Running -> progress.wireless
        is SetupProgress.Failed -> progress.wireless
        is SetupProgress.Done -> false
    }
    RowTitle("Setting up remote access")
    SetupStep.entries.forEach { step ->
        val mark = when {
            progress is SetupProgress.Done || step < at -> StepMark.Done
            step == at && failed != null -> StepMark.Failed
            step == at -> StepMark.Running
            else -> StepMark.Waiting
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = mark,
                    transitionSpec = {
                        (if (motion) scaleIn(layoutSpring()) + fadeIn(tween(CARD_FADE_MILLIS)) else fadeIn(snap())) togetherWith
                            (if (motion) fadeOut(tween(CARD_FADE_MILLIS)) else fadeOut(snap()))
                    },
                    label = "step mark",
                ) { m ->
                    when (m) {
                        StepMark.Done -> Icon(Icons.Filled.Check, contentDescription = "Done", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        StepMark.Running -> CircularProgressIndicator(
                            Modifier.size(14.dp).semantics { contentDescription = "In progress" }, strokeWidth = 2.dp,
                        )
                        StepMark.Failed -> Icon(Icons.Filled.ErrorOutline, contentDescription = "Failed", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        StepMark.Waiting -> Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                stepLabel(step, wireless),
                style = MaterialTheme.typography.bodySmall,
                color = if (mark == StepMark.Waiting) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    // The reason and Try again unfold under the steps, the card's height springing to fit.
    var lastReason by remember { mutableStateOf(failed.orEmpty()) }
    if (failed != null) lastReason = failed
    Unfolding(failed != null, motion) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lastReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(40.dp)) { Text("Try again") }
        }
    }
}

/** Shows [content] while [visible], its height springing open and closed; without [motion] it appears and goes at once. */
@Composable
private fun Unfolding(visible: Boolean, motion: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = if (motion) expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(CARD_FADE_MILLIS)) else EnterTransition.None,
        exit = if (motion) shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(CARD_FADE_MILLIS)) else ExitTransition.None,
    ) { content() }
}

/** A setup step's line (spec 5.3, mockup). Over Wireless Debugging no cable proves anything, so step 2 says less. */
internal fun stepLabel(step: SetupStep, wireless: Boolean): String = when (step) {
    SetupStep.RemoteDebugging -> "Turning on wireless debugging"
    SetupStep.Linking -> if (wireless) "Linking to this computer" else "Linking to this computer (the cable proves it's yours, so no code)"
    SetupStep.Testing -> "Testing the connection"
}
