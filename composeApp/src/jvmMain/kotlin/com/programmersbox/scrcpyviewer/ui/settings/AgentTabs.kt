package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Monitor
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.programmersbox.scrcpyviewer.agent.AgentGroup
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentTab
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.SwitchKind
import com.programmersbox.scrcpyviewer.agent.level
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.programmersbox.scrcpyviewer.agent.ServerState
import com.programmersbox.scrcpyviewer.agent.SessionMode
import com.programmersbox.scrcpyviewer.agent.isOn
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Under this width the tabs show only the selected one's label, and the Overview tiles stack. */
internal val AgentNarrowWidth = 520.dp

/** The tabs Settings › AI shows: Phone only once it has groups. */
internal val shownAgentTabs: List<AgentTab> =
    AgentTab.entries.filter { t -> t == AgentTab.Overview || t == AgentTab.Connection || AgentGroup.entries.any { it.tab == t } }

/** Where the Overview's "Tools on" tile goes: the first tab with tool groups. */
private val firstToolsTab: AgentTab = shownAgentTabs.first { t -> AgentGroup.entries.any { it.tab == t } }

internal val AgentTab.icon: ImageVector
    get() = when (this) {
        AgentTab.Overview -> Icons.Outlined.Home
        AgentTab.Phone -> Icons.Outlined.PhoneAndroid
        AgentTab.Network -> Icons.Outlined.Wifi
        AgentTab.Connection -> Icons.Outlined.Cable
    }

/** "Listening", "Starting…" or "Failed", for the Server tile. */
fun serverTileText(server: ServerState): String = when (server) {
    is ServerState.Listening -> "Listening"
    is ServerState.Failed -> "Failed"
    else -> "Starting…"
}

/** "N of M": the agent tools switched on, over all of them. */
fun toolsOnText(on: Int, total: Int): String = "$on of $total"

/** All ask / All allow's snackbar: "3 tools set to Allow". */
fun allChangesMessage(n: Int, l: ChangeLevel): String = "$n ${if (n == 1) "tool" else "tools"} set to ${l.name}"

/** Test tag: the selected tab's content, whose height glides on a tab change. */
const val AgentTabContentTag = "AgentTabContent"

/** A tab's padding on each side, and its icon's size. */
private val TabPadding = 14.dp
private val TabIconSize = 18.dp

/** The space between a tab's icon and its label. */
internal val AgentTabLabelGap = 8.dp

/** The narrowest an icon-only tab gets: its icon and the least padding. */
internal val AgentTabIconMinWidth = 34.dp
private val TabMinPadding = (AgentTabIconMinWidth - TabIconSize) / 2

/** How far a tab's content slides in (or out) when the tab changes. */
private val TabSlide = 28.dp

/**
 * The tab row and the selected tab's content. The content slides in from the side the tab is on and fades, while its
 * height glides, all with [layoutSpring]; under reduce motion it fades and the height snaps. A window drag resizes it
 * in the same frame: only a tab change glides.
 */
@Composable
internal fun AgentTabs(b: SettingsBindings, tab: AgentTab, onTab: (AgentTab) -> Unit, width: Dp) {
    val reduceMotion = LocalReduceMotion.current
    val narrow = width < AgentNarrowWidth
    val slide = with(LocalDensity.current) { TabSlide.roundToPx() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AgentTabRow(shownAgentTabs, tab, width, onTab)
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                // Only a tab change animates the size: at rest, AnimatedContent takes its content's new height at once.
                val size = SizeTransform(clip = true) { _, _ -> if (reduceMotion) snap() else layoutSpring() }
                if (reduceMotion) {
                    (fadeIn(tween(150)) togetherWith fadeOut(tween(150))).using(size)
                } else {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(layoutSpring()) { dir * slide } + fadeIn(tween(220, delayMillis = 60)))
                        .togetherWith(slideOutHorizontally(layoutSpring()) { -dir * slide } + fadeOut(tween(120)))
                        .using(size)
                }
            },
            label = "agentTab",
            modifier = Modifier.testTag(AgentTabContentTag),
        ) { t ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (t) {
                    AgentTab.Overview -> OverviewPane(b, narrow, onTab)
                    AgentTab.Phone, AgentTab.Network -> GroupsPane(b, t)
                    AgentTab.Connection -> ConnectionPane(b)
                }
            }
        }
    }
}

