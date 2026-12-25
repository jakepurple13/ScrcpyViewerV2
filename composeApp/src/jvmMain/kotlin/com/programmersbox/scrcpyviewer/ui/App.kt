package com.programmersbox.scrcpyviewer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.theme.Badge
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.theme.skinSlotModifier
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.navigation.railShowsLabels
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import com.programmersbox.scrcpyviewer.ui.navigation.RailIndicator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.ui.semantics.contentDescription
import com.programmersbox.scrcpyviewer.agent.AgentBoard
import com.programmersbox.scrcpyviewer.agent.AppQuestionNotices
import com.programmersbox.scrcpyviewer.agent.AppQuestions
import com.programmersbox.scrcpyviewer.ui.agents.AppQuestionDialog
import com.programmersbox.scrcpyviewer.agent.BackgroundSessions
import com.programmersbox.scrcpyviewer.agent.BoardState
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.takeBackControl
import com.programmersbox.scrcpyviewer.ui.agents.AgentsActions
import com.programmersbox.scrcpyviewer.ui.agents.AgentsScreen
import com.programmersbox.scrcpyviewer.ui.agents.AgentsSelection
import com.programmersbox.scrcpyviewer.ui.agents.agentsBadgeDescription
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.navigation.railRoutes
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.graphicsLayer
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.OPEN_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.OvershootEasing
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.ui.actions.ActionsScreen
import com.programmersbox.scrcpyviewer.ui.actions.ActionsViewModel
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.devices.DevicesScreen
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoViewModel
import com.programmersbox.scrcpyviewer.ui.devices.DevicesViewModel
import com.programmersbox.scrcpyviewer.ui.devices.showNotices
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.recordResultMessage
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelNavDisplay
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelNavigator
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelRoute
import com.programmersbox.scrcpyviewer.ui.mirror.LocalMirrorWindowHandle
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.onboarding.OnboardingDialog
import com.programmersbox.scrcpyviewer.ui.onboarding.PrivacyChoices
import com.programmersbox.scrcpyviewer.ui.onboarding.PrivacyPromptDialog
import com.programmersbox.scrcpyviewer.ui.onboarding.onboardingPageCount
import com.programmersbox.scrcpyviewer.ui.onboarding.rememberPrivacyPromptOpen
import com.programmersbox.scrcpyviewer.ui.presets.NativePresetFileDialogs
import com.programmersbox.scrcpyviewer.ui.presets.PresetsScreen
import com.programmersbox.scrcpyviewer.ui.presets.PresetsViewModel
import com.programmersbox.scrcpyviewer.ui.settings.NativeSettingsFileDialogs
import com.programmersbox.scrcpyviewer.ui.settings.SettingsScreen
import com.programmersbox.scrcpyviewer.ui.settings.SettingsViewModel
import com.programmersbox.scrcpyviewer.ui.settings.SkinFileDrop
import com.programmersbox.scrcpyviewer.ui.settings.firstTaking
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.update.UpdateDialog
import com.programmersbox.scrcpyviewer.ui.update.UpdateViewModel
import com.programmersbox.scrcpyviewer.update.UpdateState
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import com.programmersbox.scrcpyviewer.actions.ActionInbox
import com.programmersbox.scrcpyviewer.skins.SkinInbox
import org.koin.compose.koinInject
import androidx.compose.ui.graphics.compositeOver
import com.programmersbox.scrcpyviewer.ui.theme.LocalStyleTokens
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.drawBevel
import org.koin.compose.viewmodel.koinViewModel
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.ui.common.openExternally
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorEvent
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsViewModel
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.ui.bugreport.CANCELLED_MESSAGE
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportDropOverlay
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportsRailRing
import com.programmersbox.scrcpyviewer.ui.bugreport.reportZipDrop
import com.programmersbox.scrcpyviewer.ui.bugreport.takeBugReportInMainWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.TakeReportDialogHost
import com.programmersbox.scrcpyviewer.ui.bugreport.TakeReportDialogState
import com.programmersbox.scrcpyviewer.ui.bugreport.finishedMessage
import com.programmersbox.scrcpyviewer.ui.bugreport.railProgress
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.runtime.DisposableEffect
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.traces.PerfettoLauncher
import com.programmersbox.scrcpyviewer.traces.TraceWindows
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.ui.bugreport.mainWindowDropTarget
import com.programmersbox.scrcpyviewer.ui.traces.TracesScreen
import com.programmersbox.scrcpyviewer.ui.traces.TracesState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.traces.record.RecordDialogHost
import com.programmersbox.scrcpyviewer.ui.traces.record.RecordTraceDialogHost
import com.programmersbox.scrcpyviewer.ui.traces.record.canRecordTrace
import com.programmersbox.scrcpyviewer.ui.traces.record.mainWindowFailures
import com.programmersbox.scrcpyviewer.ui.traces.record.showRecordFailures
import java.nio.file.Path
import com.programmersbox.scrcpyviewer.ui.common.rememberPickerGuard
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.filled.LibraryAdd
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportZipDropTarget
import com.programmersbox.scrcpyviewer.ui.devices.DevicesEvent
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.runmany.RunManyRoute
import com.programmersbox.scrcpyviewer.ui.runmany.RunManyEvent
import com.programmersbox.scrcpyviewer.ui.runmany.RunManyViewModel

