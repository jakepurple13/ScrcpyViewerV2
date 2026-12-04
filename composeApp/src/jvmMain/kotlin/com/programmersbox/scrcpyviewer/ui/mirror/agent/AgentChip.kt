package com.programmersbox.scrcpyviewer.ui.mirror.agent

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.programmersbox.scrcpyviewer.agent.AgentLabels
import com.programmersbox.scrcpyviewer.agent.AgentRecordingNote
import com.programmersbox.scrcpyviewer.ui.bugreport.rememberTickingNow
import com.programmersbox.scrcpyviewer.ui.bugreport.tabular
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import kotlinx.coroutines.launch
import java.util.Locale

/** One AI agent acting on this phone: [last] is a few words of its last action, [granted] when it may change things. */
@Immutable
data class AgentPresence(val tool: String, val label: String, val last: String?, val granted: Boolean)

/** What the mirror window's title bar needs for the agent chip: the agents now on this phone, and Take back. */
@Immutable
data class AgentStrip(
    val agents: List<AgentPresence>,
    val reduceMotion: Boolean,
    val onTakeBack: (tool: String) -> Unit,
    /** The screen recording an agent runs in this window; the chip shows a red dot and its timer. */
    val recording: AgentRecordingNote? = null,
    /** The popover's Stop: stops the window's recording. */
    val onStopRecording: () -> Unit = {},
)

/** The strip width under which the chip is its dot only. */
val AGENT_COMPACT_BELOW = 520.dp

/** The chip's width when compact: its dot and padding. */
val AGENT_CHIP_COMPACT = 28.dp

private val DOT = 8.dp
private val CHIP_PADDING = 10.dp
private val CHIP_DOT_GAP = 6.dp
/** Between the agent's name and the recording's red dot. */
private val REC_GAP = 10.dp
/** The timer's widest text: recordings stop by themselves at 30 minutes, and the digits are tabular. */
private const val TIMER_TEMPLATE = "00:00"
private val POPOVER_WIDTH = 280.dp
private const val POPOVER_SCALE = 0.85f
private const val FADE_MILLIS = 150

/** What the chip says: the agent's name, or a count when several are on this phone. */
fun agentChipText(agents: List<AgentPresence>): String =
    if (agents.size == 1) agents[0].label else "${agents.size} agents"

/** The chip's description (and the dot's tooltip). */
fun agentChipDescription(agents: List<AgentPresence>): String =
    if (agents.size == 1) "${agents[0].label} is using this phone" else "${agents.size} agents are using this phone"

/** A recording's elapsed time as `mm:ss` ("01:05"); negative counts as 0. */
fun agentRecordingLabel(elapsedMillis: Long): String {
    val total = elapsedMillis.coerceAtLeast(0L) / 1000
    // Locale.ROOT: always ASCII digits.
    return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}

/** The timer's style: tabular digits, so a tick never jitters the chip. */
@Composable
private fun timerStyle() = MaterialTheme.typography.labelMedium.tabular()

/**
 * The chip's width (dot, name and padding) for [agents]; [compact] is the dot alone. With [recording] (not compact)
 * it adds the red dot and the timer. Measured once per text.
 */
@Composable
fun rememberAgentChipWidth(agents: List<AgentPresence>, compact: Boolean, recording: Boolean = false): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelMedium
    val timer = timerStyle()
    val text = if (agents.isEmpty()) "" else agentChipText(agents)
    val full = remember(text, style, density) {
        val w = with(density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp() }
        CHIP_PADDING * 2 + DOT + CHIP_DOT_GAP + w
    }
    val rec = remember(timer, density) {
        val w = with(density) { measurer.measure(TIMER_TEMPLATE, timer, maxLines = 1, softWrap = false).size.width.toDp() }
        REC_GAP + DOT + CHIP_DOT_GAP + w
    }
    return when {
        compact -> AGENT_CHIP_COMPACT
        recording -> full + rec
        else -> full
    }
}

