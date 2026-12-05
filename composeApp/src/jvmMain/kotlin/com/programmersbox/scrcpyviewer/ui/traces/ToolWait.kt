package com.programmersbox.scrcpyviewer.ui.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The toast after Cancel. */
const val DownloadCanceledText = "Download canceled. Nothing was saved."

/**
 * One view's side of the app-wide trace processor download while its trace waits for the [tool]: whether the user
 * asked here, whether this view started it, a download call not yet returned, and a cancel the tool is still cleaning
 * up. Every trace host (the Traces panel, a trace window, the bug report) keeps one per view; Cancel's
 * [DownloadCanceledText] goes to that view's [notices] only.
 */
internal class ToolWait(private val tool: TraceTool, private val scope: CoroutineScope) {
    data class Flags(val asked: Boolean, val startedHere: Boolean, val pending: Boolean = false, val canceling: Boolean = false)

    private val _flags = MutableStateFlow(Flags(asked = tool.state.value.isRunning, startedHere = false))
    val flags: StateFlow<Flags> = _flags.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** One-off messages for this view's toast ("Download canceled…"). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    /** Read by the call's own cleanup on another thread. */
    @Volatile private var call: Job? = null

    init {
        // A cancel is done once the tool has left the download: a later one (another view's) is followed again.
        scope.launch {
            tool.state.collect { s ->
                // Read again inside: a download that started meanwhile keeps the cancel that stops it.
                if (!s.isRunning) _flags.update { if (it.canceling && !tool.state.value.isRunning) it.copy(canceling = false) else it }
            }
        }
    }

    /** Download and open, Try again, Update and open: downloads the pinned build, or joins the running download. */
    fun download() {
        val f = _flags.value
        val canceling = f.canceling && tool.state.value.isRunning
        // A cancel still cleaning up leaves the tool running, but that download is the one being stopped, not another view's.
        val joined = tool.state.value.isRunning && !canceling
        _flags.value = Flags(asked = true, startedHere = !joined, pending = true)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                tool.download()
            } finally {
                if (call === currentCoroutineContext()[Job]) _flags.update { it.copy(pending = false) }
            }
        }
        call = job
        job.start()
    }

    /** Cancel: stops the download (every view's), asks again, and tells this view nothing was saved. */
    fun cancel() {
        // Detach first: the canceled call's cleanup runs on another thread and would otherwise publish its own
        // "not pending" flags (still the download's card) ahead of the ask below.
        val canceled = call
        call = null
        canceled?.cancel()
        tool.cancel()
        _flags.value = Flags(asked = false, startedHere = false, canceling = tool.state.value.isRunning)
        _notices.tryEmit(DownloadCanceledText)
    }

    /** Back from a download error to the ask card. */
    fun back() {
        _flags.update { it.copy(asked = false, startedHere = false, pending = false) }
    }
}

internal val ToolState.isRunning get() = this is ToolState.Downloading || this is ToolState.Verifying

/** The card for a view's [flags] while its trace of [traceBytes] waits for the [tool] (in [state]). */
internal fun waitingCardView(flags: ToolWait.Flags, state: ToolState, scanned: Boolean, tool: TraceTool, traceBytes: Long): ToolCardView =
    waitingCardView(
        state, scanned, tool, flags.asked, flags.startedHere, flags.pending,
        canceling = flags.canceling && state.isRunning, traceBytes,
    )

/**
 * The card while a trace of [traceBytes] waits for the [tool] (in [state]; [scanned] once it has looked at the disk).
 * [asked]: the user asked for the download (or joined one), so a failure shows its error card; [startedHere]: this
 * view started it; [pending]: asked, the download call not yet returned; [canceling]: Cancel pressed, the tool still
 * leaving the download. Shared by the bug report's built-in trace and the trace viewer.
 */
internal fun waitingCardView(
    state: ToolState,
    scanned: Boolean,
    tool: TraceTool,
    asked: Boolean,
    startedHere: Boolean,
    pending: Boolean,
    canceling: Boolean,
    traceBytes: Long,
): ToolCardView {
    val build = tool.build
    return when {
        build == null || (state as? ToolState.Failed)?.reason == ToolFailure.Unsupported ->
            ToolCardView.DownloadFailed(ToolFailure.Unsupported, 0)
        !scanned -> ToolCardView.Checking
        // Cancel pressed: ask again, while the tool still finishes the download it is stopping.
        canceling -> ToolCardView.Ask(build.bytes, platformLabel(build.platform))
        state is ToolState.Downloading -> ToolCardView.Downloading(state.bytes, state.total, state.bytesPerSecond, joined = !startedHere)
        state == ToolState.Verifying -> ToolCardView.Verifying(build.version)
        // About to open: the collector starts the session in the same turn.
        state is ToolState.Ready -> ToolCardView.Reading(null, traceBytes)
        // Asked, the tool not yet downloading: the download, not the last error or the ask.
        pending -> ToolCardView.Downloading(0, build.bytes, 0, joined = false)
        state is ToolState.UpdateAvailable -> ToolCardView.Update(state.installed.version, build.version, build.bytes)
        state is ToolState.Failed && asked -> ToolCardView.DownloadFailed(state.reason, build.bytes)
        else -> ToolCardView.Ask(build.bytes, platformLabel(build.platform))
    }
}

/** How the card names this computer's platform. */
internal fun platformLabel(platform: ToolPlatform): String = when (platform) {
    ToolPlatform.MacArm64 -> "macOS arm64"
    ToolPlatform.MacAmd64 -> "macOS x86-64"
    ToolPlatform.WindowsAmd64 -> "Windows x86-64"
    ToolPlatform.LinuxAmd64 -> "Linux x86-64"
    ToolPlatform.LinuxArm64 -> "Linux arm64"
}
