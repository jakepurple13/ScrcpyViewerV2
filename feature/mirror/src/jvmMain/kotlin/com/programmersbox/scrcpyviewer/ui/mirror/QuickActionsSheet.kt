package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatColors
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatLiveDot
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.ui.mirror.files.AdbUnavailableState
import com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState
import com.programmersbox.scrcpyviewer.ui.mirror.links.LinksTabContent
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseController
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseSheetTab
import com.programmersbox.scrcpyviewer.ui.mirror.database.RootChip
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkMenuItems
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkSheetTab
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Storage
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatSheetTab
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import kotlin.math.roundToInt
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

/** Default and minimum width of the open sheet on the Actions tab, its drag bar included. */
val QUICK_ACTIONS_WIDTH = 280.dp

/** Default and minimum width of the open sheet on the Shell tab, its drag bar included. */
val QUICK_ACTIONS_SHELL_WIDTH = 400.dp

/** Default and minimum width of the open sheet on the Apps tab (three app cards a row), its drag bar included. */
val QUICK_ACTIONS_APPS_WIDTH = 480.dp

/** Default and minimum width of the open sheet on the Files tab, its drag bar included. */
val QUICK_ACTIONS_FILES_WIDTH = 440.dp

/** Default and minimum width of the open sheet on the Logcat tab, its drag bar included. */
val QUICK_ACTIONS_LOGCAT_WIDTH = 560.dp

/** Default and minimum width of the open sheet on the Links tab, its drag bar included. */
val QUICK_ACTIONS_LINKS_WIDTH = 400.dp

/** Default and minimum width of the open sheet on the Data tab (tables beside rows), its drag bar included. */
val QUICK_ACTIONS_DATABASE_WIDTH = 620.dp

/** Default and minimum width of the open sheet on the Network tab (the request list's columns), its drag bar included. */
val QUICK_ACTIONS_NETWORK_WIDTH = 560.dp

/** The Macros tab's default (and least) sheet width. */
val QUICK_ACTIONS_MACROS_WIDTH = 400.dp

/** The Inspect tab's default (and least) sheet width. */
val QUICK_ACTIONS_INSPECT_WIDTH = 440.dp

/** How far tab content slides, how long the incoming tab waits before fading in, how fast the outgoing one fades. */
private val SLIDE_OFFSET = 40.dp
private const val FADE_IN_DELAY_MILLIS = 60
private const val FADE_OUT_MILLIS = 160

/** Growing (opening, or to the Shell tab): 260 ms emphasized-decelerate; shrinking: 200 ms emphasized-accelerate. */
private fun <T> growSpec(grow: Boolean): TweenSpec<T> =
    if (grow) tween(OPEN_MILLIS, easing = EmphasizedDecelerate) else tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)

/** The sheet's open or close animation, for the window growing or shrinking with it. */
fun quickActionsSpec(open: Boolean): TweenSpec<Float> = growSpec(open)

/** How wide the sheet is: nothing while closed, else its tab's width in [widths]. */
fun sheetWidth(open: Boolean, tab: SheetTab, widths: SheetWidths = SheetWidths()): Dp = if (open) widths[tab] else 0.dp

/** The sheet's and window's width change from [from] to [to]: the open timing when growing, the close one otherwise. */
fun sheetWidthSpec(from: Dp, to: Dp): TweenSpec<Float> = growSpec(to > from)

/**
 * The "Slide" tab switch: the outgoing tab moves 40 dp toward the side it leaves from while fading out; the incoming
 * one enters from the other side, fading in slightly later. Tabs sit in order, so moving to a later one ([SheetTab.ordinal])
 * enters from the right with the open timing, and to an earlier one from the left with the close timing.
 */
fun slideTransform(from: SheetTab, to: SheetTab, density: Density): ContentTransform {
    val forward = to.ordinal > from.ordinal
    val offset = with(density) { SLIDE_OFFSET.roundToPx() }
    val sign = if (forward) 1 else -1
    val millis = if (forward) OPEN_MILLIS else CLOSE_MILLIS
    val enter = slideInHorizontally(growSpec(forward)) { sign * offset } +
        fadeIn(tween(millis - FADE_IN_DELAY_MILLIS, delayMillis = FADE_IN_DELAY_MILLIS, easing = LinearEasing))
    val exit = slideOutHorizontally(growSpec(forward)) { -sign * offset } +
        fadeOut(tween(FADE_OUT_MILLIS, easing = LinearEasing))
    return enter togetherWith exit
}

private val toggleIcons = mapOf(
    QuickToggle.DarkMode to Icons.Filled.DarkMode,
    QuickToggle.WiFi to Icons.Filled.Wifi,
    QuickToggle.AirplaneMode to Icons.Filled.AirplanemodeActive,
    QuickToggle.ShowTaps to Icons.Filled.TouchApp,
    QuickToggle.AutoRotate to Icons.Filled.ScreenRotation,
)

/** [toggle]'s icon; auto-rotate shows a locked rotation while off, like Android's quick settings tile. */
internal fun toggleIcon(toggle: QuickToggle, value: Boolean?): ImageVector =
    if (toggle == QuickToggle.AutoRotate && value == false) Icons.Filled.ScreenLockRotation else toggleIcons.getValue(toggle)

/**
 * The quick actions sheet docked right of the side toolbar, animating its own width (taken from the stage); [panel]
 * draws the sheet. The mirror window instead grows by the sheet's width and shows the panel in the new space.
 */
@Composable
fun QuickActionsSheet(open: Boolean, panel: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = open,
        enter = expandHorizontally(layoutSpring(), expandFrom = Alignment.Start) +
            slideInHorizontally(tween(OPEN_MILLIS, easing = EmphasizedDecelerate)) { -it / 12 } +
            fadeIn(tween(OPEN_MILLIS - 40, delayMillis = 40)),
        exit = shrinkHorizontally(layoutSpring(), shrinkTowards = Alignment.Start) +
            slideOutHorizontally(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) { -it / 12 } +
            fadeOut(tween(CLOSE_MILLIS)),
    ) {
        panel()
    }
}

