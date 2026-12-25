package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.BootStage
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.mirrorOrigin
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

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

/**
 * A row's subtitle: what the AVD is (Stopped), the boot stage, the serial, or the failure. Texts of the same [group]
 * change in place, others fade into each other.
 */
internal data class Subtitle(
    val text: String,
    val mono: Boolean = false,
    val error: Boolean = false,
    val group: String? = null,
    val lines: Int = if (error) 2 else 1,
)

internal fun subtitle(listed: ListedRow): Subtitle =
    listed.progress?.let(::pendingSubtitle) ?: subtitle((listed as ListedRow.Real).row)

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
        is AvdState.Failed -> when {
            // Its first lines wouldn't say what to do.
            s.problem != null -> Subtitle(if (row.needsRestart) RESTART_WINDOWS else s.reason, error = true, lines = Int.MAX_VALUE)
            else -> Subtitle(s.reason, error = true)
        }
    }
}

/** The feature is on, but only once Windows has restarted. */
private val EmulatorRow.needsRestart: Boolean get() = turnOn == TurnOnStatus.RestartNeeded

/** What Fix… helps with, or null when the row doesn't offer it. */
private fun fixable(listed: ListedRow): AccelProblem? {
    val row = (listed as? ListedRow.Real)?.row ?: return null
    if (listed.progress != null || row.wiping || row.deleting) return null
    return (row.state as? AvdState.Failed)?.problem?.takeIf { it.hasFix }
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
 * One AVD, or a new emulator that isn't one yet: kind icon, name over subtitle (and the boot or download bar), the state
 * controls, and More. It is the same row for both, so that one turns into the other in place. While an AVD has a serial
 * the row registers itself as that serial's mirror origin, so "Mirror when ready" grows the window out of it. [image] is
 * its Android version when deleting the AVD can take that along, [imageSize] its size once measured.
 */
@Composable
internal fun EmulatorRowItem(
    listed: ListedRow,
    onEvent: (EmulatorEvent) -> Unit,
    modifier: Modifier = Modifier,
    motion: Boolean = !LocalReduceMotion.current,
    now: () -> Long = System::currentTimeMillis,
    menuInitiallyOpen: Boolean = false,
    image: SystemImage? = null,
    imageSize: Long? = null,
) {
    val shape = styledCorner(12.dp)
    val row = (listed as? ListedRow.Real)?.row
    val pending = listed as? ListedRow.Pending
    val booting = row?.state as? AvdState.Booting
    val elapsed = rememberElapsedSeconds(booting?.startedAt, now)
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf(false) }
    val problem = fixable(listed)
    if (row != null) {
        // One that starts again has nothing left to fix.
        LaunchedEffect(problem) { if (problem == null) fixing = false }
        val shownProblem = heldWhileLeaving(problem != null, problem)
        if (shownProblem != null) {
            AccelerationDialog(
                visible = fixing && problem != null,
                problem = shownProblem,
                status = row.turnOn,
                onTurnOn = { onEvent(EmulatorEvent.TurnOnVirtualization(row.avd.id)) },
                onDismiss = { fixing = false },
                motion = motion,
            )
        }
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
    }
    EmulatorRowLayout(
        motion = motion,
        // The row's height springs as its controls move between one line and two.
        modifier = modifier.fillMaxWidth()
            .then(if (motion) Modifier.animateHeight() else Modifier)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .mirrorOrigin(row?.state?.serialOrNull)
            .padding(10.dp),
        glyph = {
            Icon(listed.kind.icon(), contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        text = {
            Column {
                Text(listed.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RowSubtitle(subtitle(listed), motion)
                AnimatedVisibility(problem != null && row?.needsRestart == false, enter = growEnter(motion), exit = shrinkExit(motion)) {
                    InlineButton({ fixing = true }) { Text("Fix…") }
                }
                BootTrack(row, elapsed, motion)
                PendingTrack(listed.progress, listed.queued, motion)
            }
        },
        controls = { RowControls(listed, elapsed, onEvent, motion) },
        more = {
            // Nothing to offer for a new one until it failed.
            val failed = pending?.new?.state is PendingState.Failed
            AnimatedVisibility(row != null || failed, enter = chipEnter(motion, 0), exit = chipExit(motion)) {
                MoreButton(
                    enabled = if (row != null) !row.deleting else failed && !pending.leaving,
                    menuInitiallyOpen, motion,
                ) { dismiss ->
                    if (row != null) {
                        EmulatorMenu(
                            row, onEvent, dismiss, onWipe = { confirmWipe = true }, onDelete = { confirmDelete = true }, motion,
                            installing = listed.progress != null, installFailed = listed.progress is PendingState.Failed,
                        )
                    } else if (pending != null) {
                        PendingMenu(onDelete = { dismiss(); onEvent(EmulatorEvent.CancelPending(pending.new.key)) }, motion)
                    }
                }
            }
        },
    )
}

/**
 * Glyph, text and More on one line, with the controls between text and More when the row is at least
 * [EMULATOR_ROW_ONE_LINE_MIN_WIDTH] wide; narrower, the controls go on a second line at the end, so they never clip.
 * With [motion] the controls (chip and button) glide between the lines ([layoutSpring]). Their width is their own to
 * animate, and all else follows it in the same frame.
 */
@Composable
private fun EmulatorRowLayout(
    motion: Boolean,
    modifier: Modifier,
    glyph: @Composable () -> Unit,
    text: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    more: @Composable () -> Unit,
) = LookaheadScope {
    val scope = rememberCoroutineScope()
    val line = remember { SecondLine(scope) }
    // The lookahead tells a text early that it will wrap. More's box is there also when More isn't.
    Layout(contents = listOf(glyph, text, controls, { Box { more() } }), modifier = modifier) { (g, t, c, m), constraints ->
        val gap = 8.dp.roundToPx()
        val smallGap = 2.dp.roundToPx()
        val lineGap = 6.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val width = constraints.maxWidth
        val gp = g.first().measure(loose)
        val mp = m.first().measure(loose)
        val cp = c.first().measure(loose)
        val oneLine = width >= EMULATOR_ROW_ONE_LINE_MIN_WIDTH.roundToPx()
        // A row without More has its controls at the very end.
        val moreGap = minOf(smallGap, mp.width)
        val textWidth = (width - gp.width - gap * 2 - mp.width - if (oneLine) cp.width + moreGap else 0).coerceAtLeast(0)
        val tp = t.first().measure(Constraints(minWidth = textWidth, maxWidth = textWidth))
        val lineHeight = maxOf(gp.height, tp.height, mp.height, if (oneLine) cp.height else 0)
        val height = if (oneLine) lineHeight else lineHeight + lineGap + cp.height
        val second = if (motion && !isLookingAhead) line.share(second = !oneLine) else if (oneLine) 0f else 1f
        layout(width, height) {
            gp.place(0, (lineHeight - gp.height) / 2)
            tp.place(gp.width + gap, (lineHeight - tp.height) / 2)
            mp.place(width - mp.width, (lineHeight - mp.height) / 2)
            cp.place(
                lerp(width - mp.width - moreGap - cp.width, width - cp.width, second),
                lerp((lineHeight - cp.height) / 2, lineHeight + lineGap, second),
            )
        }
    }
}

/** How far the controls are on the second line: 0 beside the text, 1 under it. Known only once the row is measured. */
private class SecondLine(private val scope: CoroutineScope) {
    private var share: Animatable<Float, AnimationVector1D>? = null

    fun share(second: Boolean): Float {
        val target = if (second) 1f else 0f
        val anim = share ?: Animatable(target).also { share = it }
        if (anim.targetValue != target) scope.launch { anim.animateTo(target, layoutSpring()) }
        return anim.value
    }
}

@Composable
private fun RowSubtitle(subtitle: Subtitle, motion: Boolean) {
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedContent(
        subtitle, transitionSpec = { subtitleTransform(motion, rise) }, contentAlignment = Alignment.CenterStart,
        label = "emulator subtitle", contentKey = { it.group ?: it },
    ) { s ->
        Text(
            s.text,
            // A failure comes on its own, so it is spoken. The other states would be too much.
            if (s.error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            style = if (s.group != null) MaterialTheme.typography.bodySmall.evenDigits() else MaterialTheme.typography.bodySmall,
            fontFamily = if (s.mono) FontFamily.Monospace else null,
            color = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = s.lines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Digits of the same width, so that a number that counts doesn't shake. */
private fun TextStyle.evenDigits(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * The 3 dp boot track: grows in when booting starts, eases its fill towards 96 % over the expected boot time (moving
 * once a second), fills to 100 % when the emulator is ready, then shrinks away.
 */
@Composable
private fun BootTrack(row: EmulatorRow?, elapsed: State<Int>, motion: Boolean) {
    val booting = row?.state as? AvdState.Booting
    val running = row?.state is AvdState.Running
    val visible = remember { MutableTransitionState(booting != null) }
    val fill = remember { Animatable(0f) }
    val expected = expectedBootMillis(row?.prefs?.lastBootMillis, booting?.cold == true)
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

private enum class ChipKind { Booting, Running, Stopping, Failed, Downloading }

private enum class ButtonKind { Start, Stop, None, Retry, Cancel }

private fun chipKind(listed: ListedRow): ChipKind? = when (listed.progress) {
    is PendingState.Downloading -> ChipKind.Downloading
    // A failed one says all of its reason instead, which needs the room.
    null -> when ((listed as ListedRow.Real).row.state) {
        AvdState.Stopped -> null
        is AvdState.Booting -> ChipKind.Booting
        is AvdState.Running -> ChipKind.Running
        is AvdState.Stopping -> ChipKind.Stopping
        is AvdState.Failed -> ChipKind.Failed
    }
    else -> null
}

private fun buttonKind(listed: ListedRow): ButtonKind = when (listed.progress) {
    PendingState.Waiting, is PendingState.Downloading, is PendingState.Unpacking, PendingState.WaitingForStop -> ButtonKind.Cancel
    PendingState.Creating -> ButtonKind.None
    is PendingState.Failed -> ButtonKind.Retry
    null -> when ((listed as ListedRow.Real).row.state) {
        AvdState.Stopped -> ButtonKind.Start
        is AvdState.Booting, is AvdState.Running -> ButtonKind.Stop
        is AvdState.Stopping -> ButtonKind.None
        is AvdState.Failed -> ButtonKind.Retry
    }
}

/** The state chip (with spinner, dot, percent or nothing) and the state's button: Start, Stop, Retry, Cancel or none. */
@Composable
private fun RowControls(listed: ListedRow, elapsed: State<Int>, onEvent: (EmulatorEvent) -> Unit, motion: Boolean) {
    val chip = chipKind(listed)
    val button = buttonKind(listed)
    val download = listed.progress as? PendingState.Downloading
    val percent = heldWhileLeaving(download != null, download?.percent ?: 0)
    // Held off while the AVD's files are being wiped or deleted (the launcher refuses it too), or the row leaves.
    val leaving = when (listed) {
        is ListedRow.Real -> listed.row.deleting
        is ListedRow.Pending -> listed.leaving
    }
    val startable = !leaving && (listed as? ListedRow.Real)?.row?.wiping != true
    /** Buttons on their way out are of the other kind when the row just became real: those do nothing. */
    fun send(real: (String) -> EmulatorEvent?, new: (Long) -> EmulatorEvent?) {
        val event = when (listed) {
            is ListedRow.Real -> real(listed.row.avd.id)
            is ListedRow.Pending -> new(listed.new.key)
        }
        event?.let(onEvent)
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
            StateChip(chip ?: lastChip[0], elapsed, percent, motion, rise)
        }
        AnimatedContent(
            button, transitionSpec = { controlsTransform(motion, rise) }, contentAlignment = Alignment.CenterEnd,
            label = "emulator button",
        ) { kind ->
            when (kind) {
                ButtonKind.Start -> TonalAction("Start", Icons.Filled.PlayArrow, startable) { send({ EmulatorEvent.Start(it) }, { null }) }
                ButtonKind.Retry -> TonalAction("Retry", Icons.Filled.Replay, startable) {
                    send(
                        { if (listed.progress != null) EmulatorEvent.RetryInstall(it) else EmulatorEvent.Retry(it) },
                        { EmulatorEvent.RetryPending(it) },
                    )
                }
                ButtonKind.Stop -> IconAction("Stop", Icons.Filled.Stop, 32.dp, 20.dp, enabled = !leaving, motion) {
                    send({ EmulatorEvent.Stop(it) }, { null })
                }
                // As wide as More, whose place at the row's end it has.
                ButtonKind.Cancel -> Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    IconAction("Cancel download", Icons.Filled.Close, 28.dp, 18.dp, enabled = !leaving, motion) {
                        // It comes in where Retry was: the second click of a double-click there must not cancel again.
                        if (transition.currentState == EnterExitState.Visible) {
                            send({ EmulatorEvent.CancelInstall(it) }, { EmulatorEvent.CancelPending(it) })
                        }
                    }
                }
                ButtonKind.None -> Spacer(Modifier.size(0.dp, 32.dp))
            }
        }
    }
}

@Composable
internal fun IconAction(label: String, icon: ImageVector, size: Dp, iconSize: Dp, enabled: Boolean, motion: Boolean, onClick: () -> Unit) = Tooltip(label) {
    val alpha by animateFloatAsState(if (enabled) 1f else MENU_ITEM_DISABLED_ALPHA, menuItemAlphaSpec(motion), label = label)
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(size)) {
        Icon(
            icon, contentDescription = label, Modifier.size(iconSize).graphicsLayer { this.alpha = alpha },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TonalAction(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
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
        ChipKind.Running, ChipKind.Downloading -> ChipColors(scheme.primary.copy(alpha = 0.14f), scheme.primary)
        ChipKind.Stopping -> ChipColors(scheme.surfaceVariant, scheme.onSurfaceVariant)
        ChipKind.Failed -> ChipColors(scheme.errorContainer, scheme.onErrorContainer)
    }
}

/** "12s" with a spinner (Booting), a dot and "Running", a spinner and "Stopping", "Failed", or "48%" (Downloading). */
@Composable
private fun StateChip(kind: ChipKind, elapsed: State<Int>, percent: Int, motion: Boolean, rise: Int) {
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
                    ChipKind.Downloading -> {
                        PercentText(percent, content)
                        return@Row
                    }
                }
                Text(
                    when (k) {
                        // Ticks in place each second, like a clock.
                        ChipKind.Booting -> "${elapsed.value}s"
                        ChipKind.Running -> "Running"
                        ChipKind.Stopping -> "Stopping"
                        ChipKind.Failed -> "Failed"
                        ChipKind.Downloading -> ""
                    },
                    style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** As wide as "100%" from the start. The bar already says it to a screen reader. */
@Composable
private fun PercentText(percent: Int, color: Color) = Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
    val style = MaterialTheme.typography.labelMedium.evenDigits()
    Text("100%", Modifier.graphicsLayer { alpha = 0f }, style = style, maxLines = 1, softWrap = false)
    Text("$percent%", style = style, color = color, maxLines = 1, softWrap = false)
}
