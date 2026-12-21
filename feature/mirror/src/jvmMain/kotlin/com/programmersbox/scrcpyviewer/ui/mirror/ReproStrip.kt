package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.IconButton

/** The Repro button's label, and its overflow menu item without the ellipsis. */
const val SAVE_REPRO_LABEL = "Save a repro"

/** The green dot's label: something is being kept for a repro. */
const val KEEPING_LABEL = "Keeping the last minute"

/** The title bar's Repro button: [keeping] shows its green dot; [onClick] opens the save sheet. */
class ReproStripState(val keeping: Boolean, val onClick: () -> Unit)

private val KeepingGreen = Color(0xFF34A853)

@Composable
fun ReproButton(repro: ReproStripState, modifier: Modifier = Modifier) {
    val motion = !LocalReduceMotion.current
    Box(modifier) {
        IconButton(onClick = repro.onClick, Modifier.size(32.dp)) {
            Icon(Icons.Outlined.History, contentDescription = SAVE_REPRO_LABEL, Modifier.size(20.dp))
        }
        AnimatedVisibility(
            repro.keeping, Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 4.dp),
            enter = fadeIn(if (motion) tween(150) else snap()), exit = fadeOut(if (motion) tween(150) else snap()),
        ) {
            Box(Modifier.size(7.dp).background(KeepingGreen, CircleShape).semantics { contentDescription = KEEPING_LABEL })
        }
    }
}