/**
 * [QuickActionsPanel] as movable content. The window moves it between its pinned slot (while the window grows or
 * shrinks) and [QuickActionsSheet] around every open, close and tab switch; the tab transition, width animation and
 * scroll positions survive the move.
 */
@Composable
fun rememberQuickActionsPanel(
    state: QuickActionsUiState,
    onEvent: (QuickActionEvent) -> Unit,
    console: ShellConsole?,
    rowWidth: Dp?,
    filesTab: (@Composable () -> Unit)? = null,
    logcat: LogcatController? = null,
    links: LinksState? = null,
    database: DatabaseController? = null,
    network: NetworkController? = null,
    send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState? = null,
    inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState? = null,
    onInspectTap: (com.programmersbox.scrcpyviewer.inspect.ScreenNode) -> Unit = {},
    /** The Macros tab's content; none without adb. */
    macrosTab: (@Composable (sheetWidth: Dp, motion: Boolean) -> Unit)? = null,
): @Composable (Modifier) -> Unit {
    val currentState by rememberUpdatedState(state)
    return rememberQuickActionsPanel({ currentState }, onEvent, console, rowWidth, filesTab, logcat, links, database = database, network = network, send = send, inspect = inspect, onInspectTap = onInspectTap, macrosTab = macrosTab)
}

/**
 * The same, with the state read through [state] inside the panel: a sheet change (an icon, a keystroke, a drag step)
 * then recomposes the panel only, not whoever holds the [QuickActions].
 */
@Composable
fun rememberQuickActionsPanel(
    state: () -> QuickActionsUiState,
    onEvent: (QuickActionEvent) -> Unit,
    console: ShellConsole?,
    rowWidth: Dp?,
    filesTab: (@Composable () -> Unit)? = null,
    logcat: LogcatController? = null,
    links: LinksState? = null,
    /** The window's placement for the sheet while it keeps it fixed (a drag in progress); null: computed here. */
    placement: SheetPlacement? = null,
    database: DatabaseController? = null,
    network: NetworkController? = null,
    send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState? = null,
    inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState? = null,
    onInspectTap: (com.programmersbox.scrcpyviewer.inspect.ScreenNode) -> Unit = {},
    /** The Macros tab's content; none without adb. */
    macrosTab: (@Composable (sheetWidth: Dp, motion: Boolean) -> Unit)? = null,
): @Composable (Modifier) -> Unit {
    val currentState by rememberUpdatedState(state)
    val currentSend by rememberUpdatedState(send)
    val currentOnEvent by rememberUpdatedState(onEvent)
    val currentConsole by rememberUpdatedState(console)
    val currentRowWidth by rememberUpdatedState(rowWidth)
    val currentFilesTab by rememberUpdatedState(filesTab)
    val currentLogcat by rememberUpdatedState(logcat)
    val currentLinks by rememberUpdatedState(links)
    val currentPlacement by rememberUpdatedState(placement)
    val currentDatabase by rememberUpdatedState(database)
    val currentNetwork by rememberUpdatedState(network)
    val currentInspect by rememberUpdatedState(inspect)
    val currentInspectTap by rememberUpdatedState(onInspectTap)
    val currentMacrosTab by rememberUpdatedState(macrosTab)
    return remember {
        movableContentOf { modifier: Modifier ->
            QuickActionsPanel(
                currentState(), currentOnEvent, currentConsole, currentRowWidth, modifier, currentFilesTab, currentLogcat,
                links = currentLinks, fixedPlacement = currentPlacement, database = currentDatabase, network = currentNetwork,
                send = currentSend, inspect = currentInspect, onInspectTap = currentInspectTap, macrosTab = currentMacrosTab,
            )
        }
    }
}

/**
 * The sheet itself, at its tab's width from [QuickActionsUiState.widths], with the drag bar on its left edge.
 * [rowWidth] is the content row it shares with the stage and the side toolbar: the sheet leaves the stage
 * [STAGE_MIN_WIDTH] of it. Null (while the window grows or shrinks for the sheet, or unmeasured): only each tab's
 * minimum applies. A tab switch or reset animates the width with the tab switch's timing; a drag or a window resize
 * follows at once. [filesTab] is the Files tab's content (none without adb), [logcat] the Logcat tab's controller (none
 * without adb).
 */
