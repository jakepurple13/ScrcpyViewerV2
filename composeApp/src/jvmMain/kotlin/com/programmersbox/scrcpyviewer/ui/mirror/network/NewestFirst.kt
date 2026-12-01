package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the rows below glide after new items push in at the top: about as long as [layoutSpring] takes to settle. */
private const val ARRIVAL_GLIDE_MILLIS = 600L

/**
 * A newest-first list's scroll [state] and what it shows about new items. [pending]: items that came in above since
 * the list last sat at the top (0 at the top). [placement]: the spec a row's `animateItem` uses to make room, a
 * [layoutSpring] for a moment after new items push in at the top, else none (so a row opening or a window drag
 * never lags).
 */
@Stable
internal class NewestFirst(val state: LazyListState, val pending: Int, val placement: FiniteAnimationSpec<IntOffset>?)

/** Plain holders, read and written during composition only, like the request list's last top row. */
private class FollowMemory {
    var lastTop: Any? = null
    var glideUntil = 0L
}

/**
 * Follows the newest of [items] (newest first, each with a stable [key]) only while the list sits at the top, as the
 * request list does: at the top, new items push in above and the list stays there; scrolled down, the row being read
 * holds still (the lazy list keeps its first visible item by key) and [NewestFirst.pending] counts what came in above.
 * When [reset] changes (the filter), the count starts over. Without [motion] the rows below snap.
 */
@Composable
internal fun <T> rememberNewestFirst(items: List<T>, key: (T) -> Any, reset: Any?, motion: Boolean): NewestFirst {
    val state = rememberLazyListState()
    val atTop by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 } }
    val memory = remember { FollowMemory() }
    val top = items.firstOrNull()?.let(key)
    if (top != memory.lastTop) {
        if (atTop && memory.lastTop != null) {
            state.requestScrollToItem(0)
            if (motion) memory.glideUntil = System.nanoTime() + ARRIVAL_GLIDE_MILLIS * 1_000_000
        }
        memory.lastTop = top
    }
    // Bumped when a glide ends, so the rows recompose with their placement spring off.
    var glideEnded by remember { mutableIntStateOf(0) }
    glideEnded.let { }
    val until = memory.glideUntil
    LaunchedEffect(until) {
        val left = (until - System.nanoTime()) / 1_000_000
        if (left > 0) {
            delay(left)
            glideEnded++
        }
    }
    // The newest item the list showed at the top; what sits above it is new to the user.
    var seen by remember(reset) { mutableStateOf(top) }
    LaunchedEffect(atTop, top) { if (atTop) seen = top }
    val pending = if (atTop || top == seen) 0 else items.indexOfFirst { key(it) == seen }.coerceAtLeast(0)
    val placement = if (motion && System.nanoTime() < until) layoutSpring<IntOffset>() else null
    return NewestFirst(state, pending, placement)
}

/**
 * "↑ 3 new" over the top of a newest-first list while it is scrolled down and new items came in above. A click
 * scrolls back to the top, where the list follows the newest again. It slides and fades in ([layoutSpring]); under
 * reduced motion it only fades.
 */
@Composable
internal fun BoxScope.NewAbovePill(follow: NewestFirst, motion: Boolean) {
    val scope = rememberCoroutineScope()
    // Keeps the last count while the pill fades out, instead of "0 new".
    val shown = remember { intArrayOf(1) }
    if (follow.pending > 0) shown[0] = follow.pending
    AnimatedVisibility(
        follow.pending > 0,
        Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
        enter = fadeIn(tween(150)) + if (motion) slideInVertically(layoutSpring()) { -it } else EnterTransition.None,
        exit = fadeOut(tween(150)) + if (motion) slideOutVertically(tween(150)) { -it / 2 } else ExitTransition.None,
    ) {
        Surface(
            onClick = { scope.launch { if (motion) follow.state.animateScrollToItem(0) else follow.state.scrollToItem(0) } },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 3.dp,
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ArrowUpward, contentDescription = null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("${shown[0]} new", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
