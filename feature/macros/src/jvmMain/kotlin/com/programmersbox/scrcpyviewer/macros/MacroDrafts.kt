package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import java.util.UUID

/** Where [MacroDrafts.offer] put the steps. */
enum class MacroDraftPlace { MirrorWindow, Library }

/**
 * Steps from elsewhere (a repro's Open as macro) become a macro: in the open mirror window of their phone, as a draft
 * in its Macros tab's Review, or else saved straight to the library.
 */
class MacroDrafts(private val store: ActionStore) {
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
        store.upsert(StepsAction(UUID.randomUUID().toString(), store.uniqueName(name), steps = steps))
        return MacroDraftPlace.Library
    }
}
