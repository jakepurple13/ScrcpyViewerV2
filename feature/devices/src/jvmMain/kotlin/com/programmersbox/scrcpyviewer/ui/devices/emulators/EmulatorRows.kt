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
import kotlinx.coroutines.flow.first

/**
 * One row of the list. [present] is false while a deleted emulator's row plays its exit; [arrived] is true for a row
 * that came after the list first showed.
 */
internal data class RowEntry(val row: EmulatorRow, val present: Boolean, val arrived: Boolean) {
    val id: String get() = row.avd.id
}

/** The entries for [rows], with each row of [previous] that left still after the row it used to follow. */
internal fun nextRowEntries(previous: List<RowEntry>, rows: List<EmulatorRow>): List<RowEntry> {
    val old = previous.associateBy { it.id }
    val result = rows.mapTo(ArrayList()) { RowEntry(it, present = true, arrived = old[it.avd.id]?.arrived ?: true) }
    val current = rows.mapTo(HashSet()) { it.avd.id }
    previous.forEachIndexed { index, entry ->
        if (entry.id in current) return@forEachIndexed
        val before = previous.getOrNull(index - 1)
        // It leaves as "Deleting…", with its controls off.
        result.add(result.indexOfFirst { it.id == before?.id } + 1, entry.copy(row = entry.row.copy(deleting = true), present = false))
    }
    return result
}

/** Keeps the entries in plain fields, so composition writes no snapshot state; a finished exit bumps [version]. */
private class RowEntries(private var rows: List<EmulatorRow>) {
    private val version = mutableIntStateOf(0)
    private var entries = rows.map { RowEntry(it, present = true, arrived = false) }

    fun update(next: List<EmulatorRow>): List<RowEntry> {
        version.intValue
        if (next != rows) {
            entries = nextRowEntries(entries, next)
            rows = next
        }
        return entries
    }

    fun exited(id: String) {
        entries = entries.filterNot { it.id == id && !it.present }
        version.intValue++
    }
}

/**
 * The AVD rows: a new one grows in, and one whose emulator was deleted stays composed until it has shrunk away. Each
 * row carries the gap below it, so the gap goes along.
 */
@Composable
internal fun AnimatedEmulatorRows(rows: List<EmulatorRow>, motion: Boolean, content: @Composable (EmulatorRow) -> Unit) {
    val list = remember { RowEntries(rows) }
    Column(Modifier.fillMaxWidth()) {
        for (entry in list.update(rows)) key(entry.id) {
            val visible = remember { MutableTransitionState(!entry.arrived) }
            visible.targetState = entry.present
            AnimatedVisibility(visible, enter = growEnter(motion), exit = shrinkExit(motion)) {
                Box(Modifier.padding(bottom = 6.dp)) { content(entry.row) }
            }
            if (!entry.present) {
                LaunchedEffect(visible) {
                    snapshotFlow { visible.isIdle && !visible.currentState }.first { it }
                    list.exited(entry.id)
                }
            }
        }
    }
}
