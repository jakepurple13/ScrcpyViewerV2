package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.BootStage
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.ui.layout.LookaheadScope
import com.programmersbox.scrcpyviewer.ui.mirror.mirrorOrigin
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion

/** Narrower rows than this (inside their padding) put the row's controls on a second line, under the name. */
internal val EMULATOR_ROW_ONE_LINE_MIN_WIDTH = 300.dp

private val AvdState.serialOrNull: String?
    get() = when (this) {
        is AvdState.Booting -> serial
        is AvdState.Running -> serial
        is AvdState.Stopping -> serial
        else -> null
    }

internal fun AvdKind.icon(): ImageVector = when (this) {
    AvdKind.Phone -> Icons.Filled.PhoneAndroid
    AvdKind.Tablet -> Icons.Filled.TabletAndroid
    AvdKind.Watch -> Icons.Filled.Watch
    AvdKind.Tv -> Icons.Filled.Tv
}

/** Below this an AVD has never started: it only has its config files, and would read "0.0 MB". */
internal const val MIN_SHOWN_SIZE = 1L shl 20

/** A row's subtitle: what the AVD is (Stopped), the boot stage, the serial, or the failure. */
internal data class Subtitle(val text: String, val mono: Boolean = false, val error: Boolean = false)

internal fun subtitle(row: EmulatorRow): Subtitle = when {
    row.deleting -> Subtitle("Deleting…")
    row.wiping -> Subtitle("Wiping data…")
    else -> when (val s = row.state) {
        AvdState.Stopped -> Subtitle(
            listOfNotNull(
                row.avd.apiLabel?.let { "API $it" },
                row.avd.androidVersion?.let { "Android $it" },
                row.size?.takeIf { it >= MIN_SHOWN_SIZE }?.let(::formatSize),
            ).joinToString(" · "),
        )
        is AvdState.Booting -> Subtitle(
            when (s.stage) {
                BootStage.Starting -> "Starting emulator…"
                BootStage.Booting -> "Booting Android…"
                BootStage.WaitingForAdb -> "Waiting for adb…"
            },
        )
        is AvdState.Running -> Subtitle(s.serial, mono = true)
        is AvdState.Stopping -> Subtitle(s.serial, mono = true)
        is AvdState.Failed -> Subtitle(s.reason, error = true)
    }
}

/** Seconds since [startedAt] (wall clock), checked each frame and changed once a second; 0 when null. */
@Composable
private fun rememberElapsedSeconds(startedAt: Long?, now: () -> Long): State<Int> {
    val seconds = remember(startedAt) { mutableIntStateOf(startedAt?.let { ((now() - it) / 1000).toInt().coerceAtLeast(0) } ?: 0) }
    val clock by rememberUpdatedState(now)
    if (startedAt != null) {
        LaunchedEffect(startedAt) {
            while (true) {
                withFrameMillis { }
                val s = ((clock() - startedAt) / 1000).toInt().coerceAtLeast(0)
                if (s != seconds.intValue) seconds.intValue = s
            }
        }
    }
    return seconds
}

/**
 * One AVD: kind icon, name over subtitle (and the boot track), the state controls, and More. While it has a serial the
 * row registers itself as that serial's mirror origin, so "Mirror when ready" grows the window out of it. [image] is its
 * Android version when deleting the AVD can take that along, [imageSize] its size once measured.
 */