@Composable
fun QuickActionsPanel(
    state: QuickActionsUiState,
    onEvent: (QuickActionEvent) -> Unit,
    console: ShellConsole?,
    rowWidth: Dp? = null,
    modifier: Modifier = Modifier,
    filesTab: (@Composable () -> Unit)? = null,
    logcat: LogcatController? = null,
    /** False under the OS's reduce motion: the Logcat segment's marks and label swap, and placement changes, snap. */
    motion: Boolean = !LocalReduceMotion.current,
    /** The Links tab's state; null (no adb) says adb isn't available. */
    links: LinksState? = null,
    /** The current tab's placement while the window keeps it fixed (a drag in progress); null: from its saved width. */
    fixedPlacement: SheetPlacement? = null,
    /** The Send tab's Notification, Broadcast and Activity segments; null (no adb) shows only Link. */
    send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState? = null,
    /** The Data tab's controller; null (no adb) says adb isn't available. */
    database: DatabaseController? = null,
    /** The Network tab's controller; null (no adb) says adb isn't available. */
    network: NetworkController? = null,
    inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState? = null,
    onInspectTap: (com.programmersbox.scrcpyviewer.inspect.ScreenNode) -> Unit = {},
    /** The Macros tab's content; none without adb. */
    macrosTab: (@Composable (sheetWidth: Dp, motion: Boolean) -> Unit)? = null,
) {
    fun fit(width: Dp, tab: SheetTab) = fitSheetWidth(
        width, tab, rowWidth, SIDE_TOOLBAR_WIDTH, saved = state.widths[tab],
        placement = fixedPlacement.takeIf { tab == state.tab },
    )
    val tab = state.tab
    val shown = fit(state.widths[tab], tab)
    val placement = fixedPlacement ?: sheetPlacement(state.widths[tab], tab, rowWidth, SIDE_TOOLBAR_WIDTH)
    val animated = remember { Animatable(shown, Dp.VectorConverter) }
    // Plain holders, read in effects and layout only: the tab the width last settled on, and whether the next width
    // change animates (a tab switch or reset) rather than following at once (a drag, a key press, a window resize).
    val settledTab = remember { arrayOf(tab) }
    val animating = remember { BooleanArray(1) }
    if (settledTab[0] != tab) {
        settledTab[0] = tab
        animating[0] = true
    }
    // A placement change (docked, floating, full) springs the width like a layout move; the window resizing within one
    // placement follows at once. A tab switch keeps its own timing.
    val settledPlacement = remember { arrayOf(placement) }
    val springing = remember { BooleanArray(1) }
    if (settledPlacement[0] != placement) {
        settledPlacement[0] = placement
        if (!animating[0] && motion && rowWidth != null && shown != animated.value) {
            animating[0] = true
            springing[0] = true
        }
    }
    val currentShown by rememberUpdatedState(shown)
    LaunchedEffect(tab, shown) {
        if (animating[0]) {
            // The timing of sheetWidthSpec, or the layout spring for a placement change.
            animated.animateTo(shown, if (springing[0]) layoutSpring() else growSpec(shown > animated.value))
            animating[0] = false
            springing[0] = false
        } else {
            animated.snapTo(shown)
        }
    }
    Row(
        modifier.layout { measurable, constraints ->
            // Read here, in layout, so the animation's frames re-measure without recomposing the sheet (a drag does
            // recompose it: each step is a new width in the UI state). Never narrower than the pinned slot.
            val width = constraints.constrainWidth((if (animating[0]) animated.value else currentShown).roundToPx())
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }.fillMaxHeight()
            .reportsSheetFocus()
            // An Esc nothing in the sheet used (a field clears its filter first) closes the sheet.
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onEvent(QuickActionEvent.Close)
                    true
                } else {
                    false
                }
            },
    ) {
        SheetDragBar(
            width = shown,
            fit = { fit(it, tab) },
            onResize = {
                animating[0] = false // a drag that cuts a tab switch short follows the pointer from here
                springing[0] = false
                onEvent(QuickActionEvent.Resize(it))
            },
            onResizeDone = { onEvent(QuickActionEvent.ResizeDone(tab)) }, // the tab resized, whatever shows by then
            saveKey = tab,
            onReset = {
                if (fit(SheetWidths.default(tab), tab) != shown) animating[0] = true
                onEvent(QuickActionEvent.ResetWidth)
            },
        )
        SheetContent(state, onEvent, console, columns = tileColumns(fit(state.widths.actions, SheetTab.Actions)), filesTab, logcat, shown, motion, links, database, network, send, inspect, onInspectTap, macrosTab)
    }
}

