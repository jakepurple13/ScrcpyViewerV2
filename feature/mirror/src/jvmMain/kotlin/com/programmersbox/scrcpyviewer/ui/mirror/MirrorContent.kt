package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.draw.shadow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseController
import com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.first

/** The mirror window's content (stateless, so it can be rendered offscreen). */
@Composable
fun MirrorContent(
    state: MirrorUiState,
    frame: State<VideoFrame?>,
    onZoom: (ZoomCommand) -> Unit,
    onAction: (MirrorAction) -> Unit,
    onReconnect: () -> Unit,
    onPointer: (PointerEvent) -> Unit,
    onViewSize: (IntSize) -> Unit,
    onStageSize: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
    /** The frame to draw, read at draw time ([frame] only triggers the redraw). */
    latestFrame: () -> VideoFrame? = { frame.value },
    /** The fps and REC readouts, read by the status line alone; null shows [MirrorUiState.fps] and its recordingLabel. */
    readouts: StatusReadouts? = null,
    /**
     * The quick actions panel's full state, read inside the panel so a sheet change recomposes only the sheet; null
     * reads [MirrorUiState.quickActions].
     */
    quickActionsPanelState: (() -> QuickActionsUiState)? = null,
    /** `show-touches`: the click dots drawn over the frame. */
    clickIndicator: ClickIndicator? = null,
    /** The stage's bounds in window pixels. */
    onStageBounds: (Rect) -> Unit = {},
    /** The video view's top-left in window pixels, whenever it moves (a zoomed stage scrolls it). */
    onViewOrigin: (Offset) -> Unit = {},
    /** False when the window draws [TopStrip] as its title bar; the divider below it stays. */
    showTopStrip: Boolean = true,
    onQuickAction: (QuickActionEvent) -> Unit = {},
    /**
     * Set while the window grows or shrinks for the quick actions sheet: the stage keeps this width (px) and the sheet
     * shows in whatever width is left. Null: the sheet animates its own width, taken from the stage.
     */
    pinnedStageWidth: Int? = null,
    /** The device screen's wake (0 off, 1 on; see [WakeStage]), read at draw time. Null: no wake animation. */
    wake: (() -> Float)? = null,
    /** The quick actions sheet's Shell tab console; null shows an empty Shell tab. */
    shellConsole: ShellConsole? = null,
    /** The quick actions sheet's Files tab content; null shows an empty Files tab. */
    filesTab: (@Composable () -> Unit)? = null,
    /** The quick actions sheet's Logcat tab; null (no adb) says adb isn't available. */
    logcat: LogcatController? = null,
    /** The quick actions sheet's Links tab; null (no adb) says adb isn't available. */
    links: LinksState? = null,
    /** The quick actions sheet's Send tab segments beyond Link; null (no adb) shows only Link. */
    send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState? = null,
    /** The quick actions sheet's Data tab; null (no adb) says adb isn't available. */
    database: DatabaseController? = null,
    network: com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController? = null,
    /** The quick actions sheet's Inspect tab; null (no adb) says adb isn't available. */
    inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState? = null,
    /** Inspect's Tap it: a tap on the phone at the node's centre. */
    onInspectTap: (com.programmersbox.scrcpyviewer.inspect.ScreenNode) -> Unit = {},
    /** The quick actions sheet's Macros tab content; null (no adb) says adb isn't available. */
    macrosTab: (@Composable (sheetWidth: androidx.compose.ui.unit.Dp, motion: Boolean) -> Unit)? = null,
    /** The quick actions sheet's bounds in root pixels while it shows, null once it is gone. */
    onSheetBounds: (Rect?) -> Unit = {},
    /** Taps the leading window sent here: the same dot and click ring, at the spot they landed. */
    followIndicator: ClickIndicator? = null,
    /** Where the toolbar's Screenshot (camera) button is on screen: the markup editor window can grow from it. */
    screenshotButton: ScreenBoundsRef? = null,
    /** Drawn over the stage, above the video and its overlays (the screenshot flash and thumbnail). */
    stageOverlay: @Composable BoxScope.() -> Unit = {},
    /**
     * The view that took [onPointer]'s events is gone (Fit and zoom swapped canvases, or the stage left): a release of
     * a button pressed on it will never come.
     */
    onInputDetached: () -> Unit = {},
    /** True while the quick actions sheet floats over the stage, whose scrim then takes the pointer: no input to send. */
    onStageCovered: (Boolean) -> Unit = {},
    /** A device rotation: the stage turns the picture, the window reshapes along (it sets [RotationTurn.reshapeWindow]). */
    rotation: RotationTurn = remember { RotationTurn() },
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    // A press in the sheet marks itself on the way down (Initial pass); a press anywhere else takes keyboard focus out
    // of the sheet, so typing goes to the device again. Closing the sheet does the same. A plain holder.
    val pressInSheet = remember { BooleanArray(1) }
    val sheetPresses = remember {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) pressInSheet[0] = true
                }
            }
        }
    }
    val sheetOpen = state.quickActions.open
    LaunchedEffect(sheetOpen) { if (!sheetOpen) focusManager.clearFocus() }
    Column(
        modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Final).type != PointerEventType.Press) continue
                    if (!pressInSheet[0]) focusManager.clearFocus()
                    pressInSheet[0] = false
                }
            }
        },
    ) {
        if (showTopStrip) NoTitleBarScope.TopStrip(state, onZoom = onZoom)
        HorizontalDivider(color = colors.outlineVariant)
        val density = LocalDensity.current
        val reduceMotion = LocalReduceMotion.current
        // The row's width is known in the first composition, so a narrow window starts with the sheet already placed.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val rowWidth = maxWidth
            val quick = state.quickActions
            // Where the sheet goes (SheetPlacement), from the window's width once it has grown or shrunk for the sheet
            // (the growth runs first). While the window does (pinned), a sheet floating in full view keeps floating; any
            // other docks, as the growth expects. A closed sheet keeps its last place until it has animated out. A plain
            // holder, written here and read only here.
            val memo = remember { SheetPlaceMemo() }
            // While the sheet's drag bar is held the placement stays put (no relayout under the pointer); it is
            // recomputed, and glides, once the drag ends.
            var resizing by remember { mutableStateOf(false) }
            LaunchedEffect(sheetOpen) { if (!sheetOpen) resizing = false }
            val computed = sheetPlacement(quick.widths[quick.tab], quick.tab, rowWidth, SIDE_TOOLBAR_WIDTH)
            val placement = when {
                sheetOpen && pinnedStageWidth == null -> if (resizing && memo.wasOpen) memo.placement else computed
                sheetOpen -> if (memo.floatingShown) memo.placement else SheetPlacement.Docked
                else -> memo.placement
            }
            val floating = placement != SheetPlacement.Docked
            // The floating sheet animates in and out over the stage. It starts shown when the sheet was already open (the
            // window narrowed under it) or on a first frame, so a placement change glides instead of entering again.
            val floatingVisible = remember(floating) { MutableTransitionState(memo.wasOpen || memo.first) }
            floatingVisible.targetState = sheetOpen
            memo.floatingShown = floating && floatingVisible.currentState
            memo.placement = when {
                sheetOpen -> placement
                floating && !(floatingVisible.isIdle && !floatingVisible.currentState) -> placement // still animating out
                else -> SheetPlacement.Docked
            }
            // A sheet opening anew starts where it is placed: no glide from where it was in an earlier session.
            val reopening = sheetOpen && !memo.wasOpen && !memo.first
            memo.wasOpen = sheetOpen
            memo.first = false
            val covered = sheetOpen && floating
            val currentDetached by rememberUpdatedState(onInputDetached)
            val currentCovered by rememberUpdatedState(onStageCovered)
            LaunchedEffect(covered) {
                // The stage's view no longer gets the pointer: a press on it would never see its release.
                if (covered) currentDetached()
                currentCovered(covered)
            }
            val toolbarGlide = rememberGlide()
            val sheetGlide = rememberGlide()
            if (reopening) SideEffect { sheetGlide.forget() } // runs before this frame's placement
            // While the window grows or shrinks the row is mid-change; the sheet keeps its own width then.
            val panelState = quickActionsPanelState ?: { state.quickActions }
            val currentOnQuickAction by rememberUpdatedState(onQuickAction)
            val onPanelEvent: (QuickActionEvent) -> Unit = remember {
                { event ->
                    when (event) {
                        is QuickActionEvent.Resize -> resizing = true
                        is QuickActionEvent.ResizeDone -> resizing = false
                        else -> Unit
                    }
                    currentOnQuickAction(event)
                }
            }
            val panel = rememberQuickActionsPanel(
                panelState, onPanelEvent, shellConsole, rowWidth.takeIf { pinnedStageWidth == null }, filesTab, logcat,
                links, placement = placement.takeIf { resizing && pinnedStageWidth == null }, database = database,
                network = network, send = send, inspect = inspect, onInspectTap = onInspectTap, macrosTab = macrosTab,
            )
            // Where the sheet is, so the window's file drop leaves it to the sheet (the Files tab takes drops there).
            val currentSheetBounds by rememberUpdatedState(onSheetBounds)
            val sheetBounds = Modifier.onGloballyPositioned { currentSheetBounds(it.boundsInRoot()) }
            val sheetMoves = Modifier.glide(sheetGlide, floating, animate = !reduceMotion)
            Row(Modifier.fillMaxSize()) {
                Box(
                    // Floating, the stage keeps the row less the toolbar even while the window grows or shrinks: the
                    // sheet covers it, and the toolbar stays at the end edge.
                    (if (pinnedStageWidth != null && !floating) Modifier.width(with(density) { pinnedStageWidth.toDp() }) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .background(state.background ?: colors.surfaceDim)
                        .onSizeChanged(onStageSize)
                        .onGloballyPositioned { onStageBounds(it.boundsInWindow()) },
                ) {
                    val disconnected = state.disconnected
                    if (wake == null) {
                        Stage(state, frame, latestFrame, onPointer, onViewSize, clickIndicator, onViewOrigin, followIndicator, onInputDetached, rotation)
                    } else {
                        WakeStage(wake, standby = !disconnected) {
                            Stage(state, frame, latestFrame, onPointer, onViewSize, clickIndicator, onViewOrigin, followIndicator, onInputDetached, rotation)
                        }
                    }
                    // While the screen is still asleep its standby line stands in for the skeleton.
                    val awake by remember(wake) { derivedStateOf { wake == null || wake() >= 1f } }
                    // Fully qualified: the enclosing Row's RowScope.AnimatedVisibility would otherwise win.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = awake && !disconnected && (state.status == SessionStatus.Connecting || state.frameSize == null),
                        enter = fadeIn(tween(OPEN_MILLIS, easing = EmphasizedDecelerate)),
                        // Quick: the frame is already fading in underneath, and the skeleton is not its shape.
                        exit = fadeOut(tween(SKELETON_OUT_MILLIS, easing = EmphasizedAccelerate)),
                    ) {
                        StageSkeleton(state.frameSize?.let(state.orientation::orientedSize))
                    }
                    // The card keeps what it said while it leaves (a reconnect is already Connecting). A plain holder.
                    val lastDown = remember { arrayOfNulls<MirrorUiState>(1) }
                    if (disconnected) lastDown[0] = state
                    androidx.compose.animation.AnimatedVisibility(
                        visible = disconnected,
                        enter = fadeIn(tween(SCRIM_IN_MILLIS, easing = EmphasizedDecelerate)),
                        exit = fadeOut(tween(CLOSE_MILLIS, delayMillis = CARD_DELAY_MILLIS, easing = EmphasizedAccelerate)),
                    ) {
                        DisconnectedScrim(lastDown[0] ?: state, onReconnect)
                    }
                    // Keep the last hint while fading out, so the overlay doesn't go blank mid-animation.
                    // A plain holder, not snapshot state: writing it during composition invalidates nothing.
                    val lastHint = remember { DropHintHolder() }
                    state.dropHint?.let { lastHint.hint = it }
                    // Fully qualified: the enclosing Row's RowScope.AnimatedVisibility would otherwise win.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = state.dropHint != null,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(200)),
                    ) {
                        lastHint.hint?.let { DropOverlay(it) }
                    }
                    stageOverlay()
                    // Under the floating sheet: dims the stage and keeps its input from the device. Here, in the stage, it
                    // fades out under the toolbar and sheet as they glide back to docked.
                    StageScrim(visible = covered)
                }
                // At the row's end edge while the sheet floats; it glides there and back as the placement changes.
                SideToolbar(state, onAction, screenshotButton, Modifier.glide(toolbarGlide, floating, animate = !reduceMotion), rotation.presses)
                if (floating) {
                    // Drawn over the stage below.
                } else if (pinnedStageWidth != null) {
                    // The panel stays put; the growing window uncovers it. Never narrower than the space it is given,
                    // so a tab switch's width change leaves no gap while the window catches up.
                    Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                        DisposableEffect(Unit) { onDispose { currentSheetBounds(null) } }
                        panel(AtLeastAvailableWidth.then(sheetMoves).then(sheetPresses).then(sheetBounds))
                    }
                } else {
                    QuickActionsSheet(state.quickActions.open) {
                        DisposableEffect(Unit) { onDispose { currentSheetBounds(null) } }
                        panel(sheetMoves.then(sheetPresses).then(sheetBounds))
                    }
                }
            }
            if (floating) {
                // Over the stage only (the toolbar stays usable), anchored to the toolbar's start.
                val stageWidth = (rowWidth - SIDE_TOOLBAR_WIDTH).coerceAtLeast(0.dp)
                Box(Modifier.width(stageWidth).fillMaxHeight()) {
                    androidx.compose.animation.AnimatedVisibility(
                        visibleState = floatingVisible,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        enter = if (reduceMotion) {
                            fadeIn(tween(REDUCED_FADE_MILLIS))
                        } else {
                            slideInHorizontally(tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) { it / 12 } +
                                fadeIn(tween(OPEN_MILLIS - 40, delayMillis = 40))
                        },
                        exit = if (reduceMotion) {
                            fadeOut(tween(REDUCED_FADE_MILLIS))
                        } else {
                            slideOutHorizontally(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) { it / 12 } +
                                fadeOut(tween(CLOSE_MILLIS))
                        },
                    ) {
                        DisposableEffect(Unit) { onDispose { currentSheetBounds(null) } }
                        Box(Modifier.fillMaxHeight().then(sheetMoves).shadow(FLOATING_SHEET_ELEVATION)) {
                            panel(sheetPresses.then(sheetBounds))
                        }
                    }
                }
            }
        }
        // While an AI agent controls or reads this phone's capture: who, and Take back. On any tab, sheet open or not.
        network?.let { com.programmersbox.scrcpyviewer.ui.mirror.network.AgentWindowBanner(it) }
        HorizontalDivider(color = colors.outlineVariant)
        StatusLine(state, readouts)
    }
}
