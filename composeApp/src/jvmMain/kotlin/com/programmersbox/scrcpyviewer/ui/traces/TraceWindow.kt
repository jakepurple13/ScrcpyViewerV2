package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.traces.OpenTrace
import com.programmersbox.scrcpyviewer.traces.PerfettoLauncher
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.TraceWindows
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.bugreport.FlashOutline
import com.programmersbox.scrcpyviewer.ui.bugreport.rememberSnackbarShareLauncher
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowBounds
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowScreen
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_ACCELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_DECELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.mimeFor
import com.programmersbox.scrcpyviewer.ui.common.rememberShareAnchor
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.shrunkAroundCenter
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.traces.record.canRecordTrace
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.animateMacFrame
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import com.programmersbox.scrcpyviewer.ui.window.disableMacAppearAnimation
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import com.programmersbox.scrcpyviewer.ui.window.screenRect
import com.sun.jna.Pointer
import dev.nucleusframework.application.LocalNucleusApplicationScope
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.awt.Rectangle
import java.awt.datatransfer.StringSelection
import java.nio.file.Path

/** A trace window's size, every time it opens. */
val TraceWindowSize = DpSize(1000.dp, 700.dp)

/** The smallest a trace window can be dragged to. */
val TraceWindowMinSize = DpSize(360.dp, 400.dp)

/** The window grows to its size (macOS) over this long as it opens, and shrinks over [TRACE_CLOSE_MILLIS] as it closes. */
private const val TRACE_OPEN_MILLIS = 300
private const val TRACE_CLOSE_MILLIS = 200

/** It grows from (and shrinks to) this share of its size, around its center. */
private const val TRACE_WINDOW_START_SCALE = 0.94f

/**
 * "<name> · <device> · Trace"; without a known [device], "<name> · Trace". A name that already starts with the
 * device (a recorded trace not yet renamed, "Pixel 8 · Scrolling and frames") doesn't repeat it.
 */
fun traceWindowTitle(name: String, device: String?): String {
    val shown = device?.takeIf { it.isNotBlank() && !name.startsWith("$it · ") && name != it }
    return listOfNotNull(name, shown, "Trace").joinToString(" · ")
}

/**
 * One trace window's own claim on [key]'s trace: acquired when remembered, released when forgotten (the window
 * closed) or abandoned. [retry] takes a new handle and restarts the shared failed load, so it starts over for
 * every holder.
 */
private class WindowTrace(
    private val sessions: TraceSessions,
    private val key: TraceKey,
    private val resolve: suspend () -> Path,
) : RememberObserver {
    private val lock = Any()
    private var released = false
    private val _handle = MutableStateFlow(sessions.acquire(key, resolve))
    val handle: StateFlow<TraceHandle> = _handle.asStateFlow()

    fun retry() {
        synchronized(lock) {
            if (released) return
            // The new handle first, so the shared session stays; then that session loads again for every holder.
            val old = _handle.value
            _handle.value = sessions.acquire(key, resolve)
            old.release()
        }
        sessions.retry(key)
    }

    /** Reads the trace again for every holder when [stuck] is still its session (a SQL query that wouldn't stop). */
    fun reload(stuck: TraceQueries) = sessions.reload(key, stuck)

    private fun release() {
        synchronized(lock) {
            released = true
            _handle.value.release()
        }
    }

    override fun onRemembered() {}
    override fun onForgotten() = release()
    override fun onAbandoned() = release()
}

