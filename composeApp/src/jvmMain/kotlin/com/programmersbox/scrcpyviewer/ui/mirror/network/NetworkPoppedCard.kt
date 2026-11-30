package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.apps.AppInitial
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** "Network is open in its own window" or "… in N windows". */
fun networkPoppedTitle(windows: Int): String =
    if (windows == 1) "Network is open in its own window" else "Network is open in $windows windows"

private val RowShape = RoundedCornerShape(10.dp)

/**
 * The sheet's Network tab while its view is in a window: one row per window (its app, clicking brings the window to
 * the front, Put back docks it) and Watch another app, which opens one more window. Rows grow in and the card's height
 * springs as they come and go; without [motion] both snap.
 */
@Composable
fun NetworkPoppedCard(controller: NetworkController, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val windows = controller.windows
    Column(
        Modifier.fillMaxSize().background(colors.surfaceContainerLowest).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            // Height only: under a narrow mirror window the card is window-sized, and its width follows a drag.
            Modifier.widthIn(max = 320.dp).fillMaxWidth().testTag(POPPED_CARD_TAG).animateHeight(enabled = motion),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(56.dp).background(colors.primaryContainer, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, Modifier.size(28.dp), tint = colors.onPrimaryContainer)
            }
            AnimatedContent(
                windows.size,
                transitionSpec = {
                    if (motion) fadeIn(tween(200, delayMillis = 60)) togetherWith fadeOut(tween(120)) else EnterTransition.None togetherWith ExitTransition.None
                },
            ) { n ->
                Text(
                    networkPoppedTitle(n), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface, textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                windows.forEach { view ->
                    key(view.id) {
                        // A window opened while the card shows grows in; the ones already out are there at once.
                        val seen = remember { MutableTransitionState(!motion).apply { targetState = true } }
                        AnimatedVisibility(seen, enter = expandVertically(layoutSpring()) + fadeIn(tween(200))) {
                            WindowRow(controller, view)
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            FilledTonalButton(onClick = { controller.popOut() }) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Watch another app", maxLines = 1)
            }
        }
    }
}

/** One window: its app's initial and name (Pick an app before one is chosen), and Put back. */
@Composable
private fun WindowRow(controller: NetworkController, view: NetworkView) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RowShape).background(colors.surfaceContainerHigh).clickable { controller.raise(view.id) }
            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppInitial(view.app)
        Text(
            view.app?.label ?: "Pick an app", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = { controller.dock(view.id) }, enabled = controller.canDock(view.id)) { Text("Put back", maxLines = 1) }
    }
}

/** Test tag of the popped card's column. */
internal const val POPPED_CARD_TAG = "network-popped-card"
