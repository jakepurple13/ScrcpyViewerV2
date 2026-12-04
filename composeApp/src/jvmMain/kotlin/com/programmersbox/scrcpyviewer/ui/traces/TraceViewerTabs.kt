package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.StandOut
import com.programmersbox.scrcpyviewer.bugreport.trace.StartupPhases
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceFacts
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceInfo
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineModel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineView
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.devices.info.AxisSwitch
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_IN_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_OUT_MILLIS
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_SLIDE
import com.programmersbox.scrcpyviewer.ui.devices.info.transform
import com.programmersbox.scrcpyviewer.ui.traces.tabs.CpuFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.CpuTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.FramesFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.FramesTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.LogPage
import com.programmersbox.scrcpyviewer.ui.traces.tabs.LogcatFilter
import com.programmersbox.scrcpyviewer.ui.traces.tabs.LogcatTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.MemoryFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.MemoryTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.PowerFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.PowerTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.SqlState
import com.programmersbox.scrcpyviewer.ui.traces.tabs.SqlTab
import com.programmersbox.scrcpyviewer.ui.traces.tabs.TabLoads
import com.programmersbox.scrcpyviewer.ui.traces.tabs.cpuFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.dimmedTabs
import com.programmersbox.scrcpyviewer.ui.traces.tabs.framesFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.hasGcSlices
import com.programmersbox.scrcpyviewer.ui.traces.tabs.hasPowerData
import com.programmersbox.scrcpyviewer.ui.traces.tabs.jankyFrameCount
import com.programmersbox.scrcpyviewer.ui.traces.tabs.logLines
import com.programmersbox.scrcpyviewer.ui.traces.tabs.memoryFacts
import com.programmersbox.scrcpyviewer.ui.traces.tabs.powerFacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A dimmed tab's label: this share of its usual color. */
private const val DimmedTabAlpha = 0.45f

/** Whether a tab of [TraceTabRow] is dimmed (the trace has none of its sources). */
val TraceTabDimmed = SemanticsPropertyKey<Boolean>("TraceTabDimmed")

/** The red count beside a tab's label (the Frames tab's janky frames). */
fun traceTabCountTag(tab: TraceTab) = "traceTabCount:${tab.name}"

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

/**
 * Each tab's facts, asked for through [loads] when the tab opens ([open]) and kept while the trace is loaded, and the
 * data sources the trace has ([present], null until known), which dim the tabs without theirs. Queries go to [query]
 * and run in [scope].
 */
internal class ViewerFacts(private val query: suspend (String) -> QueryRows, private val version: String, scope: CoroutineScope) {
    private val facts = TraceFacts(query)
    val loads = TabLoads(scope)

    /** How many frames are janky, for the Frames tab's label: null until [countJank] answers, or without frames. */
    var jankyFrames by mutableStateOf<Int?>(null)
        private set

    /** The trace's data sources once [sources] has answered; null before. */
    var present by mutableStateOf<Set<DataSource>?>(null)
        private set
    /**
     * Tabs with data that their sources don't show (Memory with only ART GC slices, Power with only wakelocks); set
     * with [present].
     */
    var lit by mutableStateOf<Set<TraceTab>>(emptySet())
        private set
    /** Tabs whose own checks found nothing they show, whatever the sources say (Power); set with [present]. */
    var dark by mutableStateOf<Set<TraceTab>>(emptySet())
        private set
    private val sourcesLock = Mutex()

    /**
     * The data sources the trace has: asked once (a few one-row queries), then kept. Without memory counters, one more
     * asks for GC slices, which light the Memory tab. The Power tab is lit or dimmed by its own one-row checks (the
     * battery counters and rails it reads, and wakelocks), as other battery counters alone show nothing there.
     */
    suspend fun sources(): Set<DataSource> = sourcesLock.withLock {
        present ?: facts.sources().also { found ->
            val power = hasPowerData(query)
            lit = buildSet {
                if (DataSource.MemoryCounters !in found && hasGcSlices(query)) add(TraceTab.Memory)
                if (power) add(TraceTab.Power)
            }
            dark = if (power) emptySet() else setOf(TraceTab.Power)
            present = found
        }
    }

