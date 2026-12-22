package com.programmersbox.scrcpyviewer.repro

import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

/** One [ReproKeeper] per mirror window, by serial: what a save reads. */
class ReproKeepers(private val settings: StateFlow<ReproSettings>, private val scope: CoroutineScope) {
    private val keepers = ConcurrentHashMap<String, ReproKeeper>()

    /**
     * A new keeper for a window of [serial]; it replaces an older window's. [model] names the phone in the file (read at save: the name may come after the window opens), and
     * [frame] gives the window's latest frame, for a save without the sheet (auto-save, agents).
     */
    fun open(serial: String, model: () -> String = { serial }, frame: () -> ImageBitmap? = { null }): ReproKeeper =
        ReproKeeper(serial, settings, scope, model = model, frame = frame).also { keepers[serial] = it }

    /** Disposes [keeper] and forgets it, unless a newer window of [serial] has its own. */
    fun close(serial: String, keeper: ReproKeeper) {
        keeper.dispose()
        keepers.remove(serial, keeper)
    }

    fun keeper(serial: String): ReproKeeper? = keepers[serial]

    fun totalBytes(): Long = keepers.values.sumOf { it.bytes }
}