private val TopLevelRoute.label: String
    get() = when (this) {
        TopLevelRoute.Devices -> "Devices"
        TopLevelRoute.Presets -> "Presets"
        TopLevelRoute.Actions -> "Actions"
        TopLevelRoute.RunMany -> "Many"
        TopLevelRoute.Agents -> "Agents"
        TopLevelRoute.Reports -> "Reports"
        TopLevelRoute.Traces -> "Traces"
        TopLevelRoute.Repros -> "Repros"
        TopLevelRoute.Settings -> "Settings"
    }

private val TopLevelRoute.icon: ImageVector
    get() = when (this) {
        TopLevelRoute.Devices -> Icons.Filled.PhoneAndroid
        TopLevelRoute.Presets -> Icons.Filled.Tune
        TopLevelRoute.Actions -> Icons.Filled.Bolt
        TopLevelRoute.RunMany -> Icons.Filled.LibraryAdd
        TopLevelRoute.Agents -> Icons.Filled.AutoAwesome
        TopLevelRoute.Reports -> Icons.Filled.BugReport
        TopLevelRoute.Traces -> Icons.Outlined.Timeline
        // The mirror window's Repro button's icon.
        TopLevelRoute.Repros -> Icons.Outlined.History
        TopLevelRoute.Settings -> Icons.Filled.Settings
    }

/**
 * The navigation rail. Its selection pill is one shape drawn behind all items ([RailIndicator]) rather than each
 * item's own indicator, so it travels between destinations: the edge facing the move leads, the other follows.
 */
/**
 * The Agents badge: the number of background sessions waiting on a notification's answer ([waiting]). It pops in and
 * out, and breathes while it shows (steady under reduce motion).
 */
@Composable
private fun AgentsBadge(waiting: Int) {
    // The count it had, kept for its exit.
    val last = remember { intArrayOf(waiting) }
    if (waiting > 0) last[0] = waiting
    SettingsBadge(waiting > 0, pulse = waiting > 0 && !LocalReduceMotion.current) { modifier ->
        Badge(modifier.semantics { contentDescription = agentsBadgeDescription(last[0]) }) { Text("${last[0]}") }
    }
}

/** The Settings badge: pops in and out with [visible], and breathes while [pulse] (a background download). */
@Composable
private fun SettingsBadge(
    visible: Boolean,
    pulse: Boolean,
    badge: @Composable (Modifier) -> Unit = { Badge(it) },
) {
    // The infinite transition runs only while pulsing.
    val pulseScale: State<Float>? = if (pulse) {
        rememberInfiniteTransition(label = "badgePulse").animateFloat(
            1f, 1.35f, infiniteRepeatable(tween(BADGE_PULSE_MILLIS, easing = EmphasizedDecelerate), RepeatMode.Reverse),
            label = "badgeScale",
        )
    } else {
        null
    }
    AnimatedVisibility(
        visible,
        enter = scaleIn(tween(OPEN_MILLIS, easing = OvershootEasing)) + fadeIn(),
        exit = scaleOut(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) + fadeOut(),
    ) {
        // Read in the layer only, so the pulse redraws without recomposing.
        badge(Modifier.graphicsLayer {
            val s = pulseScale?.value ?: 1f
            scaleX = s
            scaleY = s
        })
    }
}

private const val BADGE_PULSE_MILLIS = 700

/**
 * The Run on many badge: how many phones the Devices list has ticked while it selects. It pops in, bumps when the count
 * changes (not under reduce motion), and scales out at 0.
 */
@Composable
private fun RunManyBadge(count: Int) {
    // The count it had, kept for its exit.
    val last = remember { intArrayOf(count) }
    if (count > 0) last[0] = count
    val bump = remember { Animatable(1f) }
    val reduceMotion = LocalReduceMotion.current
    val seen = remember { intArrayOf(count) }
    LaunchedEffect(count) {
        val grew = seen[0] > 0 && count > 0 && seen[0] != count
        seen[0] = count
        if (!grew || reduceMotion) return@LaunchedEffect
        bump.snapTo(1.3f)
        bump.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
    }
    SettingsBadge(count > 0, pulse = false) { modifier ->
        Badge(
            modifier.graphicsLayer {
                scaleX = bump.value
                scaleY = bump.value
            }.semantics { contentDescription = runManyBadgeDescription(last[0]) },
        ) { Text("${last[0]}") }
    }
}

/** The Run on many badge's description, for [count] ticked phones. */
internal fun runManyBadgeDescription(count: Int): String = if (count == 1) "1 phone selected" else "$count phones selected"

/**
 * [reportsRunning]: a bug report is being taken, so the Reports item shows a ring at [reportsProgress] (spinning when
 * null). [onReportsBounds] gets the Reports icon's window bounds, for the take-report dialog to shrink into.
 */