@Composable
private fun RowScope.SheetContent(
    state: QuickActionsUiState,
    onEvent: (QuickActionEvent) -> Unit,
    console: ShellConsole?,
    columns: Int,
    filesTab: (@Composable () -> Unit)?,
    logcat: LogcatController?,
    sheetWidth: Dp,
    motion: Boolean,
    links: LinksState?,
    database: DatabaseController?,
    network: NetworkController?,
    send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState?,
    inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState?,
    onInspectTap: (com.programmersbox.scrcpyviewer.inspect.ScreenNode) -> Unit,
    macrosTab: (@Composable (sheetWidth: Dp, motion: Boolean) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    var overflow by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f).fillMaxHeight().background(colors.surfaceContainerHigh).padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick actions", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (database != null) RootChip(state.root, motion) { onEvent(QuickActionEvent.AskRoot) }
                }
                Text(
                    when (state.tab) {
                        SheetTab.Files -> "Browse and move files on this device"
                        SheetTab.Database -> "Browse and edit this app's databases"
                        SheetTab.Network -> "Watch an app's requests on this device"
                        SheetTab.Logcat -> "Live log from this device"
                        SheetTab.Send -> "Open a link, post a notification, or send an intent"
                        SheetTab.Inspect -> "Look at this screen's layout"
                        SheetTab.Macros -> "Record taps and play them back"
                        else -> "Runs adb shell on this device"
                    },
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            // ↗ on the Network tab, once the companion is installed: the sheet's view moves into its own window (or,
            // while it is already out, one more window opens on another app).
            AnimatedVisibility(
                visible = state.tab == SheetTab.Network && network?.companion == com.programmersbox.scrcpyviewer.capture.CompanionStatus.Current,
                enter = expandHorizontally(if (motion) layoutSpring() else snap()) + fadeIn(if (motion) tween(200) else snap()),
                exit = shrinkHorizontally(if (motion) layoutSpring() else snap()) + fadeOut(if (motion) tween(120) else snap()),
            ) {
                NetworkPopOutButton { network?.popOut() }
            }
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }, Modifier.reportsSheetFocus()) {
                    if (state.tab == SheetTab.Network && network != null) NetworkMenuItems(network) { overflow = false }
                    DropdownMenuItem(
                        text = { Text("Manage actions…") },
                        onClick = {
                            overflow = false
                            onEvent(QuickActionEvent.Manage(null))
                        },
                    )
                }
            }
            IconButton(onClick = { onEvent(QuickActionEvent.Close) }) {
                Icon(Icons.Filled.Close, contentDescription = "Close quick actions")
            }
        }
        SheetTabs(
            state.tab, state.consoleRunning, state.filesTransfersRunning, state.logcatPopped, state.logcatLive, state.databasePopped, sheetWidth,
            networkLive = state.networkLive,
            networkPopped = state.networkPopped,
            inspectLive = state.inspectLive,
            onSelect = { if (it != state.tab) onEvent(QuickActionEvent.SelectTab(it)) },
            Modifier.padding(start = TABS_SIDE_PADDING, end = TABS_SIDE_PADDING, top = 8.dp),
            motion,
        )
        // The command field takes focus on every switch to Shell: composed afresh, or, when a switch away is reversed
        // mid-transition, kept and selected again.
        AnimatedContent(
            targetState = state.tab,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { slideTransform(initialState, targetState, density) },
            contentAlignment = Alignment.TopStart,
        ) { tab ->
            when (tab) {
                SheetTab.Actions -> ActionsTabContent(state, onEvent, columns)
                SheetTab.Apps -> AppsTabContent(state.apps, state.enabled) { onEvent(QuickActionEvent.Apps(it)) }
                // No Files tab content means no adb: say so rather than show nothing.
                SheetTab.Files -> if (filesTab != null) filesTab() else AdbUnavailableState()
                SheetTab.Database -> if (database != null) {
                    DatabaseSheetTab(database, sheetWidth, motion) { onEvent(QuickActionEvent.ShowDebuggableApps) }
                } else {
                    AdbUnavailableState()
                }
                SheetTab.Network -> if (network != null) NetworkSheetTab(network, sheetWidth, motion) else AdbUnavailableState()
                SheetTab.Inspect -> if (inspect != null) {
                    val dialogs = remember(inspect) { com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs(inspect.notify) }
                    InspectTab(
                        inspect, sheetWidth, motion, onTap = onInspectTap,
                        onSave = { name ->
                            com.programmersbox.scrcpyviewer.ui.common.onPickerThread { dialogs.save("Save accessibility check", name, "md") }
                        },
                    )
                } else {
                    AdbUnavailableState()
                }
                SheetTab.Macros -> macrosTab?.invoke(sheetWidth, motion) ?: AdbUnavailableState()
                // No Links state means no adb, said the same way.
                SheetTab.Send -> if (links != null) {
                    com.programmersbox.scrcpyviewer.ui.mirror.send.SendTab(send, motion, onSave = { n, c -> onEvent(QuickActionEvent.SaveSend(n, c)) }) {
                        LinksTabContent(links, state.apps, state.enabled, { onEvent(QuickActionEvent.Links(it)) }, motion = motion)
                    }
                } else {
                    AdbUnavailableState()
                }
                // No controller means no adb, said the same way.
                SheetTab.Logcat -> if (logcat != null) LogcatSheetTab(logcat, sheetWidth, motion) else AdbUnavailableState()
                SheetTab.Shell -> if (console != null) {
                    ShellTabContent(
                        console, state.custom.filterIsInstance<RunOnceAction>(), selected = state.tab == SheetTab.Shell, onEvent,
                    )
                }
            }
        }
    }
    // At the sheet level, not in a tab: a Shell tab chip opens the same prompts as a tile.
    RunPrompts(state, onEvent)
}

private val TrackShape = RoundedCornerShape(10.dp)
private val SegmentShape = RoundedCornerShape(8.dp)

/** Segments narrower than this use labelSmall for their labels instead of labelLarge (Linux fonts run wider). */
private val SMALL_LABEL_UNDER = 60.dp

/** Space left and right of the segmented control, and inside its track around the segments. */
private val TABS_SIDE_PADDING = 12.dp
private val TRACK_PADDING = 3.dp

/**
 * Segments narrower than this show their icons instead of their names (nine names don't fit the narrowest sheet).
 * With nine segments the names show from a 488 dp sheet (the Logcat, Network and Data tabs' widths).
 */
internal val ICON_SEGMENT_UNDER = 50.dp

/** The names ⇄ icons cross-fade as the sheet is resized across [ICON_SEGMENT_UNDER]. */
internal const val SEGMENT_ICONS_MILLIS = 200

/** Segment icons, and the gap after one to the Shell dot or Files badge (smaller than a name's: segments are narrow). */
private val SEGMENT_ICON_SIZE = 16.dp
private val ICON_GAP = 2.dp

/** Each tab's icon in the icon-only tab bar. */
internal fun SheetTab.icon(): ImageVector = when (this) {
    SheetTab.Actions -> Icons.Filled.Bolt
    SheetTab.Apps -> Icons.Filled.Apps
    SheetTab.Shell -> Icons.Filled.Terminal
    SheetTab.Files -> Icons.Filled.Folder
    SheetTab.Database -> Icons.Filled.Storage
    SheetTab.Network -> Icons.Filled.SwapHoriz
    SheetTab.Send -> Icons.AutoMirrored.Filled.Send
    SheetTab.Logcat -> Icons.AutoMirrored.Filled.List
    SheetTab.Inspect -> Icons.Outlined.Layers
    SheetTab.Macros -> Icons.Outlined.TouchApp
}

/**
 * The Actions / Apps / Shell / Files / Links / Logcat segmented control. The highlight glides to the selected segment
 * with the tab switch's timing; the Shell segment shows a red dot while a console command runs, the Files one a count of
 * running transfers, the Logcat one a window icon while Logcat is in its own window (plus a green dot while it runs
 * there). When a segment would be narrower than [ICON_SEGMENT_UNDER] every segment shows its icon instead of its name,
 * with the name as a tooltip, the two cross-fading over [SEGMENT_ICONS_MILLIS]; the dot, badge and window icon stay.
 */
