package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.LoadedReport
import com.programmersbox.scrcpyviewer.bugreport.OpenReport
import com.programmersbox.scrcpyviewer.bugreport.RawTarget
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryData
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.HeatData
import com.programmersbox.scrcpyviewer.bugreport.sections.KeptAwakeData
import com.programmersbox.scrcpyviewer.bugreport.sections.KernelLog
import com.programmersbox.scrcpyviewer.bugreport.sections.MemoryData
import com.programmersbox.scrcpyviewer.bugreport.sections.NetworkData
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportHealth
import com.programmersbox.scrcpyviewer.bugreport.sections.StorageData
import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AllServicesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.BatteryScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.isProtoSource
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.FilesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.HeatScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.KeptAwakeScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.KernelLogScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MemoryScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NetworkScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverviewScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PropertiesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportHealthScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportInfo
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StorageScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RunningScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CpuScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.GraphicsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PowerScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RadiosScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.SetupScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoSite
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.InAppTraceUi
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardActions
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorTool
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashCopyText
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.ShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.badge
import androidx.compose.material.icons.outlined.Share
import java.nio.file.Path
import com.programmersbox.scrcpyviewer.ui.common.rememberCopyAction
import com.programmersbox.scrcpyviewer.ui.common.rememberCopyActionWithMessage
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.common.openWebUrl
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.navigation.SHARED_AXIS_ENTER_DELAY_MILLIS
import com.programmersbox.scrcpyviewer.ui.navigation.SHARED_AXIS_ENTER_MILLIS
import com.programmersbox.scrcpyviewer.ui.navigation.SHARED_AXIS_EXIT_MILLIS
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import dev.nucleusframework.application.LocalNucleusApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.awt.Rectangle
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A report window's size, every time it opens. */
val ReportWindowSize = DpSize(1000.dp, 700.dp)

/** The smallest a report window can be dragged to. */
val ReportWindowMinSize = DpSize(360.dp, 400.dp)

/**
 * "Bug report · <device> · <MMM d, HH:mm>" (month names in [locale], the system's, as other titles); while the report
 * opens, its [fileName] stands in for the device.
 */
fun reportTitle(
    deviceName: String?,
    takenAt: LocalDateTime?,
    fileName: String,
    locale: Locale = Locale.getDefault(),
): String = buildString {
    append("Bug report · ")
    append(deviceName ?: fileName)
    if (deviceName != null && takenAt != null) append(" · ").append(DateTimeFormatter.ofPattern("MMM d, HH:mm", locale).format(takenAt))
}

/**
 * One report's window, 1000 × 700 (less on a smaller screen), at least 360 × 400. It opens on the screen of [opener]
 * (the window it was opened from), centered on it, [offsetIndex] cascade steps (wrapping after 10) down and right,
 * kept inside that screen ([OpenReport.cascade] is the step; see [reportWindowBounds]). It fades in as it opens
 * and out as it closes ([onClose] then removes it). The title bar has the pin for always on top; a second open of the
 * same report ([BugReportWindows.focusRequests]) brings it forward and flashes its outline. Its [ReportViewModel]
 * lives as long as the window and closes the report's files with it.
 */