    /** Counts the janky frames (one count query) when the trace has a frame timeline. */
    suspend fun countJank() {
        if (DataSource.FrameTimeline in sources()) jankyFrames = jankyFrameCount(query)
    }

    val overview: State<FactsLoad<OverviewFacts>> get() = loads.state(TraceTab.Overview)
    val frames: State<FactsLoad<FramesFacts?>> get() = loads.state(TraceTab.Frames)
    val cpu: State<FactsLoad<CpuFacts?>> get() = loads.state(TraceTab.Cpu)
    val memory: State<FactsLoad<MemoryFacts?>> get() = loads.state(TraceTab.Memory)
    val power: State<FactsLoad<PowerFacts?>> get() = loads.state(TraceTab.Power)
    val logcat: State<FactsLoad<LogPage?>> get() = loads.state(TraceTab.Logcat)

    /** The Logcat tab's filters, kept while the trace is loaded (across tab switches). */
    val logcatFilter = LogcatFilter()

    /** The SQL tab's query text and last result, kept while the trace is loaded (across tab switches). */
    val sql = SqlState(query, scope)
    val info: State<FactsLoad<InfoFacts>> get() = loads.state(TraceTab.Info)

    /** [tab] opened: runs its queries unless they have answered, and stops the other tabs' running ones. */
    fun open(tab: TraceTab) {
        when (tab) {
            TraceTab.Overview -> loads.load(tab) { OverviewFacts(facts.standOuts(), facts.startup(), sources()) }
            TraceTab.Frames -> loads.load(tab) { framesFacts(query) }
            TraceTab.Cpu -> loads.load(tab) { cpuFacts(query) }
            TraceTab.Memory -> loads.load(tab) { memoryFacts(query) }
            TraceTab.Power -> loads.load(tab) { powerFacts(query) }
            TraceTab.Logcat -> loads.load(tab) { logLines(query) }
            TraceTab.Info -> loads.load(tab) { InfoFacts(facts.info(version), sources()) }
            TraceTab.Timeline, TraceTab.Sql -> loads.cancelOthers(tab)
        }
    }
}

/**
 * A ready trace: the tab row, then the open tab, which slides along the sideways axis in the direction of tab order
 * (a fade under reduce motion). The timeline's state is this view's own, closed when it leaves. [sql] is the SQL tab's
 * state when the host keeps it across reloads; else the view keeps its own.
 */