@Composable
private fun SheetTabs(
    tab: SheetTab,
    consoleRunning: Boolean,
    filesRunning: Int,
    /** Logcat is in its own window: its segment shows a window icon. */
    logcatPopped: Boolean,
    /** ...and running: a blinking green dot as well. */
    logcatLive: Boolean,
    /** Databases is in its own window: the Data segment shows a window icon. */
    databasePopped: Boolean,
    /** The width the sheet is settling on (the selected tab's), not the animating one: the label size follows it. */
    sheetWidth: Dp,
    /** Network capture is running: the Network segment shows a blinking green dot. */
    networkLive: Boolean,
    /** A Network view is in its own window: the Network segment shows a window icon. */
    networkPopped: Boolean = false,
    /** An Inspect tool is on: the Inspect segment shows a green dot. */
    inspectLive: Boolean = false,
    onSelect: (SheetTab) -> Unit,
    modifier: Modifier = Modifier,
    /** False under the OS's reduce motion: the Logcat segment's label swap, icon and dot snap. */
    motion: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val segments = SheetTab.entries.size
    // Forward (to the right) uses the open timing, backward the close one, like the content's slide.
    val previous = remember { arrayOf(tab) } // the tab before this one: picks the glide's timing
    val position by animateFloatAsState(tab.ordinal.toFloat(), growSpec(tab.ordinal > previous[0].ordinal))
    SideEffect { previous[0] = tab }
    var lastCount by remember { mutableIntStateOf(filesRunning) } // stays readable while the badge scales out
    if (filesRunning > 0 && filesRunning != lastCount) lastCount = filesRunning
    // Five labels fit the Actions tab's 280 dp only two sizes down (and without tracking, for the Shell dot and Files
    // badge). Picked from the width the sheet settles on and eased with the width's own timing, so a tab switch
    // never snaps the labels halfway through the sheet's resize.
    val track = sheetWidth - SHEET_DRAG_BAR_WIDTH - TABS_SIDE_PADDING * 2 - TRACK_PADDING * 2
    val compact = track / segments < SMALL_LABEL_UNDER
    val toCompact by animateFloatAsState(if (compact) 1f else 0f, segmentSpec(!compact, motion)) // larger labels as the sheet grows
    val typography = MaterialTheme.typography
    val labelStyle = typography.labelLarge.copy(
        fontSize = lerp(typography.labelLarge.fontSize, typography.labelSmall.fontSize, toCompact),
        letterSpacing = lerp(typography.labelLarge.letterSpacing.takeIf { it.isSp } ?: 0.sp, 0.sp, toCompact),
    )
    // Nine names don't fit the narrowest sheets: under 50 dp a segment, icons replace them (decided, like the label size,
    // from the width the sheet settles on, so a tab switch cross-fades from its first frame).
    // Under 380 dp of sheet the control is compact instead: every segment shows its icon, the selected one its name
    // too, in a segment that springs wider (SELECTED_WEIGHT) as the selection moves.
    val narrow = sheetTabsCompact(sheetWidth)
    val iconMode = !narrow && track / segments < ICON_SEGMENT_UNDER
    val weightSpec: FiniteAnimationSpec<Float> = if (motion) layoutSpring() else snap()
    val weights = SheetTab.entries.map { segment ->
        animateFloatAsState(if (narrow && segment == tab) SELECTED_WEIGHT else 1f, weightSpec)
    }
    val toIconState = animateFloatAsState(if (iconMode) 1f else 0f, if (motion) tween(SEGMENT_ICONS_MILLIS) else snap())
    val toIcon by toIconState
    // Between a label and the Shell dot or Files badge: "Files" plus its badge needs the narrower gap at small sizes,
    // and an icon the narrowest (a segment is then about 40 dp).
    val gap = lerp(lerp(6.dp, 4.dp, toCompact), ICON_GAP, toIcon)
    // While Logcat is in its own window, its segment swaps the label for the window icon when the label, dot and icon
    // don't fit side by side: decided, like the label size, from the width the sheet settles on, in the settled style.
    // With icons for names, the window icon (badged with the live dot) stands for Logcat.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Whether [segment]'s label plus [marks] (each after a gap) overflows its share of the track, in the settled style.
    fun overflows(segment: SheetTab, marks: List<Dp>): Boolean {
        val settled = if (compact) {
            typography.labelSmall.copy(letterSpacing = 0.sp)
        } else {
            typography.labelLarge
        }
        val label = measurer.measure(segment.label(), settled.copy(fontWeight = FontWeight.SemiBold), maxLines = 1).size.width
        val settledGap = if (compact) 4.dp else 6.dp
        return marks.fold(with(density) { label.toDp() }) { w, m -> w + settledGap + m } > track / segments
    }
    val logcatIconOnly = logcatPopped && (iconMode || narrow) ||
        logcatPopped && overflows(SheetTab.Logcat, listOf(LIVE_DOT_SIZE, WINDOW_ICON_SIZE))
    // The Network segment likewise, for its live dot and window icon: when they don't fit beside the label (or names
    // are icons), its icon stands alone (the window icon while popped) with the dot as a corner badge. The compact
    // control already badges its icon, except while popped.
    val networkMarks = listOfNotNull(LIVE_DOT_SIZE.takeIf { networkLive }, WINDOW_ICON_SIZE.takeIf { networkPopped })
    val networkIconOnly = networkMarks.isNotEmpty() && (iconMode || narrow || overflows(SheetTab.Network, networkMarks))
    val inspectIconOnly = inspectLive && (iconMode || narrow || overflows(SheetTab.Inspect, listOf(LIVE_DOT_SIZE)))
    Box(
        modifier.fillMaxWidth().height(36.dp).clip(TrackShape).background(colors.surfaceContainerHighest)
            .padding(TRACK_PADDING),
    ) {
        Box(
            Modifier.fillMaxHeight()
                .layout { measurable, constraints ->
                    // One segment wide, offset by the animated position (read here, in layout, not in composition).
                    val w = weights.map { it.value }
                    val total = w.sum()
                    if (total == segments.toFloat()) {
                        val segment = constraints.maxWidth / segments
                        val placeable = measurable.measure(constraints.copy(minWidth = segment, maxWidth = segment))
                        layout(constraints.maxWidth, placeable.height) {
                            placeable.placeRelative((position * segment).roundToInt(), 0)
                        }
                    } else {
                        // Compact: the segments' animated widths; the highlight spans the selected one's as it glides.
                        val left = weightedEdge(position, w, total, constraints.maxWidth)
                        val right = weightedEdge(position + 1f, w, total, constraints.maxWidth)
                        val width = (right - left).roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                        layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(left.roundToInt(), 0) }
                    }
                }
                .clip(SegmentShape)
                .background(colors.surface),
        )
        Row(Modifier.fillMaxSize().selectableGroup()) {
            SheetTab.entries.forEach { segment ->
                val selected = segment == tab
                val weight = weights[segment.ordinal].value
                SegmentTooltip(segment.label(), show = iconMode || narrow, Modifier.weight(weight).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxSize().clip(SegmentShape)
                            .selectable(selected, role = Role.Tab) { onSelect(segment) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                      SegmentBody(narrow, motion) { compact ->
                       Row(verticalAlignment = Alignment.CenterVertically) {
                        val tint = if (selected) colors.onSurface else colors.onSurfaceVariant
                        if (compact && !(segment == SheetTab.Logcat && logcatPopped) && !(segment == SheetTab.Network && networkPopped)) {
                            CompactSegment(
                                segment, selected, tint, labelStyle, motion,
                                dot = segment == SheetTab.Shell && consoleRunning,
                                badge = if (segment == SheetTab.Files) filesRunning else 0,
                                lastBadge = lastCount,
                                live = segment == SheetTab.Network && networkLive || segment == SheetTab.Inspect && inspectLive,
                            )
                        } else {
                        val label = @Composable { labelModifier: Modifier ->
                            SegmentName(
                                segment.label(), segment.icon(), iconMode, { toIconState.value }, labelModifier, tint,
                            ) { wordModifier ->
                                Text(
                                    segment.label(), wordModifier, style = labelStyle, maxLines = 1, softWrap = false,
                                    color = tint,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                        if (segment == SheetTab.Logcat) {
                            LogcatSegmentLabel(
                                label, logcatIconOnly, logcatLive,
                                ring = if (selected) colors.surface else colors.surfaceContainerHighest,
                                tint = if (selected) colors.onSurface else colors.onSurfaceVariant,
                                motion = motion,
                            )
                        } else if (segment == SheetTab.Network) {
                            LogcatSegmentLabel(
                                label, networkIconOnly, networkLive,
                                ring = if (selected) colors.surface else colors.surfaceContainerHighest,
                                tint = if (selected) colors.onSurface else colors.onSurfaceVariant,
                                motion = motion,
                                icon = if (networkPopped) Icons.AutoMirrored.Filled.OpenInNew else SheetTab.Network.icon(),
                                iconSize = if (networkPopped) WINDOW_ICON_SIZE else SEGMENT_ICON_SIZE,
                                iconDescription = if (networkPopped) "Network, open in its own window" else SheetTab.Network.label(),
                                liveDescription = NETWORK_LIVE,
                            )
                        } else if (segment == SheetTab.Inspect) {
                            LogcatSegmentLabel(
                                label, inspectIconOnly, inspectLive,
                                ring = if (selected) colors.surface else colors.surfaceContainerHighest,
                                tint = if (selected) colors.onSurface else colors.onSurfaceVariant,
                                motion = motion,
                                icon = SheetTab.Inspect.icon(),
                                iconSize = SEGMENT_ICON_SIZE,
                                iconDescription = SheetTab.Inspect.label(),
                                liveDescription = INSPECT_LIVE,
                            )
                        } else {
                            label(Modifier)
                        }
                        if (segment == SheetTab.Shell && consoleRunning) {
                            Box(
                                Modifier.padding(start = gap).size(6.dp).background(colors.error, CircleShape)
                                    .semantics { contentDescription = "Command running" },
                            )
                        }
                        if (segment == SheetTab.Files) {
                            AnimatedVisibility(
                                visible = filesRunning > 0,
                                enter = scaleIn(growSpec(true)),
                                exit = scaleOut(growSpec(false)),
                            ) {
                                val count = lastCount
                                Box(
                                    Modifier.padding(start = gap).defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                        .semantics { contentDescription = if (count == 1) "1 transfer running" else "$count transfers running" }
                                        .background(colors.primary, CircleShape).padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onPrimary)
                                }
                            }
                        }
                        if (segment == SheetTab.Logcat) {
                            LogcatSegmentMarks(logcatPopped && !logcatIconOnly, logcatLive && !logcatIconOnly, gap, motion)
                        }
                        if (segment == SheetTab.Database) LogcatSegmentMarks(databasePopped && !iconMode, false, gap, motion)
                        if (segment == SheetTab.Network) {
                            LogcatSegmentMarks(networkPopped && !networkIconOnly, networkLive && !networkIconOnly, gap, motion, NETWORK_LIVE)
                        }
                        if (segment == SheetTab.Inspect) {
                            LogcatSegmentMarks(false, inspectLive && !inspectIconOnly, gap, motion, INSPECT_LIVE)
                        }
                        }
                       }
                      }
                    }
                }
            }
        }
    }
}

/** A compact tab control's selected segment is this many times as wide as the others. */
private const val SELECTED_WEIGHT = 2.2f

/** Where the segment edge at fractional segment [index] falls in [width] px, for segments weighted [weights]. */
private fun weightedEdge(index: Float, weights: List<Float>, total: Float, width: Int): Float {
    val whole = index.toInt().coerceIn(0, weights.size)
    var at = 0f
    for (k in 0 until whole) at += weights[k]
    if (whole < weights.size) at += (index - whole) * weights[whole]
    return at / total * width
}

/**
 * A segment's content, cross-fading when the control turns compact or back (its size unclipped, so corner badges
 * stay whole); at once without [motion].
 */
@Composable
private fun SegmentBody(compact: Boolean, motion: Boolean, content: @Composable (Boolean) -> Unit) {
    AnimatedContent(
        targetState = compact,
        transitionSpec = {
            if (motion) {
                (fadeIn(tween(SEGMENT_ICONS_MILLIS)) togetherWith fadeOut(tween(SEGMENT_ICONS_MILLIS))) using SizeTransform(clip = false) { _, _ -> layoutSpring() }
            } else {
                (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = false) { _, _ -> snap() }
            }
        },
        contentAlignment = Alignment.Center,
    ) { content(it) }
}

/** How far a compact segment's Files badge and Shell dot reach past its icon's top-end corner. */
private val BADGE_OVERLAP = 8.dp
private val DOT_OVERLAP = 3.dp

/**
 * A compact segment: [tab]'s icon, with the Shell [dot] or the Files [badge] count on its top-end corner, and, while
 * [selected], its name after it (growing in). The icon names the segment while the name is hidden.
 */
@Composable
private fun CompactSegment(
    tab: SheetTab,
    selected: Boolean,
    tint: androidx.compose.ui.graphics.Color,
    labelStyle: androidx.compose.ui.text.TextStyle,
    motion: Boolean,
    dot: Boolean,
    badge: Int,
    lastBadge: Int,
    /** The green live dot (Network capturing) on the icon's top-end corner. */
    live: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Box {
        Icon(tab.icon(), contentDescription = if (selected) null else tab.label(), Modifier.size(SEGMENT_ICON_SIZE), tint = tint)
        AnimatedVisibility(
            visible = live,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = DOT_OVERLAP, y = -DOT_OVERLAP),
            enter = scaleIn(segmentSpec(true, motion)),
            exit = scaleOut(segmentSpec(false, motion)),
        ) {
            LiveDot(motion, description = NETWORK_LIVE)
        }
        if (dot) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = DOT_OVERLAP, y = -DOT_OVERLAP).size(6.dp)
                    .background(colors.error, CircleShape)
                    .semantics { contentDescription = "Command running" },
            )
        }
        AnimatedVisibility(
            visible = badge > 0,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = BADGE_OVERLAP, y = -BADGE_OVERLAP + 2.dp),
            enter = scaleIn(segmentSpec(true, motion)),
            exit = scaleOut(segmentSpec(false, motion)),
        ) {
            val count = lastBadge
            Box(
                Modifier.defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
                    .semantics { contentDescription = if (count == 1) "1 transfer running" else "$count transfers running" }
                    .background(colors.primary, CircleShape).padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    count.toString(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    color = colors.onPrimary,
                )
            }
        }
    }
    // The name keeps clear of the badge or dot on the icon's corner.
    val room = when {
        badge > 0 -> BADGE_OVERLAP + 2.dp
        dot || live -> DOT_OVERLAP + 4.dp
        else -> 4.dp
    }
    val start by animateDpAsState(room, if (motion) layoutSpring() else snap())
    AnimatedVisibility(
        visible = selected,
        // The width springs like the segment's own; the fades keep the segment's timing.
        enter = expandHorizontally(if (motion) layoutSpring() else snap()) + fadeIn(segmentSpec(true, motion)),
        exit = shrinkHorizontally(if (motion) layoutSpring() else snap()) + fadeOut(segmentSpec(false, motion)),
    ) {
        Text(
            tab.label(), Modifier.padding(start = start), style = labelStyle, maxLines = 1, softWrap = false,
            color = tint, fontWeight = FontWeight.SemiBold,
        )
    }
}

