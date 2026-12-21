package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

/** One [ReproKeeper] per mirror window, by serial: what a save reads. */
class ReproKeepers(private val settings: StateFlow<ReproSettings>, private val scope: CoroutineScope) {
    private val keepers = ConcurrentHashMap<String, ReproKeeper>()

    /** A new keeper for a window of [serial]; it replaces an older window's. */
    fun open(serial: String): ReproKeeper = ReproKeeper(serial, settings, scope).also { keepers[serial] = it }

    /** Disposes [keeper] and forgets it, unless a newer window of [serial] has its own. */
    fun close(serial: String, keeper: ReproKeeper) {
        keeper.dispose()
        keepers.remove(serial, keeper)
    }

    fun keeper(serial: String): ReproKeeper? = keepers[serial]

    fun totalBytes(): Long = keepers.values.sumOf { it.bytes }
}
