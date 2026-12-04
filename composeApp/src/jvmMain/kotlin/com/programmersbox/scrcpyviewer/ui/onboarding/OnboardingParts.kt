package com.programmersbox.scrcpyviewer.ui.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

@Composable
internal fun PageDots(page: Int, count: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val reduce = LocalReduceMotion.current
        repeat(count) { i ->
            val active = i == page
            // The active pip widens with a spring (snaps under reduce motion); its color fades.
            val width by animateDpAsState(
                if (active) 20.dp else 8.dp,
                if (reduce) snap() else layoutSpring(),
                label = "pip width",
            )
            val color by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                tween(PIP_FADE_MILLIS),
                label = "pip color",
            )
            Box(Modifier.size(width = width.coerceAtLeast(0.dp), height = 8.dp).background(color, CircleShape))
        }
    }
}

@Composable
internal fun IconBadge(icon: ImageVector) {
    Box(
        Modifier.size(64.dp).background(MaterialTheme.colorScheme.primaryContainer, styledCorner(20.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

private const val PIP_FADE_MILLIS = 150