private val LIVE_DOT_SIZE = 6.dp
private val WINDOW_ICON_SIZE = 14.dp

/** The label ⇄ window icon cross-fade of a narrow Logcat segment: 280 ms, eased like the segment's other changes. */
private const val LABEL_SWAP_MILLIS = 280

/** [growSpec], or a snap when [motion] is off (the OS reduces motion). */
private fun <T> segmentSpec(grow: Boolean, motion: Boolean): FiniteAnimationSpec<T> = if (motion) growSpec(grow) else snap()

/** What the Network segment's live dot says. */
private const val NETWORK_LIVE = "Capturing network traffic"
private const val INSPECT_LIVE = "Inspecting this screen"

/** The green live dot (the shared [LogcatLiveDot]), read out as [description]; it blinks unless [motion] is off. */
@Composable
private fun LiveDot(motion: Boolean, modifier: Modifier = Modifier, description: String = "Logcat running") {
    LogcatLiveDot(
        LogcatColors.level(LogLevel.Info).first, LIVE_DOT_SIZE, blinking = true,
        modifier.semantics { contentDescription = description },
        motion = motion,
    )
}

/**
 * After the Logcat label, where they fit: the live dot ([live], scales in) and the window icon ([popped], grows from 0
 * to 14 dp wide), each [gap] after what comes before it. Without [motion] they appear and go at once.
 */