/**
 * What a trace window shows: the shared [TraceViewer] on its own handle of [key]'s trace (held while this is
 * composed), with no Open in new window. Its ⋮ › Close trace calls [onClose], which closes the window. Open in
 * Perfetto UI uses the window's own launcher, closed with it. [entry] gives the header's name and detail.
 * [onRecordAgain] is a tab's "Record again with …" (null while no phone can record).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TraceWindowContent(
    key: TraceKey,
    entry: TraceEntry?,
    sessions: TraceSessions,
    library: TraceLibrary,
    tool: TraceTool,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onRecordAgain: ((TraceSource) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val trace = remember(sessions, key) { WindowTrace(sessions, key) { library.resolve(key) } }
    val handle by trace.handle.collectAsState()
    val perfetto = remember { PerfettoLauncher(scope) }
    DisposableEffect(perfetto) { onDispose { perfetto.close() } }
    val perfettoState by perfetto.state.collectAsState()
    val snackbar = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val launcher = rememberSnackbarShareLauncher()
    val menuAnchor = rememberShareAnchor()
    val filePath = (key as? TraceKey.File)?.path
    // Per handle: a retry starts the viewer's own state (tool prompt, tab, facts) over.
    key(handle.key, handle) {
        TraceViewer(
            handle = handle,
            header = traceHeader(key, entry),
            tool = tool,
            onOpenInPerfetto = {
                scope.launch {
                    val path = try {
                        library.resolve(key)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        snackbar?.showSnackbar("Couldn't open the trace: ${e.message ?: e.toString()}")
                        return@launch
                    }
                    perfetto.open(path)
                }
            },
            perfetto = perfettoState,
            menu = TraceViewerMenu(
                onReveal = {
                    when (key) {
                        is TraceKey.File -> revealInFolder(key.path)
                        is TraceKey.InReport -> revealInFolder(key.zip)
                    }
                },
                onShare = if (launcher.supported) {
                    { launcher.share(menuAnchor) { library.resolve(key).let { file(it.toString(), mimeFor(it)) } } }
                } else {
                    null
                },
                onCopyPath = filePath?.let { p -> { scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(p.toString()))) } } },
                onClose = onClose,
                shareAnchor = menuAnchor,
            ),
            modifier = modifier,
            onRetry = trace::retry,
            onReload = trace::reload,
            onRecordAgain = onRecordAgain,
        )
    }
}

/** The window's native NSWindow on macOS, else null. */
private fun NucleusWindow.nsPointer(): Pointer? =
    if (!Os.isMac) null else unsafe.taoWindow?.nsWindowHandle?.takeIf { it != 0L }?.let(::Pointer)

/**
 * One trace's window, 1000 × 700 (less on a smaller screen), at least [TraceWindowMinSize]. It opens on the screen of
 * [opener] (the window it was opened from), centered on it, [OpenTrace.cascade] steps down and right (as report
 * windows, [reportWindowBounds]). On macOS it grows from a little smaller as it fades in (AppKit animates the frame,
 * [animateMacFrame]) and shrinks as it fades out on close; under reduce motion it appears and goes at once. A second
 * open of the same trace ([TraceWindows.focusRequests]) brings it forward and flashes its outline. Title:
 * [traceWindowTitle] from the library's row.
 */
