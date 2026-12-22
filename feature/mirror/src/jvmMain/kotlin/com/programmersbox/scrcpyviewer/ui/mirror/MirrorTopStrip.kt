package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import com.programmersbox.scrcpyviewer.ui.mirror.agent.AGENT_COMPACT_BELOW
import com.programmersbox.scrcpyviewer.ui.mirror.agent.AgentChip
import com.programmersbox.scrcpyviewer.ui.mirror.agent.AgentStrip
import com.programmersbox.scrcpyviewer.ui.mirror.agent.rememberAgentChipWidth
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ARRANGE_LABEL
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeButton
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeMenu
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.ArrangePlace
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.common.CopyButton
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.rememberCopyAction
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowRole
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowerChip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.SendInputButton
import com.programmersbox.scrcpyviewer.ui.mirror.follow.SendInputMenu
import com.programmersbox.scrcpyviewer.ui.mirror.follow.sendInputLabel
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FOLLOWER_FIXED
import com.programmersbox.scrcpyviewer.ui.mirror.follow.MODEL_KEEP
import com.programmersbox.scrcpyviewer.ui.mirror.follow.SendPlace
import com.programmersbox.scrcpyviewer.ui.mirror.follow.ChipWidths
import com.programmersbox.scrcpyviewer.ui.mirror.follow.StripMins
import com.programmersbox.scrcpyviewer.ui.mirror.follow.rememberChipWidths
import com.programmersbox.scrcpyviewer.ui.mirror.follow.stripEnter
import com.programmersbox.scrcpyviewer.ui.mirror.follow.stripExit
import com.programmersbox.scrcpyviewer.ui.mirror.follow.stripModelStyle
import com.programmersbox.scrcpyviewer.ui.mirror.follow.stripRoom
import com.programmersbox.scrcpyviewer.ui.theme.warnColor
import com.programmersbox.scrcpyviewer.ui.window.AppTitleBarScope
import com.programmersbox.scrcpyviewer.ui.window.WindowChrome
import kotlin.math.min
import kotlinx.coroutines.flow.first
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import androidx.compose.animation.core.snap

/** Widths (dp) of the top strip at which secondary parts start to collapse into the overflow menu. */
private val DETAILS_MIN = 740.dp
private val COPY_MIN = 620.dp
private val FIT_MIN = 480.dp
private val ZOOM_MIN = 340.dp

/** [TopStrip] drawn inside the content (offscreen renders): nothing to mark for the window. */
internal object NoTitleBarScope : AppTitleBarScope {
    override val chrome get() = WindowChrome.System
    override fun Modifier.interactive(key: String): Modifier = this
}

/**
 * The status dot, model, details, zoom controls and overflow menu; the mirror window's title bar. In the custom bar
 * it is transparent (the bar paints `surfaceContainer`) and as tall as the bar; its clickables are [interactive].
 *
 * With [follow]: the "Following" chip after the model while this window follows, and the "Send input to…" button
 * before the copy button while other mirror windows are open (never on a follower). With [arrange] (two or more mirror
 * windows open): the Arrange button before the copy button, in the ⋮ menu when narrow. With [agent]: the agent chip
 * before the zoom controls while an AI agent uses the phone (its name from 520 dp up, else only its dot; an agent's
 * recording adds its red dot and timer). Which parts show is [stripRoom];
 * every part that comes or goes expands or shrinks with a fade ([stripEnter], [stripExit]), so starting or stopping
 * following, opening a second window or resizing never changes the bar in one frame.
 */
