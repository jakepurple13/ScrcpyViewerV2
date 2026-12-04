package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.programmersbox.scrcpyviewer.bugreport.trace.DataSource
import com.programmersbox.scrcpyviewer.ui.traces.FactsLoad
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The data sources that feed [tab] (the Overview's [DataSource]s, found by `TraceFacts.sources`). A tab is dimmed when
 * the trace has none of them; an empty set means the tab always has something to show and is never dimmed.
 */
fun tabSources(tab: TraceTab): Set<DataSource> = when (tab) {
    TraceTab.Overview, TraceTab.Timeline, TraceTab.Sql, TraceTab.Info -> emptySet()
    TraceTab.Frames -> setOf(DataSource.FrameTimeline)
    TraceTab.Cpu -> setOf(DataSource.Scheduling, DataSource.CpuFrequency)
    TraceTab.Memory -> setOf(DataSource.MemoryCounters)
    TraceTab.Power -> setOf(DataSource.BatteryCounters, DataSource.PowerRails)
    TraceTab.Logcat -> setOf(DataSource.Logcat)
}

/**
 * The tabs to dim: those with sources ([sourcesOf]) none of which the trace has ([present]). Nothing is dimmed until
 * the trace's sources are known ([present] null). A tab in [lit] has data found another way (Memory with only ART GC
 * slices) and is never dimmed. A tab in [dark] was checked by its own queries and has nothing to show (Power with only
 * battery counters it doesn't read), so it is dimmed whatever its sources say.
 */
internal fun dimmedTabs(
    present: Set<DataSource>?,
    sourcesOf: (TraceTab) -> Set<DataSource> = ::tabSources,
    lit: Set<TraceTab> = emptySet(),
    dark: Set<TraceTab> = emptySet(),
): Set<TraceTab> {
    if (present == null) return emptySet()
    return TraceTab.entries.filter { tab ->
        tab !in lit && (tab in dark || sourcesOf(tab).let { it.isNotEmpty() && it.none(present::contains) })
    }.toSet()
}

/**
 * Each tab's queries, run in [scope] the first time the tab opens, the answer kept while the trace is loaded.
 *
 * Opening a tab cancels the queries still running for the others (switching tabs, or [cancelOthers] for a tab with no
 * queries); a cancelled tab asks again the next time it opens, into the same state. A failure is shown (as
 * [FactsLoad.Failed]), never thrown, and the tab asks again the next time it opens. A cancelled block never publishes,
 * even one that returned after its cancel. Used on the UI thread.
 */
internal class TabLoads(private val scope: CoroutineScope) {
    private class Entry(val state: MutableState<FactsLoad<Any?>>) {
        var job: Job? = null
    }

    private val entries = mutableMapOf<TraceTab, Entry>()

    /**
     * [tab]'s answer: kept from an earlier open, or [block] run now. The caller keeps one block per tab: a later call
     * with an answer kept, or a query running, doesn't run its own.
     */
    fun <T> load(tab: TraceTab, block: suspend () -> T): State<FactsLoad<T>> {
        cancelOthers(tab)
        val entry = entry(tab)
        val running = entry.job?.isActive == true
        if (entry.state.value !is FactsLoad.Done && !running) {
            entry.state.value = FactsLoad.Loading
            entry.job = scope.launch {
                val result: FactsLoad<Any?> = try {
                    FactsLoad.Done(block())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FactsLoad.Failed(e.message ?: e.toString())
                }
                if (isActive) entry.state.value = result
            }
        }
        return state(tab)
    }

    /**
     * [tab]'s state without asking for anything: what [load] gives, the same object every time ([FactsLoad.Loading]
     * before its first load). A page reads this while [load] runs from an effect when its tab opens.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> state(tab: TraceTab): State<FactsLoad<T>> = entry(tab).state as State<FactsLoad<T>>

    private fun entry(tab: TraceTab) = entries.getOrPut(tab) { Entry(mutableStateOf(FactsLoad.Loading)) }

    /** Cancels the queries running for every tab but [tab]. */
    fun cancelOthers(tab: TraceTab) {
        for ((t, e) in entries) if (t != tab) e.job?.cancel()
    }

    /** Cancels every running query (the trace closed); nothing is published after this. */
    fun cancelAll() {
        for (e in entries.values) e.job?.cancel()
    }
}
