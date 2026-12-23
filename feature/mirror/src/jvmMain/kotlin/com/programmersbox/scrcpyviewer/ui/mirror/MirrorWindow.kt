package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yPins
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectOverlay
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.PerfHud
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.pickInput
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.window.MirrorWindowMinSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.programmersbox.scrcpyviewer.ui.mirror.agent.rememberAgentStrip
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeWindow
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.MirrorWindows
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.WindowArranger
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.rememberArrangeStrip
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.WindowEntry
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import androidx.compose.material.icons.filled.Android
import com.programmersbox.scrcpyviewer.ui.mirror.files.FilesTab
import com.programmersbox.scrcpyviewer.ui.mirror.files.rememberFilesBrowser
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseWindow
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatWindow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import com.programmersbox.scrcpyviewer.files.DragCache
import kotlin.concurrent.thread
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.AppIcon
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.media.GifExporter
import com.programmersbox.scrcpyviewer.media.Recorder
import com.programmersbox.scrcpyviewer.media.RecordingFrames
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.options.CommandLine
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.DeviceMessage
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.rememberPickerGuard
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_ACCELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_DECELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.mapState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.programmersbox.scrcpyviewer.actions.ActionInbox
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.raiseWindow
import com.programmersbox.scrcpyviewer.ui.window.animateMacFrame
import com.programmersbox.scrcpyviewer.ui.common.PcClipboard
import org.koin.compose.koinInject
import com.programmersbox.scrcpyviewer.repro.asReproSource
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.traces.record.RecordDialogHost
import com.programmersbox.scrcpyviewer.ui.traces.record.RecordTraceDialogHost
import com.programmersbox.scrcpyviewer.ui.traces.record.showRecordEndsInWindow
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.ui.bugreport.isOpenReportKey
import androidx.compose.ui.input.key.key
import com.programmersbox.scrcpyviewer.ui.bugreport.rememberOpenReportPicker
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowRole
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowedTouchRings
import com.programmersbox.scrcpyviewer.ui.mirror.follow.InputFollowing
import com.programmersbox.scrcpyviewer.ui.mirror.follow.followGlow
import com.programmersbox.scrcpyviewer.ui.mirror.follow.followRunners
import com.programmersbox.scrcpyviewer.ui.mirror.follow.rememberFollowStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.rememberWindowFollow
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import dev.nucleusframework.application.LocalNucleusApplicationScope
import java.nio.file.Paths
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.programmersbox.scrcpyviewer.ui.common.ImageClipboard
import com.programmersbox.scrcpyviewer.ui.common.openExternally
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.state.AfterScreenshot
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.MarkupEditorWindow
import com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.MarkupEditorWindowState
import com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.copyMarked
import com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.saveMarkedShot
import com.programmersbox.scrcpyviewer.ui.mirror.files.ComposeDragOutStarter
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotFlash
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotFlashState
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotThumbnail
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotThumbnailState
import com.programmersbox.scrcpyviewer.ui.mirror.shots.finishRecording
import com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.GifExportWindows
import com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.GifExportWindowsState
import com.programmersbox.scrcpyviewer.ui.mirror.shots.finishScreenshot

/**
 * One device's mirror window: [session] keeps running on the app scope; closing the window calls
 * [MirrorController.close]. Keys typed while the window is focused go to the device; Cmd+V (Ctrl+V off macOS)
 * pastes the computer clipboard through `SetClipboard(paste=true)` (or as text with `legacy-paste`). Keys typed with
 * focus in the quick actions sheet stay in the sheet ([keyTarget]); a click outside the sheet gives them back.
 *
 * `keyboard=uhid` and `mouse=uhid` create the HID devices on the session ([HidKeyboard], [HidMouse]) and send HID
 * reports instead of key/text/touch injections. The UHID mouse is relative, so the window captures the pointer
 * (see [MouseCapture]): the cursor is hidden and moved back to the video's centre ([NativeCursorControl]), and motion
 * is sent as deltas. Where the cursor cannot be moved (Wayland) there is no capture: a snackbar says so, and the
 * deltas still flow while the pointer is over the video.
 *
 * The top strip ([TopStrip]) is the window's title bar ([AppWindow]): window controls at its edge, empty
 * space drags the window.
 */