@Composable
private fun LogcatSegmentMarks(popped: Boolean, live: Boolean, gap: Dp, motion: Boolean, liveDescription: String = "Logcat running") {
    AnimatedVisibility(
        visible = live,
        // The widths spring like the segment's own; the scales and fades keep the segment's timing.
        enter = scaleIn(segmentSpec(true, motion)) + expandHorizontally(if (motion) layoutSpring() else snap()),
        exit = scaleOut(segmentSpec(false, motion)) + shrinkHorizontally(if (motion) layoutSpring() else snap()),
    ) {
        LiveDot(motion, Modifier.padding(start = gap), liveDescription)
    }
    AnimatedVisibility(
        visible = popped,
        enter = expandHorizontally(if (motion) layoutSpring() else snap()) + fadeIn(segmentSpec(true, motion)),
        exit = shrinkHorizontally(if (motion) layoutSpring() else snap()) + fadeOut(segmentSpec(false, motion)),
    ) {
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "In its own window",
            Modifier.padding(start = gap).size(WINDOW_ICON_SIZE),
        )
    }
}

/**
 * The Logcat segment's [label], or, when [iconOnly] (Logcat is in its own window and the segment is too narrow for the
 * label and its marks), the window icon in its place, the two cross-fading over [LABEL_SWAP_MILLIS]. The icon carries
 * the segment's name for accessibility; while [live] the green dot sits on its top-end corner as a badge, ringed in the
 * segment's background ([ring]). Without [motion] the swap and the badge snap. The Network segment uses it too, with
 * its own [icon] while capture runs but no window is out.
 */
