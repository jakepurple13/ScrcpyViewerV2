package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer
import com.programmersbox.scrcpyviewer.bugreport.ServeResult
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimedOutNote
import com.programmersbox.scrcpyviewer.ui.common.openWebUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * "Open in Perfetto UI" for any trace file on disk: serves it once on 127.0.0.1:9001 and sends the browser to it
 * ([state] follows along). The same state machine as the report view model's, taking a path instead of extracting.
 * One launcher per window; one server at a time. [server] makes the one-shot server, [openBrowser] opens its URL
 * and returns false when no browser could be opened.
 */
class PerfettoLauncher(
    private val scope: CoroutineScope,
    private val server: () -> PerfettoUiServer = { PerfettoUiServer() },
    private val openBrowser: (String) -> Boolean = { openWebUrl(it) },
) {
    private val lock = Any()
    private var job: Job? = null
    private var closed = false
    private val _state = MutableStateFlow<PerfettoOpen>(PerfettoOpen.Idle())

    /** Where "Open in Perfetto UI" is. */
    val state: StateFlow<PerfettoOpen> = _state.asStateFlow()

    /** Opens [path] in Perfetto UI. A call while a server is starting or waiting is ignored: returns false. */
    fun open(path: Path): Boolean {
        synchronized(lock) {
            if (closed || job?.isActive == true) return false
            _state.value = PerfettoOpen.Starting
            job = scope.launch { _state.value = serve(path) }
            return true
        }
    }

    /** Stops a waiting server and frees the port. */
    fun close() {
        val running = synchronized(lock) {
            closed = true
            job
        }
        running?.cancel()
    }

    private suspend fun serve(path: Path): PerfettoOpen {
        val result = try {
            server().serveOnce(path) { url ->
                // The server keeps waiting either way: a URL opened by hand still gets the trace.
                _state.value = if (openBrowser(url)) PerfettoOpen.Waiting(url) else PerfettoOpen.NoBrowser(url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServeResult.Failed(e.message ?: "Serving the trace failed")
        }
        return when (result) {
            ServeResult.Served -> PerfettoOpen.Opened
            ServeResult.TimedOut -> PerfettoOpen.Idle(TimedOutNote)
            ServeResult.PortBusy -> PerfettoOpen.PortBusy(path)
            is ServeResult.Failed -> PerfettoOpen.Failed(result.message)
        }
    }
}
