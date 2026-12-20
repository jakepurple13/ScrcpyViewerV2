package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.programmersbox.scrcpyviewer.agent.AgentGroup
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.SwitchKind
import com.programmersbox.scrcpyviewer.agent.isOn
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.currentStyle
import com.programmersbox.scrcpyviewer.ui.theme.neonGlow
import com.programmersbox.scrcpyviewer.ui.theme.styleSunken
import kotlinx.coroutines.flow.first
import kotlin.math.max
import kotlin.math.roundToInt

/** A group's count: "All 4 on", "2 of 3 on", "All off". */
fun groupCountText(on: Int, total: Int): String = when (on) {
    total -> "All $total on"
    0 -> "All off"
    else -> "$on of $total on"
}

/** A tool's tag. A change asks first under Ask me, and goes through under Allow. */
fun kindTag(kind: SwitchKind, mode: ChangeMode): String = when (kind) {
    SwitchKind.Reads -> "Reads"
    SwitchKind.PrivateData -> "Private data"
    SwitchKind.Changes -> if (mode == ChangeMode.Ask) "Asks first" else "Changes the phone"
}

/** What "Preview the prompt" shows: the real Ask me prompt, for a sample call. */
internal fun agentPromptPreview(): NetConfirm.AgentControl =
    NetConfirm.AgentControl(tool = "Claude Code", verb = "start watching", app = "com.example.shop", device = "Pixel 8")

/** The switches of this group, in their order. */
internal fun AgentGroup.switches(): List<AgentSwitch> = AgentSwitch.entries.filter { it.group == this }

