package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

const val LIVE_HINT_TAG = "live-hint"

/** After a snapshot read fails on a moving screen: what live layout would give. Either button hides it for this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveHintCard(state: LiveLayoutState, motion: Boolean) {
    val shown by state.hintShown.collectAsState()
    AnimatedVisibility(
        visible = shown,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(150)) else fadeIn(tween(0)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(150)) else ExitTransition.None,
    ) {
        Surface(
            Modifier.fillMaxWidth().padding(top = 4.dp).testTag(LIVE_HINT_TAG),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Live layout reads while the screen moves", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Snapshot reads fail while a screen animates and take 1 to 2 s. With live layout on, the tree follows " +
                        "the screen and reads take about 30 ms.",
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = state::dismissHint) { Text("Not now") }
                    FilledTonalButton(onClick = state::seeWhatItDoes) { Text("See what it does") }
                }
            }
        }
    }
}
