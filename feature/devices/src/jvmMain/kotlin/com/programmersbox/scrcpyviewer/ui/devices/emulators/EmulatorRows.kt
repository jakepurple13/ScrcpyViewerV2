package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.byName
import kotlinx.coroutines.flow.first

/**
 * A row of the list: an AVD, or a new emulator that isn't one yet. When the second becomes the first, [key] stays the
 * same, and so does the row. Its kinds are data classes: a row that stays equal isn't composed again when another
 * one changes.
 */
internal sealed interface ListedRow {
    val key: Any
    val name: String
    val kind: AvdKind

    /** What it shows of a download on its way, or null. */
    val progress: PendingState?

    /** While another emulator's download goes first. */
    val queued: Boolean

    /** [installing] is set while it waits for its tools to start. */
    data class Real(
        val row: EmulatorRow,
        override val key: Any = row.avd.id,
        val installing: PendingState? = null,
        override val queued: Boolean = false,
    ) : ListedRow {
        override val name: String get() = row.avd.name
        override val kind: AvdKind get() = row.avd.kind

        // One that runs, is wiped or is deleted says that instead.
        override val progress: PendingState?
            get() = installing?.takeIf { (row.state == AvdState.Stopped || row.state is AvdState.Failed) && !row.wiping && !row.deleting }
    }

    /** [leaving] while a canceled one's row plays its exit. */
    data class Pending(val new: PendingEmulator, override val queued: Boolean = false, val leaving: Boolean = false) : ListedRow {
        override val key: Any get() = new.key
        override val name: String get() = new.new.name
        override val kind: AvdKind get() = new.new.device.kind
        override val progress: PendingState get() = new.state
    }
}

/**
 * [rows] and [pending] as one list, in the order of the AVDs, so a row keeps its place when it becomes real.
 * [installing] is by AVD id the rows that wait for their tools.
 */
internal fun listedRows(
    rows: List<EmulatorRow>,
    pending: List<PendingEmulator>,
    rowKeys: Map<String, Long>,
    installing: Map<String, PendingState> = emptyMap(),
): List<ListedRow> {
    val busy = pending.any { it.state.isBusy } || installing.values.any { it.isBusy }
    val real = rows.map {
        val state = installing[it.avd.id]
        ListedRow.Real(it, rowKeys[it.avd.id] ?: it.avd.id, state, queued = busy && state == PendingState.Waiting)
    }
    return (real + pending.map { ListedRow.Pending(it, isQueued(it, pending, installing.values)) })
        // One with the same name as an AVD made elsewhere gets an id with a number, which comes after.
        .sortedWith(byName({ it.name }, { (it as? ListedRow.Real)?.row?.avd?.id ?: "\uFFFF" }))
}

private val PendingState.isBusy: Boolean
    get() = this is PendingState.Downloading || this is PendingState.Unpacking || this == PendingState.WaitingForStop

/** One version is downloaded at a time, for all that need it: the running one, else that of the first that waits. */
private fun isQueued(new: PendingEmulator, all: List<PendingEmulator>, installing: Collection<PendingState>): Boolean {
    if (new.state != PendingState.Waiting) return false
    val running = all.firstOrNull { it.state.isBusy }
    // A start's download of the tools: one that waited for those too would show its progress, not Waiting.
    if (running == null && installing.any { it.isBusy }) return true
    return (running ?: all.first { it.state == PendingState.Waiting }).new.image.dir != new.new.image.dir
}

/**
 * One row of an animated list. [present] is false while a row that is gone plays its exit; [arrived] is true for a row
 * that came after the list first showed.
 */
internal data class RowEntry<T>(val row: T, val key: Any, val present: Boolean, val arrived: Boolean)

/**
 * The entries for [rows], with each row of [previous] that left still after the row it used to follow, as [leaving]
 * shows it.
 */
internal fun <T> nextRowEntries(previous: List<RowEntry<T>>, rows: List<T>, key: (T) -> Any, leaving: (T) -> T): List<RowEntry<T>> {
    val old = previous.associateBy { it.key }
    val result = rows.mapTo(ArrayList()) { RowEntry(it, key(it), present = true, arrived = old[key(it)]?.arrived ?: true) }
    val current = rows.mapTo(HashSet(), key)
    previous.forEachIndexed { index, entry ->
        if (entry.key in current) return@forEachIndexed
        val before = previous.getOrNull(index - 1)
        result.add(result.indexOfFirst { it.key == before?.key } + 1, entry.copy(row = leaving(entry.row), present = false))
    }
    return result
}

internal fun nextRowEntries(previous: List<RowEntry<ListedRow>>, rows: List<ListedRow>): List<RowEntry<ListedRow>> =
    nextRowEntries(previous, rows, { it.key }, { it.leaving() })

/** An AVD leaves as "Deleting…". Either kind has its controls off. */
private fun ListedRow.leaving(): ListedRow = when (this) {
    is ListedRow.Real -> copy(row = row.copy(deleting = true))
    is ListedRow.Pending -> copy(leaving = true)
}

/** Keeps the entries in plain fields, so composition writes no snapshot state; a finished exit bumps [version]. */
private class RowEntries<T>(private var rows: List<T>, private val key: (T) -> Any, private val leaving: (T) -> T) {
    private val version = mutableIntStateOf(0)
    private var entries = rows.map { RowEntry(it, key(it), present = true, arrived = false) }

    fun update(next: List<T>): List<RowEntry<T>> {
        version.intValue
        if (next != rows) {
            entries = nextRowEntries(entries, next, key, leaving)
            rows = next
        }
        return entries
    }

    fun exited(key: Any) {
        entries = entries.filterNot { it.key == key && !it.present }
        version.intValue++
    }
}

/**
 * The rows: a new one grows in, and one that is gone stays composed, as [leaving] shows it, until it has shrunk away.
 * Each row carries the gap below it, so the gap goes along.
 */
@Composable
internal fun <T> AnimatedRows(rows: List<T>, key: (T) -> Any, leaving: (T) -> T, motion: Boolean, content: @Composable (T) -> Unit) {
    val list = remember { RowEntries(rows, key, leaving) }
    Column(Modifier.fillMaxWidth()) {
        for (entry in list.update(rows)) key(entry.key) {
            val visible = remember { MutableTransitionState(!entry.arrived) }
            visible.targetState = entry.present
            AnimatedVisibility(visible, enter = growEnter(motion), exit = shrinkExit(motion)) {
                Box(Modifier.padding(bottom = 6.dp)) { content(entry.row) }
            }
            if (!entry.present) {
                LaunchedEffect(visible) {
                    snapshotFlow { visible.isIdle && !visible.currentState }.first { it }
                    list.exited(entry.key)
                }
            }
        }
    }
}

/** The emulators' rows: one whose emulator was deleted or canceled shrinks away. */
@Composable
internal fun AnimatedEmulatorRows(rows: List<ListedRow>, motion: Boolean, content: @Composable (ListedRow) -> Unit) =
    AnimatedRows(rows, { it.key }, { it.leaving() }, motion, content)