/** On when all of [group]'s tools are on, Off when none is, else Indeterminate (the mixed dash). */
internal fun groupState(group: AgentGroup, settings: AgentSettings): ToggleableState {
    val items = group.switches()
    val on = items.count(settings::isOn)
    return when (on) {
        items.size -> ToggleableState.On
        0 -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
}

internal val AgentGroup.icon: ImageVector
    get() = when (this) {
        AgentGroup.Logs -> Icons.AutoMirrored.Outlined.Article
        AgentGroup.Capture -> Icons.Outlined.Language
        AgentGroup.Screen -> Icons.Outlined.Smartphone
        AgentGroup.Apps -> Icons.Outlined.Apps
        AgentGroup.Files -> Icons.Outlined.Folder
        AgentGroup.Device -> Icons.Outlined.Info
        AgentGroup.QuickActions -> Icons.Outlined.Bolt
    }

/** How long tag, count and row-dim fades take. */
private const val TOOL_FADE_MILLIS = 250

/** A switched-off tool row's text alpha. */
private const val OFF_ROW_ALPHA = 0.55f

/** Under this card width the group's icon tile folds away. */
private val TileMinWidth = 240.dp

/** Under this card width the tool rows drop their indent under the group's icon. */
private val IndentMinWidth = 420.dp

/**
 * One group of agent tools: an icon tile, the title and a count ("All 5 on", "4 of 5 on", "All off", crossfading), a
 * fold chevron and a group switch drawn mixed while only some tools are on; then, unfolded, a row per tool with its tag
 * and own switch. The fold glides its height with [layoutSpring] (clamped at 0); under reduce motion it snaps and fades.
 */
@Composable
internal fun ToolGroupCard(
    group: AgentGroup,
    settings: AgentSettings,
    changeMode: ChangeMode,
    initiallyOpen: Boolean,
    onSwitch: (AgentSwitch, Boolean) -> Unit,
    onGroup: (AgentGroup, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(group) { mutableStateOf(initiallyOpen) }
    val items = group.switches()
    val onCount = items.count(settings::isOn)
    val state = groupState(group, settings)

    // Animated here, outside the AdaptiveRow control (which is also composed in measuring probes), and only read there.
    val chevron = animateFloatAsState(if (open) 180f else 0f, if (reduceMotion) snap() else layoutSpring(), label = "groupChevron")
    val mixed = rememberMixedSwitchLook(state)
    val tagAlpha = animateFloatAsState(if (changeMode == ChangeMode.Allow) 1f else 0f, tween(TOOL_FADE_MILLIS), label = "tagFade")
    val tagWidth = animateFloatAsState(
        if (changeMode == ChangeMode.Allow) 1f else 0f, if (reduceMotion) snap() else layoutSpring(), label = "tagWidth",
    )
    val tileColor by animateColorAsState(if (onCount == 0) scheme.surfaceContainerHigh else scheme.secondaryContainer, tween(TOOL_FADE_MILLIS))
    val tileInk by animateColorAsState(if (onCount == 0) scheme.onSurfaceVariant else scheme.onSecondaryContainer, tween(TOOL_FADE_MILLIS))

    Surface(
        shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, scheme.outlineVariant), modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val indent by layoutDp(if (maxWidth < IndentMinWidth) 16.dp else 64.dp, glide = !reduceMotion)
            // A very narrow card gives the title the icon tile's room, so it never breaks mid-word.
            val showTile = maxWidth >= TileMinWidth
            Column(Modifier.fillMaxWidth()) {
                AdaptiveRow(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AnimatedVisibility(
                                visible = showTile,
                                enter = if (reduceMotion) fadeIn(tween(TOOL_FADE_MILLIS)) else expandHorizontally(layoutSpring()) + fadeIn(tween(TOOL_FADE_MILLIS)),
                                exit = if (reduceMotion) fadeOut(tween(TOOL_FADE_MILLIS)) else shrinkHorizontally(layoutSpring()) + fadeOut(tween(TOOL_FADE_MILLIS / 2)),
                                label = "groupTile",
                            ) {
                                Box(
                                    Modifier.padding(end = 12.dp).size(36.dp).background(tileColor, MaterialTheme.shapes.small),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(group.icon, contentDescription = null, tint = tileInk, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(group.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                FadingText(groupCountText(onCount, items.size), reduceMotion)
                            }
                        }
                    },
                    control = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = { open = !open },
                                modifier = Modifier.semantics { contentDescription = (if (open) "Hide " else "Show ") + "${group.title} tools" },
                            ) {
                                Icon(
                                    Icons.Filled.ExpandMore, contentDescription = null, tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.graphicsLayer { rotationZ = chevron.value },
                                )
                            }
                            MixedSwitch(
                                state = state, look = mixed,
                                onClick = { onGroup(group, state != ToggleableState.On) },
                                modifier = Modifier.semantics { contentDescription = "All ${group.title} tools" },
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    textMin = 120.dp, gap = 12.dp,
                )
                Fold(open, reduceMotion) {
                    Column(Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = scheme.outlineVariant)
                        items.forEachIndexed { i, s ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = indent.coerceAtLeast(0.dp)), color = scheme.outlineVariant.copy(alpha = 0.55f))
                            ToolRow(s, settings.isOn(s), changeMode, tagAlpha, tagWidth, indent, onSwitch, reduceMotion)
                        }
                    }
                }
            }
        }
    }
}

