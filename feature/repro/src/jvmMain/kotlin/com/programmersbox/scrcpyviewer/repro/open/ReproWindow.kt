package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.ui.bugreport.FlashOutline
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportLogcatState
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowBounds
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowScreen
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import dev.nucleusframework.application.LocalNucleusApplicationScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.awt.Rectangle
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.path.deleteRecursively

/** The repro window's smallest size (as a bug report's). */
val ReproWindowMinSize = DpSize(360.dp, 400.dp)
private val ReproWindowSize = DpSize(1100.dp, 720.dp)
private val TITLE_TIME = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault())

/** "Repro · Pixel 8 · Dec 21, 12:30", or the file name while it opens. */
fun reproTitle(model: String?, savedAtMs: Long?, fileName: String): String =
    if (savedAtMs == null) "Repro · $fileName" else listOfNotNull("Repro", model, TITLE_TIME.format(Instant.ofEpochMilli(savedAtMs))).joinToString(" · ")

/** What a repro window has read: the repro, its log, its timeline and its videos' frames. */
private class Loaded(
    val repro: OpenedRepro,
    val log: ReportLog?,
    val logcat: ReportLogcatState?,
    val timeline: ReproTimeline,
    val frames: Map<Path, ReproFrames>,
)

private sealed interface WindowState {
    data object Opening : WindowState
    data class Failed(val reason: String) : WindowState
    data class Ready(val loaded: Loaded) : WindowState
}

/**
 * One repro's window (see [ReproWindows]): it opens on the opener's screen, cascaded, fades in and out, and comes to
 * the front when its file is opened again. [onOpenAsMacro] gets the repro's phone, steps and name.
 */
