package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellular4Bar
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import androidx.compose.material.icons.filled.SignalCellularOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedCard
import androidx.compose.ui.draw.clip
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.theme.styleRaised
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.ConditionState
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.OfflineScope
import com.programmersbox.scrcpyviewer.capture.SetBy
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** How long an app's recent requests take at Normal and under a condition; [app] names the app in the line. */
data class LoadEstimate(val app: String, val normalMs: Long, val shapedMs: Long) {
    val factor: Double get() = if (normalMs <= 0) 1.0 else shapedMs.toDouble() / normalMs

    /** "Notes loads in 3.3 s · 5.5× slower"; without the slow-down when the condition adds nothing. */
    fun text(): String {
        val base = "$app loads in ${seconds(shapedMs)}"
        return if (shapedMs > normalMs) "$base · ${slower()}" else base
    }

    /** "5.5× slower". */
    fun slower(): String = "${"%.1f".format(Locale.ROOT, factor)}× slower"
}

/** The picker's load line: the estimate, or what it waits for. */
fun loadEstimateLine(e: LoadEstimate?): String = e?.text() ?: "Shows once the app makes requests."

private fun seconds(ms: Long) = "${"%.1f".format(Locale.ROOT, ms / 1000.0)} s"

/** The window the estimate reads: the 30 s ending at the newest request. */
private const val ESTIMATE_WINDOW_MS = 30_000L

/**
 * Estimates how long [app]'s recent requests ([exchanges], finished ones, in the 30 s ending at the newest) take at
 * Normal and under [condition]. Requests that carry [com.programmersbox.scrcpyviewer.capture.Timing.addedMs] were shaped:
 * their span is the shaped time and the span less the added time is Normal. Requests made at Normal predict what
 * [condition] would add (its latency twice per request, and its rates on their bytes). Null without requests.
 */
fun loadEstimate(exchanges: List<Exchange>, app: String, condition: NetworkCondition): LoadEstimate? {
    val done = exchanges.filter { it.timing.totalMs != null }
    if (done.isEmpty()) return null
    val newest = done.maxOf { it.startedAt }
    val recent = done.filter { it.startedAt >= newest - ESTIMATE_WINDOW_MS }
    val start = recent.minOf { it.startedAt }
    val span = recent.maxOf { it.startedAt + it.timing.totalMs!! } - start
    val added = recent.sumOf { it.timing.addedMs ?: 0L }
    if (added > 0) return LoadEstimate(app, (span - added).coerceAtLeast(1), span)
    if (condition.isNormal || condition.isOffline) return LoadEstimate(app, span, span)
    val predicted = recent.sumOf { e ->
        2L * condition.latencyMs + transferMs(e.bytesDown, condition.downKbps) + transferMs(e.bytesUp, condition.upKbps)
    }
    return LoadEstimate(app, span, span + predicted)
}

/** [bytes] at [kbps] (kilobits per second), in ms; nothing when unlimited. */
private fun transferMs(bytes: Long, kbps: Int?): Long = if (kbps == null || kbps <= 0) 0 else bytes * 8 / kbps

private fun ConditionPreset.icon(): ImageVector = when (this) {
    // Fewer bars, slower; the one-bar icon is too small to read at this size.
    ConditionPreset.Normal -> Icons.Filled.SignalCellular4Bar
    ConditionPreset.Slow3G -> Icons.Filled.SignalCellularAlt2Bar
    ConditionPreset.Fast3G -> Icons.Filled.SignalCellularAlt
    ConditionPreset.LossyWifi -> Icons.Filled.Wifi
    ConditionPreset.Offline -> Icons.Filled.SignalCellularOff
    ConditionPreset.Custom -> Icons.Filled.Tune
}

/** A tile's second line: "400 ms · 400 kbps", "8% loss", "No connection". */
private fun NetworkCondition.tileNumbers(): String = when {
    isNormal -> "No added delay"
    isOffline -> "No connection"
    lossPercent > 0 && preset == ConditionPreset.LossyWifi -> "$latencyMs ms · $lossPercent% loss"
    else -> "$latencyMs ms · ${NetworkCondition.rate(downKbps)}"
}

