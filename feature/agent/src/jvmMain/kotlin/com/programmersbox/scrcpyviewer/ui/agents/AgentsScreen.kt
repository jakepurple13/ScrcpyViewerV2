package com.programmersbox.scrcpyviewer.ui.agents

import com.programmersbox.scrcpyviewer.ui.theme.materialRows
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.programmersbox.scrcpyviewer.agent.AgentLabels
import com.programmersbox.scrcpyviewer.agent.AgentSession
import com.programmersbox.scrcpyviewer.agent.BoardState
import com.programmersbox.scrcpyviewer.agent.ControlRow
import com.programmersbox.scrcpyviewer.agent.Notifier
import com.programmersbox.scrcpyviewer.agent.RowKind
import com.programmersbox.scrcpyviewer.agent.RunMode
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.ui.bugreport.mergeRows
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.DetailBackButton
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.RowHighlight
import com.programmersbox.scrcpyviewer.ui.common.RowOrigin
import com.programmersbox.scrcpyviewer.ui.common.expandFadeIn
import com.programmersbox.scrcpyviewer.ui.common.glideHeightOnFlip
import com.programmersbox.scrcpyviewer.ui.common.glideHeightOnReflow
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.highlightContainer
import com.programmersbox.scrcpyviewer.ui.common.highlightPart
import com.programmersbox.scrcpyviewer.ui.common.itemSwitchTransform
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberRowHighlight
import com.programmersbox.scrcpyviewer.ui.common.rowOrigin
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.common.shrinkFadeOut
import com.programmersbox.scrcpyviewer.ui.common.switchDirection
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.listRow
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** What the Agents screen's buttons do. */
data class AgentsActions(
    /** Show window: the background session gets a mirror window, without restarting. */
    val showWindow: (String) -> Unit,
    /** Take back: [tool] loses control of the phone; a background session also ends (its recording is saved). */
    val takeBack: (serial: String, tool: String) -> Unit,
    /** End session: the background session ends (its recording is saved). */
    val endSession: (String) -> Unit,
    /** Don't allow or Allow on a waiting row: answers [agent]'s question on that phone, as its notification would. */
    val answer: (serial: String, agent: String, allowed: Boolean) -> Unit = { _, _, _ -> },
)

/** One row of Controlling a phone: a phone and the agent on it (or asking for it, or none). */
data class AgentRowKey(val serial: String, val tool: String, val kind: RowKind = RowKind.Controlling)

val ControlRow.key: AgentRowKey get() = AgentRowKey(serial, tool, kind)

/**
 * Which row the Agents screen shows. Hoist it above the navigation (App does), so a click on a background session's
 * notice can pick a phone ([show]) before the screen is up.
 */
@Stable
class AgentsSelection {
    /** The row the user picked, or null for the first row. */
    var selected: AgentRowKey? by mutableStateOf(null)
        private set

    /** A phone to select (and open) as soon as a row for it shows; a notice asked for it before the agent had control. */
    var pendingSerial: String? by mutableStateOf(null)
        private set

    fun select(key: AgentRowKey) {
        selected = key
        pendingSerial = null
    }

    /** Selects [serial]'s phone, now or once an agent controls it. */
    fun show(serial: String) {
        pendingSerial = serial
    }

    internal fun clear() {
        selected = null
    }

    internal fun dropPending(serial: String) {
        if (pendingSerial == serial) pendingSerial = null
    }
}

@Composable
fun rememberAgentsSelection(): AgentsSelection = remember { AgentsSelection() }

const val AGENTS_EMPTY = "When an agent controls a phone, in a window or in the background, it shows here."

/** The end of the Agents rail badge's description; the badge shows while a background question waits. */
const val AGENTS_WAITING = "waiting for your answer"

fun agentsBadgeDescription(count: Int): String = if (count == 1) "1 phone $AGENTS_WAITING" else "$count phones $AGENTS_WAITING"

/** The mode chip's cross-fade: 0 shows Background, 1 Window (tests read it). */
internal val AgentChipFade = SemanticsPropertyKey<Float>("AgentChipFade")

/** How long a notice's phone stays picked once its question has gone and no agent row came. */
private const val PENDING_GRACE_MILLIS = 5_000L

private val AgentListMinWidth = 280.dp
private val AgentListPreferredWidth = 340.dp

/** The live preview's width; the frame is sampled at most every [PREVIEW_SAMPLE_MILLIS]. */
private val PreviewWidth = 150.dp
private const val PREVIEW_SAMPLE_MILLIS = 500L

