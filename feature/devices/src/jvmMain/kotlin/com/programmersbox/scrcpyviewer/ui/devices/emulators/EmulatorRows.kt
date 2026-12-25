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

    data class Real(val row: EmulatorRow, override val key: Any = row.avd.id) : ListedRow {
        override val name: String get() = row.avd.name
        override val kind: AvdKind get() = row.avd.kind
    }

    /** [queued] while another emulator's download goes first, [leaving] while a canceled one's row plays its exit. */
    data class Pending(val new: PendingEmulator, val queued: Boolean = false, val leaving: Boolean = false) : ListedRow {
        override val key: Any get() = new.key
        override val name: String get() = new.new.name
        override val kind: AvdKind get() = new.new.device.kind
    }
}

/** [rows] and [pending] as one list, in the order of the AVDs, so a row keeps its place when it becomes real. */
internal fun listedRows(rows: List<EmulatorRow>, pending: List<PendingEmulator>, rowKeys: Map<String, Long>): List<ListedRow> =
    (rows.map { ListedRow.Real(it, rowKeys[it.avd.id] ?: it.avd.id) } + pending.map { ListedRow.Pending(it, isQueued(it, pending)) })
        // One with the same name as an AVD made elsewhere gets an id with a number, which comes after.
        .sortedWith(byName({ it.name }, { (it as? ListedRow.Real)?.row?.avd?.id ?: "\uFFFF" }))

/** One version is downloaded at a time, for all that need it: the running one, else that of the first that waits. */
private fun isQueued(new: PendingEmulator, all: List<PendingEmulator>): Boolean {
    if (new.state != PendingState.Waiting) return false
    val now = all.firstOrNull {
        it.state is PendingState.Downloading || it.state is PendingState.Unpacking || it.state == PendingState.WaitingForStop
    } ?: all.first { it.state == PendingState.Waiting }
    return now.new.image.dir != new.new.image.dir
}

/**
 * One row of the list. [present] is false while the row of a deleted emulator plays its exit; [arrived] is true for a
 * row that came after the list first showed.
 */
internal data class RowEntry(val row: ListedRow, val present: Boolean, val arrived: Boolean) {
    val key: Any get() = row.key
}

/** The entries for [rows], with each row of [previous] that left still after the row it used to follow. */
internal fun nextRowEntries(previous: List<RowEntry>, rows: List<ListedRow>): List<RowEntry> {
    val old = previous.associateBy { it.key }
    val result = rows.mapTo(ArrayList()) { RowEntry(it, present = true, arrived = old[it.key]?.arrived ?: true) }
    val current = rows.mapTo(HashSet()) { it.key }
    previous.forEachIndexed { index, entry ->
        if (entry.key in current) return@forEachIndexed
        val before = previous.getOrNull(index - 1)
        result.add(result.indexOfFirst { it.key == before?.key } + 1, entry.copy(row = entry.row.leaving(), present = false))
    }
    return result
}

/** An AVD leaves as "Deleting…". Either kind has its controls off. */
private fun ListedRow.leaving(): ListedRow = when (this) {
    is ListedRow.Real -> copy(row = row.copy(deleting = true))
    is ListedRow.Pending -> copy(leaving = true)
}

/** Keeps the entries in plain fields, so composition writes no snapshot state; a finished exit bumps [version]. */
private class RowEntries(private var rows: List<ListedRow>) {
    private val version = mutableIntStateOf(0)
    private var entries = rows.map { RowEntry(it, present = true, arrived = false) }

    fun update(next: List<ListedRow>): List<RowEntry> {
        version.intValue
        if (next != rows) {
            entries = nextRowEntries(entries, next)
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
 * The rows: a new one grows in, and one whose emulator was deleted or canceled stays composed until it has shrunk away.
 * Each row carries the gap below it, so the gap goes along.
 */
@Composable
internal fun AnimatedEmulatorRows(rows: List<ListedRow>, motion: Boolean, content: @Composable (ListedRow) -> Unit) {
    val list = remember { RowEntries(rows) }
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
