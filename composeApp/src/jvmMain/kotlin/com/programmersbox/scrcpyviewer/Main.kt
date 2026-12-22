package com.programmersbox.scrcpyviewer

import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.withSkin
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboard
import com.programmersbox.scrcpyviewer.ui.common.PcClipboard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.state.appTheme
import com.programmersbox.scrcpyviewer.state.afterShot
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.neonText
import com.programmersbox.scrcpyviewer.ui.window.LastActiveWindow
import com.programmersbox.scrcpyviewer.ui.window.screenRect
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.MainWindowMinSize
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.DeviceTracker
import androidx.compose.runtime.CompositionLocalProvider
import com.programmersbox.scrcpyviewer.ui.mirror.TaoMirrorWindowHandle
import com.programmersbox.scrcpyviewer.ui.mirror.LocalMirrorWindowHandle
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorWindow
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.MirrorWindows
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.WindowArranger
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.App
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.actions.ActionInbox
import com.programmersbox.scrcpyviewer.skins.SkinInbox
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.di.startAppKoin
import com.programmersbox.scrcpyviewer.update.NucleusTaskbarSink
import com.programmersbox.scrcpyviewer.update.TaskbarUpdateIndicator
import com.programmersbox.scrcpyviewer.update.UpdateManager
import com.programmersbox.scrcpyviewer.update.UpdateState
import kotlinx.coroutines.flow.first
import com.programmersbox.scrcpyviewer.files.DragCache
import com.programmersbox.scrcpyviewer.ui.common.ShareFiles
import kotlin.concurrent.thread
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import com.programmersbox.scrcpyviewer.state.LaunchQuitAnimation
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchEffect
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchEntrance
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchHandoff
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchOverlayWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchPhase
import com.programmersbox.scrcpyviewer.ui.window.launch.LocalLaunchEntrance
import com.programmersbox.scrcpyviewer.ui.window.launch.WindowPicture
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.launchEffectNow
import com.programmersbox.scrcpyviewer.ui.window.launch.recordInto
import dev.nucleusframework.application.NucleusWindowBounds
import dev.nucleusframework.application.NucleusWindow
import dev.nucleusframework.taskbarprogress.tao.NucleusTaskbarProgress
import androidx.compose.runtime.SideEffect
import com.programmersbox.scrcpyviewer.ui.window.launch.QuitAnimator
import com.programmersbox.scrcpyviewer.ui.window.launch.LAUNCH_FADE_MILLIS
import com.programmersbox.scrcpyviewer.ui.window.launch.LAUNCH_WATCHDOG_SLACK_MILLIS
import com.programmersbox.scrcpyviewer.ui.window.launch.LaunchMotion
import com.programmersbox.scrcpyviewer.ui.window.launch.launchWatchdog
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import com.programmersbox.scrcpyviewer.ui.window.launch.QuitScrim
import com.programmersbox.scrcpyviewer.di.DataDir
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import com.programmersbox.scrcpyviewer.ui.devices.DeviceSelection
import com.programmersbox.scrcpyviewer.ui.devices.canMirror
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.telemetry.CrashCapture
import com.programmersbox.scrcpyviewer.telemetry.ReportWindowCrashes
import com.programmersbox.scrcpyviewer.telemetry.NativeCrashScanner
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import com.programmersbox.scrcpyviewer.ui.tray.ScrcpyTray
import com.programmersbox.scrcpyviewer.ui.tray.TrayCommands
import com.programmersbox.scrcpyviewer.ui.tray.withMaterialLook
import com.programmersbox.scrcpyviewer.ui.tray.trayIconFiles
import com.programmersbox.scrcpyviewer.ui.tray.popup.TrayPopup
import com.programmersbox.scrcpyviewer.ui.tray.popup.TrayPopupController
import com.programmersbox.scrcpyviewer.ui.mirror.follow.InputFollowing
import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.ui.bugreport.MainMenuButton
import com.programmersbox.scrcpyviewer.ui.bugreport.isOpenReportKey
import com.programmersbox.scrcpyviewer.ui.bugreport.takeBugReportInMainWindow
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelRoute
import com.programmersbox.scrcpyviewer.ui.tray.TrayBugReports
import com.programmersbox.scrcpyviewer.agent.AgentServer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.programmersbox.scrcpyviewer.ui.bugreport.RawTextWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindow
import com.programmersbox.scrcpyviewer.ui.traces.TraceWindow
import com.programmersbox.scrcpyviewer.traces.TraceWindows
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows
import com.programmersbox.scrcpyviewer.ui.skins.editor.SkinEditorWindow
import com.programmersbox.scrcpyviewer.traces.record.TraceLeftovers
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.AppDataDir
import com.programmersbox.scrcpyviewer.open.OpenFileHandoff
import com.programmersbox.scrcpyviewer.open.OsOpenedFiles
import com.programmersbox.scrcpyviewer.open.reproArgs