/**
 * The title bar chip while an AI agent uses this phone: a dot and the agent's name (only the dot when [compact]). While
 * an agent records the screen it adds a red dot and the timer; compact, its dot turns red. A click opens the popover
 * with each agent's last action, the recording row with Stop, and Take back. The caller animates it in and out with
 * the strip's expand + fade; this holds the popover.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentChip(strip: AgentStrip, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val agents = strip.agents
    LaunchedEffect(agents.isEmpty()) { if (agents.isEmpty()) open = false }
    val description = agentChipDescription(agents)
    // The width glides with layoutSpring when the label changes or the chip flips between name and dot at 520 dp (a
    // discrete switch); a window drag never changes the target. Under reduce motion it snaps.
    val note = strip.recording
    // The recording last shown, so the red dot and the timer stay while the chip narrows them away. A plain holder.
    val lastNote = remember { arrayOfNulls<AgentRecordingNote>(1) }
    if (note != null) lastNote[0] = note
    val target = rememberAgentChipWidth(agents, compact, recording = note != null)
    val plain = rememberAgentChipWidth(agents, compact)
    val width by layoutDp(target, glide = !strip.reduceMotion)
    val textShown = !compact || width > AGENT_CHIP_COMPACT + 1.dp
    val recShown = textShown && (note != null || width > plain + 1.dp)
    // The red dot and the timer fade in as the chip widens to them (under reduced motion the width snaps: only this).
    val recAlpha by animateFloatAsState(
        if (note != null && !compact) 1f else 0f,
        tween(FADE_MILLIS, easing = LinearEasing),
        label = "agentChipRecording",
    )
    val shownNote = note ?: lastNote[0]
    val now = rememberTickingNow(note != null, note?.startedAtMillis ?: 0L)
    val fill by animateColorAsState(
        if (compact) Color.Transparent else colors.primaryContainer,
        tween(FADE_MILLIS, easing = LinearEasing),
        label = "agentChipFill",
    )
    // Compact, the agent's dot turns red while it records.
    val dotColor by animateColorAsState(
        if (compact && note != null) colors.error else colors.primary,
        tween(FADE_MILLIS, easing = LinearEasing),
        label = "agentChipDot",
    )
    Box(modifier) {
        TooltipArea(tooltip = {
            Surface(shape = RoundedCornerShape(4.dp), color = colors.inverseSurface) {
                Text(
                    description, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.inverseOnSurface,
                )
            }
        }) {
            Row(
                Modifier
                    .testTag("agent chip")
                    .width(width.coerceAtLeast(0.dp))
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .clickable(role = Role.Button) { open = !open }
                    .semantics { contentDescription = description }
                    .padding(start = CHIP_PADDING),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AgentDot(pulse = !strip.reduceMotion, color = dotColor)
                if (textShown) {
                    Spacer(Modifier.size(CHIP_DOT_GAP))
                    Text(
                        agentChipText(agents),
                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (recShown && shownNote != null) {
                    Row(Modifier.alpha(recAlpha), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(REC_GAP))
                        Box(Modifier.size(DOT).background(colors.error, CircleShape))
                        Spacer(Modifier.size(CHIP_DOT_GAP))
                        Text(
                            agentRecordingLabel(now.value - shownNote.startedAtMillis),
                            Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                            style = timerStyle(),
                            color = colors.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        AgentPopover(open, { open = false }, strip, now)
    }
}

/** The agent's dot; with [pulse] a ring spreads from it and fades every 2 s (the dot itself never changes). */
@Composable
private fun AgentDot(pulse: Boolean = false, color: Color = MaterialTheme.colorScheme.primary) {
    val ring = if (pulse) {
        val t = rememberInfiniteTransition(label = "agentChipPulse")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(2000), RepeatMode.Restart), label = "agentChipPulseRing")
    } else {
        null
    }
    // The ring is read only while drawing, so the pulse redraws the dot without recomposing anything.
    Box(
        Modifier.size(DOT)
            .drawBehind {
                val r = ring?.value
                if (r != null && r < 0.8f) {
                    val f = r / 0.8f
                    drawCircle(color.copy(alpha = 0.55f * (1f - f)), radius = size.minDimension / 2 + 7.dp.toPx() * f)
                }
            }
            .background(color, CircleShape),
    )
}

/** Under the chip, its right edge on the chip's, kept inside the window. */
private object BelowChipRightAligned : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        return IntOffset(x, anchorBounds.bottom + 4)
    }
}

/**
 * One block per agent: its dot and "<label> can change this phone" (or "is recording this phone", or "read this
 * phone"), "Last: <last>", the recording row ("Recording · mm:ss" and Stop) for the agent that records, and Take back.
 * It scales in from 0.85 with [layoutSpring], from its top-right corner, and fades out; under reduced motion it only
 * fades. Esc and a click outside close it.
 */
