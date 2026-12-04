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
 * ([state] follows along). One launcher per window, the bug report's included (its traces are copied out first);
 * one server at a time. [server] makes the one-shot server, [openBrowser] opens its URL and returns false when no
 * browser could be opened.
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
    fun open(path: Path): Boolean = open(path.fileName?.toString() ?: path.toString()) { path }

    /**
     * Opens the trace [resolve] gives (a trace copied out of a report, say) in Perfetto UI. [state] is Starting while it
     * resolves; a failure there ends in Failed("Couldn't copy [name] out of the report: …"). A call while a server is
     * starting or waiting (or the trace still resolving) is ignored: returns false.
     */
    fun open(name: String, resolve: suspend () -> Path): Boolean {
        synchronized(lock) {
            if (closed || job?.isActive == true) return false
            _state.value = PerfettoOpen.Starting
            job = scope.launch { _state.value = resolveAndServe(name, resolve) }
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

    private suspend fun resolveAndServe(name: String, resolve: suspend () -> Path): PerfettoOpen {
        val path = try {
            resolve()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PerfettoOpen.Failed("Couldn't copy $name out of the report: ${e.message ?: e.javaClass.simpleName}")
        }
        return serve(path)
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
