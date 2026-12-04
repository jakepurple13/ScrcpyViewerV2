package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.StandOut
import com.programmersbox.scrcpyviewer.bugreport.trace.StartupPhases
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceFacts
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceInfo
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineModel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineView
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.info.AxisSwitch
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_IN_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_OUT_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_SLIDE
import com.programmersbox.scrcpyviewer.ui.devices.info.transform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** How far either side of a stand-out's time the timeline shows when the card jumps there. */
internal const val StandOutJumpNs = 250_000_000L

/** A tab's queries: running, answered, or failed with the processor's message. */
internal sealed interface FactsLoad<out T> {
    data object Loading : FactsLoad<Nothing>
    data class Done<T>(val value: T) : FactsLoad<T>
    data class Failed(val message: String) : FactsLoad<Nothing>
}

internal data class OverviewFacts(val standOuts: List<StandOut>, val startup: StartupPhases?, val sources: Set<DataSource>)

internal data class InfoFacts(val info: TraceInfo, val sources: Set<DataSource>)

/** Each tab's facts, asked for the first time the tab opens and kept while the trace is loaded. */
internal class ViewerFacts(private val facts: TraceFacts, private val version: String) {
    var overview by mutableStateOf<FactsLoad<OverviewFacts>>(FactsLoad.Loading)
        private set
    var info by mutableStateOf<FactsLoad<InfoFacts>>(FactsLoad.Loading)
        private set
    private var sources: Set<DataSource>? = null

    private suspend fun sources(): Set<DataSource> = sources ?: facts.sources().also { sources = it }

    /** Runs [tab]'s queries unless they have answered; a tab closed meanwhile asks again next time. */
    suspend fun load(tab: TraceTab) {
        when (tab) {
            TraceTab.Overview -> if (overview !is FactsLoad.Done) {
                overview = attempt { OverviewFacts(facts.standOuts(), facts.startup(), sources()) }
            }
            TraceTab.Info -> if (info !is FactsLoad.Done) info = attempt { InfoFacts(facts.info(version), sources()) }
            TraceTab.Timeline -> Unit
        }
    }

    private inline fun <T> attempt(block: () -> T): FactsLoad<T> = try {
        FactsLoad.Done(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        FactsLoad.Failed(e.message ?: e.toString())
    }
}

/**
 * A ready trace: the tab row, then the open tab, which slides along the sideways axis in the direction of tab order
 * (a fade under reduce motion). The timeline's state is this view's own, closed when it leaves.
 */
@Composable
internal fun ReadyViewer(
    trace: LoadedTrace,
    key: TraceKey,
    header: TraceHeader,
    onOpenInPerfetto: () -> Unit,
    perfettoEnabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    // Created with the composition's scope, which an abandoned composition cancels too.
    val model = remember(trace) { TraceTimelineModel(trace.timeline, trace.bounds, trace.cpus, trace.tracks, trace.hasJank, scope) }
    DisposableEffect(model) { onDispose { model.close() } }
    val facts = remember(trace) { ViewerFacts(TraceFacts(trace.queries::query), trace.version) }
    var tab by remember { mutableStateOf(TraceTab.Overview) }
    LaunchedEffect(tab, facts) { facts.load(tab) }
    Column(Modifier.fillMaxSize()) {
        TraceTabRow(tab, onSelect = { tab = it })
        AnimatedContent(
            targetState = tab,
            modifier = Modifier.fillMaxSize().testTag(TraceViewerContentTag),
            transitionSpec = { tabSwitch(initialState, targetState, reduce).transform(density, reduce) },
            label = "traceTab",
        ) { shown ->
            val page = Modifier.fillMaxSize().testTag(traceTabTag(shown))
            when (shown) {
                TraceTab.Overview -> OverviewTab(facts.overview, page) { atNs ->
                    model.showRange(atNs - StandOutJumpNs, atNs + StandOutJumpNs)
                    tab = TraceTab.Timeline
                }
                TraceTab.Timeline -> Column(page.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    TraceTimelineView(model, onOpenInPerfetto, perfettoEnabled)
                }
                TraceTab.Info -> TraceInfoTab(facts.info, key, header, page)
            }
        }
    }
}

/** The tab switch: the old tab slides out against the direction of travel and the new one slides in after it. */
private fun tabSwitch(from: TraceTab, to: TraceTab, reduce: Boolean): AxisSwitch {
    if (reduce) return AxisSwitch(AxisSwitch.Axis.Horizontal, 0.dp, 120, 0.dp, 120, enterDelayMillis = 0)
    val d = if (to.ordinal >= from.ordinal) 1 else -1
    return AxisSwitch(
        AxisSwitch.Axis.Horizontal,
        exitOffset = TAB_SLIDE * -d, exitMillis = TAB_OUT_MILLIS,
        enterOffset = TAB_SLIDE * d, enterMillis = TAB_IN_MILLIS, enterDelayMillis = TAB_OUT_MILLIS,
    )
}

/**
 * The tabs in one row that scrolls sideways when narrow. The indicator slides to the selected tab on the layout
 * spring (a snap under reduce motion); it starts under the first tab shown, without moving.
 */
@Composable
internal fun TraceTabRow(selected: TraceTab, onSelect: (TraceTab) -> Unit, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    // Each tab's left edge and width in the row, in px.
    val spans = remember { mutableStateMapOf<TraceTab, Pair<Float, Float>>() }
    val left = remember { Animatable(0f) }
    val span = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val target = spans[selected]
    LaunchedEffect(target, reduce) {
        val (x, w) = target ?: return@LaunchedEffect
        if (!placed || reduce) {
            left.snapTo(x)
            span.snapTo(w)
            placed = true
        } else {
            launch { left.animateTo(x, layoutSpring()) }
            span.animateTo(w, layoutSpring())
        }
    }
    val indicator = scheme.primary
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Row(
                Modifier.padding(horizontal = 8.dp).drawWithContent {
                    drawContent()
                    // Until the first placement settles, the indicator is where it belongs.
                    val (x, w) = if (placed) left.value to span.value else target ?: return@drawWithContent
                    val h = 3.dp.toPx()
                    drawRoundRect(
                        indicator, Offset(x, size.height - h), Size(w.coerceAtLeast(0f), h),
                        CornerRadius(h, h),
                    )
                },
            ) {
                for (tab in TraceTab.entries) {
                    val isSelected = tab == selected
                    val color by animateColorAsState(if (isSelected) scheme.primary else scheme.onSurfaceVariant, tween(150), label = "tabColor")
                    Box(
                        Modifier
                            .onPlaced { spans[tab] = it.positionInParent().x to it.size.width.toFloat() }
                            .selectable(isSelected, role = Role.Tab, onClick = { onSelect(tab) })
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(tab.label, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1)
                    }
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}