@Composable
fun TraceWindow(
    open: OpenTrace,
    theme: AppTheme,
    windows: TraceWindows = koinInject(),
    library: TraceLibrary = koinInject(),
    tool: TraceTool = koinInject(),
    screenGeometry: ScreenGeometry = koinInject(),
    mirrors: MirrorController = koinInject(),
    mainWindowRequests: MainWindowRequests = koinInject(),
    opener: () -> Rectangle? = { null },
    onClose: () -> Unit,
) {
    // The window root: read once here for its own open motion, then provided to the content as LocalReduceMotion.
    val reduceAtOpen = remember { systemReducesMotion() }
    val entries by library.entries.collectAsState()
    val entry = entries.firstOrNull { it.key == open.key }
    // A tab's "Record again with …" opens the main window's record dialog, while a phone that can record is connected.
    val devices by mirrors.devices.collectAsState()
    val recordAgain: ((TraceSource) -> Unit)? = if (devices.any(::canRecordTrace)) mainWindowRequests::recordAgain else null
    val header = traceHeader(open.key, entry)
    // The device comes from a recorded trace's sidecar; other traces' titles are "<name> · Trace".
    val title = traceWindowTitle(header.name, header.device)
    // Fresh each time it opens: nothing about size or position is saved. On the opener's screen, not the main one's.
    val target = remember {
        val from = opener()
        val screen = reportWindowScreen(from, screenGeometry.screens())
        reportWindowBounds(screen, from, TraceWindowSize.width.value.toInt(), TraceWindowSize.height.value.toInt(), open.cascade)
    }
    // Growing (macOS, motion on): it starts a little smaller, around the same center.
    val grows = !reduceAtOpen && Os.isMac
    val start = remember { if (grows) shrunkAroundCenter(target, TRACE_WINDOW_START_SCALE) else target }
    val windowState = rememberWindowState(
        size = DpSize(start.width.dp, start.height.dp),
        position = WindowPosition(start.x.dp, start.y.dp),
    )
    // Hidden until it is see-through, so the fade-in starts from nothing.
    var shown by remember { mutableStateOf(!grows) }
    var closing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val close by rememberUpdatedState(onClose)
    // Marked closing in the same call, not a frame later from an effect: an open meanwhile makes a new window.
    val startClosing = {
        if (!closing) {
            windows.closing(open.key)
            closing = true
        }
    }
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = startClosing,
        title = title,
        theme = theme,
        state = windowState,
        visible = shown,
        minSize = TraceWindowMinSize,
        reduceMotion = reduceAtOpen,
        titleBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
    ) {
        val window = nucleusWindow
        val reduce = LocalReduceMotion.current
        LaunchedEffect(window) {
            if (shown) return@LaunchedEffect
            val ns = window.nsPointer()
            // macOS's own appear zoom would play on top of the growth.
            ns?.let(::disableMacAppearAnimation)
            setWindowAlpha(window, 0f)
            shown = true
            withFrameNanos { }
            coroutineScope {
                launch { fadeWindow(window, from = 0f, to = 1f) }
                if (ns != null && animateMacFrame(ns, target, TRACE_OPEN_MILLIS, EMPHASIZED_DECELERATE_CURVE, screenGeometry)) {
                    delay(TRACE_OPEN_MILLIS + 20L)
                }
                // In step with AppKit's last frame (or the whole way at once, where it couldn't animate).
                windowState.position = WindowPosition(target.x.dp, target.y.dp)
                windowState.size = DpSize(target.width.dp, target.height.dp)
            }
        }
        LaunchedEffect(window, closing) {
            if (!closing) return@LaunchedEffect
            // Opened again while it fades, the trace gets a new window (TraceWindows.open); startClosing told it.
            if (!reduce) {
                val ns = window.nsPointer()
                val from = window.screenRect()
                coroutineScope {
                    if (ns != null && from != null) {
                        launch { animateMacFrame(ns, shrunkAroundCenter(from, TRACE_WINDOW_START_SCALE), TRACE_CLOSE_MILLIS, EMPHASIZED_ACCELERATE_CURVE, screenGeometry) }
                    }
                    fadeWindow(window, from = 1f, to = 0f)
                }
            }
            close()
        }
        val flash = remember { Animatable(0f) }
        LaunchedEffect(windows, open.key) {
            windows.focusRequests.collect { k ->
                if (k != open.key) return@collect
                bringToFront(window)
                // Two pulses of the outline; one quick fade under reduce motion.
                repeat(if (reduce) 1 else 2) {
                    flash.animateTo(1f, tween(if (reduce) 120 else 175))
                    flash.animateTo(0f, tween(if (reduce) 120 else 175))
                }
            }
        }
        CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
            Box(Modifier.fillMaxSize()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    TraceWindowContent(
                        key = open.key,
                        entry = entry,
                        sessions = windows.sessions,
                        library = library,
                        tool = tool,
                        onClose = startClosing,
                        onRecordAgain = recordAgain,
                    )
                }
                FlashOutline(flash.value)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
    }
}