fun main(args: Array<String>) {
    // Nucleus 3 sends macOS trackpad scrolling as PanStart/PanMove/PanEnd instead of Scroll. The mirror forwards only
    // Scroll to the device (InputMapper, PointerCapture) and Shift+scroll pans a zoomed stage, so keep Scroll. Set
    // before any window exists: Nucleus reads it once. A -D on the command line still wins.
    if (System.getProperty("nucleus.tao.trackpadPanEvents") == null) System.setProperty("nucleus.tao.trackpadPanEvents", "false")
    // A repro double-clicked in Explorer or a Linux file manager starts a new copy: when one is already running, hand
    // the file to it and exit. A development run neither hands off nor claims, like single instance below.
    val launchRepros = reproArgs(args)
    val handoff = OpenFileHandoff(AppDataDir.root().resolve("open-inbox"))
    val devRun = System.getProperty("scrcpyviewer.devLabel") != null
    if (!devRun && handoff.handOff(launchRepros)) return
    launchRepros.forEach(OsOpenedFiles::offer)
    // First, so a crash anywhere is reported: Telemetry is set below, once Koin has built it.
    val crashTelemetry = AtomicReference<Telemetry?>(null)
    CrashCapture.install(crashTelemetry::get)
    // Files a crashed or killed run left in the Files tab's cache (drags, opened files, APKs being installed).
    thread(name = "drag-cache-sweep", isDaemon = true) { DragCache().sweep() }
    // Files handed to the share sheet in an earlier run.
    thread(name = "share-cache-sweep", isDaemon = true) { ShareFiles.clearStale() }
    val koin = startAppKoin()
    koin.get<ActionInbox>().start(koin.get<AppScope>())
    // The AI agent server: listens while Settings › AI has it on (off by default), restarts when its settings change.
    koin.get<AgentServer>().followSettings(koin.get<AppScope>())
    val appSettings = koin.get<AppSettings>()
    val skins = koin.get<SkinRepository>().also { it.start() }
    // After the skins scan, so a skin waiting in the inbox sees the samples it extends.
    koin.get<SkinInbox>().start(koin.get<AppScope>())
    val mirrorController = koin.get<MirrorController>()
    val adbClient = koin.get<AdbClient>()
    val updateManager = koin.get<UpdateManager>()
    val actionsNavigation = koin.get<ActionsNavigation>()
    val mainWindowRequests = koin.get<MainWindowRequests>()
    val mirrorRequests = koin.get<MirrorRequests>()
    val deviceOptions = koin.get<DeviceOptionsStore>()
    val deviceSelection = koin.get<DeviceSelection>()
    val mirrorWindows = koin.get<MirrorWindows>()
    val arranger = koin.get<WindowArranger>()
    val inputFollowing = koin.get<InputFollowing>()
    // Now, before any bug report job can finish: it opens finished reports, and those are not replayed.
    val bugReportWindows = koin.get<BugReportWindows>()
    val reproWindows = koin.get<com.programmersbox.scrcpyviewer.repro.open.ReproWindows>()
    if (!devRun) handoff.claim()
    handoff.watch(koin.get<AppScope>(), OsOpenedFiles::offer)
    koin.get<AppScope>().launch(Dispatchers.Main) { OsOpenedFiles.files.collect(reproWindows::open) }
    val traceWindows = koin.get<TraceWindows>()
    val skinEditorWindows = koin.get<SkinEditorWindows>()
    val bugReportCacheDir = koin.get<BugReportCacheDir>()
    val bugReportJobs = koin.get<BugReportJobs>().also { it.installShutdownHook() }
    // Quitting leaves no live layout forward on the phones.
    koin.get<com.programmersbox.scrcpyviewer.inspect.live.LiveLayout>().installShutdownHook()
    // A trace recording stops with the app and its phone is cleaned, like a bug report.
    val traceRecordJobs = koin.get<TraceRecordJobs>().also { it.installShutdownHook() }
    // A phone that went away mid-trace (or an app killed while recording) is cleaned when it next connects.
    TraceLeftovers(koin.get<DeviceTracker>().devices, traceRecordJobs::cleanLeftovers, koin.get<AppScope>()).start()
    // Reports started from the tray popup; their failures show in its rows, since the main window may be closed.
    val trayBugReports = TrayBugReports({ d, origin -> bugReportJobs.start(d, origin) }, bugReportJobs.finished, koin.get<AppScope>())
    val telemetry = koin.get<Telemetry>().also {
        crashTelemetry.set(it)
        it.start()
    }
    trackLaunch(telemetry, appSettings.firstLaunch, appSettings.settings.value, updateManager.updatedFrom)
    // Native crashes of earlier runs: reported when crash reports are on, their logs deleted either way. Not in a
    // build without a key, so a dev run leaves its crash logs for the developer.
    if (telemetry.enabled) {
        koin.get<AppScope>().launch(Dispatchers.IO) { NativeCrashScanner.forThisProcess().reportAndDelete(telemetry) }
    }
    // Fixed files the native tray reads (see trayIconFiles); without them the app runs with no tray icon.
    val trayIcons = runCatching { trayIconFiles(koin.get<DataDir>().path.resolve("tray")) }
        .onFailure { System.getLogger("scrcpyviewer.Tray").log(System.Logger.Level.WARNING, "No tray icon files", it) }
        .getOrNull()
    // Single instance off: a dev run next to the installed app must not hand off to it and exit.
    nucleusApplication(args, enableSingleInstance = false) {
        // A repro opened from Finder (or a link) while running: Tao hands it over as a file: deep link.
        remember { onDeepLink(OsOpenedFiles::offerUri) }
        // Composition runs on the UI thread: from now on a crash there is queued without blocking it.
        remember { CrashCapture.markUiThread() }
        val settings by appSettings.settings.collectAsState()
        val skinEntries by skins.entries.collectAsState()
        // Every window draws this theme: under Custom, the picked skin (its last good look while the file is broken).
        val appTheme = remember(settings, skinEntries) { settings.appTheme.withSkin(skins, settings.customSkin) }
        val mirrors by mirrorController.open.collectAsState()
        val backgroundMirrors by mirrorController.background.collectAsState()
        val reports by bugReportWindows.open.collectAsState()
        val repros by reproWindows.open.collectAsState()
        val rawWindows by bugReportWindows.raw.collectAsState()
        val loadedReports by bugReportWindows.loaded.collectAsState()
        val traceWindowsOpen by traceWindows.open.collectAsState()
        val skinEditorsOpen by skinEditorWindows.open.collectAsState()
        // Launch: the settings saved by the last run pick the effect, once.
        // A fade launch stays hidden until its opacity is 0 (macOS), so it never shows one opaque frame first.
        val launch = remember { LaunchHandoff(launchEffectNow(settings, fullscreen = false), hideForFade = Os.isMac) }
        val picture = remember { WindowPicture() }
        var mainWindow by remember { mutableStateOf<NucleusWindow?>(null) }
        // Quit: the chosen animation plays after the sessions close (AppShutdown's animateOut).
        val quit = remember { QuitAnimator(picture) { mainWindow?.boundsOnScreen() } }
        // Icon unfold's launch fades the device rows up in a stagger once the real window shows.
        val entrance = remember {
            (launch.effect as? LaunchEffect.Overlay)?.takeIf { it.anim == LaunchQuitAnimation.IconUnfold }
                ?.let { LaunchEntrance(launch.realVisible) }
        }
        // A downloaded update installs after the sessions close, off the UI thread, before the app exits.
        val shutdown = remember {
            AppShutdown(
                mirrorController, exit = ::exitApplication, install = updateManager::installPending,
                animateOut = quit::play, telemetry = telemetry, stopBugReports = { runCatching { bugReportJobs.shutdown() }; traceRecordJobs.shutdown() },
                captures = koin.get<CaptureRegistry>(), stopAgentServer = koin.get<AgentServer>()::stop,
            )
        }
        val shutdownState by shutdown.state.collectAsState()
        // A quit the user asks for: skin editors with unsaved edits ask first, and a Cancel there stops it.
        val requestQuit = remember { { skinEditorWindows.requestQuit(shutdown::request) } }
        // The tray icon, its menu and popup: in the application scope, so they live as long as the app (closing the main
        // window still quits).
        // It goes once quitting starts, so nothing opens a mirror while the sessions close.
        if (settings.showTrayIcon && trayIcons != null && shutdownState == AppShutdown.State.Running) {
            val trayCommands = remember {
                TrayCommands(
                    mirrorRequests = mirrorRequests,
                    mainWindow = mainWindowRequests,
                    canMirror = { serial ->
                        mirrorController.devices.value.firstOrNull { it.serial == serial }?.let(deviceOptions::canMirror) == true
                    },
                    focus = mirrorController::focus,
                    select = deviceSelection::select,
                    quit = requestQuit,
                    // Focus from the menu bar arranges around the mirror window focused last.
                    arrange = { layout -> arranger.apply(layout, focus = mirrorWindows.lastFocused.value) },
                    keepTiled = arranger::setKeepTiled,
                    useMaterialLook = { appSettings.update { it.withMaterialLook() } },
                    takeBugReport = { serial ->
                        mirrorController.devices.value.firstOrNull { it.serial == serial }?.let(trayBugReports::start)
                    },
                )
            }
            // Left-click opens the popup; the right-click menu is fixed.
            val popup = remember { TrayPopupController() }
            ScrcpyTray(trayIcons, onAction = { trayCommands.dispatch(it, null) }, onIconClick = popup::iconClicked,
                customLook = ThemeStyle.fromName(settings.themeStyle) == ThemeStyle.Custom)
            TrayPopup(
                popup, appTheme, settings.afterShot, mirrorController, mirrorWindows, arranger,
                inputFollowing, trayCommands, bugReportJobs.jobs, trayBugReports.failures,
            )
        }
        // Cmd+Q, the app menu's Quit and the Dock's go through the shutdown too (MacQuitHook).
        DisposableEffect(Unit) {
            shutdown.installQuitHandler(requestQuit)
            onDispose { }
        }
        LaunchedEffect(shutdownState) {
            if (shutdownState is AppShutdown.State.ShuttingDown) {
                // A quit during the launch animation: the real window takes over at once, with all its rows.
                launch.cancel()
                entrance?.skip()
                quit.begin(
                    launchEffectNow(
                        appSettings.settings.value,
                        fullscreen = mainWindow?.isFullscreen == true,
                        minimized = mainWindow?.isMinimized == true,
                    ),
                    sessionsOpen = mirrorController.open.value.isNotEmpty(),
                )
            }
            shutdown.run()
        }
        // Checks on launch, then every 6 hours while the app runs.
        LaunchedEffect(Unit) { updateManager.checkPeriodically() }
        // A downloaded update installs once the app has shut down (installPending in the shutdown above).
        LaunchedEffect(Unit) {
            updateManager.state.first { it is UpdateState.Installing }
            shutdown.request()
        }
        val shuttingDown = shutdownState as? AppShutdown.State.ShuttingDown
        val launchEffect = launch.effect
        val realVisible by launch.realVisible.collectAsState()
        val overlayOpen by launch.overlayOpen.collectAsState()
        var launchPicture by remember { mutableStateOf<ImageBitmap?>(null) }
        var mainBounds by remember { mutableStateOf<NucleusWindowBounds?>(null) }
        // Whatever stalls the overlay or the fade, the window shows in the end.
        LaunchedEffect(Unit) {
            val animMs = when (launchEffect) {
                is LaunchEffect.Overlay -> LaunchMotion.durationMs(launchEffect.anim, LaunchPhase.Launch)
                LaunchEffect.Fade -> LAUNCH_FADE_MILLIS
                LaunchEffect.None -> return@LaunchedEffect
            }
            launchWatchdog(launch, animMs + LAUNCH_WATCHDOG_SLACK_MILLIS)
            if (launchEffect == LaunchEffect.Fade && shutdown.state.value == AppShutdown.State.Running) {
                // A fade that never ran would leave the window shown but see-through.
                launch.fadeReady()
                mainWindow?.let { setWindowAlpha(it, 1f) }
            }
        }
        AppWindow(
            onCloseRequest = requestQuit,
            title = appTitle(),
            theme = appTheme,
            // Quitting with the overlay keeps the window up (dimmed while sessions close) until the overlay covers it;
            // the fade keeps it until it has faded; otherwise it goes at once, as it always has.
            visible = realVisible && (shuttingDown == null || (quit.keepsWindow && !quit.hidden) || !quit.faded),
            titleBar = { MainTitle() },
            // The ⋮ menu: Open bug report…, Take bug report and Record trace on each connected device, Settings….
            titleBarEnd = {
                val devices by mirrorController.devices.collectAsState()
                MainMenuButton(
                    devices,
                    onOpenReport = mainWindowRequests::openBugReportFile,
                    onTakeReport = { takeBugReportInMainWindow(bugReportJobs, it, mainWindowRequests) },
                    onSettings = { mainWindowRequests.show(TopLevelRoute.Settings) },
                    modifier = Modifier.padding(horizontal = 6.dp),
                    // App opens its record dialog for that phone, over whichever screen is up.
                    onRecordTrace = { mainWindowRequests.showRecordTraceDialog(it.serial) },
                    onOpenRepro = mainWindowRequests::openReproFile,
                )
            },
            minSize = MainWindowMinSize,
            // ⌘⇧O (Ctrl+Shift+O): App shows the picker, as the title bar menu's Open bug report… does.
            onPreviewKeyEvent = { event ->
                isOpenReportKey(event).also { if (it && event.type == KeyEventType.KeyDown) mainWindowRequests.openBugReportFile() }
            },
        ) {
            SideEffect { mainWindow = nucleusWindow }
            // A background check that finds a release bounces the Dock icon / flashes the taskbar button once;
            // downloads show a bar on it.
            if (remember { NucleusTaskbarProgress.isAvailable() }) {
                val sink = remember(nucleusWindow) { NucleusTaskbarSink(nucleusWindow) }
                val indicator = remember(sink) { TaskbarUpdateIndicator(sink) }
                LaunchedEffect(indicator) { indicator.run(updateManager, nucleusWindow.focusFlow) }
                DisposableEffect(sink) { onDispose { sink.hide() } }
            }
            if (quit.effect == LaunchEffect.Fade) {
                LaunchedEffect(Unit) {
                    fadeWindow(nucleusWindow, from = 1f, to = 0f)
                    quit.fadeFinished()
                }
            }
            // Where the overlay goes, once the (still hidden) window exists; then a picture of its first frames.
            LaunchedEffect(Unit) {
                if (!overlayOpen) return@LaunchedEffect
                mainBounds = nucleusWindow.boundsOnScreen()
                withFrameNanos { }
                launchPicture = picture.capture()
                if (mainBounds == null) launch.cancel() // nowhere to draw: show the window as before
            }
            // The overlay closes once the real window has drawn since it was shown.
            LaunchedEffect(realVisible) {
                if (!realVisible) return@LaunchedEffect
                withFrameNanos { }
                withFrameNanos { }
                launch.realWindowDrew()
            }
            if (launchEffect == LaunchEffect.Fade) {
                // The window exists (hidden): make it see-through, show it, then fade it in.
                LaunchedEffect(Unit) {
                    setWindowAlpha(nucleusWindow, 0f)
                    launch.fadeReady()
                    withFrameNanos { }
                    fadeWindow(nucleusWindow, from = 0f, to = 1f)
                }
            }
            // A mirror window asked for the Actions screen: App selects the tab, this brings the window forward.
            LaunchedEffect(actionsNavigation) {
                actionsNavigation.requests.collect { bringToFront(nucleusWindow) }
            }
            // The tray menu's Open / Settings…: App selects the destination, this brings the window forward.
            LaunchedEffect(mainWindowRequests) {
                mainWindowRequests.requests.collect { bringToFront(nucleusWindow) }
            }
            // Device clipboard sync and the mirror paste go through Compose's clipboard, bound here.
            val clipboard = LocalClipboard.current
            val clipboardScope = rememberCoroutineScope()
            val pcClipboard = remember { koin.get<PcClipboard>() }
            LaunchedEffect(clipboard) { pcClipboard.bind(clipboard, clipboardScope) }
            // The Mirror buttons' screen bounds (mirrorOrigin) are read through it.
            val handle = remember(nucleusWindow) { TaoMirrorWindowHandle(nucleusWindow, koin.get<ScreenGeometry>()) }
            // Arrange mirror windows lays them out on the screen the main window is on.
            DisposableEffect(handle) {
                val windows = koin.get<MirrorWindows>()
                val bounds: () -> java.awt.Rectangle? = { handle.bounds.takeIf { it.width > 0 && it.height > 0 } }
                windows.mainWindowBounds = bounds
                onDispose { if (windows.mainWindowBounds === bounds) windows.mainWindowBounds = { null } }
            }
            CompositionLocalProvider(LocalMirrorWindowHandle provides handle, LocalLaunchEntrance provides entrance) {
                Box(Modifier.fillMaxSize().recordInto(picture)) { App() }
            }
            QuitScrim(visible = quit.dimmed, finishingRecording = shuttingDown?.finishingRecording == true)
        }
        val bounds = mainBounds
        if (overlayOpen && launchEffect is LaunchEffect.Overlay && bounds != null) {
            LaunchOverlayWindow(
                position = WindowPosition(bounds.x.dp, bounds.y.dp),
                size = DpSize(bounds.width.dp, bounds.height.dp),
                anim = launchEffect.anim,
                phase = LaunchPhase.Launch,
                picture = { launchPicture },
                theme = appTheme,
                onEnd = launch::overlayEnded,
            )
        }
        quit.playing?.let { play ->
            LaunchOverlayWindow(
                position = WindowPosition(play.bounds.x.dp, play.bounds.y.dp),
                size = DpSize(play.bounds.width.dp, play.bounds.height.dp),
                anim = play.anim,
                phase = LaunchPhase.Quit,
                picture = { play.picture },
                theme = appTheme,
                onFirstFrame = quit::overlayFirstFrame,
                onEnd = quit::overlayEnded,
            )
        }
        // Background sessions (agents driving a phone with no window) get no window.
        for ((serial, session) in mirrors - backgroundMirrors) {
            key(serial) {
                MirrorWindow(serial, session, mirrorController, appTheme, settings.captureDir, afterScreenshot = settings.afterShot, animate = settings.animateMirrorWindows, adb = adbClient)
            }
        }
        // One window per open repro; they close with the app.
        for (r in repros) {
            key(r.id) {
                com.programmersbox.scrcpyviewer.repro.open.ReproWindow(
                    r, appTheme, windows = reproWindows,
                    opener = { LastActiveWindow.bounds() ?: mainWindow?.screenRect() },
                ) { reproWindows.close(r) }
            }
        }
        // One window per open bug report; they close with the app.
        for (r in reports) {
            key(r.zip) {
                ReportWindow(
                    r, r.cascade, appTheme, windows = bugReportWindows, cacheDir = bugReportCacheDir,
                    // The window it was opened from (focused last), else the main window: it opens on that screen.
                    opener = { LastActiveWindow.bounds() ?: mainWindow?.screenRect() },
                ) { bugReportWindows.close(r.zip) }
            }
        }
        // One window per open trace, each holding its own loaded trace; they close with the app.
        for (t in traceWindowsOpen) {
            // By cascade too: a trace opened again while its window fades out gets a new window.
            key(t.key, t.cascade) {
                TraceWindow(
                    t, appTheme, windows = traceWindows,
                    // The window it was opened from (focused last), else the main window: it opens on that screen.
                    opener = { LastActiveWindow.bounds() ?: mainWindow?.screenRect() },
                ) { traceWindows.closed(t) }
            }
        }
        // One editor window per open skin, each with its own draft; they close with the app, after a quit asks each one
        // with unsaved edits (requestQuit).
        for (e in skinEditorsOpen) {
            // By cascade alone (one per window): a skin opened again while its window fades out gets a new window, and
            // Duplicate to edit changes a window's id without rebuilding it.
            key(e.cascade) {
                SkinEditorWindow(
                    e, appTheme, windows = skinEditorWindows,
                    // The window it was opened from (focused last), else the main window: it opens on that screen.
                    opener = { LastActiveWindow.bounds() ?: mainWindow?.screenRect() },
                ) { skinEditorWindows.closed(e) }
            }
        }
        // One raw text window per file per report; they close with their report.
        for (r in rawWindows) {
            key(r.zip, r.entry) {
                val device = loadedReports[r.zip]?.deviceName ?: r.zip.fileName.toString()
                RawTextWindow(r, device, appTheme, windows = bugReportWindows) { bugReportWindows.closeRaw(r.zip, r.entry) }
            }
        }
        if (shuttingDown?.finishingRecording == true && !quit.keepsWindow) FinishingRecordingWindow(appTheme)
    }
    // nucleusApplication never returns: the Tao backend calls System.exit once its event loop ends. Shutdown work
    // belongs in AppShutdown, not here.
}