@Composable
internal fun EmulatorRowItem(
    row: EmulatorRow,
    onEvent: (EmulatorEvent) -> Unit,
    modifier: Modifier = Modifier,
    motion: Boolean = !LocalReduceMotion.current,
    now: () -> Long = System::currentTimeMillis,
    menuInitiallyOpen: Boolean = false,
    image: SystemImage? = null,
    imageSize: Long? = null,
) {
    val shape = styledCorner(12.dp)
    val booting = row.state as? AvdState.Booting
    val elapsed = rememberElapsedSeconds(booting?.startedAt, now)
    var confirmWipe by remember { mutableStateOf(false) }
    WipeDialog(
        visible = confirmWipe && !row.deleting,
        name = row.avd.name,
        onConfirm = {
            confirmWipe = false
            onEvent(EmulatorEvent.Wipe(row.avd.id))
        },
        onDismiss = { confirmWipe = false },
        motion = motion,
    )
    var confirmDelete by remember { mutableStateOf(false) }
    // One deleted from elsewhere (or whose row is leaving) has nothing left to ask, also if that delete fails.
    LaunchedEffect(row.deleting) {
        if (row.deleting) {
            confirmWipe = false
            confirmDelete = false
        }
    }
    DeleteEmulatorDialog(
        visible = confirmDelete && !row.deleting,
        row = row,
        image = image,
        imageSize = imageSize,
        onDelete = { withImage ->
            confirmDelete = false
            onEvent(EmulatorEvent.Delete(row.avd.id, withImage))
        },
        onDismiss = { confirmDelete = false },
        motion = motion,
    )
    EmulatorRowLayout(
        motion = motion,
        // The row's height springs as its controls move between one line and two.
        modifier = modifier.fillMaxWidth()
            .then(if (motion) Modifier.animateHeight() else Modifier)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .mirrorOrigin(row.state.serialOrNull)
            .padding(10.dp),
        glyph = {
            Icon(row.avd.kind.icon(), contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        text = {
            Column {
                Text(row.avd.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RowSubtitle(subtitle(row), motion)
                BootTrack(row, elapsed, motion)
            }
        },
        controls = { RowControls(row, elapsed, onEvent, motion) },
        more = { MoreButton(row, onEvent, menuInitiallyOpen, motion, onWipe = { confirmWipe = true }, onDelete = { confirmDelete = true }) },
    )
}

/**
 * Glyph, text and More on one line, with the controls between text and More when the row is at least
 * [EMULATOR_ROW_ONE_LINE_MIN_WIDTH] wide; narrower, the controls go on a second line at the end, so they never clip.
 * With [motion] the controls (chip and button) and More glide to their new places ([layoutSpring]).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun EmulatorRowLayout(
    motion: Boolean,
    modifier: Modifier,
    glyph: @Composable () -> Unit,
    text: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    more: @Composable () -> Unit,
) = LookaheadScope {
    val glide = if (motion) Modifier.animateBounds(this, boundsTransform = { _, _ -> layoutSpring() }) else Modifier
    val contents = listOf<@Composable () -> Unit>(glyph, text, { Box(glide) { controls() } }, { Box(glide) { more() } })
    Layout(contents = contents, modifier = modifier) { (g, t, c, m), constraints ->
        val gap = 8.dp.roundToPx()
        val smallGap = 2.dp.roundToPx()
        val lineGap = 6.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val width = constraints.maxWidth
        val gp = g.first().measure(loose)
        val mp = m.first().measure(loose)
        val cp = c.first().measure(loose)
        val oneLine = width >= EMULATOR_ROW_ONE_LINE_MIN_WIDTH.roundToPx()
        val textWidth = (width - gp.width - gap * 2 - mp.width - if (oneLine) cp.width + smallGap else 0).coerceAtLeast(0)
        val tp = t.first().measure(Constraints(minWidth = textWidth, maxWidth = textWidth))
        val lineHeight = maxOf(gp.height, tp.height, mp.height, if (oneLine) cp.height else 0)
        val height = if (oneLine) lineHeight else lineHeight + lineGap + cp.height
        layout(width, height) {
            gp.place(0, (lineHeight - gp.height) / 2)
            tp.place(gp.width + gap, (lineHeight - tp.height) / 2)
            mp.place(width - mp.width, (lineHeight - mp.height) / 2)
            if (oneLine) {
                cp.place(width - mp.width - smallGap - cp.width, (lineHeight - cp.height) / 2)
            } else {
                cp.place(width - cp.width, lineHeight + lineGap)
            }
        }
    }
}

@Composable
private fun RowSubtitle(subtitle: Subtitle, motion: Boolean) {
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedContent(
        subtitle, transitionSpec = { subtitleTransform(motion, rise) }, contentAlignment = Alignment.CenterStart,
        label = "emulator subtitle",
    ) { s ->
        Text(
            s.text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (s.mono) FontFamily.Monospace else null,
            color = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (s.error) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The 3 dp boot track: grows in when booting starts, eases its fill towards 96 % over the expected boot time (moving
 * once a second), fills to 100 % when the emulator is ready, then shrinks away.
 */
@Composable
private fun BootTrack(row: EmulatorRow, elapsed: State<Int>, motion: Boolean) {
    val booting = row.state as? AvdState.Booting
    val running = row.state is AvdState.Running
    val visible = remember { MutableTransitionState(booting != null) }
    val fill = remember { Animatable(0f) }
    val expected = expectedBootMillis(row.prefs.lastBootMillis, booting?.cold == true)
    LaunchedEffect(booting != null, running) {
        when {
            booting != null -> {
                if (!visible.targetState) fill.snapTo(0f)
                visible.targetState = true
            }
            visible.targetState -> {
                if (running) fill.animateTo(1f, trackFillSpec(motion))
                visible.targetState = false
            }
        }
    }
    if (booting != null) {
        val seconds = elapsed.value
        LaunchedEffect(seconds, expected) { fill.animateTo(bootProgress(seconds * 1000L, expected), trackFillSpec(motion)) }
    }
    val color = warnColor()
    AnimatedVisibility(visible, enter = trackEnter(motion), exit = trackExit(motion)) {
        Box(
            Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp).drawBehind {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(color.copy(alpha = 0.2f), cornerRadius = r)
                drawRoundRect(color, size = Size(size.width * fill.value, size.height), cornerRadius = r)
            },
        )
    }
}

private enum class ChipKind { Booting, Running, Stopping, Failed }

private enum class ButtonKind { Start, Stop, None, Retry }

/** The state chip (with spinner, dot or nothing) and the state's button: Start, Stop, Retry or none. */
@Composable
private fun RowControls(row: EmulatorRow, elapsed: State<Int>, onEvent: (EmulatorEvent) -> Unit, motion: Boolean) {
    val id = row.avd.id
    val chip = when (row.state) {
        AvdState.Stopped -> null
        is AvdState.Booting -> ChipKind.Booting
        is AvdState.Running -> ChipKind.Running
        is AvdState.Stopping -> ChipKind.Stopping
        is AvdState.Failed -> ChipKind.Failed
    }
    val button = when (row.state) {
        AvdState.Stopped -> ButtonKind.Start
        is AvdState.Booting, is AvdState.Running -> ButtonKind.Stop
        is AvdState.Stopping -> ButtonKind.None
        is AvdState.Failed -> ButtonKind.Retry
    }
    val rise = with(LocalDensity.current) { CONTROLS_RISE.roundToPx() }
    // The chip keeps its node across Booting, Running, Stopping and Failed, so its colours can ease between them.
    // A plain holder, not state: while the chip leaves (back to Stopped) it keeps showing the last kind.
    val lastChip = remember { arrayOf(chip ?: ChipKind.Running) }
    if (chip != null) lastChip[0] = chip
    val chipVisible = remember { MutableTransitionState(chip != null) }
    chipVisible.targetState = chip != null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AnimatedVisibility(chipVisible, enter = chipEnter(motion, rise), exit = chipExit(motion)) {
            StateChip(chip ?: lastChip[0], elapsed, motion, rise)
        }
        AnimatedContent(
            button, transitionSpec = { controlsTransform(motion, rise) }, contentAlignment = Alignment.CenterEnd,
            label = "emulator button",
        ) { kind ->
            when (kind) {
                // Held off while the AVD's files are being wiped or deleted (the launcher refuses it too).
                ButtonKind.Start -> TonalAction("Start", Icons.Filled.PlayArrow, enabled = !row.wiping && !row.deleting) { onEvent(EmulatorEvent.Start(id)) }
                ButtonKind.Retry -> TonalAction("Retry", Icons.Filled.Replay, enabled = !row.wiping && !row.deleting) { onEvent(EmulatorEvent.Retry(id)) }
                ButtonKind.Stop -> Tooltip("Stop") {
                    val alpha by animateFloatAsState(if (row.deleting) MENU_ITEM_DISABLED_ALPHA else 1f, menuItemAlphaSpec(motion), label = "stop button")
                    IconButton(onClick = { onEvent(EmulatorEvent.Stop(id)) }, enabled = !row.deleting, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Stop, contentDescription = "Stop", Modifier.size(20.dp).graphicsLayer { this.alpha = alpha }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ButtonKind.None -> Spacer(Modifier.size(0.dp, 32.dp))
            }
        }
    }
}

@Composable
private fun TonalAction(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(32.dp),
        contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1, softWrap = false)
    }
}

@Stable
private class ChipColors(val container: Color, val content: Color)

@Composable
private fun chipColors(kind: ChipKind): ChipColors {
    val scheme = MaterialTheme.colorScheme
    return when (kind) {
        ChipKind.Booting -> warnColor().let { ChipColors(it.copy(alpha = 0.16f), it) }
        ChipKind.Running -> ChipColors(scheme.primary.copy(alpha = 0.14f), scheme.primary)
        ChipKind.Stopping -> ChipColors(scheme.surfaceVariant, scheme.onSurfaceVariant)
        ChipKind.Failed -> ChipColors(scheme.errorContainer, scheme.onErrorContainer)
    }
}

/** "12s" with a spinner (Booting), a dot and "Running", a spinner and "Stopping", or "Failed". */
@Composable
private fun StateChip(kind: ChipKind, elapsed: State<Int>, motion: Boolean, rise: Int) {
    val colors = chipColors(kind)
    val container by animateColorAsState(colors.container, chipColorSpec(motion), label = "emulator chip")
    val content by animateColorAsState(colors.content, chipColorSpec(motion), label = "emulator chip content")
    Box(Modifier.clip(CircleShape).background(container).padding(horizontal = 9.dp, vertical = 3.dp)) {
        AnimatedContent(
            kind, transitionSpec = { controlsTransform(motion, rise) }, contentAlignment = Alignment.CenterStart,
            label = "emulator chip label",
        ) { k ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                when (k) {
                    ChipKind.Booting, ChipKind.Stopping ->
                        CircularProgressIndicator(Modifier.size(11.dp), color = content, strokeWidth = 1.5.dp)
                    ChipKind.Running -> Box(Modifier.size(6.dp).clip(CircleShape).background(content))
                    ChipKind.Failed -> Unit
                }
                Text(
                    when (k) {
                        // Ticks in place each second, like a clock.
                        ChipKind.Booting -> "${elapsed.value}s"
                        ChipKind.Running -> "Running"
                        ChipKind.Stopping -> "Stopping"
                        ChipKind.Failed -> "Failed"
                    },
                    style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}