/** The condition's container and content colors: amber while on, red for Offline, the bar's neutral at Normal. */
@Composable
private fun conditionColors(c: NetworkCondition): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    return when {
        c.isOffline -> colors.errorContainer to colors.onErrorContainer
        c.isNormal -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        else -> p.warnContainer to p.onWarnContainer
    }
}

/** What the Conditions button shows; a change rolls the face over. */
private data class ButtonFace(val preset: ConditionPreset, val label: String, val compact: Boolean)

/**
 * The capture bar's Conditions button: a signal icon and the condition's name ("Conditions" at Normal), amber while a
 * condition is on and red for Offline. Only the icon when [compact].
 */
@Composable
internal fun ConditionsButton(state: ConditionState, open: Boolean, compact: Boolean, onClick: () -> Unit) {
    val c = state.condition
    val (bg, fg) = conditionColors(c)
    val bgAnimated by animateColorAsState(bg, tween(200))
    val fgAnimated by animateColorAsState(fg, tween(200))
    val label = if (c.isNormal) "Conditions" else c.preset.title
    val edge by animateColorAsState(if (open) fgAnimated else Color.Transparent, tween(200))
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .height(36.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Network conditions: ${c.preset.title}" },
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = bgAnimated, contentColor = fgAnimated),
        border = BorderStroke(1.5.dp, edge),
        contentPadding = PaddingValues(horizontal = if (compact) 9.dp else 12.dp),
    ) {
        // A new condition rolls in: up from below when it's further down the list (worse), down from above when
        // it's back toward Normal; the button's width springs to the new name. Reduce motion only cross-fades.
        val motion = !LocalReduceMotion.current
        AnimatedContent(
            targetState = ButtonFace(c.preset, label, compact),
            transitionSpec = {
                if (!motion) {
                    (fadeIn(tween(120)) togetherWith fadeOut(tween(120))).using(SizeTransform(clip = false) { _, _ -> snap() })
                } else {
                    val down = targetState.preset.ordinal >= initialState.preset.ordinal
                    val sign = if (down) 1 else -1
                    (
                        slideInVertically(layoutSpring()) { sign * it } + fadeIn(tween(180)) togetherWith
                            slideOutVertically(layoutSpring()) { -sign * it } + fadeOut(tween(120))
                        ).using(SizeTransform(clip = true) { _, _ -> layoutSpring() })
                }
            },
            contentAlignment = Alignment.Center,
            label = "conditionsButton",
        ) { face ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(face.preset.icon(), contentDescription = null, Modifier.size(18.dp))
                if (!face.compact) {
                    Spacer(Modifier.width(6.dp))
                    Text(face.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/**
 * The picker under the capture bar: six tiles (a row that scrolls sideways when narrow), the Custom sliders, the
 * Offline scope and the load line. Done, the button again, or Esc closes it.
 */
@Composable
internal fun ConditionsPicker(
    controller: NetworkController,
    open: Boolean,
    estimate: LoadEstimate?,
    motion: Boolean,
    onClose: () -> Unit,
) {
    AnimatedVisibility(
        open,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else fadeIn(tween(120)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else fadeOut(tween(120)),
    ) {
        val state by controller.conditionState.collectAsState()
        val c = state.condition
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer)
                .focusRequester(focus)
                .onKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                        onClose()
                        true
                    } else {
                        false
                    }
                }
                .focusable()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Network conditions", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onClose) { Text("Done") }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in ConditionPreset.entries) {
                    val shown = when (preset) {
                        ConditionPreset.Custom -> controller.lastCustom
                        else -> NetworkCondition.of(preset)
                    }
                    ConditionTile(shown, selected = c.preset == preset, motion) {
                        controller.setCondition(
                            when (preset) {
                                ConditionPreset.Custom -> controller.lastCustom
                                ConditionPreset.Offline -> NetworkCondition.of(preset)
                                else -> shown
                            },
                        )
                    }
                }
            }
            AnimatedVisibility(
                c.preset == ConditionPreset.Custom,
                enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
            ) {
                CustomSliders(c) { controller.setCondition(it) }
            }
            AnimatedVisibility(
                c.isOffline,
                enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
            ) {
                OfflineScopeChoice(c.scope, controller.wholePhoneNote) { scope ->
                    controller.setCondition(NetworkCondition.of(ConditionPreset.Offline).copy(scope = scope))
                }
            }
            // Offline loads nothing, so there is no time to estimate.
            if (!c.isOffline) LoadLine(estimate)
        }
    }
}