@Composable
fun ReportWindow(
    report: OpenReport,
    offsetIndex: Int,
    theme: AppTheme,
    windows: BugReportWindows = koinInject(),
    cacheDir: BugReportCacheDir = koinInject(),
    screenGeometry: ScreenGeometry = koinInject(),
    traceTool: TraceProcessorTool = koinInject(),
    traceSessions: TraceSessions = koinInject(),
    traceLibrary: TraceLibrary = koinInject(),
    opener: () -> Rectangle? = { null },
    onClose: () -> Unit,
) {
    val motion = remember { !systemReducesMotion() }
    val scope = rememberCoroutineScope()
    val vm = remember(report.zip) {
        ReportViewModel(
            report.zip, cacheDir.path, scope, report.start, report.logcatQuery,
            traceSessions = traceSessions, traceTool = traceTool, resolveTrace = traceLibrary::resolve,
        )
    }
    DisposableEffect(vm) { onDispose { vm.close() } }
    val state by vm.state.collectAsState()
    val ready = state as? ReportState.Ready
    // Its raw text windows read the opened report: the device for their titles, the main text and its sections.
    LaunchedEffect(ready) {
        ready ?: return@LaunchedEffect
        windows.reportLoaded(report.zip, LoadedReport(ready.overview.deviceName, ready.file.mainName, ready.file.mainPath, ready.file.sections))
    }
    val title = reportTitle(ready?.overview?.deviceName, ready?.file?.header?.takenAt, report.zip.fileName.toString())
    // Fresh each time it opens: nothing about size or position is saved. On the opener's screen, not the main one's.
    val start = remember {
        val from = opener()
        val screen = reportWindowScreen(from, screenGeometry.screens())
        reportWindowBounds(screen, from, ReportWindowSize.width.value.toInt(), ReportWindowSize.height.value.toInt(), offsetIndex)
    }
    val windowState = rememberWindowState(
        size = DpSize(start.width.dp, start.height.dp),
        position = WindowPosition(start.x.dp, start.y.dp),
    )
    // Hidden until it is see-through, so the fade-in starts from nothing.
    var shown by remember { mutableStateOf(!motion) }
    var closing by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val close by rememberUpdatedState(onClose)
    // A report opened from here (⌘⇧O, a dropped .zip) that can't open says why in this window.
    val toast: (String) -> Unit = { message ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }
    // "Download canceled…" and other notes from the built-in trace.
    LaunchedEffect(vm) { vm.inApp?.notices?.collect { toast(it) } }
    val openReport = rememberOpenReportPicker(windows, onError = toast)
    val drop = remember(windows) { ReportZipDropTarget({ zips -> zips.forEach { windows.open(it, onError = toast) } }) }
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = { if (motion) closing = true else close() },
        title = title,
        theme = theme,
        state = windowState,
        visible = shown,
        alwaysOnTop = pinned,
        minSize = ReportWindowMinSize,
        reduceMotion = !motion,
        // Logcat's ⌘F / ⌘K work wherever focus is while Logcat shows; ⌘⇧O opens another report.
        onPreviewKeyEvent = { event ->
            if (isOpenReportKey(event)) {
                if (event.type == KeyEventType.KeyDown) openReport()
                true
            } else {
                reportLogcatKey(event, vm.shownLogcat())
            }
        },
        titleBar = {
            ReportTitleBar(title, pinned, motion) {
                pinned = !pinned
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(if (pinned) "Report window stays on top" else "Report window no longer stays on top")
                }
            }
        },
    ) {
        val window = nucleusWindow
        LaunchedEffect(window) {
            if (shown) return@LaunchedEffect
            setWindowAlpha(window, 0f)
            shown = true
            withFrameNanos { }
            fadeWindow(window, from = 0f, to = 1f)
        }
        LaunchedEffect(window, closing) {
            if (!closing) return@LaunchedEffect
            fadeWindow(window, from = 1f, to = 0f)
            close()
        }
        val flash = remember { Animatable(0f) }
        LaunchedEffect(windows, report.zip) {
            windows.focusRequests.collect { zip ->
                if (zip != report.zip) return@collect
                bringToFront(window)
                // Two pulses of the outline; one quick fade under reduced motion.
                repeat(if (motion) 2 else 1) {
                    flash.animateTo(1f, tween(if (motion) 175 else 120))
                    flash.animateTo(0f, tween(if (motion) 175 else 120))
                }
            }
        }
        CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
            Box(Modifier.fillMaxSize().reportZipDrop(drop)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    ReportWindowBody(report, vm, state, windows)
                }
                ReportDropOverlay(drop)
                FlashOutline(flash.value)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
    }
}

/** "Share report": hands the report's zip to the system share sheet. Null where sharing isn't available. */
internal fun reportShareItem(launcher: ShareLauncher, zip: Path): ReportMenuItem? =
    if (!launcher.supported) null else ReportMenuItem("Share report", Icons.Outlined.Share, toolbar = true) {
        launcher.share { file(zip.toString(), "application/zip") }
    }

/** A crash card's Share: the crash as text, titled like its copy. Null where sharing isn't available. */
internal fun crashShareAction(launcher: ShareLauncher): ((CrashEvent) -> Unit)? =
    if (!launcher.supported) null else { e ->
        launcher.share {
            title = "${e.type.badge} ${e.pkg}"
            text(crashCopyText(e))
        }
    }