/** A tool: its title and one-line description (dimmed while off), its tag, and its own switch; the whole row toggles. */
@Composable
private fun ToolRow(
    s: AgentSwitch,
    on: Boolean,
    mode: ChangeMode,
    tagAlpha: State<Float>,
    tagWidth: State<Float>,
    indent: androidx.compose.ui.unit.Dp,
    onSwitch: (AgentSwitch, Boolean) -> Unit,
    reduceMotion: Boolean,
) {
    val dim = animateFloatAsState(if (on) 1f else OFF_ROW_ALPHA, tween(if (reduceMotion) 150 else 300), label = "rowDim")
    AdaptiveRow(
        text = {
            Column(Modifier.graphicsLayer { alpha = dim.value }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        control = { size ->
            // Too narrow for the tag beside the switch, even under the text: the tag goes above it.
            if (size == ControlSize.Full) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KindTag(s.kind, mode, tagAlpha, tagWidth)
                    Switch(checked = on, onCheckedChange = null)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    KindTag(s.kind, mode, tagAlpha, tagWidth)
                    Switch(checked = on, onCheckedChange = null)
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = on, role = Role.Switch, onValueChange = { onSwitch(s, it) })
            .padding(start = indent.coerceAtLeast(0.dp), end = 16.dp, top = 10.dp, bottom = 10.dp),
        textMin = 120.dp, gap = 12.dp,
    )
}

/**
 * A tool's tag. A Changes tag holds both of its texts ("Asks first", "Changes the phone"): [alpha] crossfades them and
 * [width] glides the pill between their widths (0 is Ask me, 1 is Allow). Only a text with some alpha is placed, so the
 * hidden one is neither seen nor read. Animated by the caller: this is also composed in AdaptiveRow's probes.
 */
@Composable
private fun KindTag(kind: SwitchKind, mode: ChangeMode, alpha: State<Float>, width: State<Float>) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (kind) {
        SwitchKind.Reads -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        SwitchKind.PrivateData -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        SwitchKind.Changes -> scheme.primaryContainer to scheme.onPrimaryContainer
    }
    val style = MaterialTheme.typography.labelSmall
    Surface(shape = MaterialTheme.shapes.extraSmall, color = container) {
        val pad = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        if (kind != SwitchKind.Changes) {
            Text(kindTag(kind, mode), pad, style = style, color = content, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else {
            Layout(
                content = {
                    Text(kindTag(kind, ChangeMode.Ask), Modifier.graphicsLayer { this.alpha = 1f - alpha.value }, style = style, color = content, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(kindTag(kind, ChangeMode.Allow), Modifier.graphicsLayer { this.alpha = alpha.value }, style = style, color = content, fontWeight = FontWeight.SemiBold, maxLines = 1)
                },
                modifier = pad.clipToBounds(),
            ) { measurables, constraints ->
                val loose = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = Constraints.Infinity)
                val (ask, allow) = measurables.map { it.measure(loose) }
                val w = lerp(ask.width.toFloat(), allow.width.toFloat(), width.value).roundToInt().coerceAtLeast(0)
                val shown = w.coerceIn(constraints.minWidth, constraints.maxWidth)
                layout(shown, max(ask.height, allow.height)) {
                    if (alpha.value < 0.999f) ask.place(0, 0)
                    if (alpha.value > 0.001f) allow.place(0, 0)
                }
            }
        }
    }
}

/** What a tag means, after the tag itself in the Phone tab's legend. A change goes ahead without asking under Allow. */
fun kindLegendText(kind: SwitchKind, mode: ChangeMode): String = when (kind) {
    SwitchKind.Reads -> "only looks."
    SwitchKind.PrivateData -> "can show private things."
    SwitchKind.Changes -> if (mode == ChangeMode.Ask) "changes the phone, after you allow it." else "goes ahead without asking."
}

/** Under this width a legend line puts its text under its tag. */
private val LegendInlineMinWidth = 300.dp

/**
 * The Phone tab's legend: each tag with one line on what it means. The Changes tag and its line follow [mode] as a
 * tool row's tag does (the texts crossfade and the pill's width glides with [layoutSpring]). In a narrow pane the
 * lines go under their tags, gliding there with [layoutSpring]; under reduce motion everything snaps and fades.
 */
@Composable
internal fun KindLegend(mode: ChangeMode) {
    val reduceMotion = LocalReduceMotion.current
    val tagAlpha = animateFloatAsState(if (mode == ChangeMode.Allow) 1f else 0f, tween(TOOL_FADE_MILLIS), label = "legendTagFade")
    val tagWidth = animateFloatAsState(
        if (mode == ChangeMode.Allow) 1f else 0f, if (reduceMotion) snap() else layoutSpring(), label = "legendTagWidth",
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = layoutFraction(maxWidth < LegendInlineMinWidth, glide = !reduceMotion)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (kind in SwitchKind.entries) {
                LegendLine({ stacked.value }) {
                    KindTag(kind, mode, tagAlpha, tagWidth)
                    AnimatedContent(
                        targetState = kindLegendText(kind, mode),
                        transitionSpec = {
                            (fadeIn(tween(TOOL_FADE_MILLIS)) togetherWith fadeOut(tween(TOOL_FADE_MILLIS / 2)))
                                .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
                        },
                        label = "legendLine",
                    ) { t ->
                        Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * A tag then its text: beside it, their first baselines lined up, or at [stacked] 1 under it. In between, the text's
 * width and both places blend, so a switch glides while a drag lands in the same frame. Clamped at 0 against the
 * spring's overshoot.
 */
@Composable
private fun LegendLine(stacked: () -> Float, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val drop = 4.dp.roundToPx()
        val full = constraints.maxWidth
        val t = stacked()
        val s = t.coerceIn(0f, 1f)
        val tag = measurables[0].measure(Constraints(maxWidth = full))
        val inlineWidth = (full - tag.width - gap).coerceAtLeast(0)
        val textWidth = lerp(inlineWidth.toFloat(), full.toFloat(), s).roundToInt().coerceIn(0, full)
        val text = measurables[1].measure(Constraints(maxWidth = textWidth))
        val textBase = text[FirstBaseline]
        val tagBase = tag[FirstBaseline]
        // Beside: the baselines line up (or, without them, the tag sits centered on a one-line text).
        val shift = if (textBase != AlignmentLine.Unspecified && tagBase != AlignmentLine.Unspecified) textBase - tagBase else (text.height - tag.height) / 2
        val inlineTagY = shift.coerceAtLeast(0)
        val inlineTextY = (-shift).coerceAtLeast(0)
        val inlineHeight = max(inlineTagY + tag.height, inlineTextY + text.height)
        val stackHeight = tag.height + drop + text.height
        val height = lerp(inlineHeight.toFloat(), stackHeight.toFloat(), t).roundToInt().coerceAtLeast(0)
        layout(full, height) {
            tag.place(0, lerp(inlineTagY.toFloat(), 0f, s).roundToInt())
            text.place(
                lerp((tag.width + gap).toFloat(), 0f, s).roundToInt(),
                lerp(inlineTextY.toFloat(), (tag.height + drop).toFloat(), t).roundToInt().coerceAtLeast(0),
            )
        }
    }
}

/** The thumb and colors of a [MixedSwitch], animated by its owner. */
internal class MixedSwitchLook(
    val thumbX: State<Float>,
    val thumbW: State<Float>,
    val thumbH: State<Float>,
    val track: State<Color>,
    val border: State<Color>,
    val thumb: State<Color>,
)

/**
 * Thumb geometry in dp inside the 52×32 track: off a 16 dp dot at the start, on a 24 dp dot at the end, mixed a 22×6
 * bar in the middle. Every value glides with [layoutSpring] (snaps under reduce motion); colors fade.
 */
@Composable
internal fun rememberMixedSwitchLook(state: ToggleableState): MixedSwitchLook {
    val reduceMotion = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val (x, w, h) = when (state) {
        ToggleableState.Off -> Triple(16f, 16f, 16f)
        ToggleableState.On -> Triple(36f, 24f, 24f)
        ToggleableState.Indeterminate -> Triple(26f, 22f, 6f)
    }
    fun spec() = if (reduceMotion) snap<Float>() else layoutSpring()
    // Soft sinks the track into the surface and colors only the thumb, as the themed Switch does.
    val soft = currentStyle == ThemeStyle.Soft
    return MixedSwitchLook(
        thumbX = animateFloatAsState(x, spec(), label = "mixedX"),
        thumbW = animateFloatAsState(w, spec(), label = "mixedW"),
        thumbH = animateFloatAsState(h, spec(), label = "mixedH"),
        track = animateColorAsState(
            when {
                soft -> scheme.surface
                state == ToggleableState.On -> scheme.primary
                state == ToggleableState.Indeterminate -> scheme.primaryContainer
                else -> scheme.surfaceContainerHighest
            },
            tween(TOOL_FADE_MILLIS), label = "mixedTrack",
        ),
        border = animateColorAsState(
            when {
                soft -> Color.Transparent
                state == ToggleableState.Off -> scheme.outline
                else -> scheme.primary
            },
            tween(TOOL_FADE_MILLIS), label = "mixedBorder",
        ),
        thumb = animateColorAsState(
            when {
                soft && state == ToggleableState.Off -> scheme.onSurfaceVariant.copy(alpha = 0.6f)
                soft -> scheme.primary
                state == ToggleableState.On -> scheme.onPrimary
                state == ToggleableState.Indeterminate -> scheme.primary
                else -> scheme.outline
            },
            tween(TOOL_FADE_MILLIS), label = "mixedThumb",
        ),
    )
}

/**
 * The themed [Switch] with a third, mixed state for a group that is partly on, in the current style: Material and
 * Glass draw a centered 22×6 dp bar; Soft sinks the track like its switch; Retro shows its checkbox with a dash. On or
 * mixed, it glows in a neon theme. It only draws [look]: its owner animates it, so it has no effects of its own.
 */
@Composable
internal fun MixedSwitch(state: ToggleableState, look: MixedSwitchLook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val style = currentStyle
    if (style == ThemeStyle.Retro) {
        RetroTriCheck(state, onClick, modifier)
        return
    }
    val lit = state != ToggleableState.Off
    Box(
        modifier
            .then(if (style == ThemeStyle.Material) Modifier.minimumInteractiveComponentSize() else Modifier)
            .triStateToggleable(state = state, role = Role.Switch, onClick = onClick)
            .size(52.dp, 32.dp)
            .then(if (style == ThemeStyle.Soft) Modifier.styleSunken(CircleShape) else Modifier)
            .neonGlow(CircleShape, lit, size = 0.7f)
            .drawBehind {
                val r = size.height / 2
                drawRoundRect(look.track.value, cornerRadius = CornerRadius(r))
                val bw = 2.dp.toPx()
                drawRoundRect(
                    look.border.value, topLeft = Offset(bw / 2, bw / 2), size = Size(size.width - bw, size.height - bw),
                    cornerRadius = CornerRadius(r - bw / 2), style = Stroke(bw),
                )
                val w = look.thumbW.value.coerceAtLeast(0f).dp.toPx()
                val h = look.thumbH.value.coerceAtLeast(0f).dp.toPx()
                val cx = look.thumbX.value.dp.toPx()
                drawRoundRect(
                    look.thumb.value, topLeft = Offset(cx - w / 2, (size.height - h) / 2), size = Size(w, h),
                    cornerRadius = CornerRadius(minOf(w, h) / 2),
                )
            },
    )
}

/** Retro's checkbox (the themed Switch's Windows 95 look) with a third state: a dash while the group is partly on. */
@Composable
private fun RetroTriCheck(state: ToggleableState, onClick: () -> Unit, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .triStateToggleable(state = state, role = Role.Checkbox, onClick = onClick)
            .padding(2.dp)
            .size(16.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .styleSunken(RectangleShape)
            .drawBehind {
                val w = size.width
                val stroke = 2.dp.toPx()
                when (state) {
                    ToggleableState.On -> drawPath(
                        Path().apply { moveTo(w * 0.25f, w * 0.5f); lineTo(w * 0.43f, w * 0.68f); lineTo(w * 0.76f, w * 0.3f) },
                        ink, style = Stroke(stroke),
                    )
                    ToggleableState.Indeterminate -> drawLine(ink, Offset(w * 0.28f, w * 0.5f), Offset(w * 0.72f, w * 0.5f), stroke)
                    ToggleableState.Off -> Unit
                }
            },
    )
}

/** The count under a group's title: a new value fades in over the old, and the width glides. */
@Composable
private fun FadingText(text: String, reduceMotion: Boolean) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(TOOL_FADE_MILLIS)) togetherWith fadeOut(tween(TOOL_FADE_MILLIS / 2)))
                .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else layoutSpring() })
        },
        label = "groupCount",
    ) { t ->
        Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/**
 * [content] folded away when not [open]: its height glides there with [layoutSpring] (clamped at 0) and it fades; under
 * [reduceMotion] the height snaps and it only fades. Folded all the way, it is not composed.
 */
@Composable
internal fun Fold(open: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val target = if (open) 1f else 0f
    val height = remember { Animatable(target) }
    val alpha = animateFloatAsState(target, tween(if (open) TOOL_FADE_MILLIS else TOOL_FADE_MILLIS / 2), label = "foldFade")
    LaunchedEffect(open, reduceMotion) {
        when {
            !reduceMotion -> height.animateTo(target, layoutSpring())
            open -> height.snapTo(1f)
            // Under reduce motion a fold fades out in place first, then gives up its height at once.
            else -> {
                snapshotFlow { alpha.value }.first { it <= 0f }
                height.snapTo(0f)
            }
        }
    }
    val shown by remember { derivedStateOf { height.value > 0f || alpha.value > 0f } }
    if (!open && !shown) return
    Box(
        Modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val h = (p.height * height.value).roundToInt().coerceAtLeast(0)
                layout(p.width, h.coerceAtMost(constraints.maxHeight)) { p.place(0, 0) }
            }
            .graphicsLayer { this.alpha = alpha.value },
    ) { content() }
}
