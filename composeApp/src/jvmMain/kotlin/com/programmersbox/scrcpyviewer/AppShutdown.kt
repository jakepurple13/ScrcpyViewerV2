package com.programmersbox.scrcpyviewer

import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.media.FfmpegRuns
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.programmersbox.scrcpyviewer.ui.window.ObjC
import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.lang.management.ManagementFactory

/**
 * The one way the app quits: the main window's close button and the macOS Quit command (Cmd+Q, Dock, menu) both
 * call [request]. [run] then stops the AI agent server ([stopAgentServer], bounded by [agentTimeoutMs]), stops every network capture ([captures], bounded by [captureTimeoutMs]), closes every
 * mirror session, which waits for their recorders to write the trailer
 * (bounded by [timeoutMs]), waits for running FFmpeg exports to stop and delete their temp files (bounded by
 * [ffmpegTimeoutMs], then forced: [FfmpegRuns.forceCleanup]), closes remote access ([stopRemote], bounded by
 * [remoteTimeoutMs]), stops running bug reports ([stopBugReports]), plays
 * the main window's quit animation ([animateOut],
 * bounded by [animateTimeoutMs]), tracks `app_closed` and sends queued [telemetry] (bounded by [telemetryTimeoutMs]),
 * then runs [install] on [installDispatcher] and only then calls [exit]. While it waits, [state] says whether a
 * recording is being finished, so the UI can say so instead of freezing silently.
 *
 * [install] starts a downloaded update's installer, which blocks on `adb kill-server` and ends the process with
 * `System.exit`. [run] is called on the UI thread (the Tao main thread), so [install] must not run there: blocking the
 * event loop, or exiting from inside one of its callbacks, can hang shutdown hooks that need that thread.
 */