/** The window's content for [vm]: the shell at once, the section bodies once the report has opened. */
@Composable
private fun ReportWindowBody(report: OpenReport, vm: ReportViewModel, state: ReportState, windows: BugReportWindows) {
    val ready = state as? ReportState.Ready
    val counts by vm.searchCounts.collectAsState()
    val parsing by vm.parsing.collectAsState()
    val health by vm.health.collectAsState()
    // Parsed as the window opens, for the All services badge: the index is in memory already, so it is quick.
    val services by remember(vm) { vm.section(ReportSection.Services) }.collectAsState()
    val servicesCount = ((services as? SectionState.Ready<*>)?.data as? List<*>)?.size ?: 0
    val badges by vm.badges.collectAsState()
    val ring by (vm.inApp?.downloadProgress ?: remember { MutableStateFlow<Float?>(null) }).collectAsState()
    val progress = remember(ring) { ring?.let { mapOf(ReportSection.Trace to it) } ?: emptyMap() }
    val copy = rememberCopyAction()
    val platform = remember { OpenPlatform.current() }
    val launcher = rememberSnackbarShareLauncher()
    val menu = remember(ready, platform, launcher) {
        listOfNotNull(
            ready?.let { r -> ReportMenuItem("Copy device info", Icons.Outlined.ContentCopy) { copy(deviceInfoText(r.overview)) } },
            ready?.let { r -> ReportMenuItem("Open raw text", Icons.Outlined.Description) { windows.openRaw(report.zip, r.file.mainName, RawTarget.Top) } },
            reportShareItem(launcher, report.zip),
            ReportMenuItem(revealLabel(platform), Icons.Outlined.FolderOpen, toolbar = true) { revealInFolder(report.zip) },
        )
    }
    ReportWindowContent(
        source = report.source,
        fileName = report.zip.fileName.toString(),
        selected = vm.selected,
        onSelect = { vm.go(it) },
        badges = badges,
        counts = counts,
        search = vm.search,
        onSearch = { vm.search = it },
        onEnter = { ReportSection.entries.firstOrNull { (counts[it] ?: 0) > 0 }?.let { vm.go(it) } },
        menu = menu,
        parsing = parsing,
        progress = progress,
        health = health,
        servicesCount = servicesCount,
    ) { section ->
        when (state) {
            ReportState.Loading -> Loading("Opening report…")
            is ReportState.Failed -> Message(state.message)
            is ReportState.Ready -> ReadySection(report, vm, state, section, windows, platform)
        }
    }
}

