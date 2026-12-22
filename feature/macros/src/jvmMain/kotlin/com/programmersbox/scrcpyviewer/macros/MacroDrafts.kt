package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/** Where [MacroDrafts.offer] put the steps. */
enum class MacroDraftPlace { MirrorWindow, Library }

/**
 * Steps from elsewhere (a repro's Open as macro) become a macro: in the open mirror window of their phone, as a draft
 * in its Macros tab's Review, or else saved straight to the library (written off the caller's thread).
 */
class MacroDrafts(
    private val store: ActionStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob()),
    // One thread, first in first out: the store writes its file on every change, so saves go off the caller's thread
    // but keep their order (two offers of the same name still get "Repro" and "Repro (2)").
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val windows = mutableMapOf<String, (String, List<MacroStep>) -> Unit>()

    /** A mirror window of [serial] takes drafts through [onDraft] until the result is closed. */
    fun join(serial: String, onDraft: (String, List<MacroStep>) -> Unit): AutoCloseable {
        synchronized(windows) { windows[serial] = onDraft }
        return AutoCloseable { synchronized(windows) { if (windows[serial] === onDraft) windows.remove(serial) } }
    }

    fun offer(serial: String?, name: String, steps: List<MacroStep>): MacroDraftPlace {
        val window = serial?.let { synchronized(windows) { windows[it] } }
        if (window != null) {
            window(name, steps)
            return MacroDraftPlace.MirrorWindow
        }
        val id = UUID.randomUUID().toString()
        scope.launch(io) { store.upsert(StepsAction(id, store.uniqueName(name), steps = steps)) }
        return MacroDraftPlace.Library
    }
}
