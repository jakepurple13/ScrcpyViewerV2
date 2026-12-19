package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import androidx.compose.ui.window.rememberWindowState
import com.programmersbox.scrcpyviewer.ui.bugreport.isOpenReportKey
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.systemReducesMotion
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.window.AppWindow
import com.programmersbox.scrcpyviewer.ui.window.bringToFront
import com.programmersbox.scrcpyviewer.ui.window.launch.fadeWindow
import com.programmersbox.scrcpyviewer.ui.window.launch.setWindowAlpha
import dev.nucleusframework.application.LocalNucleusApplicationScope
import kotlinx.coroutines.flow.drop

/** A Network window's size, every time one opens. */
val NETWORK_WINDOW_SIZE = DpSize(900.dp, 640.dp)

/** The smallest a Network window can be dragged to; the panel goes list-first below two panes (840 dp). */
val NetworkWindowMinSize = DpSize(360.dp, 360.dp)

/**
 * "Network · Notes · Galaxy A15", or "Network · Pick an app · …" before the window has an app. In All apps mode
 * ([allApps]): "Network · All apps · …", or how many apps its filter shows.
 */
fun networkWindowTitle(view: NetworkView, deviceName: String, allApps: Boolean = false): String {
    val what = when {
        !allApps -> view.app?.label ?: "Pick an app"
        view.appFilter.isEmpty() -> "All apps"
        view.appFilter.size == 1 -> "1 app"
        else -> "${view.appFilter.size} apps"
    }
    return "Network · $what · $deviceName"
}

/**
 * One [NetworkWindow] per [NetworkController.windows] entry. A window that left the list stays composed until its
 * closing fade has run. Composed inside the mirror window's composition, so every Network window closes with it.
 */
@Composable
fun NetworkWindows(
    controller: NetworkController,
    deviceName: String,
    theme: AppTheme,
    /** ⌘⇧O (Ctrl+Shift+O): opens the bug report picker, as in the mirror window. */
    onOpenReport: () -> Unit = {},
) {
    val live = controller.windows
    // Every window opened and not yet faded out; a closed one leaves once its fade has run (onGone).
    var opened by remember { mutableStateOf<List<NetworkView>>(emptyList()) }
    LaunchedEffect(live) { opened = (opened + live).distinct() }
    (opened + live).distinct().sortedBy { it.id }.forEach { view ->
        key(view.id) {
            NetworkWindow(controller, view, deviceName, theme, onGone = { opened = opened - view }, onOpenReport = onOpenReport)
        }
    }
}

/**
 * [view]'s own window, titled by [networkWindowTitle], at [NETWORK_WINDOW_SIZE] each time it opens: the request panel
 * for the view's app, with Put back in the title bar. Closing it drops its app from the watched set (capture keeps
 * running); [NetworkController.raise] brings it to the front. It fades in and out like Logcat's window.
 */
@Composable
fun NetworkWindow(
    controller: NetworkController,
    view: NetworkView,
    deviceName: String,
    theme: AppTheme,
    onGone: () -> Unit = {},
    /** ⌘⇧O (Ctrl+Shift+O): opens the bug report picker, as in the mirror window. */
    onOpenReport: () -> Unit = {},
) {
    val open = view in controller.windows
    var up by remember { mutableStateOf(false) }
    if (!open && !up) return
    val motion = remember { !systemReducesMotion() }
    val state = rememberWindowState(size = NETWORK_WINDOW_SIZE)
    var shown by remember { mutableStateOf(!motion) }
    val title = networkWindowTitle(view, deviceName, controller.mode == CaptureMode.All)
    val gone by rememberUpdatedState(onGone)
    LocalNucleusApplicationScope.current.AppWindow(
        onCloseRequest = { controller.closeWindow(view.id) },
        title = title,
        theme = theme,
        state = state,
        visible = shown,
        minSize = NetworkWindowMinSize,
        reduceMotion = !motion,
        // ⌘⇧O opens a bug report from here too.
        onPreviewKeyEvent = { event ->
            if (isOpenReportKey(event)) {
                if (event.type == KeyEventType.KeyDown) onOpenReport()
                true
            } else {
                false
            }
        },
        titleBar = { NetworkTitleBar(title, controller, view) },
    ) {
        val window = nucleusWindow
        LaunchedEffect(window, open) {
            up = true
            if (open) {
                if (!shown) {
                    setWindowAlpha(window, 0f)
                    shown = true
                    withFrameNanos { }
                    fadeWindow(window, from = 0f, to = 1f)
                }
            } else {
                if (motion) fadeWindow(window, from = 1f, to = 0f)
                up = false
                gone()
            }
        }
        NetworkWindowContent(controller, view, motion, shown, onRaise = { bringToFront(window) })
    }
}

/**
 * What a [NetworkWindow] shows: the setup steps until capture runs, then [view]'s request panel at the window's width
 * (two panes from 840 dp), and [onRaise] once per [NetworkController.raise] of this view after it composes.
 */
@Composable
fun NetworkWindowContent(controller: NetworkController, view: NetworkView, motion: Boolean, shown: Boolean, onRaise: () -> Unit) {
    val raise by rememberUpdatedState(onRaise)
    LaunchedEffect(view) {
        // A count from before this composition is not a request to this window.
        snapshotFlow { view.raiseRequests }.drop(1).collect { raise() }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (shown) CompositionLocalProvider(LocalNetworkHost provides view.id) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (showsPanel(controller.session)) {
                    NetworkPanel(controller, view, maxWidth, motion, inWindow = true)
                } else {
                    NetworkSetup(controller, motion)
                }
            }
            NetworkConfirmDialog(controller)
        }
    }
}

private val PutBackShape = RoundedCornerShape(6.dp)

/**
 * The window's title bar slot: [title], then Put back. Put back is off while the sheet shows another app, which it
 * would replace ([NetworkController.canDock]); its tooltip says so.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetworkTitleBar(title: String, controller: NetworkController, view: NetworkView) {
    val canDock = controller.canDock(view.id)
    val tip = if (canDock) "Put back in the quick actions sheet" else "The sheet already shows ${controller.sheet.app?.label ?: "an app"}"
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TooltipArea(tooltip = { LabelTooltip(tip) }) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                IconButton(
                    onClick = { controller.dock(view.id) },
                    enabled = canDock,
                    modifier = Modifier.size(width = 28.dp, height = 24.dp),
                    shape = PutBackShape,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Input, contentDescription = "Put back", Modifier.size(16.dp))
                }
            }
        }
    }
}