/** [section]'s screen for the opened report; sections whose screens come later show their placeholder. */
@Composable
private fun ReadySection(
    report: OpenReport,
    vm: ReportViewModel,
    state: ReportState.Ready,
    section: ReportSection,
    windows: BugReportWindows,
    platform: OpenPlatform,
) {
    val copy = rememberCopyAction()
    val copyWithMessage = rememberCopyActionWithMessage()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarHostState.current
    val shareLauncher = rememberSnackbarShareLauncher()
    // Copies the zip entry out and shows it in Finder (Files, All services, Trace).
    val reveal: (String) -> Unit = { name ->
        scope.launch {
            val shown = try {
                revealInFolder(vm.extract(name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!shown) snackbar?.showSnackbar("Couldn't show ${name.substringAfterLast('/')}")
        }
    }
    when (section) {
        ReportSection.Overview -> {
            val memory by remember { vm.section(ReportSection.Memory) }.collectAsState()
            val health by vm.health.collectAsState()
            val info = remember(report.zip, state.file) {
                ReportInfo(
                    state.file.header.takenAt,
                    report.zip.fileName.toString(),
                    try { Files.size(report.zip) } catch (_: IOException) { null },
                )
            }
            OverviewScreen(
                state.overview, info, state.crashes,
                memoryKills = ((memory as? SectionState.Ready<*>)?.data as? MemoryData)?.kills?.size,
                memoryLoading = memory is SectionState.Loading,
                missing = health?.problems ?: 0,
                onGo = { vm.go(it) },
                onCrashes = vm::goCrashes,
                onOpenHealth = { vm.go(ReportSection.Health) },
            )
        }
        ReportSection.Health -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                ReportHealthScreen((sectionState as? SectionState.Ready<*>)?.data as? ReportHealth)
            }
        }
        ReportSection.Timeline -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                TimelineScreen(
                    (sectionState as? SectionState.Ready<*>)?.data as? TimelineData, vm.search,
                    onOpenCrash = vm::goCrash,
                )
            }
        }
        ReportSection.Running -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                RunningScreen((sectionState as? SectionState.Ready<*>)?.data as? RunningData)
            }
        }
        ReportSection.Cpu -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                CpuScreen((sectionState as? SectionState.Ready<*>)?.data as? CpuData)
            }
        }
        ReportSection.Graphics -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                GraphicsScreen((sectionState as? SectionState.Ready<*>)?.data as? GraphicsData)
            }
        }
        ReportSection.Power -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                PowerScreen((sectionState as? SectionState.Ready<*>)?.data as? PowerData)
            }
        }
        ReportSection.Radios -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                RadiosScreen(
                    (sectionState as? SectionState.Ready<*>)?.data as? RadiosData,
                    showPrivate = vm.showPrivate, onShowPrivate = { vm.showPrivate = it },
                )
            }
        }
        ReportSection.Setup -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                SetupScreen((sectionState as? SectionState.Ready<*>)?.data as? SetupData)
            }
        }
        ReportSection.Trace -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            val perfetto by vm.perfetto.state.collectAsState()
            val active by vm.perfettoTrace.collectAsState()
            val inApp = vm.inApp
            val phase by (inApp?.phase ?: remember { MutableStateFlow<InAppPhase>(InAppPhase.Idle) }).collectAsState()
            val card by (inApp?.card ?: remember { MutableStateFlow<ToolCardView?>(null) }).collectAsState()
            val scrollPending by (inApp?.scrollPending ?: remember { MutableStateFlow(false) }).collectAsState()
            val inAppUi = inApp?.let { app ->
                val t = phase.trace
                InAppTraceUi(
                    trace = t, card = card, onOpenHere = app::openHere,
                    actions = ToolCardActions(
                        onDownload = app::download, onCancel = app::cancel, onBack = app::back,
                        // The card closes as Perfetto UI opens, unless the trace is open here (until Task 4's viewer).
                        onOpenInPerfetto = {
                            if (t != null && vm.openInPerfetto(t) && app.phase.value !is InAppPhase.Ready) app.dismiss()
                        },
                        onKeepInstalled = app::keepInstalled, onRetryRead = app::retryRead,
                    ),
                    scrollPending = scrollPending, onScrolled = app::scrolled,
                )
            }
            if (sectionState is SectionState.Loading) {
                SectionPlaceholder(section, sectionState)
            } else {
                TraceScreen(
                    (sectionState as? SectionState.Ready<*>)?.data as? TraceData, perfetto,
                    onOpen = vm::openInPerfetto,
                    onReveal = { reveal(it.entry) },
                    // Port busy: the trace is already copied out, at [path].
                    onRevealPath = { path ->
                        if (!revealInFolder(path)) scope.launch { snackbar?.showSnackbar("Couldn't show ${path.fileName}") }
                    },
                    onOpenSite = {
                        if (!openWebUrl(PerfettoSite)) scope.launch { snackbar?.showSnackbar("Couldn't open a browser") }
                    },
                    onOpenHealth = { vm.go(ReportSection.Health) },
                    activeTrace = active,
                    inApp = inAppUi,
                )
            }
        }
        ReportSection.Crashes -> {
            val summary by remember { vm.crashSummary() }.collectAsState()
            CrashesScreen(
                state.crashes, vm.search,
                filter = vm.crashFilter, onFilter = { vm.crashFilter = it },
                grouping = vm.crashGrouping, onGrouping = { vm.crashGrouping = it },
                onCopy = { copy(crashCopyText(it)) },
                onShare = crashShareAction(shareLauncher),
                onShowInLogcat = { vm.go(ReportSection.Logcat, "is:crash") },
                onOpen = { e ->
                    when (val s = e.source) {
                        is CrashSource.MainText -> windows.openRaw(report.zip, state.file.mainName, RawTarget.Byte(s.byteOffset))
                        // A protobuf tombstone has no text to show; its card offers no open action.
                        is CrashSource.ZipEntry -> if (!isProtoSource(s)) windows.openRaw(report.zip, s.name, RawTarget.Top)
                    }
                },
                summary = summary,
                focus = vm.crashFocus, onFocusDone = { vm.crashFocus = null },
            )
        }
        ReportSection.Files -> FilesScreen(
            state.file.items, vm.search, revealLabel(platform),
            onOpen = { windows.openRaw(report.zip, it.name, RawTarget.Top) },
            onReveal = { reveal(it.name) },
            treeFor = vm::fileTree,
        )
        ReportSection.Services -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            @Suppress("UNCHECKED_CAST")
            val entries = (sectionState as? SectionState.Ready<*>)?.data as? List<ReportEntry>
            if (entries == null) {
                SectionPlaceholder(section, sectionState)
            } else {
                AllServicesScreen(
                    entries, vm.search,
                    textFor = vm::textFor,
                    onOpenRaw = { e ->
                        val s = e.section
                        val name = e.zipEntry
                        when {
                            s != null -> windows.openRaw(report.zip, state.file.mainName, RawTarget.Byte(s.start))
                            name != null -> windows.openRaw(report.zip, name, RawTarget.Top)
                        }
                    },
                    onShowInFinder = { e -> e.zipEntry?.let(reveal) },
                )
            }
        }
        ReportSection.Logcat -> {
            val sectionState by remember { vm.section(ReportSection.Logcat) }.collectAsState()
            val log = (sectionState as? SectionState.Ready<*>)?.data as? ReportLog
            if (log == null) {
                SectionPlaceholder(section, sectionState)
            } else {
                val logcat = remember(log) { vm.logcat(log) }
                ReportLogcatScreen(logcat, toast = { message ->
                    scope.launch {
                        snackbar?.currentSnackbarData?.dismiss()
                        snackbar?.showSnackbar(message)
                    }
                })
            }
        }
        ReportSection.Properties -> {
            val sectionState by remember(section) { vm.section(section) }.collectAsState()
            val props = (sectionState as? SectionState.Ready<*>)?.data as? Map<*, *>
            if (props != null) {
                @Suppress("UNCHECKED_CAST")
                PropertiesScreen(props as Map<String, String>, vm.search, onCopy = { key, value -> copyWithMessage(value, "Copied $key") })
            } else {
                SectionPlaceholder(section, sectionState)
            }
        }
        ReportSection.Battery, ReportSection.Memory, ReportSection.KeptAwake, ReportSection.Apps,
        ReportSection.Network, ReportSection.Storage, ReportSection.Heat, ReportSection.KernelLog,
        -> SystemSection(section, vm, state.file.header.takenAt)
    }
}