@Composable
private fun LogcatSegmentLabel(
    label: @Composable (Modifier) -> Unit,
    iconOnly: Boolean,
    live: Boolean,
    ring: androidx.compose.ui.graphics.Color,
    tint: androidx.compose.ui.graphics.Color,
    motion: Boolean,
    /** What stands in for the label: the window icon by default (the Network segment's own icon while not popped). */
    icon: ImageVector = Icons.AutoMirrored.Filled.OpenInNew,
    iconSize: Dp = WINDOW_ICON_SIZE,
    iconDescription: String = "Logcat, open in its own window",
    liveDescription: String = "Logcat running",
) {
    val easing = if (iconOnly) EmphasizedAccelerate else EmphasizedDecelerate
    val toIcon by animateFloatAsState(
        if (iconOnly) 1f else 0f,
        if (motion) tween(LABEL_SWAP_MILLIS, easing = easing) else snap(),
    )
    Box(contentAlignment = Alignment.Center) {
        // Hidden behind the icon, the label keeps the segment's width and leaves the name to the icon.
        label(
            Modifier.graphicsLayer { alpha = 1f - toIcon }
                .then(if (iconOnly) Modifier.clearAndSetSemantics { } else Modifier),
        )
        if (iconOnly || toIcon > 0f) {
            Box(Modifier.size(iconSize).graphicsLayer { alpha = toIcon }) {
                Icon(
                    icon,
                    contentDescription = if (iconOnly) iconDescription else null,
                    Modifier.fillMaxSize(),
                    tint = tint,
                )
                AnimatedVisibility(
                    visible = live && iconOnly,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
                    enter = scaleIn(segmentSpec(true, motion)),
                    exit = scaleOut(segmentSpec(false, motion)),
                ) {
                    LiveDot(motion, Modifier.background(ring, CircleShape).padding(1.5.dp), liveDescription)
                }
            }
        }
    }
}

/**
 * A segment's name: [word] (the label) or, in [iconMode], [icon], cross-fading by [toIcon] (0 the word, 1 the icon).
 * The width eases between the two, so the Shell dot and Files badge after it slide along rather than jump. In icon mode
 * the icon carries the name for accessibility and the hidden word is not read out.
 */
@Composable
private fun SegmentName(
    name: String,
    icon: ImageVector,
    iconMode: Boolean,
    toIcon: () -> Float,
    modifier: Modifier,
    tint: androidx.compose.ui.graphics.Color,
    word: @Composable (Modifier) -> Unit,
) {
    Layout(
        content = {
            word(
                Modifier.graphicsLayer { alpha = 1f - toIcon() }
                    .then(if (iconMode) Modifier.clearAndSetSemantics { } else Modifier),
            )
            Icon(
                icon, contentDescription = if (iconMode) name else null,
                Modifier.size(SEGMENT_ICON_SIZE).graphicsLayer { alpha = toIcon() }, tint = tint,
            )
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val wordPlaceable = measurables[0].measure(loose)
        val iconPlaceable = measurables[1].measure(loose)
        val t = toIcon()
        val width = constraints.constrainWidth((wordPlaceable.width + (iconPlaceable.width - wordPlaceable.width) * t).roundToInt())
        val height = maxOf(wordPlaceable.height, iconPlaceable.height)
        layout(width, height) {
            wordPlaceable.placeRelative((width - wordPlaceable.width) / 2, (height - wordPlaceable.height) / 2)
            iconPlaceable.placeRelative((width - iconPlaceable.width) / 2, (height - iconPlaceable.height) / 2)
        }
    }
}

/**
 * The segment's name as a hover tooltip while [show] (segments show icons); in name mode there is no tooltip area at
 * all. The content is moved, not rebuilt, between the two wrappers (both a Box with [modifier]), so a mode change
 * keeps its state and does not shift the layout.
 */
/** The sheet header's ↗ on the Network tab: "Open Network in its own window", said by its tooltip too. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetworkPopOutButton(onClick: () -> Unit) {
    TooltipArea(tooltip = { LabelTooltip(NETWORK_POP_OUT) }) {
        IconButton(onClick = onClick) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = NETWORK_POP_OUT, Modifier.size(20.dp))
        }
    }
}

private const val NETWORK_POP_OUT = "Open Network in its own window"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SegmentTooltip(name: String, show: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val current by rememberUpdatedState(content)
    val body = remember { movableContentOf { current() } }
    if (show) {
        TooltipArea(
            tooltip = { LabelTooltip(name, shape = RoundedCornerShape(4.dp)) },
            modifier = modifier,
        ) { body() }
    } else {
        Box(modifier) { body() }
    }
}