@Composable
fun AppTitleBarScope.TopStrip(
    state: MirrorUiState,
    follow: FollowStrip? = null,
    arrange: ArrangeStrip? = null,
    agent: AgentStrip? = null,
    /** The phone's network condition while one is on (its chip sits before the agent's). */
    condition: ConditionChipState? = null,
    /** "Layout on" while an Inspect tool is on in this window (after the condition chip). */
    inspect: String? = null,
    /** The Macros tab's state: its chip shows while [macrosShown] (recording, playing, then Done). */
    macros: com.programmersbox.scrcpyviewer.macros.MacrosState? = null,
    macrosShown: Boolean = false,
    /** The macro chip was clicked: a recording stops into Review, a play shows its tab. */
    onMacrosChip: () -> Unit = {},
    /** The Repro button; null where the window keeps nothing for a repro. */
    repro: ReproStripState? = null,
    onZoom: (ZoomCommand) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val custom = chrome == WindowChrome.Custom
    val reduce = (follow?.reduceMotion ?: arrange?.reduceMotion ?: agent?.reduceMotion ?: condition?.reduceMotion) == true
    // The condition last shown, so the chip keeps its name while it shrinks away (Normal again). A plain holder.
    val lastCondition = remember { arrayOfNulls<ConditionChipState>(1) }
    if (condition != null) lastCondition[0] = condition
    val lastInspect = remember { arrayOfNulls<String>(1) }
    if (inspect != null) lastInspect[0] = inspect
    val modelStyle = stripModelStyle()
    val chip = rememberChipWidths(state.model, modelStyle, follow)
    // The chip's widths while it leaves (following stopped, chip already null), so its width cap does not jump. A
    // plain holder.
    val lastChip = remember { arrayOfNulls<ChipWidths>(1) }
    if (chip != null) lastChip[0] = chip
    // The same for the Arrange button while it shrinks away (the second window closed, arrange already null).
    val lastArrange = remember { arrayOfNulls<ArrangeStrip>(1) }
    if (arrange != null) lastArrange[0] = arrange
    // The same for the agent chip while it leaves (the last agent taken back, agent already null).
    val lastAgent = remember { arrayOfNulls<AgentStrip>(1) }
    if (agent != null && agent.agents.isNotEmpty()) lastAgent[0] = agent
    BoxWithConstraints(Modifier.fillMaxWidth().background(if (custom) Color.Transparent else colors.surfaceContainer)) {
        val w = maxWidth
        val agentCompact = w < AGENT_COMPACT_BELOW
        val agentShown = agent != null && agent.agents.isNotEmpty()
        val agentWidth = rememberAgentChipWidth(
            (agent ?: lastAgent[0])?.agents.orEmpty(), agentCompact, recording = agentShown && agent.recording != null,
        )
        val room = stripRoom(
            w, STRIP_MINS, state.details.isNotEmpty(), follow, chip, arrange = arrange != null, repro = repro != null,
            agent = (if (agentShown) agentWidth + STRIP_GAP else 0.dp) +
                (if (condition != null) conditionChipWidth(agentCompact) + STRIP_GAP else 0.dp) +
                (if (inspect != null) com.programmersbox.scrcpyviewer.ui.mirror.inspect.inspectChipWidth(agentCompact) + STRIP_GAP else 0.dp) +
                (if (macrosShown) com.programmersbox.scrcpyviewer.macros.ui.macrosChipWidth(agentCompact) + STRIP_GAP else 0.dp),
        )
        val following = follow?.role is FollowRole.Follower
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (custom) 0.dp else 4.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dot = when (state.status) {
                SessionStatus.Running -> colors.primary
                SessionStatus.Connecting -> warnColor()
                else -> colors.error
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            // The model and the details take the room the controls leave; the controls keep their content width,
            // and the model ellipsizes after the details (secondary text) have been dropped. The chip is measured
            // before the model but leaves it MODEL_KEEP (stripRoom moves the controls out first).
            Row(Modifier.weight(1f).padding(start = STRIP_GAP), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.model,
                    Modifier.weight(1f, fill = false),
                    style = modelStyle,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (follow != null) {
                    val keep = minOf((chip ?: lastChip[0])?.model ?: MODEL_KEEP, MODEL_KEEP)
                    FollowerChip(
                        following, follow.leaderTitle, follow.layoutDiffers, follow.reduceMotion,
                        Modifier.widthIn(max = (w - FOLLOWER_FIXED - keep).coerceAtLeast(STRIP_GAP * 4)),
                        compactWarning = room.compactWarning,
                        gap = STRIP_GAP,
                    )
                }
                StripSlot(room.details, reduce) {
                    Text(
                        state.details,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            StripSlot(condition != null, reduce) {
                (condition ?: lastCondition[0])?.let { ConditionTitleChip(it, agentCompact) }
            }
            StripSlot(inspect != null, reduce) {
                (inspect ?: lastInspect[0])?.let { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTitleChip(it, agentCompact) }
            }
            StripSlot(macrosShown && macros != null, reduce) {
                macros?.let {
                    com.programmersbox.scrcpyviewer.macros.ui.MacrosChip(
                        it, LocalReduceMotion.current, agentCompact, onMacrosChip, Modifier.interactive("macros"),
                    )
                }
            }
            StripSlot(agentShown, reduce) {
                (agent?.takeIf { it.agents.isNotEmpty() } ?: lastAgent[0])?.let { AgentChip(it, agentCompact, Modifier.interactive("agent")) }
            }
            StripSlot(room.zoom, reduce) { ZoomControls(state, onZoom) }
            StripSlot(room.fit, reduce) {
                FilterChip(
                    selected = state.fit,
                    onClick = { onZoom(if (state.fit) ZoomCommand.Actual else ZoomCommand.Fit) },
                    label = { Text("Fit to window", maxLines = 1, softWrap = false) },
                    modifier = Modifier.interactive("fit"),
                )
            }
            // A follower never shows it: it changes role only when its leader lets it go or closes.
            val sendStrip = follow != null && !following && (room.send == SendPlace.Words || room.send == SendPlace.Icon)
            StripSlot(sendStrip, reduce) {
                if (follow != null) {
                    SendInputButton(
                        follow.role, follow.others, follow.captureOn, follow.onChange,
                        compact = room.send != SendPlace.Words, modifier = Modifier.interactive("send-input"), reduceMotion = reduce,
                    )
                }
            }
            StripSlot(room.repro == ArrangePlace.Strip, reduce) {
                repro?.let { ReproButton(it, Modifier.interactive("repro")) }
            }
            StripSlot(room.arrange == ArrangePlace.Strip, reduce) {
                (arrange ?: lastArrange[0])?.let { ArrangeButton(it, Modifier.interactive("arrange")) }
            }
            StripSlot(room.copy, reduce) { CopyButton(text = { state.command }, label = "Copy command", modifier = Modifier.interactive("copy")) }
            StripSlot(room.overflow, reduce) {
                OverflowMenu(
                    state, onZoom, showZoom = room.zoom, showFit = room.fit, showCopy = room.copy,
                    follow = follow.takeIf { room.send == SendPlace.Overflow },
                    arrange = arrange.takeIf { room.arrange == ArrangePlace.Overflow },
                    repro = repro.takeIf { room.repro == ArrangePlace.Overflow },
                )
            }
        }
    }
}

/** One title bar part, with the gap before it inside its expand / shrink + fade, so the gap comes and goes with it. */
@Composable
private fun StripSlot(visible: Boolean, reduce: Boolean, content: @Composable () -> Unit) {
    // Fully qualified: no RowScope variant, the transitions are given here.
    androidx.compose.animation.AnimatedVisibility(visible, enter = stripEnter(reduce), exit = stripExit(reduce)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(STRIP_GAP))
            content()
        }
    }
}

/** Widths (dp) of the top strip at which secondary parts collapse into the overflow menu ([stripRoom] adds following). */
private val STRIP_MINS = StripMins(details = DETAILS_MIN, copy = COPY_MIN, fit = FIT_MIN, zoom = ZOOM_MIN)

/** Space between the title bar's parts. */
private val STRIP_GAP = 10.dp

/** "−", the zoom percent (a click toggles Fit and 100 %) and "+". */
@Composable
private fun AppTitleBarScope.ZoomControls(state: MirrorUiState, onZoom: (ZoomCommand) -> Unit) {
    val scale = state.zoom ?: state.fittedScale
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onZoom(ZoomCommand.Out) }, Modifier.interactive("zoom-out").size(32.dp)) {
            Text("−", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
        }
        TextButton(
            onClick = { onZoom(if (state.fit) ZoomCommand.Actual else ZoomCommand.Fit) },
            Modifier.interactive("zoom-percent").widthIn(min = 56.dp),
            contentPadding = PaddingValues(horizontal = 6.dp),
        ) {
            ZoomReadout(ZoomReading(scale, state.fit))
        }
        IconButton(onClick = { onZoom(ZoomCommand.In) }, Modifier.interactive("zoom-in").size(32.dp)) {
            Text("+", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * The zoom percent, rolling to a new value: up (the new one in from below) when the zoom grows, down when it
 * shrinks. A fitted scale that follows a window resize changes at once, without a roll.
 */
@Composable
private fun ZoomReadout(reading: ZoomReading) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = reading,
        transitionSpec = {
            val roll = Zoom.roll(initialState, targetState)
            val spec = tween<IntOffset>(OPEN_MILLIS, easing = EmphasizedDecelerate)
            val fade = tween<Float>(OPEN_MILLIS, easing = EmphasizedDecelerate)
            when (roll) {
                0 -> EnterTransition.None togetherWith ExitTransition.None
                else -> (slideInVertically(spec) { it * roll } + fadeIn(fade)) togetherWith
                    (slideOutVertically(spec) { -it * roll } + fadeOut(fade))
            }.using(SizeTransform(clip = true) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
        },
        contentAlignment = Alignment.Center,
        contentKey = { Zoom.label(it.scale) },
        label = "zoom",
    ) {
        Text(
            Zoom.label(it.scale),
            maxLines = 1,
            softWrap = false,
            fontFamily = FontFamily.Monospace,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
    }
}

/** The "⋮" menu holding what the top strip has no room for. */
@Composable
private fun AppTitleBarScope.OverflowMenu(
    state: MirrorUiState,
    onZoom: (ZoomCommand) -> Unit,
    showZoom: Boolean,
    showFit: Boolean,
    showCopy: Boolean,
    /** "Send input to…" when the strip has no room for its button: the item opens its menu here. */
    follow: FollowStrip? = null,
    /** "Arrange mirror windows" when the strip has no room for its button: the item opens its menu here. */
    arrange: ArrangeStrip? = null,
    /** "Save a repro…" when the strip has no room for the Repro button. */
    repro: ReproStripState? = null,
) {
    var open by remember { mutableStateOf(false) }
    var sendOpen by remember { mutableStateOf(false) }
    var arrangeOpen by remember { mutableStateOf(false) }
    val copy = rememberCopyAction()
    Box {
        if (follow != null) {
            SendInputMenu(sendOpen, { sendOpen = false }, follow.role, follow.others, follow.captureOn, follow.onChange)
        }
        // Kept composed after the button moves back to the strip (the pick widened the window), so the menu still
        // closes with its animation.
        val lastArrange = remember { arrayOfNulls<ArrangeStrip>(1) }
        if (arrange != null) lastArrange[0] = arrange
        lastArrange[0]?.let { ArrangeMenu(arrangeOpen, { arrangeOpen = false }, it) }
        IconButton(onClick = { open = true }, Modifier.interactive("overflow").size(32.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun item(text: String, command: ZoomCommand? = null, onClick: () -> Unit = {}) {
                DropdownMenuItem(
                    text = { Text(text, maxLines = 1, softWrap = false) },
                    onClick = { open = false; if (command != null) onZoom(command) else onClick() },
                )
            }
            if (!showZoom) {
                item("Zoom in", ZoomCommand.In)
                item("Zoom out", ZoomCommand.Out)
            }
            if (!showFit) {
                item(if (state.fit) "Fit to window ✓" else "Fit to window", ZoomCommand.Fit)
                item("Actual size (100%)", ZoomCommand.Actual)
            }
            if (!showCopy) {
                item("Copy command") { copy(state.command) }
            }
            if (follow != null) {
                item(sendInputLabel(follow.role)) { sendOpen = true }
            }
            if (arrange != null) {
                item(ARRANGE_LABEL) { arrangeOpen = true }
            }
            if (repro != null) {
                item("$SAVE_REPRO_LABEL…") { repro.onClick() }
            }
        }
    }
}