/**
 * Icon tabs with a sliding underline. Wide, each tab shows its label. Under [AgentNarrowWidth] only the selected one
 * does: the other tabs narrow their padding (down to [AgentTabIconMinWidth] each) so the selected one gets the room
 * left, and when even that does not hold its label, no tab shows one. The padding follows the width only, so a drag
 * moves it in the same frame and a tab change leaves it alone. Hidden labels leave a tooltip; labels open and close
 * their width with [layoutSpring] and fade (only fade under reduce motion). The underline slides between tabs with
 * [layoutSpring] (snaps under reduce motion) and otherwise sits under its tab in the same frame.
 */
@Composable
private fun AgentTabRow(tabs: List<AgentTab>, selected: AgentTab, width: Dp, onTab: (AgentTab) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    val labelWidths = remember(tabs, labelStyle, density, measurer) {
        tabs.associateWith { t -> measurer.measure(t.title, labelStyle, softWrap = false, density = density).size.width }
    }
    val narrow = width < AgentNarrowWidth
    // Narrow: as much padding (in whole pixels) as still leaves room for the widest label, so each tab's label fits
    // when it is selected.
    val (padding, labels) = with(density) {
        if (!narrow) return@with TabPadding to tabs.toSet()
        val n = tabs.size
        val row = width.toPx().toInt()
        val icon = TabIconSize.roundToPx()
        val gap = AgentTabLabelGap.roundToPx()
        val spare = row - icon * n - gap - labelWidths.values.max()
        val pad = (spare / (2 * n)).coerceIn(TabMinPadding.roundToPx(), TabPadding.roundToPx())
        val fits = (icon + 2 * pad) * n + gap + labelWidths.getValue(selected) <= row
        pad.toDp() to if (fits) setOf(selected) else emptySet()
    }
    val index = tabs.indexOf(selected).coerceAtLeast(0)
    val position = remember { Animatable(index.toFloat()) }
    LaunchedEffect(index, reduceMotion) {
        if (reduceMotion) position.snapTo(index.toFloat()) else position.animateTo(index.toFloat(), layoutSpring())
    }
    Layout(
        content = {
            tabs.forEach { t -> AgentTabButton(t, t == selected, showLabel = t in labels, padding) { onTab(t) } }
            Box(Modifier.background(scheme.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
            HorizontalDivider(color = scheme.outlineVariant)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val buttons = measurables.dropLast(2)
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // Too wide even so: the tabs share the width.
        val fits = buttons.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } <= constraints.maxWidth
        val max = if (fits) Constraints.Infinity else constraints.maxWidth / buttons.size
        val placeables = buttons.map { it.measure(loose.copy(maxWidth = max)) }
        val xs = placeables.runningFold(0) { x, p -> x + p.width }
        val height = placeables.maxOf { it.height }
        val p = position.value.coerceIn(0f, (buttons.size - 1).toFloat())
        val lo = floor(p).toInt()
        val hi = ceil(p).toInt()
        val f = p - lo
        val left = lerp(xs[lo].toFloat(), xs[hi].toFloat(), f)
        val width = lerp(placeables[lo].width.toFloat(), placeables[hi].width.toFloat(), f).coerceAtLeast(0f)
        val bar = measurables[buttons.size].measure(Constraints.fixed(width.roundToInt(), 3.dp.roundToPx()))
        val line = measurables[buttons.size + 1].measure(Constraints.fixed(constraints.maxWidth, 1.dp.roundToPx().coerceAtLeast(1)))
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, pl -> pl.place(xs[i], 0) }
            line.place(0, height - line.height)
            bar.place(left.roundToInt(), height - bar.height)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AgentTabButton(tab: AgentTab, selected: Boolean, showLabel: Boolean, padding: Dp, onClick: () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val ink by animateColorAsState(if (selected) scheme.primary else scheme.onSurfaceVariant, tween(200), label = "tabInk")
    TooltipArea(tooltip = { LabelTooltip(tab.title) }) {
        Row(
            Modifier
                .height(44.dp)
                .clip(MaterialTheme.shapes.small)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .semantics { contentDescription = tab.title }
                .padding(horizontal = padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tab.icon, contentDescription = null, tint = ink, modifier = Modifier.size(TabIconSize))
            AnimatedVisibility(
                visible = showLabel,
                enter = if (reduceMotion) fadeIn(tween(150)) else expandHorizontally(layoutSpring()) + fadeIn(tween(200)),
                exit = if (reduceMotion) fadeOut(tween(150)) else shrinkHorizontally(layoutSpring()) + fadeOut(tween(120)),
                label = "tabLabel",
            ) {
                Text(
                    tab.title, Modifier.padding(start = AgentTabLabelGap), color = ink, maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

/** A white card with a hairline edge, as the groups use. */
@Composable
internal fun AgentCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

// Overview.

@Composable
private fun OverviewPane(b: SettingsBindings, narrow: Boolean, onTab: (AgentTab) -> Unit) {
    val a = b.state.settings.agent
    val reduceMotion = LocalReduceMotion.current
    val stacked = layoutFraction(narrow, glide = !reduceMotion)
    TilesRow({ stacked.value }) {
        OverviewTile("Tools on", toolsOnText(AgentSwitch.entries.count(a::isOn), AgentSwitch.entries.size)) { onTab(firstToolsTab) }
        OverviewTile("Server", serverTileText(b.state.agent.server)) { onTab(AgentTab.Connection) }
        OverviewTile("AI tools", "${b.state.agent.sessions.size} connected", onClick = null)
    }
    ChangeModeCard(b)
    ConnectTools(b)
    AgentActivityList(b)
}

/**
 * Three tiles side by side, or one under another at [stacked] 1; in between, each tile's width and place are blended,
 * so a switch glides while a drag lands in the same frame. Clamped at 0 against the spring's overshoot.
 */
@Composable
private fun TilesRow(stacked: () -> Float, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 10.dp.roundToPx()
        val full = constraints.maxWidth
        val n = measurables.size
        val third = ((full - gap * (n - 1)) / n).coerceAtLeast(0)
        val t = stacked()
        val s = t.coerceIn(0f, 1f)
        val w = lerp(third.toFloat(), full.toFloat(), s).roundToInt().coerceAtLeast(0)
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(w)) }
        var y = 0
        val stackYs = placeables.map { p -> y.also { y += p.height + gap } }
        val stackHeight = (y - gap).coerceAtLeast(0)
        val rowHeight = placeables.maxOf { it.height }
        val height = lerp(rowHeight.toFloat(), stackHeight.toFloat(), t).roundToInt().coerceAtLeast(0)
        layout(full, height) {
            placeables.forEachIndexed { i, p ->
                val x = lerp((i * (third + gap)).toFloat(), 0f, s).roundToInt()
                val yy = lerp(0f, stackYs[i].toFloat(), t).roundToInt().coerceAtLeast(0)
                p.place(x, yy)
            }
        }
    }
}

@Composable
private fun OverviewTile(label: String, value: String, onClick: (() -> Unit)?) {
    val reduceMotion = LocalReduceMotion.current
    val shape = MaterialTheme.shapes.medium
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    (fadeIn(tween(180)) togetherWith fadeOut(tween(110)))
                        .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
                },
                label = "tileValue",
            ) { v ->
                Text(v, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (onClick != null) {
        Surface(onClick = onClick, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh) { body() }
    } else {
        Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh) { body() }
    }
}

/**
 * Every change tool to Ask or to Allow at once (tools that are Off stay off), with Undo on the snackbar; a look at the
 * prompt Ask shows; where an agent runs a phone; and the control notifications.
 */
@Composable
private fun ChangeModeCard(b: SettingsBindings) {
    var preview by remember { mutableStateOf(false) }
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val agent = b.state.settings.agent
    fun setAll(l: ChangeLevel) {
        val previous = agent.changeLevels
        val changed = AgentSwitch.entries.count { it.kind == SwitchKind.Changes && agent.level(it).let { c -> c != ChangeLevel.Off && c != l } }
        b.actions.onAgentAllChanges(l)
        val host = snackbar ?: return
        if (changed == 0) return
        scope.launch {
            host.currentSnackbarData?.dismiss()
            val r = host.showSnackbar(allChangesMessage(changed, l), actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) b.actions.onAgentRestoreLevels(previous)
        }
    }
    AgentCard {
        AdaptiveRow(
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Set every change tool at once", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Each tool keeps its own setting afterwards. Tools that are Off stay off.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { preview = true }) { Text("Preview the prompt", maxLines = 1) }
                }
            },
            control = { size ->
                val buttons: @Composable () -> Unit = {
                    OutlinedButton(onClick = { setAll(ChangeLevel.Ask) }) { Text("All ask", maxLines = 1) }
                    FilledTonalButton(onClick = { setAll(ChangeLevel.Allow) }) { Text("All allow", maxLines = 1) }
                }
                if (size == ControlSize.Menu) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            textMin = 160.dp,
        )
        SessionModeRow(b)
        SwitchRow(
            NOTIFY_CONTROL_TITLE, NOTIFY_CONTROL_DESCRIPTION,
            b.state.settings.agent.notifyControl, b.actions.onAgentNotifyControl,
        )
    }
    AgentPromptPreview(visible = preview, onDone = { preview = false })
}

internal const val SESSION_MODE_TITLE = "Where an agent runs a phone"
internal const val SESSION_MODE_DESCRIPTION = "When an agent needs to tap, type or record on a phone that has no mirror window open."

/** The line under the session mode row: what the selected choice does. */
internal fun sessionModeTag(m: SessionMode) = "sessionMode-${m.wire}"

internal fun sessionModeHint(m: SessionMode): String = when (m) {
    SessionMode.Ask -> "The agent asks you in its chat, “background or a window?”, before it starts."
    SessionMode.Window -> "The agent opens the phone's mirror window and works there."
    SessionMode.Background -> "The agent runs the phone with no window. It shows in Agents, where Show window opens one."
}

/**
 * Ask in chat, Mirror window or Background for an agent's sessions, and a line saying what the choice does. The line
 * cross-fades and its height glides on a change; under reduce motion it fades and the height snaps.
 */
@Composable
private fun SessionModeRow(b: SettingsBindings) {
    val reduceMotion = LocalReduceMotion.current
    val mode = b.state.settings.agent.sessionMode
    Column(Modifier.fillMaxWidth()) {
        AdaptiveRow(
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(SESSION_MODE_TITLE, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(SESSION_MODE_DESCRIPTION, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            control = { size ->
                AdaptiveSegmentedButtons(
                    options = remember {
                        listOf(
                            SegmentOption(SessionMode.Ask, "Ask in chat", Icons.AutoMirrored.Outlined.Chat),
                            SegmentOption(SessionMode.Window, "Mirror window", Icons.Outlined.Monitor),
                            SegmentOption(SessionMode.Background, "Background", Icons.Outlined.VisibilityOff),
                        )
                    },
                    selected = mode,
                    onSelect = b.actions.onAgentSessionMode,
                    size = size,
                    wholeLabels = true,
                    segmentModifier = { Modifier.testTag(sessionModeTag(it)) },
                )
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            textMin = 160.dp,
        )
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                (fadeIn(tween(200, delayMillis = 60)) togetherWith fadeOut(tween(120)))
                    .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
            },
            label = "sessionModeHint",
            modifier = Modifier.fillMaxWidth(),
        ) { m ->
            Text(
                sessionModeHint(m),
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** How long the prompt preview fades in and out. */
private const val PREVIEW_FADE_MILLIS = 150

internal const val NOTIFY_CONTROL_TITLE = "Notify me when an agent takes or gives back a phone"
internal const val NOTIFY_CONTROL_DESCRIPTION =
    "A system notification, skipped when it would only repeat what you just did in the mirror window."

/**
 * The prompt an agent's first change shows under Ask me, read-only: its buttons only close it. It scales in with
 * [layoutSpring] and fades, and closes by shrinking back and fading out; under reduce motion it only fades. It stays
 * composed until its fade-out ends.
 */
@Composable
private fun AgentPromptPreview(visible: Boolean, onDone: () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val c = remember { agentPromptPreview() }
    val scale = remember { Animatable(0.9f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(visible) { alpha.animateTo(if (visible) 1f else 0f, tween(PREVIEW_FADE_MILLIS)) }
    LaunchedEffect(visible, reduceMotion) {
        when {
            reduceMotion -> scale.snapTo(1f)
            visible -> scale.animateTo(1f, layoutSpring())
            else -> scale.animateTo(0.9f, tween(PREVIEW_FADE_MILLIS))
        }
    }
    val shown by remember { derivedStateOf { alpha.value > 0f } }
    if (!visible && !shown) return
    AlertDialog(
        onDismissRequest = onDone,
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        },
        title = { Text(c.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.message)
                for (line in c.bullets) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•")
                        Text(line)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDone) { Text(c.action) } },
        dismissButton = { TextButton(onClick = onDone) { Text(c.dismiss) } },
    )
}

// Phone and Network: a card per group, then the tab's own settings. Phone starts with the tags' legend.

@Composable
private fun GroupsPane(b: SettingsBindings, tab: AgentTab) {
    val a = b.state.settings.agent
    if (tab == AgentTab.Phone) KindLegend()
    AgentGroup.entries.filter { it.tab == tab }.forEachIndexed { i, g ->
        ToolGroupCard(g, a, initiallyOpen = i == 0, onSwitch = b.actions.onAgentSwitch, onLevel = b.actions.onAgentLevel, onGroup = b.actions.onAgentGroup)
    }
    if (tab == AgentTab.Network) {
        AgentGroupTitle("What agents see in captures")
        AgentCard { AgentPrivacy(b) }
    }
}

// Connection.

@Composable
private fun ConnectionPane(b: SettingsBindings) {
    AgentCard { AgentConnection(b) }
}

@Composable
internal fun AgentGroupTitle(text: String, top: Dp = 4.dp) {
    Text(text, Modifier.padding(top = top), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}
