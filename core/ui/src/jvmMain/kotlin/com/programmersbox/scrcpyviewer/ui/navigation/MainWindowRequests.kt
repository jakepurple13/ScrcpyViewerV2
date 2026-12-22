package com.programmersbox.scrcpyviewer.ui.navigation

import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Bring the main window to the front, on [route] when it is not null (null keeps the current screen). [agentSerial]:
 * the Agents screen selects that phone.
 */
data class MainWindowRequest(val route: TopLevelRoute? = null, val agentSerial: String? = null)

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

    private val _settingsCategory = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** A Settings category asked for by name (`SettingsCategoryId`), until the Settings screen takes it. */
    val settingsCategory: kotlinx.coroutines.flow.StateFlow<String?> = _settingsCategory

    /** The main window on Settings, at the category named [category] (a mirror window's "Turn on" link). */
    fun showSettings(category: String) {
        _settingsCategory.value = category
        _requests.tryEmit(MainWindowRequest(TopLevelRoute.Settings))
    }

    /** The Settings screen took the asked-for category. */
    fun settingsCategoryTaken() {
        _settingsCategory.value = null
    }

    /** The main window on Agents with [serial]'s phone selected (a background session's notice was clicked). */
    fun showAgents(serial: String) {
        _requests.tryEmit(MainWindowRequest(TopLevelRoute.Agents, agentSerial = serial))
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

    private val _openRepro = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** The title bar's Open repro…: App shows the picker for a `.vwrrepro`. */
    val openRepro: SharedFlow<Unit> = _openRepro.asSharedFlow()

    fun openReproFile() {
        _openRepro.tryEmit(Unit)
    }

    private val _recordTraceDialogs = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Serials the title bar's "Record trace on" asked to record: App opens its record dialog for that phone. */
    val recordTraceDialogs: SharedFlow<String> = _recordTraceDialogs.asSharedFlow()

    /** Opens the main window's record dialog for [serial] (the ⋮ menu). */
    fun showRecordTraceDialog(serial: String) {
        _recordTraceDialogs.tryEmit(serial)
    }

    private val _recordAgain = MutableSharedFlow<TraceSource>(extraBufferCapacity = 8)

    /** A trace window's "Record again with …": App opens its record dialog with that source ticked. */
    val recordAgainRequests: SharedFlow<TraceSource> = _recordAgain.asSharedFlow()

    /** Brings the main window forward and opens its record dialog with the last choices plus [source]. */
    fun recordAgain(source: TraceSource) {
        show()
        _recordAgain.tryEmit(source)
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

    /** The serial whose running or failed view [window]'s record dialog shows, or null. */
    fun shownIn(window: Any): String? = recordViews[window]

    // Serial to the window (any key) its latest recording was started from, while that window is open.
    private val recordOrigins = ConcurrentHashMap<String, Any>()

    /**
     * A record dialog started a recording on [serial]: in [window] (a mirror window), or in the main window (null). Its
     * end is reported in that window while it is open, else in the main window.
     */
    fun recordStartedIn(window: Any?, serial: String) {
        if (window == null) recordOrigins.remove(serial) else recordOrigins[serial] = window
    }

    /** The open window other than the main one that [serial]'s recording was started from, or null. */
    fun recordOrigin(serial: String): Any? = recordOrigins[serial]

    /** [window] closed: its dialog shows nothing, and the recordings started there report in the main window. */
    fun windowClosed(window: Any) {
        recordViews.remove(window)
        recordOrigins.values.removeIf { it === window }
    }

    /** Another window reports [serial]'s recording end: its dialog shows it, or it was started there and is open. */
    fun recordingReportedElsewhere(serial: String): Boolean = recordingShownElsewhere(serial) || recordOrigins.containsKey(serial)

    /** [window] reports the end of [serial]'s recording in its own snackbar: started there, and its dialog doesn't show it. */
    fun reportsIn(window: Any, serial: String): Boolean = recordOrigins[serial] === window && recordViews[window] != serial

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Messages for the main window's snackbar from outside App (the title bar menu). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun notify(message: String) {
        _notices.tryEmit(message)
    }
}