/** One of the system sections: a spinner while it first parses, then its screen ("Not in this report" without data). */
@Suppress("UNCHECKED_CAST")
@Composable
private fun SystemSection(section: ReportSection, vm: ReportViewModel, takenAt: LocalDateTime?) {
    val sectionState by remember(section) { vm.section(section) }.collectAsState()
    val state = sectionState
    if (state is SectionState.Loading) return SectionPlaceholder(section, state)
    val data = (state as? SectionState.Ready<*>)?.data
    when (section) {
        ReportSection.Battery -> BatteryScreen(
            data as? BatteryData,
            takenAtMillis = remember(takenAt) { takenAt?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() },
        )
        ReportSection.Memory -> MemoryScreen(data as? MemoryData)
        ReportSection.KeptAwake -> KeptAwakeScreen(data as? KeptAwakeData)
        ReportSection.Apps -> AppsScreen(
            data as? List<AppInfo>, vm.search,
            selected = vm.selectedApp, onSelect = { vm.selectedApp = it },
            detailFor = vm::appDetail,
            onOpenCrash = vm::goCrash,
            onGo = { vm.go(it) },
        )
        ReportSection.Network -> NetworkScreen(data as? NetworkData)
        ReportSection.Storage -> StorageScreen(data as? StorageData)
        ReportSection.Heat -> HeatScreen(data as? HeatData)
        ReportSection.KernelLog -> KernelLogScreen(data as? KernelLog, vm.search)
        else -> SectionPlaceholder(section, state)
    }
}

/** Device facts for the clipboard, one per line; missing facts are left out. */
internal fun deviceInfoText(o: Overview): String = listOfNotNull(
    "Device: ${o.deviceName}",
    o.model?.let { "Model: $it" },
    o.software?.let { "Software: $it" },
    o.build?.let { "Build: $it" },
    o.securityPatch?.let { "Security patch: $it" },
).joinToString("\n")

/**
 * What a report window shows below its title bar, laid out for its own width: the [ReportToolbar], then the
 * [ReportSidebar] ([badges], plus Report health's [health] problems and All services' [servicesCount]) beside the
 * [selected] section's [body]. Sections switch on the vertical shared axis (content travels the way the selection moves; a fade under reduced motion). The sidebar
 * and toolbar follow a window drag in the same frame; only their discrete switches spring.
 */