@Composable
internal fun Rail(
    navigator: TopLevelNavigator,
    settingsBadge: Boolean,
    windowWidth: Dp,
    settingsBadgePulse: Boolean = false,
    reportsRunning: Boolean = false,
    reportsProgress: Float? = null,
    onReportsBounds: (Rect) -> Unit = {},
    agentsShown: Boolean = false,
    agentsWaiting: Int = 0,
    /** Phones ticked in the Devices list's select mode: the Run on many item's badge. */
    runManySelecting: Int = 0,
    /** A rail item's click; by default it shows that destination. */
    onSelect: (TopLevelRoute) -> Unit = navigator::select,
) {
    val showLabels = railShowsLabels(windowWidth)
    val reduceMotion = LocalReduceMotion.current
    val railWidth by animateDpAsState(if (showLabels) 80.dp else 60.dp, if (reduceMotion) tween(120) else layoutSpring())
    val indicator = remember { RailIndicator() }
    val selected = navigator.current
    val selectedCenter = indicator.centers[selected]
    val halfHeight = with(LocalDensity.current) { IndicatorHeight.toPx() / 2 }
    LaunchedEffect(indicator, selected, selectedCenter, halfHeight) {
        selectedCenter?.let { indicator.moveTo(selected, it, halfHeight) }
    }
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalStyleTokens.current
    // Glass fills the pill with the accent; Soft presses it in; Retro draws it as a pushed-in button.
    val pill = when (tokens.style) {
        ThemeStyle.Glass -> scheme.primary
        ThemeStyle.Soft -> tokens.softDark.copy(alpha = 0.45f).compositeOver(scheme.surface)
        ThemeStyle.Retro -> scheme.surfaceContainerHighest
        ThemeStyle.Material, ThemeStyle.Custom -> scheme.secondaryContainer
    }
    val onPill = when (tokens.style) {
        ThemeStyle.Glass -> scheme.onPrimary
        ThemeStyle.Soft -> scheme.primary
        ThemeStyle.Retro -> scheme.onSurface
        ThemeStyle.Material, ThemeStyle.Custom -> scheme.onSecondaryContainer
    }
    val container = if (tokens.style == ThemeStyle.Glass) scheme.surfaceContainerLow else scheme.surfaceContainer
    // A skin's rail and rail item recipes replace the background and the pill; without them, the usual look.
    val skinRail = skinSlotModifier(SkinSlot.Rail, emptySet(), RectangleShape, container)
    val skinPill = skinSlotModifier(SkinSlot.RailItem, setOf(SkinState.Selected), RoundedCornerShape(50), pill)
    // Set during placement, before the items report their positions.
    val railCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // A short window scrolls the rail. The pill and the items scroll together, so a scroll never moves the pill.
    Box(Modifier.fillMaxHeight().then(skinRail ?: Modifier.background(container))) {
    Box(
        Modifier.verticalScroll(rememberScrollState())
            .onPlaced { railCoordinates[0] = it }
            .drawBehind {
                if (!indicator.placed || skinPill != null) return@drawBehind
                // Animated edges are read here, so the move only redraws.
                val width = IndicatorWidth.toPx()
                val top = indicator.top.value
                val topLeft = Offset(indicator.centerX - width / 2, top)
                val pillSize = Size(width, indicator.bottom.value - top)
                val corner = if (tokens.style == ThemeStyle.Retro) 0f else IndicatorHeight.toPx() / 2
                drawRoundRect(pill, topLeft = topLeft, size = pillSize, cornerRadius = CornerRadius(corner))
                if (tokens.style == ThemeStyle.Retro) drawBevel(tokens.bevel, raised = false, topLeft, pillSize)
            },
    ) {
        if (skinPill != null) {
            // The skinned pill follows the same animated edges, read during layout, so the move only re-places it.
            Box(
                Modifier.layout { measurable, _ ->
                    val width = IndicatorWidth.roundToPx()
                    val height = (indicator.bottom.value - indicator.top.value).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(0, 0) {
                        if (indicator.placed) {
                            placeable.place((indicator.centerX - width / 2f).roundToInt(), indicator.top.value.roundToInt())
                        }
                    }
                }.then(skinPill),
            )
        }
        // The rail's own minimum width is 80 dp; a tight outer width wins over it.
        NavigationRail(Modifier.width(railWidth), containerColor = Color.Transparent, contentColor = contentColorFor(container)) {
            val railItem: @Composable (TopLevelRoute) -> Unit = { route ->
                val icon = Modifier.onGloballyPositioned { coordinates ->
                    val rail = railCoordinates[0] ?: return@onGloballyPositioned
                    if (!rail.isAttached || !coordinates.isAttached) return@onGloballyPositioned
                    val center = rail.localPositionOf(coordinates, Offset(coordinates.size.width / 2f, coordinates.size.height / 2f))
                    if (indicator.centers[route] != center) indicator.centers[route] = center
                }
                NavigationRailItem(
                    selected = route == selected,
                    onClick = { onSelect(route) },
                    // The item clears its icon's semantics, so the ring's progress is told on the item itself.
                    modifier = if (route == TopLevelRoute.Reports && reportsRunning) {
                        Modifier.semantics {
                            progressBarRangeInfo = reportsProgress?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
                        }
                    } else {
                        Modifier
                    },
                    icon = {
                        if (route == TopLevelRoute.Settings) {
                            BadgedBox(badge = { SettingsBadge(settingsBadge, settingsBadgePulse) }) {
                                Icon(route.icon, contentDescription = route.label, modifier = icon)
                            }
                        } else if (route == TopLevelRoute.Reports) {
                            BadgedBox(badge = { ReportsRailRing(reportsRunning, reportsProgress) }) {
                                Icon(
                                    route.icon,
                                    contentDescription = route.label,
                                    modifier = icon.onGloballyPositioned { onReportsBounds(it.boundsInWindow()) },
                                )
                            }
                        } else if (route == TopLevelRoute.Agents) {
                            BadgedBox(badge = { AgentsBadge(agentsWaiting) }) {
                                Icon(route.icon, contentDescription = route.label, modifier = icon)
                            }
                        } else if (route == TopLevelRoute.RunMany) {
                            BadgedBox(badge = { RunManyBadge(runManySelecting) }) {
                                Icon(route.icon, contentDescription = route.label, modifier = icon)
                            }
                        } else {
                            Icon(route.icon, contentDescription = route.label, modifier = icon)
                        }
                    },
                    label = {
                        AnimatedVisibility(
                            showLabels,
                            enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn() + expandVertically(layoutSpring()),
                            exit = if (reduceMotion) fadeOut(tween(120)) else fadeOut() + shrinkVertically(layoutSpring()),
                        ) { Text(route.label) }
                    },
                    // The shared pill above replaces the item's own indicator.
                    colors = NavigationRailItemDefaults.colors(
                        indicatorColor = Color.Transparent, selectedIconColor = onPill,
                    ),
                )
            }
            TopLevelRoute.all.forEach { route ->
                // Agents comes and goes with agent access: it opens its place in the rail, or folds it away.
                if (route == TopLevelRoute.Agents) {
                    AnimatedVisibility(
                        agentsShown,
                        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn() + expandVertically(layoutSpring()),
                        exit = if (reduceMotion) fadeOut(tween(120)) else fadeOut() + shrinkVertically(layoutSpring()),
                    ) { railItem(route) }
                } else {
                    railItem(route)
                }
            }
        }
    }
    }
}

