package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.editor.OpenEditor
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows
import com.programmersbox.scrcpyviewer.ui.bugreport.FlashOutline
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowBounds
import com.programmersbox.scrcpyviewer.ui.bugreport.reportWindowScreen
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_ACCELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.EMPHASIZED_DECELERATE_CURVE
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.rememberComposedViewModelStoreOwner
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.mirror.shrunkAroundCenter
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import java.awt.Rectangle

/** A skin editor window's size, every time it opens (less on a smaller screen). */
val SkinEditorWindowSize = DpSize(1100.dp, 760.dp)

/** The smallest a skin editor window can be dragged to. */
val SkinEditorWindowMinSize = DpSize(360.dp, 480.dp)

/** The window grows to its size (macOS) over this long as it opens, and shrinks over [CLOSE_MILLIS] as it closes. */
private const val OPEN_MILLIS = 300
private const val CLOSE_MILLIS = 200

/** It grows from (and shrinks to) this share of its size, around its center. */
private const val START_SCALE = 0.94f

/** The window's native NSWindow on macOS, else null. */
private fun NucleusWindow.nsPointer(): Pointer? =
    if (!Os.isMac) null else unsafe.taoWindow?.nsWindowHandle?.takeIf { it != 0L }?.let(::Pointer)

/**
 * One skin's editor window, 1100 × 760 (less on a smaller screen), at least [SkinEditorWindowMinSize]. It opens on
 * the screen of [opener], centered on it, [OpenEditor.cascade] steps down and right. On macOS it grows from a little
 * smaller as it fades in and shrinks as it fades out; under reduce motion it appears and goes at once. A second
 * open of the same skin ([SkinEditorWindows.focusRequests]) brings it forward and flashes its outline. Its title is
 * [skinEditorTitle]. The close button asks first while there are unsaved changes. The chrome is always Material
 * with no skin, whatever [theme] is. Its view model lives exactly as long as this is composed. It tells [windows]
 * whether it has unsaved edits; when a quit asks it ([SkinEditorWindows.quitAsk]) it comes forward and shows its
 * close prompt, and the prompt's answer goes back to the quit.
 */
@Composable
fun SkinEditorWindow(
    open: OpenEditor,
    theme: AppTheme,
    windows: SkinEditorWindows = koinInject(),
    screenGeometry: ScreenGeometry = koinInject(),
    repository: SkinRepository = koinInject(),
    opener: () -> Rectangle? = { null },
    onClose: () -> Unit,
) {
    // The window root: read once here for its own open motion, then provided to the content as LocalReduceMotion.
    val reduceAtOpen = remember { systemReducesMotion() }
    val owner = rememberComposedViewModelStoreOwner()
    val vm = koinViewModel<SkinEditorViewModel>(viewModelStoreOwner = owner)
    // A Duplicate to edit changes the id under the same window: the view model moves to the copy.
    remember(vm, open.id) { vm.open(open.id) }
    val state by vm.state.collectAsState()
    val skinEntries by repository.entries.collectAsState()
    val title = skinEditorTitle(state.name, state.dirty)
    val chrome = remember(theme) { theme.copy(style = ThemeStyle.Material, skin = null) }
    val closeRequest = remember { SkinEditorCloseRequest() }
    // A save still running counts as unsaved: its write may fail.
    val unsaved = state.dirty || state.saving
    LaunchedEffect(windows, open.cascade, unsaved) { windows.setUnsaved(open.cascade, unsaved) }
    val quitAsk by windows.quitAsk.collectAsState()

    // Fresh each time it opens: nothing about size or position is saved. On the opener's screen, not the main one's.
    val target = remember {
        val from = opener()
        val screen = reportWindowScreen(from, screenGeometry.screens())
        reportWindowBounds(screen, from, SkinEditorWindowSize.width.value.toInt(), SkinEditorWindowSize.height.value.toInt(), open.cascade)
    }
    // Growing (macOS, motion on): it starts a little smaller, around the same center.
    val grows = !reduceAtOpen && Os.isMac
    val start = remember { if (grows) shrunkAroundCenter(target, START_SCALE) else target }
    val windowState = rememberWindowState(
        size = DpSize(start.width.dp, start.height.dp),
        position = WindowPosition(start.x.dp, start.y.dp),
    )
    // Hidden until it is see-through, so the fade-in starts from nothing.
    var shown by remember { mutableStateOf(!grows) }
    var closing by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    // Marked closing in the same call, not a frame later from an effect: an open meanwhile makes a new window.
    val startClosing = {
        if (!closing) {
            windows.closing(open.id)
            closing = true
        }
    }
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = closeRequest::request,
        title = title,
        theme = chrome,
        state = windowState,
        visible = shown,
        minSize = SkinEditorWindowMinSize,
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
                if (ns != null && animateMacFrame(ns, target, OPEN_MILLIS, EMPHASIZED_DECELERATE_CURVE, screenGeometry)) {
                    delay(OPEN_MILLIS + 20L)
                }
                // In step with AppKit's last frame (or the whole way at once, where it couldn't animate).
                windowState.position = WindowPosition(target.x.dp, target.y.dp)
                windowState.size = DpSize(target.width.dp, target.height.dp)
            }
        }
        LaunchedEffect(window, closing) {
            if (!closing) return@LaunchedEffect
            // Opened again while it fades, the skin gets a new window (SkinEditorWindows.open); startClosing told it.
            if (!reduce) {
                val ns = window.nsPointer()
                val from = window.screenRect()
                coroutineScope {
                    if (ns != null && from != null) {
                        launch { animateMacFrame(ns, shrunkAroundCenter(from, START_SCALE), CLOSE_MILLIS, EMPHASIZED_ACCELERATE_CURVE, screenGeometry) }
                    }
                    fadeWindow(window, from = 1f, to = 0f)
                }
            }
            close()
        }
        val flash = remember { Animatable(0f) }
        LaunchedEffect(windows, open.id) {
            windows.focusRequests.collect { id ->
                if (id != open.id) return@collect
                bringToFront(window)
                // Two pulses of the outline; one quick fade under reduce motion.
                repeat(if (reduce) 1 else 2) {
                    flash.animateTo(1f, tween(if (reduce) 120 else 175))
                    flash.animateTo(0f, tween(if (reduce) 120 else 175))
                }
            }
        }
        // A quit asks this editor: forward, then its close prompt (straight through when nothing is unsaved by now).
        val asked = quitAsk == open.cascade
        LaunchedEffect(window, asked) {
            if (!asked) return@LaunchedEffect
            bringToFront(window)
            closeRequest.request()
        }
        Box(Modifier.fillMaxSize()) {
            SkinEditorContent(
                vm,
                onCloseConfirmed = {
                    startClosing()
                    windows.quitAnswered(open.cascade, keepGoing = true)
                },
                onCloseCancelled = { windows.quitAnswered(open.cascade, keepGoing = false) },
                closeRequest = closeRequest,
                skins = skinEntries,
                skinsDir = repository.skinsDir,
                onOpenSkin = windows::open,
                onDuplicated = windows::retarget,
            )
            FlashOutline(flash.value)
        }
    }
}