@Composable
fun ReportWindowContent(
    source: ReportSource,
    fileName: String,
    selected: ReportSection,
    onSelect: (ReportSection) -> Unit,
    badges: Map<ReportSection, SectionBadge>,
    counts: Map<ReportSection, Int>,
    search: String,
    onSearch: (String) -> Unit,
    onEnter: () -> Unit,
    menu: List<ReportMenuItem>,
    modifier: Modifier = Modifier,
    parsing: Set<ReportSection> = emptySet(),
    progress: Map<ReportSection, Float> = emptyMap(),
    health: ReportHealth? = null,
    servicesCount: Int = 0,
    body: @Composable (ReportSection) -> Unit = { SectionPlaceholder(it) },
) {
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val problems = health?.problems ?: 0
    // Report health (amber) and All services (a neutral total) join the view model's badges.
    val sidebarBadges = remember(badges, problems, servicesCount) {
        buildMap {
            putAll(badges)
            if (problems > 0) put(ReportSection.Health, SectionBadge.Count(problems, alert = false, warn = true))
            if (servicesCount > 0) put(ReportSection.Services, SectionBadge.Count(servicesCount, alert = false))
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        Column(Modifier.fillMaxSize()) {
            ReportToolbar(
                source, fileName, search, onSearch, onEnter, menu, width,
                healthProblems = problems, onHealth = { onSelect(ReportSection.Health) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                ReportSidebar(selected, counts, sidebarBadges, onSelect, width, parsing = parsing, progress = progress)
                // Hairline so the divider reads in the light theme too.
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                val enterOffset = with(density) { SectionEnterOffset.roundToPx() }
                val exitOffset = with(density) { SectionExitOffset.roundToPx() }
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                        } else {
                            val d = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            val enter = tween<Float>(SHARED_AXIS_ENTER_MILLIS, SHARED_AXIS_ENTER_DELAY_MILLIS, EmphasizedDecelerate)
                            val exit = tween<Float>(SHARED_AXIS_EXIT_MILLIS, easing = EmphasizedAccelerate)
                            (slideInVertically(tween(SHARED_AXIS_ENTER_MILLIS, SHARED_AXIS_ENTER_DELAY_MILLIS, EmphasizedDecelerate)) { d * enterOffset } + fadeIn(enter))
                                .togetherWith(slideOutVertically(tween(SHARED_AXIS_EXIT_MILLIS, easing = EmphasizedAccelerate)) { -d * exitOffset } + fadeOut(exit))
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                    label = "reportSection",
                ) { section -> body(section) }
            }
        }
    }
}

private val SectionEnterOffset = 60.dp
private val SectionExitOffset = 30.dp

/**
 * A section body until its screen is built: the section's name; a spinner while it first parses; "Not in this
 * report" when the report has no such data.
 */
@Composable
fun SectionPlaceholder(section: ReportSection, state: SectionState<*>? = null) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(section.label, style = MaterialTheme.typography.titleMedium)
        when (state) {
            SectionState.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            SectionState.Missing -> Text("Not in this report", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Unit
        }
    }
}

@Composable
private fun Loading(label: String) {
    Column(
        Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The outline flashed on a window asked to open again, at [alpha]. */
@Composable
internal fun FlashOutline(alpha: Float) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxSize().drawBehind {
            if (alpha > 0f) {
                val w = 4.dp.toPx()
                drawRect(color.copy(alpha = alpha.coerceIn(0f, 1f)), topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = Stroke(w))
            }
        },
    )
}

/** The title bar slot: [title], and at the end the always-on-top pin. */
@Composable
internal fun ReportTitleBar(title: String, pinned: Boolean, motion: Boolean, onTogglePin: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        PinButton(pinned, motion, onTogglePin)
    }
}

private val PinShape = RoundedCornerShape(6.dp)

/** "Keep on top", as the Logcat window's pin: pressed, it turns 45° and its container fades to primaryContainer. */
@Composable
private fun PinButton(on: Boolean, motion: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colorSpec = if (motion) tween<Color>(200) else snap()
    val container by animateColorAsState(if (on) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0f), colorSpec)
    val content by animateColorAsState(if (on) scheme.onPrimaryContainer else LocalContentColor.current.copy(alpha = 0.72f), colorSpec)
    val turn by animateFloatAsState(if (on) 45f else 0f, if (motion) tween(300, easing = EmphasizedDecelerate) else snap())
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        IconToggleButton(
            checked = on,
            onCheckedChange = { onToggle() },
            modifier = Modifier.size(width = 28.dp, height = 24.dp).semantics { contentDescription = "Keep on top" },
            shape = PinShape,
            colors = IconButtonDefaults.iconToggleButtonColors(
                containerColor = container, contentColor = content,
                checkedContainerColor = container, checkedContentColor = content,
            ),
        ) {
            Icon(Icons.Filled.PushPin, contentDescription = null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn })
        }
    }
}