@Composable
private fun ConditionTile(c: NetworkCondition, selected: Boolean, motion: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (onBg, onFg) = conditionColors(c)
    val bg by animateColorAsState(if (selected) onBg else colors.surfaceContainerLow, tween(200))
    val fg by animateColorAsState(if (selected) onFg else colors.onSurface, tween(200))
    val border by animateColorAsState(if (selected) onFg.copy(alpha = 0.6f) else colors.outlineVariant, tween(200))
    // The check pops in with a spring; under reduce motion it appears at once.
    val check by animateFloatAsState(
        if (selected) 1f else 0f,
        if (motion) spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium) else tween(0),
    )
    val shape = styledCorner(10.dp)
    OutlinedCard(
        modifier = Modifier
            .width(134.dp)
            .styleRaised(shape, pressed = selected)
            .clip(shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape = shape,
        colors = CardDefaults.outlinedCardColors(containerColor = bg, contentColor = fg),
        border = BorderStroke(1.dp, border),
    ) {
        Box(Modifier.padding(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(c.preset.icon(), contentDescription = null, Modifier.size(20.dp), tint = fg)
                Text(c.preset.title, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, softWrap = false)
                Text(
                    c.tileNumbers(), style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.8f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (check > 0.01f) {
                Icon(
                    Icons.Filled.CheckCircle, contentDescription = null,
                    Modifier.align(Alignment.TopEnd).size(16.dp).scale(check.coerceAtLeast(0f)), tint = fg,
                )
            }
        }
    }
}

/** Latency 0–2000 ms, download and upload 50 kbps–20 Mbps (on a log scale), loss 0–50%. */
@Composable
private fun CustomSliders(c: NetworkCondition, onChange: (NetworkCondition) -> Unit) {
    fun set(latency: Int = c.latencyMs, down: Int = c.downKbps ?: 1000, up: Int = c.upKbps ?: 500, loss: Int = c.lossPercent) =
        onChange(NetworkCondition.custom(latency, down, up, loss))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SliderRow("Latency", "${c.latencyMs} ms", c.latencyMs / NetworkCondition.MAX_LATENCY_MS.toFloat()) {
            set(latency = (it * NetworkCondition.MAX_LATENCY_MS / 10).roundToInt() * 10)
        }
        SliderRow("Download", NetworkCondition.rate(c.downKbps), kbpsToPosition(c.downKbps ?: 1000)) { set(down = positionToKbps(it)) }
        SliderRow("Upload", NetworkCondition.rate(c.upKbps), kbpsToPosition(c.upKbps ?: 500)) { set(up = positionToKbps(it)) }
        SliderRow("Loss", "${c.lossPercent}%", c.lossPercent / NetworkCondition.MAX_LOSS.toFloat()) {
            set(loss = (it * NetworkCondition.MAX_LOSS).roundToInt())
        }
    }
}

private val KBPS_SPAN = ln(NetworkCondition.MAX_KBPS.toDouble() / NetworkCondition.MIN_KBPS)

private fun kbpsToPosition(kbps: Int): Float = (ln(kbps.toDouble() / NetworkCondition.MIN_KBPS) / KBPS_SPAN).toFloat().coerceIn(0f, 1f)

/** A slider position to kbps, rounded to 2 significant figures (so the label reads "1.6 Mbps", not "1.61 Mbps"). */
private fun positionToKbps(p: Float): Int {
    val raw = NetworkCondition.MIN_KBPS * (NetworkCondition.MAX_KBPS.toDouble() / NetworkCondition.MIN_KBPS).pow(p.toDouble())
    val step = 10.0.pow((kotlin.math.log10(raw).toInt() - 1).coerceAtLeast(0))
    return ((raw / step).roundToInt() * step).toInt()
}

@Composable
private fun SliderRow(label: String, value: String, position: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(76.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
        Slider(position, onChange, Modifier.weight(1f).height(32.dp))
        Text(
            value, Modifier.width(72.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall,
            maxLines = 1, softWrap = false,
        )
    }
}

@Composable
private fun OfflineScopeChoice(scope: OfflineScope, wholePhoneNote: String?, onPick: (OfflineScope) -> Unit) {
    Column {
        ScopeRow("Captured apps", "Only the apps you capture lose the network", scope == OfflineScope.CapturedApps, true) {
            onPick(OfflineScope.CapturedApps)
        }
        ScopeRow(
            "Whole phone", wholePhoneNote ?: "Turns off Wi-Fi and mobile data until you turn this off",
            scope == OfflineScope.WholePhone, wholePhoneNote == null,
        ) { onPick(OfflineScope.WholePhone) }
    }
}

@Composable
private fun ScopeRow(title: String, note: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f))
            Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

/** "Notes loads in 3.3 s · 5.5× slower" with two bars: Normal, and with the condition. */
@Composable
private fun LoadLine(estimate: LoadEstimate?) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    Column(Modifier.padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(loadEstimateLine(estimate), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (estimate != null && estimate.shapedMs > estimate.normalMs) {
            val normal = (estimate.normalMs.toFloat() / estimate.shapedMs).coerceIn(0.02f, 1f)
            val normalFraction by animateFloatAsState(normal, tween(300))
            Bar(normalFraction, colors.tertiary)
            Bar(1f, p.mqtt)
        }
    }
}

@Composable
private fun Bar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(color, RoundedCornerShape(3.dp)))
}

