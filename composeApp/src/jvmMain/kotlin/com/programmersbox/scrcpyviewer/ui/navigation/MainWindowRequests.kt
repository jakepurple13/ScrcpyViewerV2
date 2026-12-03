package com.programmersbox.scrcpyviewer.ui.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Bring the main window to the front, on [route] when it is not null (null keeps the current screen). */
data class MainWindowRequest(val route: TopLevelRoute? = null)

/**
 * Asks for the main window from outside it (the tray menu). Main.kt brings the window forward; App selects the route.
 * Safe from any thread.
 */
class MainWindowRequests {
    private val _requests = MutableSharedFlow<MainWindowRequest>(extraBufferCapacity = 8)
    val requests: SharedFlow<MainWindowRequest> = _requests.asSharedFlow()

    fun show(route: TopLevelRoute? = null) {
        _requests.tryEmit(MainWindowRequest(route))
    }

    private val _bugReportDialogs = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Serials of bug reports just started from the main window: App shows their take-report dialog. */
    val bugReportDialogs: SharedFlow<String> = _bugReportDialogs.asSharedFlow()

    /** Shows the take-report dialog for the job on [serial], started from the main window (device detail, ⋮ menu). */
    fun showBugReportDialog(serial: String) {
        _bugReportDialogs.tryEmit(serial)
    }

    private val _openBugReport = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** The title bar's Open bug report… or ⌘⇧O in the main window: App shows the picker, as its Open file… does. */
    val openBugReport: SharedFlow<Unit> = _openBugReport.asSharedFlow()

    fun openBugReportFile() {
        _openBugReport.tryEmit(Unit)
    }

    private val _recordTraceDialogs = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Serials the title bar's "Record trace on" asked to record: App opens its record dialog for that phone. */
    val recordTraceDialogs: SharedFlow<String> = _recordTraceDialogs.asSharedFlow()

    /** Opens the main window's record dialog for [serial] (the ⋮ menu). */
    fun showRecordTraceDialog(serial: String) {
        _recordTraceDialogs.tryEmit(serial)
    }

    private val _landedTraces = MutableSharedFlow<Path>(extraBufferCapacity = 8)

    /** Traces recorded from another window's dialog (a mirror window): App lists, selects and opens them in Traces. */
    val landedTraces: SharedFlow<Path> = _landedTraces.asSharedFlow()

    /** A record dialog outside the main window saved [file]: Traces shows it, and the main window comes forward. */
    fun landRecordedTrace(file: Path) {
        _landedTraces.tryEmit(file)
        show(TopLevelRoute.Traces)
    }

    // Window (any key) to the serial whose running or failed record view its dialog shows.
    private val recordViews = ConcurrentHashMap<Any, String>()

    /**
     * A record dialog in another window ([window], a mirror window) shows the running or failed view of [serial], or
     * none (null). The main window leaves the failures shown there to that dialog.
     */
    fun showingRecording(window: Any, serial: String?) {
        if (serial == null) recordViews.remove(window) else recordViews[window] = serial
    }

    /** A dialog in another window shows [serial]'s recording. */
    fun recordingShownElsewhere(serial: String): Boolean = serial in recordViews.values

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Messages for the main window's snackbar from outside App (the title bar menu). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun notify(message: String) {
        _notices.tryEmit(message)
    }
}