/** Pixels of the preview bitmap (2x [PreviewWidth], for sharp HiDPI). */
private const val PREVIEW_MAX_PX_WIDTH = 300
private const val PREVIEW_MAX_PX_HEIGHT = 700

/**
 * The Agents destination: every phone an agent controls, in a window or in the background (a row per phone and
 * agent), with a background session's waiting question (answered here too) and any background session no agent
 * controls, then the connected agents. A task screen: two panes from 840 dp, else the list first and the picked row's
 * detail pushed over it. [frames] gives a phone's session frames for the live preview, or null without a session.
 */
@Composable
fun AgentsScreen(
    state: BoardState,
    frames: (String) -> StateFlow<VideoFrame?>?,
    actions: AgentsActions,
    panes: ListDetailPanes,
    modifier: Modifier = Modifier,
    selection: AgentsSelection = rememberAgentsSelection(),
    now: () -> Long = System::currentTimeMillis,
) {
    val rows = state.rows
    val current = rows.firstOrNull { it.key == selection.selected } ?: rows.firstOrNull()
    // A notice asked for a phone: pick its row once it is there, and open it over a narrow list.
    LaunchedEffect(rows, selection.pendingSerial) {
        val pending = selection.pendingSerial ?: return@LaunchedEffect
        rows.firstOrNull { it.serial == pending }?.let {
            selection.select(it.key)
            panes.push()
        }
    }
    // The question was answered No (or got none): no row comes, so stop waiting for one. The grace covers an Allow
    // whose question clears a moment before the agent's row shows.
    val pending = selection.pendingSerial
    val waitingForRow = pending != null && pending !in state.asking && rows.none { it.serial == pending }
    LaunchedEffect(pending, waitingForRow) {
        if (pending == null || !waitingForRow) return@LaunchedEffect
        delay(PENDING_GRACE_MILLIS)
        selection.dropPending(pending)
    }
    // The open row left (taken back, session ended): back to the list, as the other task screens do. When the same
    // phone has another row (its question became control, or control ended and the session runs on), that one opens.
    LaunchedEffect(rows) {
        val picked = selection.selected ?: return@LaunchedEffect
        if (rows.none { it.key == picked }) {
            val samePhone = rows.firstOrNull { it.serial == picked.serial }
            if (samePhone != null) {
                selection.select(samePhone.key)
            } else {
                selection.clear()
                panes.back()
            }
        }
    }
    val reduceMotion = LocalReduceMotion.current
    AdaptiveListDetail(
        panes = panes,
        listMinWidth = AgentListMinWidth,
        listPreferredWidth = AgentListPreferredWidth,
        hasSelection = current != null,
        // The list fills the width only with no rows; otherwise two panes always show a phone (the first row when
        // none is picked), so Esc and ⌘[ have nothing to close there, as on Devices.
        twoPaneOnlyWithSelection = true,
        backClosesTwoPanes = false,
        list = {
            AgentList(state, current?.key, actions) { row ->
                selection.select(row.key)
                panes.push()
            }
        },
        detail = { onBack ->
            val keys = rows.map { it.key }
            AnimatedContent(
                targetState = current,
                contentKey = { it?.key },
                transitionSpec = {
                    itemSwitchTransform(switchDirection(keys.indexOf(initialState?.key), keys.indexOf(targetState?.key)), reduceMotion)
                },
                modifier = Modifier.fillMaxSize(),
                label = "agentSwitch",
            ) { row ->
                if (row == null) {
                    Box(Modifier.fillMaxSize()) {
                        onBack?.let { DetailBackButton(it, Modifier.padding(start = 10.dp, top = 12.dp)) }
                    }
                } else {
                    AgentDetail(row, frames(row.serial), actions, onBack, now)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun AgentList(state: BoardState, selected: AgentRowKey?, actions: AgentsActions, onSelect: (ControlRow) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val material = materialRows
    val highlight = rememberRowHighlight()
    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text("Agents", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        SectionLabel("Controlling a phone")
        AnimatedVisibility(
            state.rows.isEmpty(),
            enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
            exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
        ) {
            Text(
                AGENTS_EMPTY,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
            )
        }
        ExpandingRows(
            state.rows, key = { it.key },
            modifier = if (material) Modifier.highlightContainer(highlight) else Modifier,
        ) { row ->
            ControlRowItem(row, selected = row.key == selected, highlight = highlight, actions = actions) { onSelect(row) }
        }
        AnimatedVisibility(
            state.connected.isNotEmpty(),
            enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
            exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
        ) {
            Box(Modifier.padding(top = 8.dp)) { SectionLabel("Connected") }
        }
        ExpandingRows(state.connected, key = { it.id }) { ConnectedRow(it) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
    )
}

/**
 * [items] in a column, each row expanding in when it arrives and folding out when it leaves (fading under reduce
 * motion). A leaving row keeps its last value until it has folded. Rows there on the first frame don't animate.
 */
@Composable
private fun <T> ExpandingRows(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    row: @Composable (T) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    var shown by remember { mutableStateOf(items.map { key(it) to it }) }
    val live = items.mapTo(HashSet(), key)
    val rows = mergeRows(shown, items, key)
    SideEffect { if (shown != rows) shown = rows }
    val composed = remember { BooleanArray(1) }
    SideEffect { composed[0] = true }
    Column(modifier) {
        rows.forEach { (k, item) ->
            key(k) {
                val visible = remember { MutableTransitionState(!composed[0]) }
                visible.targetState = k in live
                AnimatedVisibility(
                    visible,
                    enter = if (reduceMotion) fadeIn(tween(120)) else expandFadeIn(),
                    exit = if (reduceMotion) fadeOut(tween(120)) else shrinkFadeOut(),
                ) {
                    // The gap folds with its row.
                    Box(Modifier.padding(bottom = 6.dp)) { row(item) }
                }
                if (visible.isIdle && !visible.currentState && k !in live) {
                    SideEffect { shown = shown.filterNot { it.first == k } }
                }
            }
        }
    }
}

@Composable
private fun ControlRowItem(row: ControlRow, selected: Boolean, highlight: RowHighlight, actions: AgentsActions, onClick: () -> Unit) {
    val shape = styledCorner(12.dp)
    val material = materialRows
    val origin = remember { RowOrigin() }
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (material) Modifier.selectionHighlightTarget(highlight.state, selected).rowOrigin(highlight, origin) else Modifier)
            .then(
                if (material) {
                    Modifier.clip(shape).background(MaterialTheme.colorScheme.surface).highlightPart(highlight, shape, origin)
                } else {
                    Modifier.listRow(selected, shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(row.phone, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    rowSubtitle(row),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.kind == RowKind.Asking) WaitingChip() else ModeChip(row.mode)
        }
        // A waiting phone is answered right in the list, as on its notification.
        if (row.kind == RowKind.Asking) {
            AnswerButtons(row, actions, Modifier.align(Alignment.End).padding(top = 8.dp))
        }
    }
}

/**
 * "Claude Code · tapped “Search”", or the agent alone before its first action; a waiting row says what it asks, and a
 * session with no agent says so.
 */
internal fun rowSubtitle(row: ControlRow): String = when (row.kind) {
    RowKind.Asking -> "${row.agent} · $ASKS_TO_CONTROL"
    RowKind.NoAgent -> row.agent
    RowKind.Controlling -> row.lastAction?.let { "${row.agent} · $it" } ?: row.agent
}

/** A waiting row's subtitle after the agent. */
const val ASKS_TO_CONTROL = "asks to control it"

/** A waiting row's chip. */
const val WAITING_FOR_YOU = "Waiting for you"

/** Don't allow and Allow: they answer the waiting question as the notification's buttons would. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnswerButtons(row: ControlRow, actions: AgentsActions, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ actions.answer(row.serial, row.tool, false) }) { Text(Notifier.DONT_ALLOW, maxLines = 1) }
        Button({ actions.answer(row.serial, row.tool, true) }) { Text(Notifier.ALLOW, maxLines = 1) }
    }
}

/** "Waiting for you": a background question waits on the user (the tertiary container, apart from the mode chips). */
@Composable
private fun WaitingChip() {
    Text(
        WAITING_FOR_YOU,
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 8.dp, vertical = 3.dp),
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
    )
}

private val ConnectedTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun ConnectedRow(session: AgentSession) {
    Row(
        Modifier.fillMaxWidth()
            .clip(styledCorner(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(AgentLabels.label(session.toolName), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "since ${ConnectedTime.format(session.connectedAt)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * Background (amber) or Window (the primary container). On Show window the colours and the labels cross-fade and the
 * chip's width glides to the new label's.
 */
@Composable
private fun ModeChip(mode: RunMode) {
    val window = mode == RunMode.Window
    val reduceMotion = LocalReduceMotion.current
    val fade by animateFloatAsState(if (window) 1f else 0f, tween(300), label = "chipFade")
    val widthFraction by animateFloatAsState(if (window) 1f else 0f, if (reduceMotion) snap() else layoutSpring(), label = "chipWidth")
    val scheme = MaterialTheme.colorScheme
    val container = lerp(warnContainerColor(), scheme.primaryContainer, fade)
    val content = lerp(onWarnContainerColor(), scheme.onPrimaryContainer, fade)
    val label = if (window) "Window" else "Background"
    Layout(
        content = {
            ChipLabel("Background", content, Modifier.graphicsLayer { alpha = 1f - fade })
            ChipLabel("Window", content, Modifier.graphicsLayer { alpha = fade })
        },
        modifier = Modifier
            .clearAndSetSemantics {
                text = AnnotatedString(label)
                this[AgentChipFade] = fade
            }
            .clip(CircleShape)
            .background(container)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val background = measurables[0].measure(loose)
        val windowLabel = measurables[1].measure(loose)
        // Springs overshoot: keep the width at least 0.
        val width = lerp(background.width.toFloat(), windowLabel.width.toFloat(), widthFraction).roundToInt().coerceAtLeast(0)
        val height = maxOf(background.height, windowLabel.height)
        layout(width, height) {
            background.place((width - background.width) / 2, 0)
            windowLabel.place((width - windowLabel.width) / 2, 0)
        }
    }
}

@Composable
private fun ChipLabel(text: String, color: Color, modifier: Modifier) {
    Text(text, modifier, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentDetail(
    row: ControlRow,
    frames: StateFlow<VideoFrame?>?,
    actions: AgentsActions,
    onBack: (() -> Unit)?,
    now: () -> Long,
) {
    val background = row.mode == RunMode.Background
    val reduceMotion = LocalReduceMotion.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BackArrowRow(onBack) { m ->
            Text(row.phone, m, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PreviewBeside(
            preview = { LivePreview(frames) },
            facts = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Fact("Agent") { FactText(row.agent) }
                        Fact("Runs") {
                            Crossfade(background, label = "runs") { bg ->
                                FactText(if (bg) "In the background (no window)" else "In a mirror window")
                            }
                        }
                        when (row.kind) {
                            RowKind.Asking -> Fact("Asks") { FactText("To control this phone") }
                            RowKind.NoAgent -> Unit
                            RowKind.Controlling -> Fact("Last action") {
                                Crossfade(row.lastAction ?: "Nothing yet", label = "lastAction") { FactText(it) }
                            }
                        }
                        row.recordingSince?.let { since -> Fact("Recording") { RecordingTime(since, now) } }
                    }
                    when (row.kind) {
                        RowKind.Asking -> AnswerButtons(row, actions)
                        // No agent controls it: it can get a window, or end.
                        RowKind.NoAgent -> FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton({ actions.showWindow(row.serial) }) { Text("Show window", maxLines = 1) }
                            Button({ actions.endSession(row.serial) }) { Text("End session", maxLines = 1) }
                        }
                        RowKind.Controlling -> FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BackgroundOnly(background, reduceMotion) {
                                OutlinedButton({ actions.showWindow(row.serial) }) { Text("Show window", maxLines = 1) }
                            }
                            Button({ actions.takeBack(row.serial, row.tool) }) { Text("Take back", maxLines = 1) }
                            BackgroundOnly(background, reduceMotion) {
                                OutlinedButton({ actions.endSession(row.serial) }) { Text("End session", maxLines = 1) }
                            }
                        }
                    }
                }
            },
        )
    }
}

/** A button only a background session has: it folds away sideways when the session gets a window. */
@Composable
private fun BackgroundOnly(visible: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(220)) + expandHorizontally(layoutSpring()),
        exit = if (reduceMotion) fadeOut(tween(120)) else fadeOut(tween(120)) + shrinkHorizontally(layoutSpring()),
    ) { content() }
}

private val FactLabelWidth = 96.dp

@Composable
private fun Fact(label: String, value: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            label,
            Modifier.width(FactLabelWidth),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f)) { value() }
    }
}

@Composable
private fun FactText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** The recording's length, ticking each second, after a blinking red dot (steady under reduce motion). */
@Composable
private fun RecordingTime(since: Long, now: () -> Long) {
    var time by remember { mutableLongStateOf(now()) }
    LaunchedEffect(since) {
        while (true) {
            time = now()
            delay(1_000 - ((time - since) % 1_000).coerceIn(0, 999))
        }
    }
    val dotAlpha = if (LocalReduceMotion.current) {
        1f
    } else {
        val blink by rememberInfiniteTransition(label = "recBlink").animateFloat(
            1f, 0.2f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "recDot",
        )
        blink
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).graphicsLayer { alpha = dotAlpha }.clip(CircleShape).background(MaterialTheme.colorScheme.error))
        FactText(formatElapsed(time - since))
    }
}

/** "0:42", "12:05", "1:02:09". */
internal fun formatElapsed(millis: Long): String {
    val total = (millis / 1_000).coerceAtLeast(0)
    val h = total / 3_600
    val m = (total % 3_600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * The preview beside the facts, or above them when the pane is too narrow for both. When it switches between the two
 * each part glides to its new place and the block's height glides with them; a drag that keeps the shape moves them
 * at once. The facts' height glides when they rewrap at the same width.
 */
@Composable
private fun PreviewBeside(preview: @Composable () -> Unit, facts: @Composable () -> Unit) {
    val flips = remember { LayoutFlips() }
    val glide = !LocalReduceMotion.current
    LookaheadScope {
        Layout(
            content = {
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = glide)) { preview() }
                // Buttons folding in or out can rewrap the facts: their height glides too.
                Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = glide).glideHeightOnReflow(enabled = glide)) { facts() }
            },
            // The block's own height glides with the flip, so what is below moves with its parts.
            modifier = Modifier.testTag(PREVIEW_BESIDE_TAG).glideHeightOnFlip(flips, enabled = glide),
            measurePolicy = remember(flips) { BesidePolicy(flips) },
        )
    }
}