@Composable
internal fun ReadyViewer(
    trace: LoadedTrace,
    key: TraceKey,
    header: TraceHeader,
    onOpenInPerfetto: () -> Unit,
    perfettoEnabled: Boolean,
    onRecordAgain: ((TraceSource) -> Unit)? = null,
    sql: SqlState? = null,
) {
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    // Created with the composition's scope, which an abandoned composition cancels too.
    val model = remember(trace) { TraceTimelineModel(trace.timeline, trace.bounds, trace.cpus, trace.tracks, trace.hasJank, scope) }
    DisposableEffect(model) { onDispose { model.close() } }
    val facts = remember(trace) { ViewerFacts(trace.queries::query, trace.version, scope) }
    DisposableEffect(facts) { onDispose { facts.loads.cancelAll() } }
    // Asked at once: the sources light or dim the tabs, and the Frames label counts its janky frames. A failure
    // leaves every tab lit and no count.
    LaunchedEffect(facts) {
        try {
            facts.sources()
            facts.countJank()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    var tab by remember { mutableStateOf(TraceTab.Overview) }
    LaunchedEffect(tab, facts) { facts.open(tab) }
    // A stand-out or a janky frame: the Timeline around that time.
    val jump: (Long) -> Unit = { atNs ->
        model.showRange(atNs - StandOutJumpNs, atNs + StandOutJumpNs)
        tab = TraceTab.Timeline
    }
    Column(Modifier.fillMaxSize()) {
        TraceTabRow(
            tab, onSelect = { tab = it }, dimmed = dimmedTabs(facts.present, lit = facts.lit, dark = facts.dark),
            counts = facts.jankyFrames?.takeIf { it > 0 }?.let { mapOf(TraceTab.Frames to it) }.orEmpty(),
        )
        AnimatedContent(
            targetState = tab,
            modifier = Modifier.fillMaxSize().testTag(TraceViewerContentTag),
            transitionSpec = { tabSwitch(initialState, targetState, reduce).transform(density, reduce) },
            label = "traceTab",
        ) { shown ->
            val page = Modifier.fillMaxSize().testTag(traceTabTag(shown))
            when (shown) {
                TraceTab.Overview -> OverviewTab(facts.overview.value, page, jump)
                TraceTab.Timeline -> Column(page.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    TraceTimelineView(model, onOpenInPerfetto, perfettoEnabled)
                }
                TraceTab.Frames -> FramesTab(facts.frames.value, trace.bounds.start, onJump = jump, onRecordAgain, page)
                TraceTab.Cpu -> CpuTab(facts.cpu.value, onRecordAgain, page)
                TraceTab.Memory -> MemoryTab(facts.memory.value, trace.bounds.start, onJump = jump, onRecordAgain, page)
                TraceTab.Power -> PowerTab(facts.power.value, onJump = jump, onRecordAgain, page)
                TraceTab.Logcat -> LogcatTab(facts.logcat.value, facts.logcatFilter, trace.bounds.start, onJump = jump, onRecordAgain, page)
                TraceTab.Sql -> SqlTab(sql ?: facts.sql, page)
                TraceTab.Info -> TraceInfoTab(facts.info.value, key, header, page)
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
 * spring (a snap under reduce motion); it starts under the first tab shown, without moving. A [dimmed] tab (the trace
 * has none of its sources) is drawn faded, and still opens. A tab in [counts] shows its count in red beside the label
 * (the Frames tab's janky frames); it opens out on the layout spring when it arrives (a fade under reduce motion).
 */
@Composable
internal fun TraceTabRow(
    selected: TraceTab,
    onSelect: (TraceTab) -> Unit,
    modifier: Modifier = Modifier,
    dimmed: Set<TraceTab> = emptySet(),
    counts: Map<TraceTab, Int> = emptyMap(),
) {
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
                    val isDimmed = tab in dimmed
                    val base = if (isSelected) scheme.primary else scheme.onSurfaceVariant
                    val color by animateColorAsState(if (isDimmed) base.copy(alpha = DimmedTabAlpha) else base, tween(150), label = "tabColor")
                    Box(
                        Modifier
                            .onPlaced { spans[tab] = it.positionInParent().x to it.size.width.toFloat() }
                            .selectable(isSelected, role = Role.Tab, onClick = { onSelect(tab) })
                            .semantics { set(TraceTabDimmed, isDimmed) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tab.label, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1)
                            TabCount(tab, counts[tab], reduce)
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}

/** [tab]'s red count beside its label: opens out when it arrives, and keeps the last count while it closes. */
@Composable
private fun TabCount(tab: TraceTab, count: Int?, reduce: Boolean) {
    var last by remember { mutableStateOf(count ?: 0) }
    SideEffect { if (count != null) last = count }
    AnimatedVisibility(
        count != null,
        enter = if (reduce) fadeIn(tween(120)) else expandHorizontally(layoutSpring()) + fadeIn(tween(150)),
        exit = if (reduce) fadeOut(tween(120)) else shrinkHorizontally(layoutSpring()) + fadeOut(tween(120)),
    ) {
        Text(
            (count ?: last).toString(),
            Modifier.padding(start = 6.dp).testTag(traceTabCountTag(tab)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.error,
            maxLines = 1,
        )
    }
}
