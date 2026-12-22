package com.programmersbox.scrcpyviewer.repro.library

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * The Repros screen's state: the picked file, the search, and deletes waiting on their Undo. A delete hides its row at
 * once; Undo brings it back; the snackbar ending (or the screen going away) sends the file to [trash] on [scope].
 */
@Stable
class ReprosState(private val scope: CoroutineScope, private val trash: suspend (Path) -> Boolean) {
    var selected by mutableStateOf<Path?>(null)
        internal set
    var query by mutableStateOf("")

    /** Rows hidden by a delete that hasn't been committed or undone. */
    var hidden by mutableStateOf<Set<Path>>(emptySet())
        private set

    private var pending: Job? = null

    fun select(file: Path?) {
        selected = file
    }

    /** Hides [file] and offers Undo in [snackbar], from [ui] (the screen's scope, so it runs with the screen). */
    fun delete(file: Path, snackbar: SnackbarHostState?, ui: CoroutineScope) {
        hidden = hidden + setOf(file)
        if (selected == file) selected = null
        if (snackbar == null) return commit(file, null)
        // A delete still waiting on its Undo ends now (and is committed); any other snackbar is left alone.
        pending?.cancel()
        pending = ui.launch {
            var result: SnackbarResult? = null
            try {
                result = snackbar.showSnackbar("Moved ${file.fileName} to the Trash", actionLabel = "Undo", duration = SnackbarDuration.Long)
            } finally {
                if (result == SnackbarResult.ActionPerformed) hidden = hidden - setOf(file) else commit(file, snackbar)
            }
        }
    }

    // Atomic and not cancellable: the main window closing cancels [scope] and the screen's scope together, and a delete
    // the user chose must still reach the Trash.
    private fun commit(file: Path, snackbar: SnackbarHostState?) {
        scope.launch(start = CoroutineStart.ATOMIC) {
            val gone = withContext(NonCancellable) { runCatching { trash(file) }.getOrDefault(false) }
            hidden = hidden - setOf(file)
            if (!gone) snackbar?.takeIf { scope.isActive }?.showSnackbar("Couldn't move ${file.fileName} to the Trash")
        }
    }
}
