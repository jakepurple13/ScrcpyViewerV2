package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.LayoutRead
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.delay

const val LIVE_CHIP_TAG = "live-chip"
const val LIVE_MENU_TAG = "live-menu"

private enum class ChipKind { Snapshot, Live, Busy }

/**
 * Where the Layout tree comes from: a grey Snapshot chip with its age and "Make it live", a green Live chip (its menu
 * turns live layout off), or a busy chip while something runs. Ages tick once a second.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveSourceRow(
    state: LiveLayoutState,
    read: LayoutRead,
    lastReadAt: Long?,
    motion: Boolean,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    val liveState by state.control.state.collectAsState()
    // Read once: the chip's inner blocks can redraw on their own, and must see the same state the kind was taken from
    // (reading the State again there once saw Off under a Live chip, and a cast crashed).
    val on = liveState as? LiveState.On
    val busy by state.busy.collectAsState()
    val menuOpen by state.menuOpen.collectAsState()
    var now by remember { mutableLongStateOf(nowMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = nowMs()
            delay(1_000)
        }
    }
    val kind = when {
        busy != null -> ChipKind.Busy
        on != null -> ChipKind.Live
        else -> ChipKind.Snapshot
    }
    val label = busy?.label ?: if (kind == ChipKind.Live) "Live" else "Snapshot"
    val age = lastReadAt?.let { ageText((now - it).coerceAtLeast(0)) }
    val meta = when (kind) {
        ChipKind.Busy -> null
        ChipKind.Live -> {
            val ms = on?.lastReadMs
            if (ms == null) "updated just now" else "updated ${age ?: "just now"} · $ms ms"
        }
        ChipKind.Snapshot -> when {
            read is LayoutRead.Failed && isAnimatingFailure(read.reason) -> "couldn't read: the screen was animating"
            age != null -> "read $age"
            else -> null
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Chip(kind, label, motion, onClick = if (kind == ChipKind.Live) ({ state.menuOpen.value = true }) else null)
            if (kind == ChipKind.Live && on != null) LiveMenu(state, on, menuOpen)
        }
        if (meta != null) {
            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 40.dp))
        }
        if (kind == ChipKind.Snapshot) {
            TextButton(onClick = state::openSheet) { Text("Make it live") }
        }
    }
}

@Composable
private fun Chip(kind: ChipKind, label: String, motion: Boolean, onClick: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val target = when (kind) {
        ChipKind.Snapshot -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        ChipKind.Live -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        ChipKind.Busy -> scheme.primaryContainer to scheme.onPrimaryContainer
    }
    val spec = tween<Color>(if (motion) 150 else 0)
    val bg by animateColorAsState(target.first, spec)
    val fg by animateColorAsState(target.second, spec)
    Row(
        Modifier.testTag(LIVE_CHIP_TAG).clip(RoundedCornerShape(50)).background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Dot(kind, fg, motion)
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                if (motion) (fadeIn(tween(150)) togetherWith fadeOut(tween(150))).using(SizeTransform { _, _ -> layoutSpring() })
                else (fadeIn(tween(0)) togetherWith fadeOut(tween(0))).using(SizeTransform { _, _ -> snap() })
            },
        ) { Text(it, style = MaterialTheme.typography.labelLarge, color = fg) }
    }
}

/** Live pulses, busy spins; both still under reduce motion. */
@Composable
private fun Dot(kind: ChipKind, color: Color, motion: Boolean) {
    if (kind == ChipKind.Busy && motion) {
        CircularProgressIndicator(Modifier.size(10.dp), color = color, strokeWidth = 1.5.dp, trackColor = Color.Transparent)
        return
    }
    var mod = Modifier.size(8.dp)
    if (motion && kind == ChipKind.Live) {
        val t = rememberInfiniteTransition()
        val v by t.animateFloat(1f, 0.3f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse))
        mod = mod.alpha(v).scale(0.7f + 0.3f * v)
    }
    Box(mod.clip(CircleShape).background(color))
}

@Composable
private fun LiveMenu(state: LiveLayoutState, on: LiveState.On, open: Boolean) {
    val offOnDisconnect by state.control.offOnDisconnect.collectAsState()
    DropdownMenu(expanded = open, onDismissRequest = { state.menuOpen.value = false }, modifier = Modifier.testTag(LIVE_MENU_TAG)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Live layout is on", style = MaterialTheme.typography.titleSmall)
            Text(
                if (on.lastReadMs == null) "No reads yet. Macros, agents and repros are using it too."
                else "Last read ${on.lastReadMs} ms · ${on.reads} updates since it turned on. Macros, agents and repros are using it too.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.clickable { state.setOffOnDisconnect(!offOnDisconnect) }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = offOnDisconnect, onCheckedChange = { state.setOffOnDisconnect(it) })
            Text("Turn off when this phone disconnects", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
        }
        DropdownMenuItem(
            text = { Text("Turn off live layout", color = MaterialTheme.colorScheme.error) },
            onClick = state::turnOff,
        )
    }
}