/**
 * The strip under the bar while a condition is on: its name and numbers, how much slower, who set it, and Change and
 * Turn off. Amber, red for Offline. Narrower than [STRIP_NUMBERS_FROM] the numbers and the slow-down drop.
 */
@Composable
internal fun ConditionStrip(
    state: ConditionState,
    shaping: Boolean,
    estimate: LoadEstimate?,
    motion: Boolean,
    onChange: () -> Unit,
    onTurnOff: () -> Unit,
) {
    val c = state.condition
    AnimatedVisibility(
        !c.isNormal,
        enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else fadeIn(tween(120)),
        exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else fadeOut(tween(120)),
    ) {
        // While leaving, keep showing the last condition rather than Normal's neutral look.
        val last = remember { mutableListOf(c) }
        if (!c.isNormal) last[0] = c
        val shown = last[0]
        val (bg, fg) = conditionColors(shown)
        val bgAnimated by animateColorAsState(bg, tween(200))
        val fgAnimated by animateColorAsState(fg, tween(200))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= STRIP_NUMBERS_FROM
        Row(
            Modifier.fillMaxWidth().background(bgAnimated).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(shown.preset.icon(), contentDescription = null, Modifier.size(18.dp), tint = fgAnimated)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        shown.preset.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = fgAnimated, maxLines = 1, softWrap = false,
                    )
                    if (wide) {
                        val extra = listOfNotNull(
                            shown.summary(),
                            estimate?.takeIf { it.shapedMs > it.normalMs }?.slower(),
                        ).joinToString(" · ")
                        Text(
                            extra, Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodySmall,
                            color = fgAnimated, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val note = listOfNotNull(
                    (state.setBy as? SetBy.Agent)?.let { "set by ${com.programmersbox.scrcpyviewer.agent.AgentLabels.label(it.tool)}" },
                    if (!shaping) "Applies while capturing" else null,
                ).joinToString(" · ")
                if (note.isNotEmpty()) {
                    Text(note, style = MaterialTheme.typography.labelSmall, color = fgAnimated.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            TextButton(onClick = onChange) { Text("Change", color = fgAnimated, maxLines = 1, softWrap = false) }
            TextButton(onClick = onTurnOff) { Text("Turn off", color = fgAnimated, maxLines = 1, softWrap = false) }
        }
        }
    }
}

/** From this panel width the strip shows the condition's numbers and the slow-down. */
internal val STRIP_NUMBERS_FROM = 520.dp