/** Material 3's rail indicator size, centered on the icon. */
private val IndicatorWidth = 56.dp
private val IndicatorHeight = 32.dp

/**
 * The main window's content. [navigator] and the pane states are hoisted (tests pass their own);
 * the pane states and ViewModels live above the navigation so divider positions and screen state survive tab switches.
 */
@Composable
fun App(
    navigator: TopLevelNavigator = remember { TopLevelNavigator() },
    devicesPanes: ListDetailPanes = rememberListDetailPanes(),
    presetsPanes: ListDetailPanes = rememberListDetailPanes(),
    actionsPanes: ListDetailPanes = rememberListDetailPanes(),
    tracesPanes: ListDetailPanes = rememberListDetailPanes(),
    reprosPanes: ListDetailPanes = rememberListDetailPanes(),
    agentsPanes: ListDetailPanes = rememberListDetailPanes(),
    agentsSelection: AgentsSelection = remember { AgentsSelection() },
    agentBoardState: StateFlow<BoardState> = koinInject<AgentBoard>().state,
    devicesViewModel: DevicesViewModel = koinViewModel(),
    deviceInfoViewModel: DeviceInfoViewModel = koinViewModel(),
    presetsViewModel: PresetsViewModel = koinViewModel(),
    settingsViewModel: SettingsViewModel = koinViewModel(),
    updateViewModel: UpdateViewModel = koinViewModel(),
    actionsViewModel: ActionsViewModel = koinViewModel(),
    // Made here, not by its screen: it must listen before Devices sends a request, and requests aren't replayed.
    runManyViewModel: RunManyViewModel = koinViewModel(),
    runManyNavigation: RunManyNavigation = koinInject(),
    /** Builds the window's drop target (tests read their own drag data). */
    dropTarget: (onZips: (List<Path>) -> Unit, onTraces: (List<Path>) -> Unit, others: OtherFilesDrop) -> ReportZipDropTarget =
        ::mainWindowDropTarget,
    mirrorController: MirrorController = koinInject(),
    appSettings: AppSettings = koinInject(),
    actionsNavigation: ActionsNavigation = koinInject(),
    mainWindowRequests: MainWindowRequests = koinInject(),
    inbox: ActionInbox = koinInject(),
    skinInbox: SkinInbox = koinInject(),
    bugReportJobs: BugReportJobs = koinInject(),
    bugReportWindows: BugReportWindows = koinInject(),
    bugReportCacheDir: com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir = koinInject(),
    reproWindows: com.programmersbox.scrcpyviewer.repro.open.ReproWindows = koinInject(),
    reproLibrary: com.programmersbox.scrcpyviewer.repro.library.ReproLibrary = koinInject(),
    traceLibrary: TraceLibrary = koinInject(),
    traceSessions: TraceSessions = koinInject(),
    traceTool: TraceTool = koinInject(),
    traceWindows: TraceWindows = koinInject(),
    traceRecordJobs: TraceRecordJobs = koinInject(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    permissionGate: PermissionGate = koinInject(),
    backgroundSessions: BackgroundSessions = koinInject(),
    captureRegistry: CaptureRegistry = koinInject(),
    appQuestions: AppQuestions = koinInject(),
    appQuestionNotices: AppQuestionNotices = koinInject(),
) {
    // An agent's question about an emulator: a notification too while this window isn't in front.
    val appQuestion by appQuestions.current.collectAsStateWithLifecycle()
    val window = LocalMirrorWindowHandle.current
    LaunchedEffect(window, appQuestionNotices) {
        try {
            window?.focused?.collect(appQuestionNotices::setInFront)
        } finally {
            // Closed to the tray, maybe with the focus still on it.
            appQuestionNotices.setInFront(false)
        }
    }
    val update by updateViewModel.state.collectAsStateWithLifecycle()
    val deviceInfo by deviceInfoViewModel.state.collectAsStateWithLifecycle()
    val detailTab by deviceInfoViewModel.tab.collectAsStateWithLifecycle()
    // Read from the store, not the ViewModel's state, so the first frame already has the saved theme.
    val settings by appSettings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // No picker can be shown (Linux without zenity or kdialog, a failed native call): say so in the snackbar.
    val nativeDialogs = remember { nativeFileDialogs { message -> scope.launch { snackbar.showSnackbar(message) } } }
    val fileDialogs = remember { NativePresetFileDialogs(nativeDialogs) }
    val actionFileDialogs = remember { NativePresetFileDialogs(nativeDialogs, what = "actions") }
    val settingsDialogs = remember { NativeSettingsFileDialogs(nativeDialogs) }
    // Held here, with the other screens' ViewModels, so the Emulators section's state survives tab switches.
    val emulatorsViewModel: EmulatorsViewModel = koinViewModel()
    val emulatorLauncher: EmulatorLauncher = koinInject()
    // The launcher's results, from any screen: ready, didn't start (with its log), couldn't stop, created (with Start).
    LaunchedEffect(emulatorLauncher, emulatorsViewModel) {
        emulatorLauncher.notices.collect { notice ->
            val log = notice.logFile
            val startAvdId = notice.startAvdId
            val action = when {
                log != null -> "Show log"
                startAvdId != null -> "Start"
                else -> null
            }
            val result = snackbar.showSnackbar(
                notice.text,
                actionLabel = action,
                duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result != SnackbarResult.ActionPerformed) return@collect
            if (log != null) openExternally(log.toString())
            else if (startAvdId != null) emulatorsViewModel.onEvent(EmulatorEvent.Start(startAvdId))
        }
    }
    // Recordings that end with no mirror window open for their device (closed window, app-wide view), and the user's
    // recording stopped by a window that closed back to a background session.
    LaunchedEffect(mirrorController) {
        mirrorController.recordingResults
            .filter { it.serial !in mirrorController.open.value || it.windowClosed }
            .collect { snackbar.showSnackbar(recordResultMessage(it.result)) }
    }
    // Collected here rather than by their screens: only the shown tab is composed, so a Wi-Fi connect or adb
    // restart result (or an Actions message) arriving while another tab is up would be lost.
    LaunchedEffect(devicesViewModel, snackbar) { devicesViewModel.showNotices(snackbar) }
    LaunchedEffect(actionsViewModel, snackbar) { actionsViewModel.messages.collect { snackbar.showSnackbar(it) } }
    // Files AI tools dropped in the actions inbox: say what was added, changed or rejected.
    LaunchedEffect(inbox) { inbox.messages.collect { snackbar.showSnackbar(it) } }
    // Skins AI tools dropped in the skins inbox: say which one is now the look.
    LaunchedEffect(skinInbox) { skinInbox.messages.collect { snackbar.showSnackbar(it) } }
    // A mirror window asked for the Actions screen: show it and open the requested action.
    LaunchedEffect(actionsNavigation, navigator, actionsViewModel, actionsPanes) {
        actionsNavigation.requests.collect { request ->
            navigator.select(TopLevelRoute.Actions)
            actionsViewModel.handle(request)
            // An opened action is pushed: a narrow window shows its editor over the list.
            if (request.new || request.actionId != null) actionsPanes.push()
        }
    }
    // Devices (its selection bar, a dropped file) opened Run on many: show it. The view model applies the request itself.
    LaunchedEffect(runManyNavigation, navigator) {
        runManyNavigation.requests.collect { navigator.select(TopLevelRoute.RunMany) }
    }
    val runManySelecting by runManyNavigation.selectingCount.collectAsStateWithLifecycle()
    // The tray menu's Settings… (or a device it can't mirror): show that destination. Main.kt raises the window.
    LaunchedEffect(mainWindowRequests, navigator) {
        mainWindowRequests.requests.collect { request ->
            // Agents is on the rail only while agent access is on.
            request.route?.takeIf { it in railRoutes(appSettings.settings.value.agent.enabled) }?.let(navigator::select)
            // A background session's notice: that phone on Agents, now or once an agent controls it.
            request.agentSerial?.let(agentsSelection::show)
        }
    }
    val agentsOn = settings.agent.enabled
    val agentBoard by agentBoardState.collectAsStateWithLifecycle()
    // Access turned off while Agents is up: back to Devices, as the item leaves the rail.
    LaunchedEffect(agentsOn, navigator) {
        if (!agentsOn && navigator.current == TopLevelRoute.Agents) navigator.select(TopLevelRoute.Devices)
    }
    val agentsActions = remember(mirrorController, permissionGate, backgroundSessions, captureRegistry) {
        AgentsActions(
            showWindow = mirrorController::showWindow,
            // A background session ends with its last agent (saving its recording); a mirror window runs its chip's
            // Take back (it also stops that agent's recording). A "controlling" notice's Take back does the same.
            takeBack = { serial, tool ->
                takeBackControl(serial, tool, permissionGate, backgroundSessions) { s, t ->
                    captureRegistry.controller(s)?.let { it.requestTakeBack(t); true } ?: false
                }
            },
            endSession = backgroundSessions::end,
            answer = { serial, agent, allowed -> backgroundSessions.answer(serial, allowed, agent) },
        )
    }
    // Bug reports: jobs from any entry point, the open windows and Recent, and the dialog for one started here.
    val reportJobs by bugReportJobs.jobs.collectAsStateWithLifecycle()
    val openReports by bugReportWindows.open.collectAsStateWithLifecycle()
    val recentReports by bugReportWindows.recent.collectAsStateWithLifecycle()
    val reportDialog = remember { TakeReportDialogState() }
    val reportPicker = rememberPickerGuard()
    LaunchedEffect(mainWindowRequests, reportDialog) { mainWindowRequests.bugReportDialogs.collect(reportDialog::show) }
    val openReportFile: () -> Unit = {
        reportPicker.launch(scope) {
            onPickerThread { nativeDialogs.open("Open bug report", listOf("zip"), multiple = false) }
                .firstOrNull()?.let { bugReportWindows.open(it) }
        }
    }
    // A picked or dropped repro from elsewhere is copied into the Repros folder, then opens in its own window.
    val reproOpener = remember(reproLibrary, reproWindows, snackbar) {
        com.programmersbox.scrcpyviewer.repro.library.ReproOpener(reproLibrary, reproWindows, scope) { message -> scope.launch { snackbar.showSnackbar(message) } }
    }
    // The title bar's Open repro… and the Repros tab's Open…: the picker, then the repro's own window.
    val reproPicker = rememberPickerGuard()
    val openReproFile: () -> Unit = {
        reproPicker.launch(scope) {
            onPickerThread { nativeDialogs.open("Open repro", listOf(com.programmersbox.scrcpyviewer.repro.open.REPRO_EXTENSION), multiple = false) }
                .firstOrNull()?.let(reproOpener::open)
        }
    }
    LaunchedEffect(mainWindowRequests) {
        mainWindowRequests.openRepro.collect { openReproFile() }
    }
    val reprosState = remember(reproLibrary) {
        com.programmersbox.scrcpyviewer.repro.library.ReprosState(scope) { file -> reproLibrary.trash(file) }
    }
    // The title bar's Open bug report… and ⌘⇧O; its Take bug report refusals.
    LaunchedEffect(mainWindowRequests) { mainWindowRequests.openBugReport.collect { openReportFile() } }
    LaunchedEffect(mainWindowRequests, snackbar) { mainWindowRequests.notices.collect { snackbar.showSnackbar(it) } }
    val takeReport: (String) -> Unit = { serial ->
        mirrorController.devices.value.firstOrNull { it.serial == serial }
            ?.let { takeBugReportInMainWindow(bugReportJobs, it, mainWindowRequests) }
    }
    // Traces: the list is read at launch and each time the screen shows. The panel's trace stays loaded across tab
    // switches; it is let go when the main window closes (app exit), as is the window's Perfetto UI handoff.
    LaunchedEffect(traceLibrary) { traceLibrary.refresh() }
    // Each trace in its own window (Main.kt hosts them); a deleted trace's window closes.
    val openTraceWindow: (TraceKey) -> Unit = traceWindows::open
    val closeTraceWindow: (TraceKey) -> Unit = traceWindows::close
    val tracesState = remember(traceLibrary, traceSessions) { TracesState(traceLibrary, traceSessions, scope, closeTraceWindow) }
    val tracePerfetto = remember { PerfettoLauncher(scope) }
    DisposableEffect(tracesState, tracePerfetto) {
        onDispose {
            tracesState.dispose()
            tracePerfetto.close()
        }
    }
    // Recording traces: jobs from any window, and this window's record dialog (each mirror window has its own).
    val recordJobs by traceRecordJobs.jobs.collectAsStateWithLifecycle()
    val recordDialog = remember(appSettings, mirrorController) { RecordDialogHost(appSettings, mirrorController.devices) }
    // Once, for as long as the main window lives: each finished recording refreshes the list, each failure is reported.
    DisposableEffect(tracesState, traceRecordJobs) {
        val following = tracesState.followFinished(traceRecordJobs.finished)
        onDispose { following.cancel() }
    }
    // A failure no dialog shows (this window's, or a mirror window's), and not started in a mirror window that is still
    // open (that window says it): its message, with Try again for that phone.
    LaunchedEffect(tracesState, snackbar, recordDialog) {
        showRecordFailures(mainWindowFailures(tracesState.failures, mainWindowRequests), snackbar) { job ->
            recordDialog.open(job.serial, job.options)
        }
    }
    // A saved trace: listed at the top of Recorded, selected and opened in Traces, from whichever screen it was started.
    val landTrace: (Path) -> Unit = { file ->
        tracesState.landRecorded(file)
        navigator.select(TopLevelRoute.Traces)
    }
    val latestLandTrace by rememberUpdatedState(landTrace)
    // The title bar's "Record trace on" a phone, and traces a mirror window's dialog saved.
    LaunchedEffect(mainWindowRequests, recordDialog) { mainWindowRequests.recordTraceDialogs.collect { recordDialog.open(it) } }
    // A trace window's "Record again with …".
    LaunchedEffect(mainWindowRequests, recordDialog) { mainWindowRequests.recordAgainRequests.collect(recordDialog::recordAgain) }
    // A viewer tab's "Record again with …" shows only while a phone that can record is connected.
    val recordDevices by mirrorController.devices.collectAsStateWithLifecycle()
    val recordAgain: ((TraceSource) -> Unit)? = if (recordDevices.any(::canRecordTrace)) recordDialog::recordAgain else null
    LaunchedEffect(mainWindowRequests) { mainWindowRequests.landedTraces.collect { latestLandTrace(it) } }
    val traceEntries by traceLibrary.entries.collectAsStateWithLifecycle()
    val scanningTraces by traceLibrary.scanningReports.collectAsStateWithLifecycle()
    // Opened or dropped trace files: remembered in Opened files, the first shown in the panel.
    val openTraces: (List<Path>) -> Unit = { files ->
        val refused = traceLibrary.addOpened(files)
        val first = (files - refused.toSet()).firstOrNull()
        if (first != null) {
            navigator.select(TopLevelRoute.Traces)
            tracesState.select(TraceKey.File(first.toAbsolutePath().normalize()))
            tracesPanes.push()
        }
        if (refused.isNotEmpty()) scope.launch { snackbar.showSnackbar("${refused.first().fileName} isn't a Perfetto trace.") }
    }
    val tracePicker = rememberPickerGuard()
    val openTraceFile: () -> Unit = {
        tracePicker.launch(scope) {
            val files = onPickerThread { nativeDialogs.open("Open trace", listOf("perfetto-trace", "pftrace", "trace"), multiple = true) }
            if (files.isNotEmpty()) openTraces(files)
        }
    }
    // A report .zip dropped anywhere on the window opens it; a trace file opens in Traces.
    // The drop target lives across recompositions; it calls the latest openTraces, not the first.
    val latestOpenTraces by rememberUpdatedState(openTraces)
    // Any other file dropped on the Many screen: its command card switches to Install (an APK or split folder) or Push.
    val runManyDrop = remember(navigator, runManyViewModel) {
        RunManyDrop(
            active = { navigator.current == TopLevelRoute.RunMany },
            picked = { runManyViewModel.state.value.pickedCount },
            onDrop = { mode, file -> runManyViewModel.on(RunManyEvent.UseFile(mode, file)) },
        )
    }
    // One .json dropped on Settings imports as a skin, the same path as Import…; its dialogs show on Settings.
    val skinDrop = remember(navigator, settingsViewModel) {
        SkinFileDrop(
            active = { navigator.current == TopLevelRoute.Settings },
            onDrop = settingsViewModel::importSkin,
        )
    }
    // A .vwrrepro dropped anywhere on the window opens in its own window.
    val reproDrop = remember(reproOpener) { com.programmersbox.scrcpyviewer.repro.open.ReproFileDrop(reproOpener::open) }
    val reportDrop = remember(bugReportWindows, runManyDrop, skinDrop, reproDrop) {
        dropTarget({ zips -> zips.forEach { bugReportWindows.open(it) } }, { latestOpenTraces(it) }, firstTaking(reproDrop, runManyDrop, skinDrop))
    }
    // A file that isn't a report, or a job that ended: said in this window whichever screen is up.
    LaunchedEffect(bugReportWindows) { bugReportWindows.errors.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(bugReportJobs) {
        bugReportJobs.finished.collect { job ->
            val message = finishedMessage(job) ?: return@collect
            // A failure carries its reason; give it time to be read.
            snackbar.showSnackbar(message, duration = if (job.state is JobState.Failed) SnackbarDuration.Long else SnackbarDuration.Short)
        }
    }
    val cancelReport: (String) -> Unit = { serial ->
        bugReportJobs.cancel(serial)
        scope.launch { snackbar.showSnackbar(CANCELLED_MESSAGE) }
    }
    // The ring leaves out the job whose dialog is up; "Keep working" hands it over and the ring scales in.
    val railReportJobs = reportJobs.values.filter { it.serial != reportDialog.coveredSerial }
    // Downloading and Installing show it even after "Later", since the user started them.
    val inProgress = (update.state as? UpdateState.Downloading)?.background == false ||
        update.state is UpdateState.Installing
    val updateDialogWanted = (update.showPopup && settings.onboardingSeen) || inProgress
    // Null in a build without an analytics key: the guide has no consent page and there is no prompt.
    val privacy = if (settingsViewModel.telemetryEnabled) {
        PrivacyChoices(
            usage = settings.usageStats,
            crash = settings.crashReports,
            onUsage = settingsViewModel::setUsageStats,
            onCrash = settingsViewModel::setCrashReports,
        )
    } else {
        null
    }
    // Users who saw the guide before it had the consent page get it once on its own, after any other one-time dialog
    // (the Actions intro, the update popup) has closed. Once open it stays, and those wait for it.
    val actionsIntroWanted = navigator.current == TopLevelRoute.Actions && !settings.actionsIntroSeen
    val privacyPromptOpen = rememberPrivacyPromptOpen(
        settings, settingsViewModel.telemetryEnabled, otherDialogShowing = actionsIntroWanted || updateDialogWanted,
    )
    // Inside AppWindow: follow the window's revealed theme, not the settings directly.
    ScrcpyViewerTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            CompositionLocalProvider(
                LocalSnackbarHostState provides snackbar,
            ) {
                Row(Modifier.fillMaxSize().reportZipDrop(reportDrop)) {
                    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
                    Rail(
                        navigator,
                        settingsBadge = update.available != null,
                        windowWidth = windowWidth,
                        // A background download breathes the badge until it is Ready.
                        settingsBadgePulse = (update.state as? UpdateState.Downloading)?.background == true,
                        reportsRunning = railReportJobs.isNotEmpty(),
                        reportsProgress = railProgress(railReportJobs),
                        onReportsBounds = { reportDialog.railBounds = it },
                        agentsShown = agentsOn,
                        agentsWaiting = agentBoard.asking.size,
                        runManySelecting = runManySelecting,
                        // With phones ticked in Devices, Run on many opens on them.
                        onSelect = { route ->
                            if (route == TopLevelRoute.RunMany && runManySelecting > 0) {
                                devicesViewModel.on(DevicesEvent.RunOn())
                            } else {
                                navigator.select(route)
                            }
                        },
                    )
                    Box(Modifier.fillMaxSize()) {
                        TopLevelNavDisplay(navigator) { route ->
                            when (route) {
                                TopLevelRoute.Devices -> DevicesScreen(
                                    devicesViewModel,
                                    emulatorsViewModel,
                                    chooseSdkFolder = { settingsDialogs.chooseFolder("Choose SDK folder") },
                                    panes = devicesPanes,
                                    detailTab = detailTab,
                                    onDetailTab = deviceInfoViewModel::setTab,
                                    info = deviceInfo,
                                    onInfoActive = deviceInfoViewModel::setActive,
                                    onInfoRetry = deviceInfoViewModel::retry,
                                    reportJobs = reportJobs,
                                    onTakeBugReport = takeReport,
                                    traceJobs = recordJobs,
                                    onRecordTrace = { serial -> recordDialog.open(serial) },
                                )

                                TopLevelRoute.Presets -> PresetsScreen(
                                    presetsViewModel,
                                    fileDialogs,
                                    panes = presetsPanes
                                )

                                TopLevelRoute.Actions -> ActionsScreen(
                                    actionsViewModel,
                                    actionFileDialogs,
                                    // The intro waits while the privacy prompt is open.
                                    introSeen = settings.actionsIntroSeen || privacyPromptOpen,
                                    onIntroSeen = settingsViewModel::finishActionsIntro,
                                    panes = actionsPanes
                                )

                                TopLevelRoute.RunMany -> RunManyRoute(runManyViewModel)

                                TopLevelRoute.Agents -> {
                                    val sessions by mirrorController.open.collectAsStateWithLifecycle()
                                    AgentsScreen(
                                        agentBoard,
                                        frames = { serial -> sessions[serial]?.frames },
                                        actions = agentsActions,
                                        panes = agentsPanes,
                                        selection = agentsSelection,
                                    )
                                }

                                TopLevelRoute.Reports -> ReportsScreen(
                                    jobs = reportJobs,
                                    open = openReports,
                                    recent = recentReports,
                                    onOpenFile = openReportFile,
                                    onOpen = { bugReportWindows.open(it) },
                                    onFocus = { bugReportWindows.open(it) },
                                    onCancel = cancelReport,
                                )

                                TopLevelRoute.Traces -> {
                                    // Each time the screen shows, the disk is read again.
                                    LaunchedEffect(traceLibrary) { traceLibrary.refresh() }
                                    TracesScreen(
                                        state = tracesState,
                                        entries = traceEntries,
                                        scanning = scanningTraces,
                                        onOpenFile = openTraceFile,
                                        onOpenWindow = openTraceWindow,
                                        perfetto = tracePerfetto,
                                        tool = traceTool,
                                        panes = tracesPanes,
                                        recording = recordJobs.values.toList(),
                                        onStopRecording = traceRecordJobs::stop,
                                        onRecord = { recordDialog.open(null) },
                                        onRecordAgain = recordAgain,
                                    )
                                }

                                TopLevelRoute.Repros -> {
                                    // Each time the screen shows, the folder is read again.
                                    LaunchedEffect(reproLibrary) { reproLibrary.refresh() }
                                    val reproEntries by reproLibrary.entries.collectAsState()
                                    com.programmersbox.scrcpyviewer.repro.library.ReprosScreen(
                                        state = reprosState,
                                        entries = reproEntries,
                                        onOpen = reproWindows::open,
                                        onOpenFile = openReproFile,
                                        onOpenAsMacro = com.programmersbox.scrcpyviewer.repro.open.rememberOpenFileAsMacro(),
                                        picture = reproLibrary::screenshot,
                                        // The report is unpacked into the cache, then opens in its own window.
                                        onOpenBugReport = { file ->
                                            scope.launch {
                                                if (!com.programmersbox.scrcpyviewer.repro.library.openReproBugReport(file, bugReportCacheDir, bugReportWindows)) {
                                                    snackbar.showSnackbar("Couldn't read the bug report in ${file.fileName}")
                                                }
                                            }
                                        },
                                        panes = reprosPanes,
                                    )
                                }

                                TopLevelRoute.Settings -> SettingsScreen(
                                    settingsViewModel,
                                    updateViewModel,
                                    settingsDialogs,
                                )
                            }
                        }
                        SnackbarHost(
                            snackbar,
                            Modifier.align(Alignment.BottomCenter).padding(16.dp)
                        )
                    }
                }
                ReportDropOverlay(reportDrop)
                com.programmersbox.scrcpyviewer.repro.open.ReproDropOverlay(reproDrop)
                RunManyDropOverlay(runManyDrop)
                TakeReportDialogHost(reportDialog, reportJobs, onCancel = cancelReport)
                RecordTraceDialogHost(
                    recordDialog, traceRecordJobs, onDone = landTrace, onShowing = tracesState::showingRecording,
                    // Started here: this window reports its end, even if a mirror window started the last one there.
                    onStarted = { mainWindowRequests.recordStartedIn(null, it) },
                )
                // Waits while the privacy prompt is open; the prompt opens only when this is not up.
                if (updateDialogWanted && !privacyPromptOpen) {
                    UpdateDialog(
                        ui = update,
                        onLater = {
                            val ready = update.state as? UpdateState.Ready
                            updateViewModel.later()
                            if (ready != null) {
                                scope.launch {
                                    snackbar.showSnackbar("${ready.release.version} installs the next time you quit Scrcpy Vwr.")
                                }
                            }
                        },
                        onUpdate = updateViewModel::update,
                        onCancel = updateViewModel::cancel,
                        onRestart = updateViewModel::restart,
                    )
                }
                if (!settings.onboardingSeen) {
                    // Leaves composition on close, so reopening from Settings starts at the first page.
                    var page by remember { mutableIntStateOf(0) }
                    OnboardingDialog(
                        page = page,
                        onPage = { page = it },
                        onFinish = { settingsViewModel.finishOnboarding(page, onboardingPageCount(privacy)) },
                        privacy = privacy,
                    )
                }
                if (privacy != null && privacyPromptOpen) {
                    PrivacyPromptDialog(privacy, onDone = settingsViewModel::finishPrivacyPrompt)
                }
                // Last, so it lies over whatever is up when it comes.
                AppQuestionDialog(appQuestion, onAnswer = appQuestions::answer)
            }
        }
    }
}