/**
 * The main window's custom title bar: app icon on Windows (macOS and Linux show none), then the name. As wide as its
 * content, so the bar keeps it where it always was: at the start on macOS and Windows, centred on Linux. The ⋮ menu
 * goes in the bar's end slot (AppWindow's `titleBarEnd`), outside this.
 */
@Composable
internal fun MainTitle() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (Os.isWindows) {
            Image(AppIcon.painter, contentDescription = null, Modifier.padding(start = 12.dp, end = 8.dp).size(16.dp))
        }
        // Neon themes light the app name up in the glow color.
        Text(appTitle(), style = neonText(MaterialTheme.typography.titleSmall, MaterialTheme.colorScheme.primary))
    }
}

/** Shown while quitting waits for recorders to write their trailers. It cannot be closed. */
@Composable
private fun NucleusApplicationScope.FinishingRecordingWindow(theme: AppTheme) = ScrcpyViewerTheme(theme) {
    // Its Compose exceptions are reported (CrashCapture).
    ReportWindowCrashes {
        MaterialDecoratedWindow(
            onCloseRequest = {},
            title = "Scrcpy Vwr",
            icon = AppIcon.painter,
            state = rememberWindowState(size = DpSize(340.dp, 120.dp), position = WindowPosition(Alignment.Center)),
            resizable = false,
        ) {
            MaterialTitleBar()
            // Tao windows don't inherit composition locals: the theme is provided again.
            ScrcpyViewerTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Row(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Text("Finishing recording…", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/** The launch events: `app_opened`, and `update_installed` on the first launch after an update ([updatedFrom]). */
internal fun trackLaunch(telemetry: Telemetry, firstLaunch: Boolean, settings: Settings, updatedFrom: String?) {
    telemetry.track(TelemetryEvent.AppOpened(firstLaunch, ThemeStyle.fromName(settings.themeStyle).name))
    if (updatedFrom != null) telemetry.track(TelemetryEvent.UpdateInstalled(fromVersion = updatedFrom, toVersion = APP_VERSION))
}
