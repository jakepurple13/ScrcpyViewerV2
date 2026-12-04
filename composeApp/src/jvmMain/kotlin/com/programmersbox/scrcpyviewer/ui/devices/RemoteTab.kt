package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/**
 * The pairing dialog's Remote tab: type the 6-digit code a device shows, then follow the link through the match code,
 * the device's Allow and adb's "Allow debugging?" (spec 5.4). Each step fades in while the body's height springs to
 * fit it; under reduce motion it switches at once. Try again is the dialog's primary button.
 */
@Composable
internal fun RemoteTab(state: WifiPairingState, actions: WifiPairingActions) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = state.remote,
        // Only a new step animates; typing a digit or the adb-off line changing keeps the same step.
        contentKey = { it::class },
        transitionSpec = {
            if (reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None using SizeTransform(clip = false) { _, _ -> snap() }
            } else {
                fadeIn(tween(150, delayMillis = 60)) togetherWith fadeOut(tween(90)) using
                    SizeTransform(clip = false) { _, _ -> layoutSpring() }
            }
        },
        label = "remote step",
        modifier = Modifier.fillMaxWidth().testTag("remote-body"),
    ) { ui ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (ui) {
                is RemoteLinkUi.Entering -> {
                    Text(remoteLinkText(ui), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    CodeBoxes(ui.digits, actions.typeCode)
                }
                RemoteLinkUi.Looking, is RemoteLinkUi.Match -> StatusLine(remoteLinkText(ui))
                is RemoteLinkUi.Authorizing -> StatusLine(remoteLinkText(ui), spinner = !ui.adbOff)
                is RemoteLinkUi.Failed -> Text(remoteLinkText(ui), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