@Composable
private fun AgentPopover(open: Boolean, onDismiss: () -> Unit, strip: AgentStrip, now: State<Long>) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    if (!state.currentState && !state.targetState) return
    // The blocks it last showed: the agent list can empty while the popover fades out. A plain holder.
    val shown = remember { arrayOfNulls<List<AgentPresence>>(1) }
    if (strip.agents.isNotEmpty()) shown[0] = strip.agents
    val reduce = strip.reduceMotion
    val fade = tween<Float>(FADE_MILLIS, easing = LinearEasing)
    val origin = TransformOrigin(1f, 0f)
    Popup(
        popupPositionProvider = BelowChipRightAligned,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visibleState = state,
            enter = if (reduce) fadeIn(fade) else scaleIn(layoutSpring(), POPOVER_SCALE, origin) + fadeIn(fade),
            exit = if (reduce) fadeOut(fade) else scaleOut(layoutSpring(), POPOVER_SCALE, origin) + fadeOut(fade),
        ) {
            // Esc closes it: the popup takes focus on opening, so the key reaches it.
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Surface(
                Modifier.widthIn(max = POPOVER_WIDTH).testTag("agent popover")
                    .focusRequester(focus)
                    .focusable()
                    .onPreviewKeyEvent {
                        val esc = it.key == Key.Escape
                        if (esc && it.type == KeyEventType.KeyDown) onDismiss()
                        esc
                    },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (shown[0] ?: emptyList()).forEach { agent ->
                        AgentBlock(
                            agent, reduce, strip.recording?.takeIf { it.tool == agent.tool }, now,
                            onStopRecording = strip.onStopRecording,
                        ) { strip.onTakeBack(agent.tool) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentBlock(
    agent: AgentPresence,
    reduce: Boolean,
    recording: AgentRecordingNote?,
    now: State<Long>,
    onStopRecording: () -> Unit,
    onTakeBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgentDot()
            Text(agentTitle(agent, recording != null), style = MaterialTheme.typography.titleSmall)
        }
        // The last action fades to the next one.
        AnimatedContent(
            agent.last,
            transitionSpec = {
                (fadeIn(tween(FADE_MILLIS, easing = LinearEasing)) togetherWith fadeOut(tween(FADE_MILLIS, easing = LinearEasing)))
                    .using(SizeTransform(clip = false) { _, _ -> if (reduce) snap() else layoutSpring() })
            },
            label = "agentLast",
        ) { last ->
            if (last != null) {
                Text(
                    "Last: $last",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RecordingRow(recording, now, reduce, onStopRecording)
        TextButton(onClick = onTakeBack) { Text("Take back") }
    }
}

/**
 * What an agent's block calls it: "can change this phone" when it holds a grant, a watch list or All apps; "is
 * recording this phone" when it holds only the [recording]; else "read this phone".
 */
private fun agentTitle(agent: AgentPresence, recording: Boolean): String = when {
    agent.granted -> "${agent.label} can change this phone"
    recording -> "${agent.label} is recording this phone"
    else -> "${agent.label} read this phone"
}

/**
 * "Recording · mm:ss" and Stop while [recording] runs. It opens and closes with [layoutSpring] and a fade; under
 * reduced motion it only fades.
 */
@Composable
private fun RecordingRow(recording: AgentRecordingNote?, now: State<Long>, reduce: Boolean, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The recording last shown, kept while the row closes. A plain holder.
    val last = remember { arrayOfNulls<AgentRecordingNote>(1) }
    if (recording != null) last[0] = recording
    val fade = tween<Float>(FADE_MILLIS, easing = LinearEasing)
    AnimatedVisibility(
        recording != null,
        enter = if (reduce) fadeIn(fade) else expandVertically(layoutSpring()) + fadeIn(fade),
        exit = if (reduce) fadeOut(fade) else shrinkVertically(layoutSpring()) + fadeOut(fade),
    ) {
        val note = last[0] ?: return@AnimatedVisibility
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(DOT).background(colors.error, CircleShape))
            Text(
                "Recording · " + agentRecordingLabel(now.value - note.startedAtMillis),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.tabular(),
                maxLines = 1,
                softWrap = false,
            )
            TextButton(onClick = onStop) { Text("Stop") }
        }
    }
}

/**
 * The agents on a phone: every tool that holds a grant, watches apps, holds All apps or called a tool in the last
 * minute. A tool that holds a grant, watches apps or holds All apps can change the phone (Allow mode records no
 * grant, so a watch list or All is the sign); the rest only read.
 */
fun agentPresences(
    granted: List<String>,
    recent: List<String>,
    watching: Collection<String>,
    holdingAll: List<String>,
    last: Map<String, String>,
    recording: String? = null,
): List<AgentPresence> {
    val canChange = (granted + watching + holdingAll).toSet()
    return (granted + recent + listOfNotNull(recording) + watching + holdingAll).distinct()
        .map { AgentPresence(it, AgentLabels.label(it), last[it], granted = it in canChange) }
}

/**
 * The agent chip's state for the window of [network]: every tool holding a grant, watching apps or holding All apps,
 * recording the screen, or that called a tool in the last minute ([agentPresences]); null with none, or with no
 * controller. [onStopRecording] is the window's own stop-recording action. Take back on the agent that records also
 * stops its recording (the file is kept).
 */
@Composable
fun rememberAgentStrip(network: NetworkController?, reduceMotion: Boolean, onStopRecording: () -> Unit = {}): AgentStrip? {
    val scope = rememberCoroutineScope()
    val stopRecording by rememberUpdatedState(onStopRecording)
    val onTakeBack = remember(network) {
        { tool: String ->
            network?.let { n ->
                if (n.agentRecording?.tool == tool) stopRecording()
                scope.launch { n.takeBackAgent(tool) }
            }
            Unit
        }
    }
    LaunchedEffect(network) { network?.takeBackRequests?.collect { onTakeBack(it) } }
    if (network == null) return null
    val apps by network.agentApps.collectAsState()
    val agents = agentPresences(
        granted = network.agentsGranted,
        recent = network.agentRecent,
        watching = apps.filterValues { it.isNotEmpty() }.keys,
        holdingAll = network.agentsHoldingAll,
        last = network.agentLast,
        recording = network.agentRecording?.tool,
    )
    if (agents.isEmpty()) return null
    return AgentStrip(agents, reduceMotion, onTakeBack, network.agentRecording, onStopRecording)
}