/** The preview-and-facts block's test tag. */
internal const val PREVIEW_BESIDE_TAG = "agentPreviewBeside"

private val BesideGap = 18.dp
private val FactsMinWidth = 200.dp

private class BesidePolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = BesideGap.roundToPx()
        val width = constraints.maxWidth
        val preview = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val beside = preview.width + gap + FactsMinWidth.roundToPx() <= width
        noteShape(beside)
        val factsWidth = (if (beside) width - preview.width - gap else width).coerceAtLeast(0)
        val facts = measurables[1].measure(Constraints(maxWidth = factsWidth))
        val height = if (beside) maxOf(preview.height, facts.height) else preview.height + gap + facts.height
        return layout(width, height) {
            preview.place(0, 0)
            if (beside) facts.place(preview.width + gap, 0) else facts.place(0, preview.height + gap)
        }
    }
}

/** A phone's screen: its session's frame at about 2 fps, scaled to [PreviewWidth]. */
@Composable
private fun LivePreview(frames: StateFlow<VideoFrame?>?) {
    val image = rememberSampledFrame(frames)
    val reduceMotion = LocalReduceMotion.current
    // A phone in portrait until the first frame says otherwise; the height glides when it turns.
    val aspect by animateFloatAsState(
        image?.let { it.width.toFloat() / it.height } ?: (9f / 19.5f),
        if (reduceMotion) snap() else layoutSpring(),
        label = "previewAspect",
    )
    val frameShape = RoundedCornerShape(18.dp)
    Box(
        Modifier.width(PreviewWidth)
            .clip(frameShape)
            .background(Color(0xFF1D1D20))
            .padding(6.dp),
    ) {
        Layout(
            content = {
                Crossfade(image, label = "preview") { shown ->
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(13.dp)).background(Color(0xFF2A2B30))) {
                        if (shown != null) {
                            Image(shown, contentDescription = "Live screen", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        } else {
                            Text(
                                "Waiting for the screen",
                                Modifier.align(Alignment.Center).padding(10.dp),
                                color = Color(0xFFB8BAC4),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val w = constraints.maxWidth
            // Springs overshoot: keep the height at least 0.
            val h = (w / aspect.coerceAtLeast(0.1f)).roundToInt().coerceAtLeast(0)
            val placeable = measurables[0].measure(Constraints.fixed(w, h))
            layout(w, h) { placeable.place(0, 0) }
        }
        if (image != null) {
            Text(
                "LIVE · 2 fps",
                Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/**
 * [frames]' latest frame as an image, taken at most every [PREVIEW_SAMPLE_MILLIS] and off the UI thread. The flow
 * keeps only its newest frame, so after each pause the copy is of the newest one; nothing runs while no frame comes.
 */
@Composable
private fun rememberSampledFrame(frames: StateFlow<VideoFrame?>?): ImageBitmap? {
    var image by remember(frames) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(frames) {
        frames?.filterNotNull()?.collect {
            val copy = withContext(Dispatchers.Default) {
                // A frame released mid-copy (a newer one was just published) is retried with the newer one.
                runCatching {
                    var out: ImageBitmap? = null
                    repeat(3) {
                        if (out == null) out = frames.value?.let { f -> Screenshot.thumbnail(f, PREVIEW_MAX_PX_WIDTH, PREVIEW_MAX_PX_HEIGHT) }
                    }
                    out
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            }
            if (copy != null) image = copy
            delay(PREVIEW_SAMPLE_MILLIS)
        }
    }
    return image
}