class AppShutdown(
    private val controller: MirrorController,
    private val exit: () -> Unit,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val quitHook: QuitHook = MacQuitHook,
    private val install: () -> Unit = {},
    private val installDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** The main window's quit animation; runs on the calling (UI) thread after the sessions close, before [install]. */
    private val animateOut: suspend () -> Unit = {},
    /** [animateOut] is cut off after this long, and a failing one is skipped: the exit never waits on it. */
    private val animateTimeoutMs: Long = DEFAULT_ANIMATE_TIMEOUT_MS,
    /** The FFmpeg runs (GIF exports, frame reads) that must be gone, with their temp files, before the app exits. */
    private val ffmpegRuns: FfmpegRuns = FfmpegRuns.shared,
    /** How long [run] waits for [ffmpegRuns] to clean up by themselves before killing them and deleting their files. */
    private val ffmpegTimeoutMs: Long = DEFAULT_FFMPEG_TIMEOUT_MS,
    /** Queued analytics and crash reports, sent once more before the app exits. */
    private val telemetry: Telemetry = Telemetry.Noop,
    /** The quit flush is cut off after this long: the exit never waits on the network. */
    private val telemetryTimeoutMs: Long = DEFAULT_TELEMETRY_TIMEOUT_MS,
    /** When this run of the app started, for `app_closed`'s session length; read with [clock]. */
    private val startedAtMs: Long = ManagementFactory.getRuntimeMXBean().startTime,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Stops running bug reports and trace recordings: kills their pulls and deletes their partial files
     * ([BugReportJobs.shutdown], `TraceRecordJobs.shutdown`). Blocks,
     * bounded by itself; runs on [installDispatcher] after the FFmpeg cleanup.
     */
    private val stopBugReports: () -> Unit = {},
    /** Network captures to stop before the windows close, so the phones' VPNs and root CAs go away with the app. */
    private val captures: CaptureRegistry? = null,
    /** The capture stops are cut off after this long; the companion's own watchdog is the backstop. */
    private val captureTimeoutMs: Long = DEFAULT_CAPTURE_TIMEOUT_MS,
    /** Stops the local MCP server for AI agents: ends their sessions and pending calls and frees its port. */
    private val stopAgentServer: suspend () -> Unit = {},
    /** [stopAgentServer] is cut off after this long; the process exit closes the socket anyway. */
    private val agentTimeoutMs: Long = DEFAULT_AGENT_TIMEOUT_MS,
    /**
     * Closes the remote-access bridge and drops its `127.0.0.1:<port>` serials from adb
     * ([com.programmersbox.scrcpyviewer.remote.closeRemoteAccess]). Runs on [installDispatcher] after the sessions close;
     * null skips the step.
     */
    private val stopRemote: (suspend () -> Unit)? = null,
    /** [stopRemote] is given up on after this long, even if it blocks; the process exit ends it anyway. */
    private val remoteTimeoutMs: Long = DEFAULT_REMOTE_TIMEOUT_MS,
) {
    sealed interface State {
        data object Running : State
        data class ShuttingDown(val finishingRecording: Boolean) : State
    }

    private val _state = MutableStateFlow<State>(State.Running)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The mirror windows open when [request] was first called, for `app_closed`; [run] closes them. */
    @Volatile
    private var mirrorWindowsOpen = 0

    /** Starts shutting down; later calls are ignored. Safe from any thread. */
    fun request() {
        val open = controller.open.value.values
        val recording = open.any { it.hasUnfinishedRecording }
        // Set before the state changes, so run() (started by that change) reads it.
        if (_state.value == State.Running) mirrorWindowsOpen = open.size
        _state.compareAndSet(State.Running, State.ShuttingDown(recording))
    }

    /** Once [request] was called: closes the sessions (at most [timeoutMs]), installs a pending update and exits. */
    suspend fun run() {
        state.value as? State.ShuttingDown ?: return
        // First, so no agent starts or reads a capture that is going away.
        try {
            if (withTimeoutOrNull(agentTimeoutMs) { stopAgentServer() } == null) {
                log.log(System.Logger.Level.WARNING, "Agent server still stopping after $agentTimeoutMs ms, exiting anyway")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log.log(System.Logger.Level.WARNING, "Stopping the agent server failed", t)
        }
        // Before the windows close, so each capture ends as app_quit rather than window_closed.
        captures?.stopAll(captureTimeoutMs)
        if (withTimeoutOrNull(timeoutMs) { controller.closeAll() } == null) {
            log.log(System.Logger.Level.WARNING, "Sessions still closing after $timeoutMs ms, exiting anyway")
        }
        // Closing the sessions closes their Export GIF windows, which cancels their exports: let them clean up.
        if (withTimeoutOrNull(ffmpegTimeoutMs) { ffmpegRuns.awaitIdle() } == null) {
            log.log(System.Logger.Level.WARNING, "FFmpeg still running after $ffmpegTimeoutMs ms, killing it")
            withContext(installDispatcher) { ffmpegRuns.forceCleanup() }
        }
        // After the sessions, which reach remote devices through the bridge. It may block (an endpoint close, adb), so
        // it runs apart and is left behind after remoteTimeoutMs.
        if (stopRemote != null) {
            val remote = CoroutineScope(installDispatcher).async { stopRemote.invoke() }
            try {
                if (withTimeoutOrNull(remoteTimeoutMs) { remote.await() } == null) {
                    remote.cancel()
                    log.log(System.Logger.Level.WARNING, "Remote access still closing after $remoteTimeoutMs ms, exiting anyway")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                log.log(System.Logger.Level.WARNING, "Closing remote access failed", t)
            }
        }
        // The app exits through System.exit, so a running bug report's own cleanup never runs: stop it here. It blocks
        // (about 2 s at most), so off the UI thread.
        withContext(installDispatcher) {
            runCatching(stopBugReports).onFailure { log.log(System.Logger.Level.WARNING, "Stopping bug reports failed", it) }
        }
        // Before the quit hook lets go, so a second Cmd+Q during the animation is still caught (and ignored).
        try {
            if (withTimeoutOrNull(animateTimeoutMs) { animateOut() } == null) {
                log.log(System.Logger.Level.WARNING, "Quit animation still running after $animateTimeoutMs ms, exiting anyway")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log.log(System.Logger.Level.WARNING, "Quit animation failed, exiting anyway", t)
        }
        quitHook.release()
        // Before the flush, which waits for it to be queued and sends it with the rest.
        val minutes = (clock() - startedAtMs) / 60_000
        telemetry.track(TelemetryEvent.AppClosed(sessionMinutes = minutes, mirrorWindowsOpen = mirrorWindowsOpen))
        // Telemetry.flush never throws; whatever is not sent in time stays queued for the next launch.
        if (withTimeoutOrNull(telemetryTimeoutMs) { telemetry.flush() } == null) {
            log.log(System.Logger.Level.WARNING, "Telemetry still sending after $telemetryTimeoutMs ms, exiting anyway")
        }
        // Ends the process when an update is pending; otherwise returns and the app exits normally.
        withContext(installDispatcher) { install() }
        exit()
    }

    /**
     * Routes the macOS Quit command to [onQuit] instead of the default, which ends the process at once and skips the
     * session teardown. No-op where the platform has no quit handler.
     */
    fun installQuitHandler(onQuit: () -> Unit) = quitHook.install(onQuit)

    companion object {
        /** Generous: each session's teardown may wait up to 10 s for its recorder. */
        const val DEFAULT_TIMEOUT_MS = 15_000L

        /** The longest quit animation is 420 ms; this is only a backstop. */
        const val DEFAULT_ANIMATE_TIMEOUT_MS = 1_000L

        /** Stopping capture sends Stop and removes the tunnels and root CA: quick unless a phone stopped answering. */
        const val DEFAULT_CAPTURE_TIMEOUT_MS = 3_000L

        /** Closing the bridge's endpoint and one `adb disconnect` per linked device: normally well under a second. */
        const val DEFAULT_REMOTE_TIMEOUT_MS = 3_000L

        /** Closing agent sessions and the server's engine: normally milliseconds. */
        const val DEFAULT_AGENT_TIMEOUT_MS = 3_000L

        /** An export's cancel kills FFmpeg and deletes two files: normally well under this. */
        const val DEFAULT_FFMPEG_TIMEOUT_MS = 2_000L

        /** The quit flush is one batch POST with a 10 s client timeout; this caps it. */
        const val DEFAULT_TELEMETRY_TIMEOUT_MS = 2_000L
        private val log = System.getLogger("scrcpyviewer.AppShutdown")
    }
}

/**
 * Platform seam for the OS Quit command. [install] routes it to [onQuit]; [onQuit] may be called from any thread.
 * [release] lets the next Quit through: called once the app has shut down, right before it exits.
 */
fun interface QuitHook {
    fun install(onQuit: () -> Unit)

    fun release() {}
}

/**
 * The macOS Quit command (Cmd+Q, the app menu, the Dock, logout) on the Tao backend. Tao's app menu sends `terminate:`
 * and its application delegate has no `applicationShouldTerminate:`, so AppKit would end the process at once. This adds
 * that method to the delegate's class: it answers NSTerminateCancel and calls [install]'s `onQuit` until [release].
 * No-op off macOS (Windows and Linux have no app-wide Quit; their windows' close buttons go through `onCloseRequest`).
 */
object MacQuitHook : QuitHook {
    private const val NS_TERMINATE_CANCEL = 0L
    private const val NS_TERMINATE_NOW = 1L

    @Volatile
    private var onQuit: (() -> Unit)? = null

    @Volatile
    private var released = false

    fun interface ShouldTerminate : Callback {
        fun invoke(self: Pointer?, selector: Pointer?, sender: Pointer?): Long
    }

    // Held for the life of the process: AppKit keeps calling it.
    private val shouldTerminate = ShouldTerminate { _, _, _ ->
        val quit = onQuit
        if (released || quit == null) {
            NS_TERMINATE_NOW
        } else {
            runCatching(quit).onFailure { log.log(System.Logger.Level.WARNING, "Quit handler failed", it) }
            NS_TERMINATE_CANCEL
        }
    }

    override fun install(onQuit: () -> Unit) {
        this.onQuit = onQuit
        released = false
        if (!Os.isMac) return
        ObjC.onMain {
            val app = ObjC.msgPtr(ObjC.cls("NSApplication"), "sharedApplication") ?: return@onMain
            val delegate = ObjC.msgPtr(app, "delegate")
            if (delegate == null) {
                log.log(System.Logger.Level.WARNING, "No NSApplication delegate: Quit is not routed to the shutdown")
                return@onMain
            }
            val objc = NativeLibrary.getInstance("objc")
            val cls = objc.getFunction("object_getClass").invokePointer(arrayOf(delegate))
            val selector = ObjC.sel("applicationShouldTerminate:")
            // NSUInteger (id self, SEL _cmd, NSApplication *sender)
            val added = objc.getFunction("class_addMethod").invokeInt(arrayOf(cls, selector, shouldTerminate, "Q@:@")) and 0xFF != 0
            if (!added) {
                // The delegate answers it already: replace its implementation.
                val method = objc.getFunction("class_getInstanceMethod").invokePointer(arrayOf(cls, selector))
                objc.getFunction("method_setImplementation").invokePointer(arrayOf(method, shouldTerminate))
            }
        }
    }

    override fun release() {
        released = true
    }

    private val log = System.getLogger("scrcpyviewer.MacQuitHook")
}
