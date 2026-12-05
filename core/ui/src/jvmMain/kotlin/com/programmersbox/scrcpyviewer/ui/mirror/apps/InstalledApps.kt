package com.programmersbox.scrcpyviewer.ui.mirror.apps

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * Every package installed on one device, for the app pickers of one mirror window (the Network and Data tabs share
 * it). [load] reads them again off the UI thread, one read at a time; the list read last shows meanwhile. A failed
 * read logs and keeps the last list. Snapshot state is written only on [parentScope].
 */
@Stable
class InstalledApps(
    private val fetch: suspend () -> List<InstalledPackage>,
    parentScope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val listeners = CopyOnWriteArrayList<(List<InstalledPackage>) -> Unit>()

    /** Null until the first read finishes. */
    var list by mutableStateOf<List<InstalledPackage>?>(null)
        private set

    /** True while [load] reads the device's packages. */
    var loading by mutableStateOf(false)
        private set

    /** Runs [listener] after every successful read, on the scope's thread. */
    fun onLoaded(listener: (List<InstalledPackage>) -> Unit) {
        listeners += listener
    }

    /** Reads the packages again; does nothing while a read runs. */
    fun load() {
        if (loading) return
        loading = true
        scope.launch {
            try {
                val read = withContext(io) { fetch() }
                list = read
                listeners.forEach { it(read) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Any failure, a parser's included: the window's scope has no handler, so nothing may escape.
                log.log(System.Logger.Level.WARNING, "Could not list the installed packages", e)
            } finally {
                loading = false
            }
        }
    }

    private companion object {
        val log: System.Logger = System.getLogger("scrcpyviewer.InstalledApps")
    }
}