@Composable
fun MirrorWindow(
    serial: String,
    session: ScrcpySession,
    controller: MirrorController,
    theme: AppTheme,
    /** `Settings.captureDir`: where screenshots and recordings started from the toolbar go. */
    captureDir: String,
    /** `Settings.afterScreenshot`: a toolbar screenshot shows the thumbnail, or copies the image. */
    afterScreenshot: AfterScreenshot = AfterScreenshot.Thumbnail,
    /** `Settings.animateMirrorWindows`, read when the window opens: grow from the Mirror button, wake the screen. */
    animate: Boolean = false,
    /** Runs `adb install` / `adb push` for dropped files and the Install APK… / Push file… buttons; null disables them. */
    adb: AdbClient? = null,
    /** Null: the OS pickers, with failures shown in this window's snackbar. */
    fileDialogs: TransferFileDialogs? = null,
    /** "+ New action", "Edit…" and "Manage actions…" ask the main window to open the Actions screen through this. */
    actionsNavigation: ActionsNavigation = koinInject(),
    screenGeometry: ScreenGeometry = koinInject(),
    pcClipboard: PcClipboard = koinInject(),
    /** Messages about action files AI tools dropped in the inbox show in every mirror window. */
    inbox: ActionInbox = koinInject(),
    /** The app-wide "Send input to…" link between mirror windows. */
    following: InputFollowing = koinInject(),
    /** The open mirror windows the arranger moves; this window joins once it has its first frame and size. */
    mirrorWindows: MirrorWindows = koinInject(),
    /** Arrange mirror windows: the title bar's Arrange button applies layouts through it. */
    arranger: WindowArranger = koinInject(),
    telemetry: Telemetry = koinInject(),
    /** Keeps this window's last minute for a repro; null where repro isn't set up (some tests). */
    reproKeepers: com.programmersbox.scrcpyviewer.repro.ReproKeepers? = org.koin.compose.getKoin().getOrNull(),
    /** The Actions tab's Bug report tile takes reports through it. */
    bugReportJobs: BugReportJobs = koinInject(),
    /** ⌘⇧O opens a picked report through it. */
    bugReportWindows: BugReportWindows = koinInject(),
    /** The Actions tab's Record trace tile, its dialog and the status line's "Recording trace" label follow it. */
    traceRecordJobs: TraceRecordJobs = koinInject(),
    /** The record dialog starts from the choices saved there. */
    appSettings: AppSettings = koinInject(),
    /** A trace this window's dialog saved is shown in the main window's Traces through it. */
    mainWindowRequests: MainWindowRequests = koinInject(),
) {
    val values = session.values
    val e = values.entries
    val devices by controller.devices.collectAsState()
    // Keep showing the last known device details after it is unplugged.
    var lastDevice by remember { mutableStateOf<Device?>(null) }
    val current = devices.firstOrNull { it.serial == serial }
    LaunchedEffect(current) { if (current != null) lastDevice = current }
    val device = current ?: lastDevice
    val model = device?.let(::deviceTitle) ?: serial

    val status by session.status.collectAsState()
    val error by session.error.collectAsState()
    val frameSize by session.frameSize.collectAsState()
    // Read only by the status line (StatusReadouts below): read here, every tick would recompose the whole window.
    val fps = session.fps.collectAsState()
    val audioDisabled by session.audioDisabledByDevice.collectAsState()
    val audioPlaybackError by session.audioPlaybackError.collectAsState()
    // Only whether there is a frame is read here: reading the frame itself would recompose this whole function (and
    // the window content it rebuilds) on every decoded frame. The window content collects the frame below, and only
    // the stage's canvas redraws on it.
    val hasFrame by remember(session) { session.frames.mapState { it != null } }.collectAsState()
    val reconnectable by controller.reconnectable.collectAsState()
    val recordingState = session.recording.collectAsState()
    val recording by recordingState
    val currentCaptureDir by rememberUpdatedState(captureDir)
    val currentAfterScreenshot by rememberUpdatedState(afterScreenshot)
    val currentModel by rememberUpdatedState(model)
    val snackbar = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    fun notify(message: String) {
        uiScope.launch { snackbar.showSnackbar(message) }
    }
    val transferDialogs = fileDialogs ?: remember { NativeTransferFileDialogs(nativeFileDialogs(::notify)) }
    LaunchedEffect(inbox) { inbox.messages.collect { notify(it) } }
    // Written every second while recording and read only by the status line (StatusReadouts below).
    val recordingElapsed = remember { mutableStateOf<String?>(null) }
    /** A start is in flight (directory creation on the IO dispatcher): the Record button waits for it. */
    var recordStarting by remember { mutableStateOf(false) }
    LaunchedEffect(recording) {
        val r = recording
        recordingElapsed.value = null
        while (r != null) {
            val elapsed = System.nanoTime() - r.startedNanos
            recordingElapsed.value = recordingLabel(elapsed)
            delay(1_000 - (elapsed / 1_000_000) % 1_000) // tick on the second
        }
    }
    // Traces recording on any phone. Read lazily (by the status line, the tile, the dialog): the elapsed time ticks.
    val traceJobs = traceRecordJobs.jobs.collectAsState()
    val readouts = remember(fps, recordingState, traceJobs) {
        StatusReadouts(
            fps = fps,
            recordingLabel = derivedStateOf { if (recordingState.value != null) recordingElapsed.value ?: recordingLabel(0) else null },
            traceLabel = derivedStateOf { traceRecordingLabel(traceJobs.value[serial]) },
        )
    }

    // The thumbnail after a screenshot; it owns its bitmaps, released when the window closes.
    val thumbnail = remember { ScreenshotThumbnailState(uiScope) }
    DisposableEffect(thumbnail) { onDispose(thumbnail::dispose) }
    // The markup editor over the window: opened from the thumbnail's Edit or right after a screenshot (by setting).
    val markupEditor = remember { MarkupEditorWindowState(thumbnail) }
    // Where the editor window grows from (the thumbnail's Edit button, the toolbar's camera button) and shrinks into.
    val editButton = remember { ScreenBoundsRef() }
    val cameraButton = remember { ScreenBoundsRef() }
    val thumbnailCard = remember { ScreenBoundsRef() }
    // A recording's Export GIF windows, one per recording thumbnail; they grow from its GIF button.
    val gifWindows = remember { GifExportWindowsState(thumbnail) }
    val gifButton = remember { ScreenBoundsRef() }
    val recordingFrames = remember { RecordingFrames() }
    val gifExporter = remember { GifExporter() }
    // Results of this device's sessions (a previous one too, after Reconnect); the main window shows the others. A saved
    // recording (the file is closed by then) shows the recording thumbnail once its first frame is read off the UI thread.
    LaunchedEffect(serial) {
        controller.recordingResults.filter { it.serial == serial }.collect { event ->
            val ticket = thumbnail.begin()
            uiScope.launch { finishRecording(event.result, thumbnail, recordingFrames::probe, ::notify, ticket) }
        }
    }
    val screenshotDragStarter = remember { ComposeDragOutStarter() }
    /** The flash over the video, once per screenshot. Out here, so the content re-entering does not replay it. */
    val screenshotFlash = remember { ScreenshotFlashState() }

    /**
     * Copies the frame now (inside VideoFrame.use), encodes and writes the PNG on the IO dispatcher, then shows the
     * thumbnail, copies the image or opens the markup editor, by `Settings.afterScreenshot` ([finishScreenshot]).
     */
    fun takeScreenshot() {
        val bitmap = Screenshot.copyLatest { session.frames.value }
        if (bitmap == null) {
            notify("No frame to capture yet")
            return
        }
        screenshotFlash.flash()
        // Taken now, in screenshot order: saves run in parallel and may finish out of order; only the latest shows.
        val ticket = thumbnail.begin()
        uiScope.launch {
            finishScreenshot(
                bitmap, currentAfterScreenshot, thumbnail,
                save = { withContext(Dispatchers.IO) { Screenshot.save(bitmap, Paths.get(currentCaptureDir), currentModel) } },
                copy = { withContext(Dispatchers.IO) { ImageClipboard.copyPng(it) } }, // blocks up to 5 s
                notify = ::notify,
                ticket = ticket,
                canOpenEditor = { !markupEditor.isOpen },
                openEditor = { markupEditor.open(it, cameraButton.current()) },
                telemetry = telemetry,
            )
        }
    }
    // A screenshot asked for from outside (the menu bar popup); the window is not brought forward.
    // Updated state, so a request after a reconnect (new session, same serial) runs against the current session.
    val currentTakeScreenshot by rememberUpdatedState(::takeScreenshot)
    LaunchedEffect(serial) {
        controller.screenshotRequests.filter { it == serial }.collect { currentTakeScreenshot() }
    }

    fun toggleRecording() {
        if (recordStarting) return
        if (session.recording.value != null) {
            session.stopRecording() // the recording thumbnail comes from recordingResults, once the file is closed
            return
        }
        recordStarting = true
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val format = Recorder.toolbarFormat(values) // every format name is also its file extension
                    val file = Screenshot.captureFile(Paths.get(currentCaptureDir), currentModel, format)
                    session.startRecording(file, format)
                }
            } catch (e: Exception) {
                notify("Could not start recording: ${e.message ?: e}")
            } finally {
                recordStarting = false
            }
        }
    }

    val transfers = rememberFileTransfers(serial, session, adb, ::notify, telemetry)
    // Files dragged out of the Files tab wait in the drag cache; the window takes them with it when it closes, but
    // not the dropped ones: the drop target may still read them, so the start-up sweep removes those.
    DisposableEffect(serial) {
        onDispose { thread(name = "drag-cache-delete") { DragCache().deleteSession(serial) } }
    }
    // The last minute for a repro: one keeper for the window's life, moved to each new session a Reconnect makes.
    // The model and the latest frame let a save run without the sheet (auto-save, agents).
    val reproSession by rememberUpdatedState(session)
    val reproKeeper = remember(serial, reproKeepers) {
        reproKeepers?.open(serial, { currentModel }) { Screenshot.copyLatest { reproSession.frames.value } }
    }
    DisposableEffect(reproKeeper) { onDispose { reproKeeper?.let { reproKeepers?.close(serial, it) } } }
    // Saves a repro when an app on this phone crashes or stops responding (Settings › Repro, off by default).
    val reproAutoSave: com.programmersbox.scrcpyviewer.repro.auto.ReproAutoSave? = org.koin.compose.getKoin().getOrNull()
    LaunchedEffect(serial, reproAutoSave) { reproAutoSave?.watch(serial, this) }
    DisposableEffect(reproKeeper, session) {
        reproKeeper?.attach(session.asReproSource())
        onDispose { reproKeeper?.detach() }
    }
    // The Repro button and ⌘⇧R: the save sheet, on the keeper's minute as it was when the sheet opened.
    val reproSaver: com.programmersbox.scrcpyviewer.repro.ReproSaver? = org.koin.compose.getKoin().getOrNull()
    val captureRegistry: com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry? = org.koin.compose.getKoin().getOrNull()
    val reproWindows: com.programmersbox.scrcpyviewer.repro.open.ReproWindows? = org.koin.compose.getKoin().getOrNull()
    var reproSheet by remember { mutableStateOf<com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState?>(null) }
    val reproScope = rememberCoroutineScope()
    val reproSettings by remember(appSettings) { appSettings.settings.map { it.repro } }.collectAsState(appSettings.settings.value.repro)
    val reproStrip = if (reproKeeper == null || reproSaver == null) null else ReproStripState(
        keeping = reproSettings.window != com.programmersbox.scrcpyviewer.state.KeepWindow.Off && (reproSettings.video || reproSettings.steps),
    ) {
        reproSheet = com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState(
            reproKeeper.snapshot(), appSettings.settings.value.repro, captureRegistry?.controllers?.value?.get(serial) != null,
        )
    }
    // Read when a picker closes: a Reconnect meanwhile replaces the transfers (pickAndStart).
    val currentTransfers by rememberUpdatedState(transfers)
    val picker = rememberPickerGuard()
    // The Actions tab's Bug report tile: this device's job, "Opened" after it, a failure until the next one.
    val currentDevice by rememberUpdatedState(device)
    val reportTile = remember(serial) {
        BugReportTileController(serial, { d, origin -> bugReportJobs.start(d, origin) }, bugReportJobs.finished, device = { currentDevice }, notify = ::notify)
    }
    LaunchedEffect(reportTile) { reportTile.watch() }
    val reportJobs by bugReportJobs.jobs.collectAsState()
    // The Record trace tile opens this window's own dialog, for this phone; its trace lands in the main window's Traces.
    val traceDialog = remember(serial) { RecordDialogHost(appSettings, controller.devices) }
    // Closed: recordings started here report in the main window from now on.
    DisposableEffect(traceDialog) { onDispose { mainWindowRequests.windowClosed(traceDialog) } }
    // A recording started here whose end this window's dialog doesn't show: said in this window's snackbar, a failure
    // with Try again (this dialog, its choices), a saved trace with Open (the main window's Traces).
    LaunchedEffect(traceDialog, traceRecordJobs) {
        showRecordEndsInWindow(
            traceRecordJobs.finished, snackbar,
            reportsHere = { mainWindowRequests.reportsIn(traceDialog, it.serial) },
            onTryAgain = { traceDialog.open(it.serial, it.options) },
            onOpen = mainWindowRequests::landRecordedTrace,
        )
    }
    val quickActions = rememberQuickActions(
        serial, session, adb, ::notify, onManage = actionsNavigation::open, onNewAction = actionsNavigation::openNew, title = model,
        followers = {
            followRunners(serial, following.state.value, controller.open.value, adb) { s ->
                devices.firstOrNull { it.serial == s }?.let(::deviceTitle) ?: s
            }
        },
        onTakeBugReport = reportTile::take,
        bugReportTile = { bugReportTile(reportJobs[serial], device?.info?.sdk, reportTile.failure, reportTile.opened) },
        onRecordTrace = { traceDialog.open(serial) },
        traceTile = { traceTile(traceJobs.value[serial], device?.info?.sdk) },
        chooseFolder = { transferDialogs.chooseFolder(it) },
        onFront = { controller.focus(serial) },
    )
    // ⌘⇧O (Ctrl+Shift+O) opens a report file from this window too; a bad file is said here.
    val openReport = rememberOpenReportPicker(bugReportWindows, onError = ::notify)
    // Made the first time the Files tab shows, so a window that never opens it never lists a folder. A plain holder.
    val filesWanted = remember { BooleanArray(1) }
    if (quickActions.open && quickActions.shownTab == SheetTab.Files) filesWanted[0] = true
    val filesBrowser = if (filesWanted[0]) rememberFilesBrowser(serial, session, adb, transfers) else null
    // Read when the picker closes, like currentTransfers.
    val currentFilesBrowser by rememberUpdatedState(filesBrowser)
    val filesTab: (@Composable () -> Unit)? = filesBrowser?.let { browser ->
        remember(browser) {
            @Composable {
                FilesTab(browser, onPushFiles = {
                    picker.launch(uiScope) {
                        val dir = browser.path
                        val paths = transferDialogs.chooseFiles(dir)
                        currentFilesBrowser?.push(paths, dir)
                    }
                }, onPullTo = { names ->
                    val from = browser.path
                    picker.launch(uiScope) {
                        val folder = transferDialogs.chooseFolder("Pull to") ?: return@launch
                        // Only while the names' folder is still open: a pull reads them from the open folder.
                        currentFilesBrowser?.takeIf { it === browser && it.path == from }?.pull(names, folder)
                    }
                })
            }
        }
    }
    val sheetFocus = remember { SheetFocus() }

    val orientation = remember(values) { DisplayOrientation.forOptions(values) }
    // The window is sized for the image as displayed (turned by display-orientation).
    val displayedSize = frameSize?.let(orientation::orientedSize)
    val renderFit = e["render-fit"]
    // Per window, not persisted: null is Fit, else the scale (1 = 100 %). A window starts with Fit off (see
    // Zoom.initialZoom): until the first frame has fitted it is null, then it takes the fitted scale once.
    var zoom by remember { mutableStateOf<Float?>(if (renderFit == "unscaled") 1f else null) }
    var zoomPending by remember { mutableStateOf(renderFit == null) }
    val fit = zoom == null
    val stretch = renderFit == "stretched"
    val aspectLock = "no-window-aspect-ratio-lock" !in e
    val explicitSize = e["window-width"]?.toIntOrNull()?.takeIf { it > 0 } != null ||
        e["window-height"]?.toIntOrNull()?.takeIf { it > 0 } != null

    val requestedX = e["window-x"]?.toIntOrNull()
    val requestedY = e["window-y"]?.toIntOrNull()
    val positioned = requestedX != null || requestedY != null
    val requestedWidth = e["window-width"]?.toIntOrNull()?.takeIf { it > 0 } ?: 480
    val requestedHeight = e["window-height"]?.toIntOrNull()?.takeIf { it > 0 } ?: 900
    // Read once as the window opens: the setting, the OS's reduce motion, and the Mirror button that was pressed.
    // The window starts at the button's bounds and grows to its own (centered unless the options place it).
    // Read once for the whole window: its AppWindow provides it to every screen inside (LocalReduceMotion).
    val reduceMotion = remember { systemReducesMotion() }
    val motionOn = remember { animate && !reduceMotion }
    val zoomFrom = remember { if (motionOn && "fullscreen" !in e) MirrorOrigins.take() else null }
    val zoomTo = remember {
        zoomFrom?.let {
            zoomTarget(
                if (positioned) requestedX ?: 100 else null, if (positioned) requestedY ?: 100 else null,
                requestedWidth, requestedHeight, usableScreenBounds(it, screenGeometry.screens()),
            )
        }
    }
    val windowState = rememberWindowState(
        placement = if ("fullscreen" in e) WindowPlacement.Fullscreen else WindowPlacement.Floating,
        position = when {
            zoomFrom != null -> WindowPosition(zoomFrom.x.dp, zoomFrom.y.dp)
            !positioned -> WindowPosition.PlatformDefault
            else -> WindowPosition((requestedX ?: 100).dp, (requestedY ?: 100).dp)
        },
        size = if (zoomFrom != null) DpSize(zoomFrom.width.dp, zoomFrom.height.dp) else DpSize(requestedWidth.dp, requestedHeight.dp),
    )
    // The device screen: 0 off, 1 on (wakeFrame). Null when the window does not animate.
    val wake = remember { if (motionOn) Animatable(0f) else null }
    val readWake = remember(wake) { wake?.let { w -> { w.value } } }
    // True while the window's bounds animate: the first-frame sizing and the aspect lock wait.
    var zooming by remember { mutableStateOf(zoomFrom != null) }
    // True while the arranger moves the window (Arrange mirror windows): the same effects wait, as for the zoom.
    val arranging = remember { mutableStateOf(false) }
    // The window's bounds are someone else's (its open / close animation, or the arranger): sizing and the lock wait.
    val held = zooming || arranging.value
    var closing by remember { mutableStateOf(false) }
    // A growing window stays hidden until its content is composed, then shows at the button and grows at once.
    var shown by remember { mutableStateOf(zoomFrom == null) }

    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    // The visible stage in window pixels: the zoomed canvas can be larger than it.
    var stageBounds by remember { mutableStateOf<Rect?>(null) }
    // The quick actions sheet in root pixels while it shows (a plain holder, read by the window's file drop).
    val sheetBounds = remember { arrayOfNulls<Rect>(1) }
    val overSheet = remember { { p: Offset -> sheetBounds[0]?.contains(p) == true } }
    val currentFit by rememberUpdatedState(fit)
    val control = "no-control" !in e
    val hidKeyboard = remember(session) { if (control && e["keyboard"] == "uhid") HidKeyboard() else null }
    val hidMouse = remember(session) { if (control && e["mouse"] == "uhid") HidMouse() else null }
    val mapper = remember(session) {
        InputMapper.forOptions(
            values,
            // Map against the image on screen (the canvas letterboxes that one), which can lag the session size
            // for a frame after a rotation.
            frameSize = { session.frames.value?.let { IntSize(it.width, it.height) } ?: session.frameSize.value },
            viewRect = { Rect(0f, 0f, viewSize.width.toFloat(), viewSize.height.toFloat()) },
            stretch = { stretch && currentFit },
            hidMouse = hidMouse,
        )
    }
    val send: (List<ControlMessage>) -> Unit = { msgs -> msgs.forEach(session::send) }
    fun fittedScale(): Float {
        val oriented = frameSize?.let(orientation::orientedSize) ?: return 1f
        val rect = mapper.displayedRect() ?: return 1f
        return if (oriented.width > 0) rect.width / oriented.width else 1f
    }
    val applyZoom: (ZoomCommand) -> Unit = { zoom = Zoom.step(zoom, fittedScale(), it) }
    val currentApplyZoom by rememberUpdatedState(applyZoom)
    // Set from the window's focus; the window (and its handle) only exists inside AppWindow {} below.
    var windowFocused by remember { mutableStateOf(false) }
    var windowHandle by remember { mutableStateOf<MirrorWindowHandle?>(null) }
    // The video view's top-left in window pixels (it moves as a zoomed stage scrolls); read by the capture only.
    val viewOrigin = remember { arrayOf(Offset.Zero) }
    // The same origin as state, for the Inspect boxes that must follow a scrolling stage.
    var viewOriginState by remember { mutableStateOf(Offset.Zero) }
    val capture = remember(session) {
        hidMouse?.let {
            WindowPointerCapture(
                MouseCapture(), mapper, hidKeyboard, send, isFocused = { windowHandle?.focused?.value == true },
                onUnavailable = { notify("Mouse capture is not available: the pointer cannot be moved on this system") },
            )
        }
    }
    capture?.let { DisposableEffect(it) { onDispose(it::dispose) } }
    val captured = capture?.active?.collectAsState()?.value == true
    // show-touches only shows physical touches on the device; mark the injected clicks in the window (not for the
    // captured UHID mouse, whose pointer is hidden and has no position on the frame).
    val clickIndicator = remember(session) {
        if ("show-touches" in e && capture == null) ClickIndicator(mapper::displayedRect) else null
    }
    // Send input to other windows: the leader tees its pointer (not with the UHID mouse), toolbar and key messages to
    // its followers; a follower shows the chip, the glowing border and a click ring where each followed tap lands.
    val follow = rememberWindowFollow(serial, following, controller.open)
    val followStrip = rememberFollowStrip(
        serial, following, controller.open, follow,
        devices = devices,
        captureOn = capture != null,
        ownFrame = frameSize,
        reduceMotion = reduceMotion,
        control = control,
    )
    val arrangeStrip = rememberArrangeStrip(serial, arranger, controller.open, reduceMotion)
    // The chip's Stop is the window's own stop: AgentRecordings sees the recording end and clears the chip.
    val stopAgentRecording = remember(session) { { if (session.recording.value != null) session.stopRecording() } }
    val agentStrip = rememberAgentStrip(quickActions.network, reduceMotion, stopAgentRecording)
    val conditionChip = rememberConditionChip(quickActions.network, reduceMotion)
    // Inspect: the title chip, Layout's picking on the mirror, and its screen-change watch.
    val inspect = quickActions.inspect
    // The same frame size the mapper maps against: boxes, picks and Tap it never see two sizes during a rotation.
    val inspectMap = remember(inspect, mapper, session) {
        inspect?.let {
            com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectMapping(it, mapper) {
                session.frames.value?.let { f -> IntSize(f.width, f.height) } ?: session.frameSize.value
            }
        }
    }
    val pickGate = remember(session) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.PickGate<androidx.compose.ui.input.pointer.PointerEvent>() }
    val inspectChip by (inspect?.chip ?: NO_INSPECT_CHIP).collectAsState()
    val inspectTools by (inspect?.on ?: NO_INSPECT_TOOLS).collectAsState()
    val layoutOn = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Layout in inspectTools
    val a11yOn = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Accessibility in inspectTools
    val a11yRun by (inspect?.a11y?.run ?: NO_A11Y_RUN).collectAsState()
    val a11yAuto by (inspect?.a11y?.autoCheck ?: NO_A11Y_AUTO).collectAsState()
    val a11yPins = a11yOn && a11yRun.result?.stale == false
    val perfOn = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Performance in inspectTools
    // Record trace (10 s) opens this window's record dialog with the app in front filled in.
    LaunchedEffect(inspect, traceDialog) {
        inspect?.onRecordTrace = { pkg ->
            traceDialog.open(
                serial,
                com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions(
                    app = pkg,
                    length = com.programmersbox.scrcpyviewer.traces.record.TraceLength.S10,
                ),
            )
        }
    }
    val inspectFrameSize by session.frameSize.collectAsState()
    // Contrast reads the frame the mirror already decoded.
    LaunchedEffect(inspect, session) { inspect?.frameSource = { session.frames.value } }
    // Accessibility watches too while its pins are up: a rotation must take them down.
    LaunchedEffect(inspect, layoutOn, a11yOn && (a11yAuto || a11yPins)) {
        if (inspect != null && (layoutOn || (a11yOn && (a11yAuto || a11yPins)))) {
            com.programmersbox.scrcpyviewer.ui.mirror.inspect.watchScreenChanges({ session.frames.value }, inspect)
        }
    }
    LaunchedEffect(inspect) {
        if (inspect != null) snapshotFlow { windowState.isMinimized || !shown }.collect { inspect.setMinimized(it) }
    }
    // Macros: the tab's content, its title chip, and a recording that ends when the window minimizes.
    val macros = quickActions.macros
    val macrosShown = com.programmersbox.scrcpyviewer.macros.ui.rememberMacrosChipShown(macros)
    val macrosTab: (@Composable (androidx.compose.ui.unit.Dp, Boolean) -> Unit)? = macros?.let { m ->
        { width, motion ->
            com.programmersbox.scrcpyviewer.macros.ui.MacrosTab(
                m, width, motion, deviceName = model,
                onPlayOnMany = if (quickActions.canPlayOnMany) quickActions::playOnMany else null,
            )
        }
    }
    LaunchedEffect(quickActions) {
        snapshotFlow { windowState.isMinimized || !shown }.collect { quickActions.onMinimized(it) }
    }
    val followRings = remember(session) { ClickIndicator(mapper::displayedRect) }
    FollowedTouchRings(serial, following, followRings, mapper::toView)

    // UHID devices live as long as the session: created first thing (the control queue holds them until the
    // socket is up), destroyed when the window lets go of the session.
    DisposableEffect(session) {
        hidKeyboard?.let { session.send(it.open()) }
        hidMouse?.let { session.send(it.open()) }
        onDispose {
            hidKeyboard?.let { session.send(it.close()) }
            hidMouse?.let { session.send(it.close()) }
        }
    }
    if (hidKeyboard != null) {
        LaunchedEffect(session) {
            session.deviceMessages.collect { msg ->
                if (msg is DeviceMessage.UhidOutput && msg.id == HidKeyboard.ID) hidKeyboard.onOutput(msg.data)
            }
        }
    }
    if (capture != null) {
        // As the scrcpy client: capture on the first frame, or at once without video (screen.c).
        LaunchedEffect(session) {
            if (values.hasVideoPlayback()) session.frameSize.first { it != null }
            capture.requestCapture()
        }
    }

    val state = MirrorUiState(
        model = model,
        details = listOfNotNull(
            device?.info?.androidVersion?.let { "Android $it" },
            device?.let { if (it.isTcp) "Wi-Fi" else "USB" },
        ).joinToString(" · "),
        status = status,
        error = error,
        frameSize = frameSize,
        maxSize = e["max-size"]?.toIntOrNull()?.takeIf { it > 0 },
        codec = codecLabel(e["video-codec"]),
        bitRate = bitRateLabel(e["video-bit-rate"]),
        zoom = zoom,
        fittedScale = fittedScale(),
        stretch = stretch,
        canReconnect = serial in reconnectable,
        command = CommandLine.build(serial, values),
        background = parseHexColor(e["background-color"]),
        actionsEnabled = status == SessionStatus.Running && "no-control" !in e,
        audioNote = if (audioDisabled) "No audio from device" else audioPlaybackError,
        captureHint = if (captured && windowFocused) "Mouse captured — press ${MouseCapture.keyLabel()} to release" else null,
        screenshotEnabled = hasFrame,
        recordEnabled = !recordStarting && (recording != null || status == SessionStatus.Running),
        // Marks the recording for the toolbar; the status line's ticking label is in readouts.
        recordingLabel = if (recording != null) recordingLabel(0) else null,
        orientation = orientation,
        transferEnabled = transfers.enabled,
        transferLabel = transfers.progressLabel,
        dropHint = transfers.hint,
        // Narrow reads: the panel reads the full sheet state itself (quickActionsPanelState below).
        quickActions = QuickActionsUiState(
            open = quickActions.open, enabled = quickActions.enabled, tab = quickActions.shownTab, widths = quickActions.sheetWidths,
        ),
    )

    // Animated: the screen collapses to a line, the window shrinks into the device's Mirror button where it is now
    // (or a little, in place, when the main window does not show it), then it closes.
    val closeWindow: () -> Unit = close@{
        val w = windowHandle
        if (wake == null || w == null) return@close controller.closeWindow(serial)
        if (closing) return@close
        closing = true
        uiScope.launch {
            try {
                wake.animateTo(0f, tween(SCREEN_SLEEP_MILLIS, easing = EmphasizedAccelerate))
                if (windowState.placement == WindowPlacement.Floating) {
                    zooming = true
                    val to = MirrorOrigins.buttonOnScreen(serial) ?: shrunkAroundCenter(w.bounds, MIRROR_SHRINK_IN_PLACE)
                    animateWindowBounds(w, to, MIRROR_ZOOM_OUT_MILLIS, grow = false, screenGeometry)
                }
            } finally {
                controller.closeWindow(serial)
            }
        }
    }
    // The markup editor window closes first: with marks not saved or copied it asks, and Keep editing keeps both open.
    // Then the Export GIF windows close with it, their exports cancelled (partial files deleted).
    val requestClose: () -> Unit = {
        markupEditor.closeThen(uiScope) {
            gifWindows.closeAll()
            closeWindow()
        }
    }
    // Closes asked from outside the window (the tray popup's Stop mirroring) take the same path as its close button.
    val currentRequestClose by rememberUpdatedState(requestClose)
    LaunchedEffect(serial) {
        controller.closeRequests.filter { it == serial }.collect { currentRequestClose() }
    }

    val currentQuickActions by rememberUpdatedState(quickActions)
    // The quick actions sheet floats over the stage (MirrorContent's onStageCovered): the mouse capture ends and held
    // keys are released, and no key goes to the device until it docks or closes. Swing thread only.
    val stageCover = remember(capture) { StageCoverRelease(endCapture = { capture?.focusLost() }) }
    // The device's keys: this window's key events before its content sees them (the sheet's fields get theirs back).
    val keys = remember(session) {
        MirrorKeys(
            mapper = mapper,
            hidKeyboard = hidKeyboard,
            send = send,
            clipboardText = pcClipboard::text,
            scope = uiScope,
            sheetOpen = { currentQuickActions.open },
            sheetFocused = { sheetFocus.focused },
            closeSheet = { currentQuickActions.close() },
            applyZoom = { currentApplyZoom(it) },
            captureKey = { id, code, location -> capture?.key(id, code, location) == true },
            captureFocus = { if (it) capture?.focusGained() else capture?.focusLost() },
            noControl = "no-control" in e,
            keyboardDisabled = e["keyboard"] == "disabled",
            legacyPaste = "legacy-paste" in e,
            followerSend = follow::send,
            followerKeyRepeat = "no-key-repeat" !in e,
            stageCovered = { stageCover.covered },
        ).also {
            follow.heldKeyUp = it::followerHeldKeyUp
            stageCover.releaseKeys = it::onStageCovered
        }
    }

    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = requestClose,
        visible = shown,
        title = mirrorTitle(model, serial, values),
        theme = theme,
        state = windowState,
        minSize = MirrorWindowMinSize,
        reduceMotion = reduceMotion,
        alwaysOnTop = "always-on-top" in e,
        icon = AppIcon.painter,
        titleBarHeight = 40.dp,
        // ⌘⇧O is the window's, never the phone's: its press opens the picker, its release is kept back too.
        onPreviewKeyEvent = { event ->
            if (isOpenReportKey(event)) {
                if (event.type == KeyEventType.KeyDown) openReport()
                true
            } else if (reproStrip != null && isSaveReproKey(event)) {
                // ⌘⇧R opens the save sheet; its release is kept from the phone too. A window with no keeper has no
                // sheet to open, so the phone gets the key.
                if (event.type == KeyEventType.KeyDown) reproStrip?.onClick?.invoke()
                true
            } else if (isRecordMacroKey(event)) {
                // ⌘⇧M is the window's too: its press starts or stops a recording, its release is kept back.
                if (event.type == KeyEventType.KeyDown) quickActions.onEvent(QuickActionEvent.RecordMacro)
                true
            } else if (event.key == androidx.compose.ui.input.key.Key.Escape && event.type == KeyEventType.KeyDown && quickActions.onEscape()) {
                // Esc stops a macro that's playing; otherwise it goes on as before.
                true
            } else {
                keys.onKey(event)
            }
        },
        titleBar = {
            // The overflow menu's Copy command shows its "Copied" message in the window's snackbar.
            CompositionLocalProvider(LocalSnackbarHostState provides snackbar) { TopStrip(
                    state, followStrip, arrangeStrip, agentStrip, conditionChip, inspectChip,
                    macros = macros, macrosShown = macrosShown,
                    onMacrosChip = {
                        if (macros?.screen?.value is com.programmersbox.scrcpyviewer.macros.MacrosScreen.Recording) {
                            quickActions.onEvent(QuickActionEvent.RecordMacro)
                        } else {
                            quickActions.onEvent(QuickActionEvent.SelectTab(SheetTab.Macros))
                        }
                    },
                    repro = reproStrip,
                    onZoom = applyZoom,
                ) }
        },
    ) {
        // Every move, resize, focus and native call on the window goes through this.
        val handle = remember(nucleusWindow) { TaoMirrorWindowHandle(nucleusWindow, screenGeometry) }
        LaunchedEffect(serial) {
            // A background session given this window (Show window), or a window an agent opened, asked for it before
            // the window existed. The app may not be the active one (the user is in a terminal): it is activated too,
            // and the Dock icon bounces when the system declines.
            if (controller.takeFrontRequest(serial)) raiseWindow(handle::toFront)
            controller.focusRequests.filter { it == serial }.collect { raiseWindow(handle::toFront) }
        }
        if ("print-fps" in e) {
            LaunchedEffect(session) { session.fps.collect { if (it > 0) println("[$serial] %.1f fps".format(it)) } }
        }
        // A window that gained focus but closed before registering must not stay the "last focused".
        DisposableEffect(serial) {
            onDispose {
                mirrorWindows.clearFocused(serial)
                mirrorWindows.focusChanged(serial, false)
            }
        }
        LaunchedEffect(session, handle) {
            windowHandle = handle
            handle.focused.collect {
                windowFocused = it
                mirrorWindows.focusChanged(serial, it)
                // The menu bar's "Focus the front window" arranges around the window focused last.
                if (it) mirrorWindows.focused(serial)
            }
        }
        // Every gain and loss, not the merged state: each loss releases what the device holds.
        LaunchedEffect(keys, handle) {
            handle.focusEvents.collect {
                keys.onFocusChanged(it)
                if (!it) follow.releaseAll() // a release in another window never reaches the followers either
            }
        }
        DisposableEffect(keys) {
            // Keys held for the device when focus moves into the sheet would never see their release: let them go.
            sheetFocus.onGained = keys::onSheetFocusGained
            onDispose { sheetFocus.onGained = {} }
        }

        val density = LocalDensity.current

        var stage by remember { mutableStateOf(IntSize.Zero) }
        var autoSized by remember { mutableStateOf(explicitSize) }
        var lastStage by remember { mutableStateOf(IntSize.Zero) }
        var lastFrame by remember { mutableStateOf<IntSize?>(null) }
        // The native window's size when the lock last looked (a plain holder, read only in the effect below).
        val lastWindowSize = remember { arrayOf(IntSize.Zero) }
        val lastFit = remember { BooleanArray(1) { fit } } // the same, for Fit
        // The stage's width (px) while the window grows or shrinks for the quick actions sheet (see the sheet effect).
        var pinnedStage by remember { mutableStateOf<Int?>(null) }
        // True for a moment after the sizing effect below resizes the window (a new frame size, Fit back on): the
        // arranger must not take that resize for the user's.
        val appResizing = remember { mutableStateOf(false) }
        val appResizeHold = remember { arrayOfNulls<Job>(1) }
        fun appResizes() {
            appResizing.value = true
            appResizeHold[0]?.cancel()
            // On uiScope: the sizing effect restarts as soon as the stage takes the new size.
            appResizeHold[0] = uiScope.launch {
                delay(APP_RESIZE_HOLD_MS)
                appResizing.value = false
            }
        }

        // A device rotation: the stage turns the picture and asks for the window's new shape here, instead of the
        // sizing effect below correcting it a moment later in one jump.
        val rotation = remember { RotationTurn() }
        // Set (to a mark of its own) while a rotation has the window's size to settle: the sizing effect and the live lock
        // wait.
        var reshaping by remember { mutableStateOf<Any?>(null) }
        // True while it moves the window: the quick actions sheet waits, or both would animate the bounds.
        var turningWindow by remember { mutableStateOf(false) }
        // The last turned frame the rotation is done with (a plain holder): one it left to the sizing effect is that
        // effect's, once the window floats again.
        val rotationDone = remember { arrayOfNulls<IntSize>(1) }
        val rotationMemory = remember { RotationMemory() }
        val rotationJob = remember { arrayOfNulls<Job>(1) }
        val rotationScope = rememberCoroutineScope()
        val currentPlacement by rememberUpdatedState(windowState.placement)
        val currentHeld by rememberUpdatedState(held)
        SideEffect {
            rotation.reshapeWindow = reshape@{ oldFrame, newFrame, animateIt ->
                if (!autoSized || currentPlacement != WindowPlacement.Floating || stage == IntSize.Zero) {
                    rotationDone[0] = newFrame
                    return@reshape
                }
                // A turn this one cuts short: it was still waiting for the bounds (so the window has its old shape), or
                // moving the window.
                val interrupted = reshaping != null
                val midTurn = turningWindow
                val mark = Any()
                reshaping = mark
                rotationJob[0]?.cancel()
                turningWindow = false
                // On the window's scope: a new size that is no rotation ends the stage's turn, and must not leave the
                // window halfway.
                val job = rotationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        lastFrame = newFrame
                        if (interrupted && !midTurn) return@launch
                        // The sheet, the arranger or the opening window animates the bounds: after that, on its own.
                        val busy = pinnedStage != null || currentHeld
                        if (busy) snapshotFlow { pinnedStage == null && !currentHeld }.first { it }
                        val arranged = arranger.state.value
                        val keepsPlace = arranged.keepTiled && arranged.layout != com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeLayout.AsPlaced
                        val workArea = handle.screen()?.workArea ?: java.awt.Rectangle(0, 0, 1280, 800)
                        val now = WindowRest(handle.bounds, stage, zoom, oldFrame)
                        val floating = currentPlacement == WindowPlacement.Floating
                        val back = if (floating && !keepsPlace && aspectLock) rotationMemory.back(now, newFrame, midTurn, workArea) else null
                        val next = back ?: reshapeTarget(
                            now.bounds, stage,
                            picture = (zoom ?: 0f).let { IntSize((oldFrame.width * it).roundToInt(), (oldFrame.height * it).roundToInt()) },
                            oldFrame, newFrame, workArea, density.density, floating, held = keepsPlace, currentFit, aspectLock,
                        )?.let { WindowRest(it.bounds, it.stage.to, zoom?.let { z -> turnedZoom(z, it.stage.to, newFrame) }, newFrame) }
                        if (next == null) {
                            rotationMemory.forget()
                            return@launch
                        }
                        if (back == null) rotationMemory.turned(now, next) else rotationMemory.swap(next)
                        turningWindow = true
                        appResizes()
                        handle.lockAspect(null) // AppKit would hold the old shape
                        zoom = next.zoom
                        if (animateIt) {
                            if (!busy) rotation.reshape = StageReshape(stage, next.stage)
                            val move = launch(start = CoroutineStart.UNDISPATCHED) {
                                animateWindowBounds(handle, next.bounds, ROTATION_MILLIS, grow = true, screenGeometry, ROTATION_CURVE)
                            }
                            // The arranger, or the closing window, takes the bounds over.
                            val taken = launch {
                                snapshotFlow { currentHeld }.first { it }
                                rotationMemory.forget()
                                move.cancel()
                            }
                            move.join()
                            taken.cancel()
                        } else {
                            handle.bounds = next.bounds
                        }
                        // Let the stage take the window's last size: it is the base the next resize is measured from.
                        repeat(2) { withFrameNanos { } }
                        appResizes()
                    } finally {
                        // Not when a newer rotation has taken over.
                        if (reshaping === mark) {
                            lastStage = stage
                            lastWindowSize[0] = handle.size
                            rotationDone[0] = newFrame
                            turningWindow = false
                            reshaping = null
                        }
                    }
                }
                rotationJob[0] = job
                job.join()
            }
        }
        // Initial size from the first frame (fit to the screen), then the aspect ratio lock on every resize.
        // Keyed on the pin clearing too: a height the user dragged during a sheet animation is corrected once it ends.
        LaunchedEffect(stage, displayedSize, fit, pinnedStage == null, held) {
            // Sized once the window has grown or been arranged (or not at all while it shrinks).
            if (held) return@LaunchedEffect
            val fs = displayedSize ?: return@LaunchedEffect
            // A stage without a width or a height is a window still being laid out: it takes its opening size after this,
            // which would undo the first frame's.
            if (stage.width == 0 || stage.height == 0 || windowState.placement != WindowPlacement.Floating) return@LaunchedEffect
            // A frame that turned is the rotation's (above), as is every size the window passes through for it.
            if (autoSized && (reshaping != null || (rotationDone[0] != fs && turnStartDegrees(lastFrame, fs) != null))) return@LaunchedEffect
            if (autoSized) {
                // The sheet changed the stage (its bar, or its open, close or tab switch): the new stage is the base
                // the next resize is measured from, right away, so a resize within the settle delay is not measured
                // from the stage before the sheet changed it (and counted as the user's). The sheet only changes the
                // stage's width: while it is pinned, the base keeps its height, so a height the user dragged meanwhile
                // is still the user's change once the pin clears.
                val windowResized = handle.size != lastWindowSize[0]
                val pinned = pinnedStage != null
                if (stageChangeIsSheets(pinned, windowResized, lastFrame, fs, lastFit[0], fit)) {
                    lastStage = if (pinned && lastStage != IntSize.Zero) IntSize(stage.width, lastStage.height) else stage
                    return@LaunchedEffect
                }
                // Correcting the size on every step of a drag fights the drag (the window jitters): restarted by each
                // new stage size, this only goes on once the size has held still.
                delay(ASPECT_SETTLE_MS)
                if (reshaping != null) return@LaunchedEffect
            }
            val windowSize = handle.size
            val refit = fit && !lastFit[0]
            val lockNeeded = aspectLockNeeded(windowSize != lastWindowSize[0], lastFrame, fs, lastFit[0], fit)
            lastWindowSize[0] = windowSize
            lastFit[0] = fit
            val target: IntSize? = when {
                !autoSized -> {
                    autoSized = true
                    val bounds = handle.screen()?.workArea ?: java.awt.Rectangle(0, 0, 1280, 800)
                    val chromeW = windowState.size.width.value * density.density - stage.width
                    val chromeH = windowState.size.height.value * density.density - stage.height
                    val maxW = bounds.width * density.density * 0.9f - chromeW
                    val maxH = bounds.height * density.density * 0.9f - chromeH
                    val scale = min(1f, min(maxW / fs.width, maxH / fs.height))
                    IntSize((fs.width * scale).roundToInt(), (fs.height * scale).roundToInt())
                }
                fit && aspectLock && lockNeeded -> {
                    // Never taller than the screen has room for below the window's top, less its chrome (title bar).
                    val chromeH = handle.size.height * density.density - stage.height
                    val area = handle.screen()
                        ?: ScreenArea(java.awt.Rectangle(0, 0, 1280, 800), java.awt.Rectangle(0, 0, 1280, 800))
                    val (usable, below) = screenRoom(handle.bounds, area)
                    val maxH = aspectMaxHeight(
                        roomBelow = (below * density.density - chromeH).roundToInt(),
                        usable = (usable * density.density - chromeH).roundToInt(),
                        current = lastStage.height,
                    )
                    aspectLockedStage(lastStage, stage, lastFrame, fs, maxH, refit)
                }
                else -> null
            }
            if (zoomPending) {
                // The image as Fit shows it once the window has its size: leave Fit at that scale, once.
                zoomPending = false
                val shown = target ?: stage
                zoom = Zoom.initialZoom(renderFit, min(shown.width.toFloat() / fs.width, shown.height.toFloat() / fs.height))
            }
            lastFrame = fs
            lastStage = target ?: stage
            if (target != null && (abs(target.width - stage.width) > 2 || abs(target.height - stage.height) > 2)) {
                val dw = (target.width - stage.width) / density.density
                val dh = (target.height - stage.height) / density.density
                appResizes()
                windowState.size = DpSize(windowState.size.width + dw.dp, windowState.size.height + dh.dp)
            }
        }

        // The live aspect lock (macOS: AppKit holds the ratio while the user drags, see TaoMirrorWindowHandle). Set from
        // the stage once it has held still, so the chrome around it (title bar, toolbars, an open sheet) is measured
        // against a window of the same moment; cleared at once while the sheet animates, with Fit off, without the
        // lock option, or when not floating. The settle correction above still fits new frames and Fit coming back
        // on, and is the whole lock where there is no live one (Windows, Linux: it corrects once a resize settles).
        LaunchedEffect(handle, stage, displayedSize, fit, aspectLock, pinnedStage == null, held, windowState.placement, reshaping == null) {
            val fs = displayedSize
            val wanted = fit && aspectLock && pinnedStage == null && !held && reshaping == null && stage != IntSize.Zero &&
                windowState.placement == WindowPlacement.Floating
            if (fs == null || !wanted) {
                handle.lockAspect(null)
                return@LaunchedEffect
            }
            delay(ASPECT_SETTLE_MS)
            val outer = handle.size
            handle.lockAspect(
                AspectLock(
                    frameWidth = fs.width,
                    frameHeight = fs.height,
                    chromeWidth = outer.width - stage.width / density.density.toDouble(),
                    chromeHeight = outer.height - stage.height / density.density.toDouble(),
                ),
            )
        }

        // Opening: grow out of the Mirror button, then wake the screen once the first frame is in and the window
        // has taken its size from it (the size jump happens while the screen is still dark).
        val sizedForWake by rememberUpdatedState(
            displayedSize != null && (autoSized || windowState.placement != WindowPlacement.Floating),
        )
        val downForWake by rememberUpdatedState(state.disconnected)

        // Arrange mirror windows: the window joins the registry once it has its first frame and its size (or is not
        // floating, where it is skipped anyway), and leaves as it closes.
        val arrangeFrame by rememberUpdatedState(displayedSize)
        LaunchedEffect(handle) {
            // After the open animation too, so a Keep tiled re-apply finds the window where it will stay.
            snapshotFlow { sizedForWake && stage != IntSize.Zero && !zooming }.first { it }
            val appSizing = MutableStateFlow(false)
            // The close animation (and any zoom) moves the window too: never the user's, so Keep tiled stays on.
            launch {
                snapshotFlow { pinnedStage != null || appResizing.value || closing || zooming }
                    .collect { appSizing.value = it }
            }
            val entry = WindowEntry(
                handle = handle,
                info = {
                    val outer = handle.size
                    ArrangeWindow(
                        serial,
                        arrangeFrame ?: IntSize(outer.width, outer.height),
                        chromeW = (outer.width - stage.width / density.density).roundToInt().coerceAtLeast(0),
                        chromeH = (outer.height - stage.height / density.density).roundToInt().coerceAtLeast(0),
                    )
                },
                floating = { windowState.placement == WindowPlacement.Floating },
                minimized = { windowState.isMinimized },
                showing = { shown && !zooming && !closing && handle.isShowing },
                arranging = arranging,
                appSizing = appSizing,
                uiContext = uiScope.coroutineContext,
            )
            mirrorWindows.register(serial, entry)
            try {
                awaitCancellation()
            } finally {
                mirrorWindows.unregister(serial, entry)
            }
        }
        if (wake != null) {
            LaunchedEffect(Unit) {
                if (zoomFrom != null && zoomTo != null) {
                    showWindowAt(handle, zoomFrom) { shown = true }
                    animateWindowBounds(handle, zoomTo, MIRROR_ZOOM_IN_MILLIS, grow = true, screenGeometry)
                    zooming = false
                }
                snapshotFlow { sizedForWake || downForWake }.first { it }
                if (downForWake) {
                    wake.snapTo(1f) // no frame coming: show the stage's Disconnected card as usual
                } else {
                    repeat(3) { withFrameNanos { } } // let the native window take its new size
                    wake.animateTo(1f, tween(SCREEN_WAKE_MILLIS, easing = EmphasizedDecelerate))
                }
            }
        }

        // The quick actions sheet grows the window to the right instead of taking width from the stage: by the
        // current tab's sheet width (280 dp on Actions and 400 dp on Shell by default). While it opens, closes or
        // switches tabs the stage is pinned to its width (px), so the image never changes size, and the window's right
        // edge animates to uncover or cover the panel. One setBounds per frame moves and resizes the window atomically
        // (moved left when it would leave the screen, back on close). Maximized and fullscreen windows cannot grow:
        // there the sheet takes its width from the stage. Dragging the sheet's bar never resizes the window: the stage
        // gives up (or takes back) the width, counted apart from the growth (SheetSplit), so closing shrinks the window
        // by its growth only and the stage, its pin moving along with the window, gets that width back.
        val sheetGrowth = remember { Animatable(0f) } // window units (dp) the window has grown by
        val sheetFromStage = remember { FloatArray(1) } // dp of the sheet's width the stage gave up (SheetSplit)
        val sheetShift = remember { IntArray(1) } // px the window moved left to keep the sheet on screen
        // An arranged window's place is its own, as is a turned one's: closing the sheet must not move it back by a shift
        // from before.
        LaunchedEffect(arranging.value, turningWindow) { if (arranging.value || turningWindow) sheetShift[0] = 0 }
        val sheetOpen = state.quickActions.open
        val sheetTab = state.quickActions.tab
        val sheetTarget = sheetWidth(sheetOpen, sheetTab, state.quickActions.widths)
        val lastSheet = remember { SheetRun(false, sheetTab) }
        LaunchedEffect(sheetOpen, sheetTab, sheetTarget, held, turningWindow) {
            // While the window grows, shrinks, turns or is arranged its bounds are the animation's: a base taken now would be
            // pinned back on every frame below (the window jumped to where it sat before it was placed). Runs again
            // once it ends.
            if (held || turningWindow) return@LaunchedEffect
            // Same open tab as the last run: only its width changed, by the drag bar.
            val resized = sheetOpen && lastSheet.open && lastSheet.tab == sheetTab
            lastSheet.open = sheetOpen
            lastSheet.tab = sheetTab
            if (windowState.placement != WindowPlacement.Floating) {
                // A maximized or fullscreen window is never resized here; forget any growth from before.
                sheetGrowth.snapTo(0f)
                sheetFromStage[0] = 0f
                sheetShift[0] = 0
                pinnedStage = null
                return@LaunchedEffect
            }
            if (resized) {
                // The bar moved: the window keeps its size, the sheet's new width comes out of the stage. If this cut
                // an open or tab switch short, the window keeps what it has grown so far.
                sheetFromStage[0] = draggedSplit(sheetGrowth.value.dp, sheetTarget).fromStage.value
                lastWindowSize[0] = handle.size // whatever the cut-short animation grew, the user did not
                pinnedStage = null
                return@LaunchedEffect
            }
            // From the window as it is now: the user may have moved or resized it while the sheet was open.
            val base = sheetBaseBounds(handle.bounds, sheetGrowth.value.roundToInt(), sheetShift[0])
            // An unknown screen sets no limit: the window grows in place.
            val screen = handle.screen()?.bounds ?: java.awt.Rectangle(base.x, base.y, Int.MAX_VALUE / 4, base.height)
            val screenRight = screen.x + screen.width
            val split = sheetSplit(
                sheetTarget, sheetTab, (stage.width / density.density).dp,
                SheetSplit(sheetGrowth.value.dp, sheetFromStage[0].dp), (screen.width - base.width).dp,
            )
            val target = split.growth.value
            // The stage's pin moves with the window by what it gets back (or gives up), so the image resizes along.
            val pinFrom = stage.width
            val pinTo = pinFrom + ((sheetFromStage[0] - split.fromStage.value) * density.density).roundToInt()
            sheetFromStage[0] = split.fromStage.value
            pinnedStage = pinFrom
            // macOS: AppKit animates the window frame along the same curve and duration as the sheet (sheetWidthSpec).
            val growing = target > sheetGrowth.value
            val nativeFrame = handle.nsWindow?.let { ns ->
                { to: java.awt.Rectangle ->
                    animateMacFrame(
                        ns, to, if (growing) OPEN_MILLIS else CLOSE_MILLIS,
                        if (growing) EMPHASIZED_DECELERATE_CURVE else EMPHASIZED_ACCELERATE_CURVE, screenGeometry,
                    )
                }
            }
            growForSheet(
                handle, sheetGrowth, base, target, sheetWidthSpec(sheetGrowth.value.dp, target.dp), screenRight, nativeFrame,
            ) { shift, progress ->
                sheetShift[0] = shift
                pinnedStage = pinFrom + ((pinTo - pinFrom) * progress).roundToInt()
            }
            pinnedStage = pinTo
            // Keep the pin until the native window has shrunk, or the stage widens for a frame.
            var frames = 0
            while (handle.size.width > base.width + target.roundToInt() + 1 && frames++ < 30) withFrameNanos { }
            // Grown for the sheet, not by the user: nothing for the aspect lock. The height from before the animation,
            // so a height the user dragged meanwhile is still seen as a resize.
            lastWindowSize[0] = IntSize(handle.size.width, base.height)
            pinnedStage = null // not when cancelled: a reversed toggle keeps the pin through its own animation
        }

        // Collected with the window's lifecycle (in here, not above, where the lifecycle is the application's): a
        // minimized mirror stops invalidating its canvas until it is restored. Read only at draw time by the stage.
        val frame = session.frames.collectAsStateWithLifecycle()

        ScrcpyViewerTheme {
            // Drops anywhere on the window but the sheet install / push (COPY only, see fileDropTarget).
            Box(Modifier.fillMaxSize().fileDropTarget(transfers, overSheet).followGlow(followStrip.role is FollowRole.Follower, reduceMotion)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    CompositionLocalProvider(
                        LocalSnackbarHostState provides snackbar, LocalSheetFocus provides sheetFocus, LocalMirrorWindowHandle provides handle,
                    ) {
                    MirrorContent(
                        state = state,
                        rotation = rotation,
                        frame = frame,
                        readouts = readouts,
                        quickActionsPanelState = { quickActions.uiState.copy(filesTransfersRunning = transfers.runningCount) },
                        showTopStrip = false, // drawn by the window's title bar
                        latestFrame = { session.frames.value },
                        onZoom = applyZoom,
                        onAction = { action ->
                            when (action) {
                                MirrorAction.Screenshot -> takeScreenshot()
                                MirrorAction.Record -> toggleRecording()
                                // Off the UI thread where the picker does not pump it (onPickerThread); back on it to start.
                                // One picker at a time (PickerGuard), queued on the transfers current when it closes.
                                MirrorAction.InstallApk -> picker.launch(uiScope) { pickAndStart({ currentTransfers }) { transferDialogs.chooseApks() } }
                                MirrorAction.PushFile -> picker.launch(uiScope) { pickAndStart({ currentTransfers }, transferDialogs::chooseFiles) }
                                MirrorAction.QuickActions -> quickActions.toggleSheet()
                                else -> {
                                    if (action == MirrorAction.Rotate) rotation.pressed()
                                    action.messages().let { send(it); follow.send(it) }
                                }
                            }
                        },
                        onReconnect = { controller.reconnect(serial) },
                        onPointer = {
                            when {
                                "no-control" in e -> Unit
                                capture != null -> capture.pointer(it, handle, viewSize, density.density, stageBounds, viewOrigin[0])
                                else -> {
                                    val forward = { ev: androidx.compose.ui.input.pointer.PointerEvent ->
                                        clickIndicator?.onPointer(ev, monotonicMillis())
                                        val msgs = mapper.pointer(ev)
                                        send(msgs)
                                        follow.send(msgs)
                                    }
                                    // Layout picks on a click while its tab shows; drags, the wheel and keys still reach the phone.
                                    val ui = quickActions.uiState
                                    if (inspect != null && inspectMap != null && ui.open && ui.tab == SheetTab.Inspect &&
                                        com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Layout in inspect.on.value
                                    ) {
                                        val at = it.changes.firstOrNull()?.position ?: Offset.Zero
                                        if (it.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) inspect.hovered.value = null
                                        when (val d = pickGate.onEvent(it.pickInput(), at, it)) {
                                            is com.programmersbox.scrcpyviewer.ui.mirror.inspect.PickDecision.Pick -> inspectMap.nodeAt(d.at)?.let { node -> inspect.picked.value = node }
                                            is com.programmersbox.scrcpyviewer.ui.mirror.inspect.PickDecision.Hover -> {
                                                inspect.hovered.value = inspectMap.nodeAt(d.at)
                                                forward(it)
                                            }
                                            is com.programmersbox.scrcpyviewer.ui.mirror.inspect.PickDecision.Forward -> d.events.forEach(forward)
                                            com.programmersbox.scrcpyviewer.ui.mirror.inspect.PickDecision.Hold -> Unit
                                        }
                                    } else {
                                        pickGate.reset()
                                        inspect?.hovered?.value = null
                                        forward(it)
                                    }
                                }
                            }
                        },
                        onInputDetached = {
                            pickGate.reset()
                            if ("no-control" !in e) {
                                clickIndicator?.release(monotonicMillis())
                                val msgs = mapper.releaseButtons()
                                send(msgs)
                                // Followers got the press only from the SDK mouse (onPointer above).
                                if (capture == null) follow.send(msgs)
                            }
                        },
                        onViewSize = { viewSize = it },
                        onStageSize = { stage = it },
                        onStageCovered = stageCover::update,
                        onQuickAction = quickActions::onEvent,
                        pinnedStageWidth = pinnedStage,
                        wake = readWake,
                        shellConsole = quickActions.console,
                        filesTab = filesTab,
                        logcat = quickActions.logcat,
                        links = quickActions.links,
                        send = quickActions.send,
                        database = quickActions.database,
                        network = quickActions.network,
                        inspect = inspect,
                        macrosTab = macrosTab,
                        onInspectTap = { node ->
                            val at = inspectMap?.centerOf(node)
                            if ("no-control" !in e && at != null) {
                                val msgs = mapper.press(at, androidx.compose.ui.input.pointer.PointerButton.Primary) +
                                    mapper.release(at, androidx.compose.ui.input.pointer.PointerButton.Primary)
                                send(msgs)
                                follow.send(msgs)
                            }
                        },
                        onStageBounds = { stageBounds = it },
                        onViewOrigin = {
                            viewOrigin[0] = it
                            if (viewOriginState != it) viewOriginState = it
                        },
                        clickIndicator = clickIndicator,
                        followIndicator = followRings,
                        onSheetBounds = { sheetBounds[0] = it },
                        screenshotButton = cameraButton,
                        stageOverlay = {
                            if (inspect != null && inspectMap != null && (layoutOn || a11yPins)) {
                                // The frame's size is state: a rotation places the boxes again.
                                inspectFrameSize
                                // The view's corner in the stage: the zoomed canvas can sit off the stage's corner. State,
                                // so the boxes follow the stage as a zoomed canvas scrolls.
                                val shift = stageBounds?.let { viewOriginState - it.topLeft } ?: Offset.Zero
                                // Read so a resize places the boxes again.
                                viewSize
                                val rectOf = { b: com.programmersbox.scrcpyviewer.inspect.Bounds -> inspectMap.viewRect(b)?.translate(shift) }
                                if (layoutOn) InspectOverlay(inspect, rectOf = rectOf, motion = !reduceMotion)
                                if (a11yPins) A11yPins(inspect, rectOf, motion = !reduceMotion)
                            }
                            // Over the mirror whatever tab is open; drawn here, so never in screenshots or recordings.
                            if (inspect != null && perfOn) PerfHud(inspect.perf, motion = !reduceMotion)
                            ScreenshotFlash(screenshotFlash, motion = !reduceMotion)
                            ScreenshotThumbnail(
                                thumbnail,
                                motion = !reduceMotion,
                                onCopy = { file ->
                                    withContext(Dispatchers.IO) { ImageClipboard.copyPng(file) }
                                        .onFailure { notify("Saved, but could not copy the image: ${it.message ?: it}") }
                                        .isSuccess
                                },
                                onReveal = { file -> revealInFolder(file) },
                                onOpen = { file -> openExternally(file.toString()) },
                                dragStarter = screenshotDragStarter,
                                onShareFailed = ::notify,
                                modifier = Modifier.align(Alignment.BottomEnd),
                                // Dropped back on this window it would be pushed to the device: the drop targets refuse it.
                                onOsDrag = { transfers.draggingOut = it },
                                onEdit = { markupEditor.open(it, editButton.current()) },
                                editButton = editButton,
                                card = thumbnailCard,
                                onExportGif = { gifWindows.open(it, gifButton.current()) },
                                gifButton = gifButton,
                            )
                        },
                    )
                    }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 80.dp, bottom = 44.dp))
                // An AI agent's "Let <tool> control capture?": in this window whatever tab is open, sheet or not.
                quickActions.network?.let { com.programmersbox.scrcpyviewer.ui.mirror.network.AgentPromptDialog(it) }
                // The repro save sheet, over this window.
                reproSheet?.let { sheet ->
                    com.programmersbox.scrcpyviewer.repro.ui.ReproSaveSheet(
                        sheet, model,
                        onSave = {
                            val saver = reproSaver ?: return@ReproSaveSheet
                            sheet.phase = com.programmersbox.scrcpyviewer.repro.ui.SavePhase.Saving
                            reproScope.launch {
                                saveRepro(
                                    sheet, saver, serial, model, captureRegistry, { Screenshot.copyLatest { session.frames.value } },
                                    bugReportJobs.finished, bugReportJobs.jobs,
                                ) {
                                    val d = currentDevice
                                    d != null && bugReportJobs.start(d, com.programmersbox.scrcpyviewer.bugreport.ReportOrigin.MirrorTile) is
                                        com.programmersbox.scrcpyviewer.bugreport.StartResult.Started
                                }
                            }
                        },
                        onClose = { reproSheet = null },
                        onTurnOn = { mainWindowRequests.showSettings("Repro") },
                        onOpen = { file -> reproWindows?.open(file) },
                    )
                }
                // Record trace, for this phone. A recording started here reports its end here, not in the main window.
                RecordTraceDialogHost(
                    traceDialog, traceRecordJobs,
                    onDone = mainWindowRequests::landRecordedTrace,
                    onShowing = { mainWindowRequests.showingRecording(traceDialog, it) },
                    onStarted = { mainWindowRequests.recordStartedIn(traceDialog, it) },
                )
            }
        }
    }
    // Logcat's own window, while it is out: part of this window's composition, so it closes with it.
    quickActions.logcat?.let { LogcatWindow(it, model, theme, onOpenReport = openReport) }
    quickActions.database?.let {
        DatabaseWindow(it, model, theme, onOpenReport = openReport) { quickActions.onEvent(QuickActionEvent.ShowDebuggableApps) }
    }
    // Network's own windows, one app each, likewise.
    quickActions.network?.let {
        com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkWindows(it, model, theme, onOpenReport = openReport)
    }
    // The markup editor's own window, likewise. Its keys are its own window's: none reaches the device.
    MarkupEditorWindow(
        markupEditor, model, theme,
        animate = animate,
        motion = !reduceMotion,
        near = { windowHandle?.bounds },
        thumbnail = { thumbnailCard.current()?.takeIf { thumbnail.shown.value != null } },
        // Failures show in the editor window (it stays open); "Saved …" here, where the editor closes into the thumbnail.
        onCopy = { shot, marks, say ->
            copyMarked(shot, marks, ImageClipboard::copyPng) // the copy blocks up to 5 s: on IO in there
                .onFailure { say("Could not copy the image: ${it.message ?: it}") }
                .isSuccess
        },
        onSave = { shot, marks, say -> saveMarkedShot(shot, marks, thumbnail, ::notify, failed = say) },
        leases = thumbnail,
        screenGeometry = screenGeometry,
        onOpenReport = openReport,
    )
    // The recordings' Export GIF windows, likewise: they go (exports cancelled) with this window.
    GifExportWindows(
        gifWindows, model, theme,
        animate = animate,
        motion = !reduceMotion,
        near = { windowHandle?.bounds },
        thumbnail = { thumbnailCard.current()?.takeIf { thumbnail.shown.value != null } },
        export = { input, o, onProgress -> gifExporter.export(input, o, onProgress) },
        frames = recordingFrames::frames,
        onReveal = { file -> revealInFolder(file) },
        notify = ::notify,
        leases = thumbnail,
        screenGeometry = screenGeometry,
        onOpenReport = openReport,
    )
}

/** What the window's sheet-growth effect last ran for; a plain holder, read and written only in that effect. */
private class SheetRun(var open: Boolean, var tab: SheetTab)

/** Stand-ins while a window has no Inspect (no adb). */
private val NO_INSPECT_CHIP = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
private val NO_INSPECT_TOOLS = kotlinx.coroutines.flow.MutableStateFlow(emptySet<com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool>())
private val NO_A11Y_RUN = kotlinx.coroutines.flow.MutableStateFlow<com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yRun>(
    com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yRun.NotChecked,
)
private val NO_A11Y_AUTO = kotlinx.coroutines.flow.MutableStateFlow(false)