@Composable
fun ReproWindow(
    window: OpenReproWindow,
    theme: AppTheme,
    windows: ReproWindows = koinInject(),
    screenGeometry: ScreenGeometry = koinInject(),
    opener: () -> Rectangle? = { null },
    onOpenAsMacro: (OpenedRepro) -> String = rememberOpenAsMacro(),
    onClose: () -> Unit,
) {
    val motion = remember { !systemReducesMotion() }
    val scope = rememberCoroutineScope()
    val workDir = remember(window.file) { windows.newWorkDir() }
    val state by produceState<WindowState>(WindowState.Opening, window.file) {
        // Closed while it opens: what was extracted (even late) is deleted, and the log is closed.
        value = cleanedUpIfCancelled(workDir) { when (val r = openRepro(window.file, workDir)) {
            is ReproOpenResult.NotARepro -> WindowState.Failed(r.reason)
            is ReproOpenResult.Opened -> {
                val repro = r.repro
                val log = repro.logFile?.let { runCatching { ReportLog.openPlain(it, repro.manifest.savedAtMs) }.getOrNull() }
                val errors = mutableListOf<Long>()
                val crashes = mutableListOf<Long>()
                if (log != null) try { withContext(Dispatchers.IO) {
                    for (i in 0 until log.size) {
                        if (log.level(i) < LogLevel.Error) continue
                        if (log.tag(i) == "AndroidRuntime" && log.line(i).message.startsWith("FATAL EXCEPTION")) crashes += log.timeMillis(i)
                        else errors += log.timeMillis(i)
                    }
                } } catch (e: Throwable) {
                    log.close()
                    throw e
                }
                val logcat = log?.let { ReportLogcatState(it, scope, initialQuery = null, initialMine = null) }
                val timeline = ReproTimeline(repro, crashes, errors)
                val frames = repro.videos.associate { v ->
                    val f = ReproFrames(v.path)
                    scope.launch {
                        runCatching { f.load() }.onSuccess { timeline.videoLength(v.path, f.durationMs, f.capped) }
                    }
                    v.path to f
                }
                WindowState.Ready(Loaded(repro, log, logcat, timeline, frames))
            }
        } }
    }
    DisposableEffect(window.file) {
        onDispose {
            (state as? WindowState.Ready)?.loaded?.let {
                it.logcat?.close()
                it.log?.close()
            }
            @OptIn(kotlin.io.path.ExperimentalPathApi::class)
            runCatching { workDir.deleteRecursively() }
        }
    }
    val ready = (state as? WindowState.Ready)?.loaded
    val title = reproTitle(ready?.repro?.manifest?.model, ready?.repro?.manifest?.savedAtMs, window.file.fileName.toString())
    val start = remember {
        val from = opener()
        val screen = reportWindowScreen(from, screenGeometry.screens())
        reportWindowBounds(screen, from, ReproWindowSize.width.value.toInt(), ReproWindowSize.height.value.toInt(), window.cascade)
    }
    val windowState = rememberWindowState(size = DpSize(start.width.dp, start.height.dp), position = WindowPosition(start.x.dp, start.y.dp))
    var shown by remember { mutableStateOf(!motion) }
    var closing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val close by rememberUpdatedState(onClose)
    val toast: (String) -> Unit = { message ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }
    // A bug report inside the repro opens in the bug report window, unpacked into the cache first.
    val bugReportWindows = org.koin.compose.getKoin().getOrNull<com.programmersbox.scrcpyviewer.bugreport.BugReportWindows>()
    val bugReportCache = org.koin.compose.getKoin().getOrNull<com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir>()
    val openBugReport: (Path) -> Unit = { file ->
        scope.launch {
            val opened = bugReportWindows != null && bugReportCache != null &&
                com.programmersbox.scrcpyviewer.repro.library.openReproBugReport(file, bugReportCache, bugReportWindows)
            if (!opened) toast("Couldn't read the bug report in ${file.fileName}")
        }
    }
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = {
            if (motion) {
                windows.markClosing(window)
                closing = true
            } else close()
        },
        title = title,
        theme = theme,
        state = windowState,
        visible = shown,
        minSize = ReproWindowMinSize,
        reduceMotion = !motion,
        titleBar = {
            Text(title, Modifier.fillMaxWidth().padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
    ) {
        val nw = nucleusWindow
        LaunchedEffect(nw) {
            if (shown) return@LaunchedEffect
            setWindowAlpha(nw, 0f)
            shown = true
            withFrameNanos { }
            fadeWindow(nw, from = 0f, to = 1f)
        }
        LaunchedEffect(nw, closing) {
            if (!closing) return@LaunchedEffect
            fadeWindow(nw, from = 1f, to = 0f)
            close()
        }
        val flash = remember { Animatable(0f) }
        LaunchedEffect(windows, window.file) {
            windows.focusRequests.collect { file ->
                if (file != window.file || closing) return@collect
                bringToFront(nw)
                repeat(if (motion) 2 else 1) {
                    flash.animateTo(1f, tween(if (motion) 175 else 120))
                    flash.animateTo(0f, tween(if (motion) 175 else 120))
                }
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
            Box(Modifier.fillMaxSize()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    when (val s = state) {
                        WindowState.Opening -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        is WindowState.Failed -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(s.reason, style = MaterialTheme.typography.bodyLarge)
                        }
                        is WindowState.Ready -> ReproWindowContent(
                            s.loaded.repro, s.loaded.timeline, s.loaded.frames, s.loaded.logcat,
                            onOpenAsMacro = { toast(onOpenAsMacro(s.loaded.repro)) }, motion = motion, toast = toast,
                            onOpenBugReport = { openBugReport(s.loaded.repro.file) },
                        )
                    }
                }
                FlashOutline(flash.value)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
    }
}

/** "Repro Dec 21, 12:30": the name a repro's steps get as a macro. */
fun reproMacroName(savedAtMs: Long): String = "Repro ${TITLE_TIME.format(Instant.ofEpochMilli(savedAtMs))}"

/** Sends a repro's steps to [com.programmersbox.scrcpyviewer.macros.MacroDrafts]; gives the line the window shows. */
@Composable
private fun rememberOpenAsMacro(): (OpenedRepro) -> String {
    val drafts = org.koin.compose.getKoin().getOrNull<com.programmersbox.scrcpyviewer.macros.MacroDrafts>()
    return remember(drafts) { { repro -> offerAsMacro(drafts, repro.manifest, repro.macroSteps) } }
}

/** Offers [steps] to [drafts] as a macro named for [manifest]; gives the line to show. */
fun offerAsMacro(
    drafts: com.programmersbox.scrcpyviewer.macros.MacroDrafts?,
    manifest: com.programmersbox.scrcpyviewer.repro.ReproManifest,
    steps: List<com.programmersbox.scrcpyviewer.actions.macros.MacroStep>,
): String = when (drafts?.offer(manifest.serial, reproMacroName(manifest.savedAtMs), steps)) {
    null -> "Macros aren't available"
    com.programmersbox.scrcpyviewer.macros.MacroDraftPlace.MirrorWindow -> "Opened in ${manifest.model ?: "the phone"}'s Macros tab"
    com.programmersbox.scrcpyviewer.macros.MacroDraftPlace.Library -> "Saved to your macros"
}

/**
 * Open as macro for a repro file (the Repros tab): reads its manifest and steps, offers them, and says where they
 * went in the window's snackbar.
 */
@Composable
fun rememberOpenFileAsMacro(): (Path) -> Unit {
    val drafts = org.koin.compose.getKoin().getOrNull<com.programmersbox.scrcpyviewer.macros.MacroDrafts>()
    val snackbar = com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    return remember(drafts, snackbar, scope) {
        { file ->
            scope.launch {
                val read = readReproMacro(file)
                val line = if (read == null) "Couldn't read the steps in ${file.fileName}" else offerAsMacro(drafts, read.first, read.second)
                snackbar?.showSnackbar(line)
            }
        }
    }
}
