package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.ActionTemplate
import com.programmersbox.scrcpyviewer.actions.CommandTemplate
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.OutputTarget
import com.programmersbox.scrcpyviewer.actions.PendingRun
import com.programmersbox.scrcpyviewer.actions.prepareRun
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.macros.MacrosScreen
import com.programmersbox.scrcpyviewer.macros.MacrosState
import com.programmersbox.scrcpyviewer.macros.RecordSource
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.frameSignature
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.apps.AppFilter
import com.programmersbox.scrcpyviewer.apps.AppIconCacheDir
import com.programmersbox.scrcpyviewer.apps.AppIconLoader
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.tools.BundledTools
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.adb.ShellTimeoutException
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.logcat.LogcatSource
import com.programmersbox.scrcpyviewer.links.LinkStore
import com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent
import com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseController
import com.programmersbox.scrcpyviewer.agent.tools.DatabaseRootRegistry
import com.programmersbox.scrcpyviewer.agent.tools.LogcatBufferRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.capture.CaptureSession
import com.programmersbox.scrcpyviewer.capture.CertAuthority
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.detectGlobalIpv6
import com.programmersbox.scrcpyviewer.capture.PhoneSetup
import com.programmersbox.scrcpyviewer.ui.mirror.apps.InstalledApps
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.ui.mirror.files.FilesLocation
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatRun
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import org.koin.core.Koin

/** The tab's name on its segment: "Data" for [SheetTab.Database] (it fits), the enum name for the rest. */
fun SheetTab.label(): String = if (this == SheetTab.Database) "Data" else name

/** What the sheet shows. */
data class QuickActionsUiState(
    val open: Boolean = false,
    /** adb is available and the device is connected. */
    val enabled: Boolean = false,
    /** Each toggle's state on the device; missing or null while unknown. */
    val toggles: Map<QuickToggle, Boolean?> = emptyMap(),
    /** Toggles whose command is running. */
    val pending: Set<QuickToggle> = emptySet(),
    val tab: SheetTab = SheetTab.Actions,
    /** The user's actions, in their order. */
    val custom: List<CustomAction> = emptyList(),
    /** Custom toggles' states by action id; missing or null while unknown. */
    val customState: Map<String, Boolean?> = emptyMap(),
    /** Custom actions whose buffered command is running (toggles, Toast and None runs). */
    val customPending: Set<String> = emptySet(),
    /** The variable prompt or confirm dialog that is open, if any. */
    val prompt: PendingRun? = null,
    /** A console command is running (the Shell tab shows a red dot). */
    val consoleRunning: Boolean = false,
    /** Files transfers in progress (the Files tab shows a count badge). */
    val filesTransfersRunning: Int = 0,
    /** Installed apps for the prompt's "Installed app" variables; null until loaded. */
    val packages: List<String>? = null,
    /** Each tab's sheet width, as the user dragged it. */
    val widths: SheetWidths = SheetWidths(),
    /** Logcat is in its own window (the Logcat segment shows a window icon). */
    val logcatPopped: Boolean = false,
    /** Logcat is in its own window and running (the segment adds a blinking green dot). */
    val logcatLive: Boolean = false,
    /** The Apps tab. */
    val apps: AppsUiState = AppsUiState(),
    /** Databases is in its own window (the Data segment shows a window icon). */
    val databasePopped: Boolean = false,
    /** The device's root access, for the header's chip. */
    val root: RootState = RootState.Unknown,
    /** The built-in Bug report tile. */
    val bugReport: BugReportTileState = BugReportTileState(),
    /** The built-in Record trace tile. */
    val trace: TraceTileState = TraceTileState(),
    /** Network capture is running (the Network segment shows a blinking green dot). */
    val networkLive: Boolean = false,
    /** An Inspect tool is on. */
    val inspectLive: Boolean = false,
    /** A Network view is in its own window (the Network segment shows a window icon). */
    val networkPopped: Boolean = false,
)

/** A window following this one's input: its device title (for the result line), shell runner and serial. */
data class FollowRunner(val title: String, val runner: ShellRunner, val serial: String)

/**
 * The result line of a quick action that also ran on following windows: [total] counts the leader and its followers,
 * [failures] are (device title, reason), the leader's first. One failure is named; the rest are counted.
 */
fun followResult(total: Int, failures: List<Pair<String, String>>): String {
    val first = failures.firstOrNull() ?: return "Ran on $total devices"
    val more = if (failures.size > 1) " and ${failures.size - 1} more" else ""
    return "Ran on ${total - failures.size} of $total devices · ${first.first} failed: ${first.second}$more"
}

/** A tap in the quick actions sheet. */
sealed interface QuickActionEvent {
    data class Toggle(val toggle: QuickToggle, val on: Boolean) : QuickActionEvent
    data object DeveloperOptions : QuickActionEvent
    data object Reboot : QuickActionEvent
    data object Close : QuickActionEvent

    /** ⌘⇧M: starts a recording on the Macros tab (opening the sheet), or stops the one running into Review. */
    data object RecordMacro : QuickActionEvent
    data class SelectTab(val tab: SheetTab) : QuickActionEvent
    data class CustomToggle(val id: String, val on: Boolean) : QuickActionEvent

    /** A run-once tile, or ([fromChip]) a Shell tab chip, which sends the output to the console. */
    data class RunCustom(val id: String, val fromChip: Boolean = false) : QuickActionEvent
    data class PromptValues(val values: Map<String, String>) : QuickActionEvent
    data object PromptConfirm : QuickActionEvent
    data object PromptCancel : QuickActionEvent

    /** Opens the Actions editor in the main window: on [actionId], on a blank new action when [new], else just the screen. */
    data class Manage(val actionId: String?, val new: Boolean = false) : QuickActionEvent
    data class Duplicate(val id: String) : QuickActionEvent

    /** Moves an AI-made action to "Your actions". */
    data class MoveToYours(val id: String) : QuickActionEvent

    /** Deletes at once; the sheet asks for confirmation before sending it. */
    data class Delete(val id: String) : QuickActionEvent

    /** The variable prompt wants the device's installed apps, with or without system apps. */
    data class LoadPackages(val includeSystem: Boolean) : QuickActionEvent

    /** The drag bar moved: the current tab's sheet is now [width] wide (already clamped). Not saved yet. */
    data class Resize(val width: Dp) : QuickActionEvent

    /** A drag or a run of key presses on [tab]'s bar ended: save that tab's width (the sheet may show another now). */
    data class ResizeDone(val tab: SheetTab) : QuickActionEvent

    /** Double-click or Home on the drag bar: the current tab goes back to its default width, saved. */
    data object ResetWidth : QuickActionEvent

    /** Something done on the Apps tab. */
    data class Apps(val event: AppsEvent) : QuickActionEvent

    /** Something done on the Links tab. */
    data class Links(val event: LinksEvent) : QuickActionEvent

    /** The Send tab's Save as quick action. */
    data class SaveSend(val name: String, val command: String) : QuickActionEvent

    /** The root chip: run `su` now (the phone may prompt). */
    data object AskRoot : QuickActionEvent

    /** The Data tab's locked state: show the Apps tab filtered to debuggable apps, docking Databases first. */
    data object ShowDebuggableApps : QuickActionEvent

    /** The Bug report tile: take a report on this device. */
    data object TakeBugReport : QuickActionEvent

    /** The Record trace tile: open this window's record dialog for its device (its running view while one records). */
    data object RecordTrace : QuickActionEvent
}

/**
 * The mirror window's quick actions: whether the sheet is open, its tab, and the toggles' states. Toggles flip at once
 * and flip back (with a message) when the command fails; the states are read again each time the sheet opens.
 * Custom actions come from [store]; their buffered commands run through [runner], Shell-tab output through [console].
 * Snapshot state is written on the UI thread (the window's coroutine scope); [watchActions] must run in it.
 * While this window leads, [followers] get each toggle's new state (once it is set here) and each buffered run-once
 * command (after this window's prompt and confirm dialog) on their own runners, and the run ends with a
 * [followResult] line. Shell-tab runs stay on this window.
 */
@Stable
class QuickActions internal constructor(
    private val device: DeviceQuickActions?,
    private val scope: CoroutineScope,
    private val serial: String = "",
    private val store: ActionStore? = null,
    private val runner: ShellRunner? = null,
    /** The window's shell console; it outlives tabs and closing the sheet, but its command stops when the sheet closes. */
    val console: ShellConsole? = null,
    private val memory: QuickActionsMemory = QuickActionsMemory(),
    private val onManage: (actionId: String?, new: Boolean) -> Unit = { _, _ -> },
    /** Opens the Actions editor in the main window on a new action filled from the template (Links' Save as quick action). */
    private val onNewAction: (ActionTemplate) -> Unit = {},
    /** Each tab's sheet width when the window opens; [saveWidth] persists one tab's width after a drag. */
    widths: SheetWidths = SheetWidths(),
    private val saveWidth: (SheetTab, Dp) -> Unit = { _, _ -> },
    /** The Apps tab; it lists the apps the first time it shows. */
    private val apps: AppExplorer? = null,
    /** This device's title, named in the result line when it fails along with its followers. */
    private val title: () -> String = { serial },
    /** The windows following this one right now; read when a toggle is switched or a run starts. */
    private val followers: () -> List<FollowRunner> = { emptyList() },
    /** The Logcat tab; null without adb. Its stream stops when the tab stops showing, unless it is in its own window. */
    val logcat: LogcatController? = null,
    /** The Links tab; null without adb. */
    val links: LinksState? = null,
    /** The Send tab's Notification, Broadcast and Activity segments; null without adb. */
    val send: com.programmersbox.scrcpyviewer.ui.mirror.send.SendState? = null,
    /** The Data tab; null without adb. It can also be in its own window. */
    val database: DatabaseController? = null,
    /** The Network tab; null without adb. Capture outlives the tab: it runs until stopped or the window closes. */
    val network: NetworkController? = null,
    /** The Inspect tab; null without adb. Every tool starts off and turns off when the window is minimized. */
    val inspect: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState? = null,
    /** The Macros tab; null without adb. A recording ends in Review when the window minimizes or the session ends. */
    val macros: MacrosState? = null,
    /** Opens the Many screen: Play on many… in the Macros tab. Null where there is no Many screen. */
    private val runMany: com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation? = null,
    /** Gets `sheet_tab_opened` and `quick_action_run` (a built-in's name, or `custom`: never a custom action's own). */
    private val telemetry: Telemetry = Telemetry.Noop,
    /** The Bug report tile was tapped. */
    private val onTakeBugReport: () -> Unit = {},
    /** The Bug report tile as the window sees it (its device's job); read with [uiState]. */
    private val bugReportTile: () -> BugReportTileState = { BugReportTileState() },
    /** The Record trace tile was tapped. */
    private val onRecordTrace: () -> Unit = {},
    /** The Record trace tile as the window sees it (its device's recording); read with [uiState]. */
    private val traceTile: () -> TraceTileState = { TraceTileState() },
    private val notify: (String) -> Unit,
) {
    var open by mutableStateOf(false)
        private set

    var connected by mutableStateOf(true)
        internal set

    private var toggles by mutableStateOf<Map<QuickToggle, Boolean?>>(emptyMap())
    private var pending by mutableStateOf<Set<QuickToggle>>(emptySet())
    private var tab by mutableStateOf(memory.tab)
    private var custom by mutableStateOf(store?.actions?.value.orEmpty())
    private var customState by mutableStateOf(rememberedToggles(custom))
    private var customPending by mutableStateOf<Set<String>>(emptySet())
    /**
     * How many times each toggle was switched (built-ins by [QuickToggle], custom ones by id). A read keeps a toggle's
     * sample only when its count is the same as when the read started: an older sample must not undo a newer switch.
     * Used on the UI thread.
     */
    private val toggleSwitches = HashMap<QuickToggle, Int>()
    private val customSwitches = HashMap<String, Int>()
    private var prompt by mutableStateOf<PendingRun?>(null)
    private var promptToConsole = false
    private var packages by mutableStateOf<List<String>?>(null)
    private var packagesJob: Job? = null
    private var widths by mutableStateOf(widths)

    val enabled: Boolean get() = device != null && connected

    /**
     * The sheet's tab and each tab's width: the window's narrow reads ([uiState] reads every sheet state and would
     * recompose the window on each icon, keystroke or drag step).
     */
    val shownTab: SheetTab get() = tab
    val sheetWidths: SheetWidths get() = widths

    init {
        logcat?.onDock = ::showLogcatTab
        database?.onDock = ::showDatabaseTab
        network?.onDock = ::showNetworkTab
    }

    /** Whether the Network tab shows in the open sheet, as last told to [NetworkController.onTabVisible]. */
    private var networkVisible = false

    val uiState: QuickActionsUiState
        get() {
            val root = database?.root ?: RootState.Unknown
            return QuickActionsUiState(
                open, enabled, toggles, pending, tab, custom, customState, customPending, prompt, console?.running == true, packages = packages,
                widths = widths, apps = (apps?.uiState ?: AppsUiState()).copy(logcatPackage = logcat?.mine, root = root),
                logcatPopped = logcat?.popped == true,
                logcatLive = logcat?.let { it.popped && it.run == LogcatRun.Running } == true,
                databasePopped = database?.popped == true,
                root = root,
                bugReport = bugReportTile(),
                trace = traceTile(),
                networkLive = network?.session is SessionState.Watching,
                networkPopped = network?.windows?.isNotEmpty() == true,
                inspectLive = inspect?.anyOn == true,
            )
        }

    fun toggleSheet() {
        if (open) close() else if (enabled) {
            tab = memory.tab
            open = true
            refresh()
            if (tab == SheetTab.Apps || tab == SheetTab.Send || tab == SheetTab.Database || tab == SheetTab.Network) apps?.ensureLoaded()
            if (tab == SheetTab.Logcat) nudgeIfStopped()
            database?.ensureRoot()
            syncNetworkVisible()
        }
    }

    /**
     * Closes the sheet and any prompt and stops the console's command and logcat; Toast and None runs carry on.
     * Logcat in its own window keeps running.
     */
    fun close() {
        open = false
        prompt = null
        console?.stop()
        logcat?.takeUnless { it.popped }?.stopForLeaving()
        syncNetworkVisible()
    }

    /**
     * Follows the session: a disconnected or failed session disables the sheet and closes it. Logcat in its own window
     * pauses there.
     */
    internal fun onSessionStatus(status: SessionStatus) {
        connected = status != SessionStatus.Disconnected && status != SessionStatus.Failed
        logcat?.connected = connected
        if (!connected) {
            macros?.onSessionEnded()
            logcat?.takeIf { it.popped }?.pause()
            close()
        }
    }

    /**
     * Shows [to]: leaving Logcat stops its stream, and coming back to a stopped one pulses Play. Not while Logcat is in
     * its own window: it keeps running there, and its Play is there.
     */
    /** Shows the Macros tab, opening the sheet when it can. */
    /** True when the Macros tab can offer Play on many…. */
    val canPlayOnMany: Boolean get() = runMany != null

    /** Opens the Many screen on macro [id], with this window's phone picked. */
    fun playOnMany(id: String) {
        runMany?.open(listOf(serial), com.programmersbox.scrcpyviewer.ui.navigation.RunMode.Action, actionId = id)
    }

    /** A repro's steps opened as a macro here: the Macros tab shows them in Review. */
    fun openMacroDraft(name: String, steps: List<com.programmersbox.scrcpyviewer.actions.macros.MacroStep>) {
        val m = macros ?: return
        m.review(name, steps)
        showMacrosTab()
    }

    private fun showMacrosTab() {
        if (tab != SheetTab.Macros) select(SheetTab.Macros)
        if (!open && enabled) {
            open = true
            refresh()
        }
        syncNetworkVisible()
    }

    private fun recordMacro() {
        val m = macros ?: return
        showMacrosTab()
        when (m.screen.value) {
            is MacrosScreen.Recording -> m.stopRecording()
            MacrosScreen.FirstTime, MacrosScreen.Library -> m.record()
            else -> Unit
        }
    }

    /** Esc in the window: stops a macro that's playing, or cancels a "Text for <name>" prompt (true), and nothing else. */
    fun onEscape(): Boolean {
        val m = macros ?: return false
        when (m.screen.value) {
            is MacrosScreen.Playing -> m.stop()
            is MacrosScreen.AskText -> m.cancelAskText()
            else -> return false
        }
        return true
    }

    /** The window was minimized (or shown again): a recording ends in Review. */
    fun onMinimized(minimized: Boolean) {
        if (minimized) macros?.onMinimized()
    }

    private fun select(to: SheetTab) {
        val from = tab
        if (from == SheetTab.Logcat && to != SheetTab.Logcat) logcat?.takeUnless { it.popped }?.stopForLeaving()
        tab = to
        memory.tab = to
        // Links' "Open with" and the Data and Network tabs' app pickers list the same apps.
        if (to == SheetTab.Apps || to == SheetTab.Send || to == SheetTab.Database || to == SheetTab.Network) apps?.ensureLoaded()
        if (to == SheetTab.Logcat && from != to) nudgeIfStopped()
        syncNetworkVisible()
    }

    /** Tells the Network controller when its tab starts or stops showing (auto-start starts and stops capture by it). */
    private fun syncNetworkVisible() {
        val visible = open && tab == SheetTab.Network
        if (visible == networkVisible) return
        networkVisible = visible
        network?.onTabVisible(visible)
    }

    private fun nudgeIfStopped() {
        val l = logcat?.takeUnless { it.popped } ?: return
        if (l.run == LogcatRun.Paused || l.run == LogcatRun.StoppedByLeaving) l.requestNudge()
    }

    /**
     * Logcat came back from its own window ([LogcatController.dock]): shows its tab as it is, opening the sheet when it
     * can. Nothing stops and Play doesn't pulse. When the sheet can't open (disconnected) the stream stops as if the
     * tab were left, since no panel would show it.
     */
    private fun showLogcatTab() {
        tab = SheetTab.Logcat
        memory.tab = SheetTab.Logcat
        if (!open && enabled) {
            open = true
            refresh()
        } else if (!open) {
            logcat?.stopForLeaving()
        }
        syncNetworkVisible()
    }

    /** Databases came back from its own window: shows the Data tab, opening the sheet when it can. */
    private fun showDatabaseTab() {
        tab = SheetTab.Database
        memory.tab = SheetTab.Database
        if (!open && enabled) {
            open = true
            refresh()
        }
        syncNetworkVisible()
    }

    /** Network came back from its own window: shows the Network tab, opening the sheet when it can. */
    private fun showNetworkTab() {
        tab = SheetTab.Network
        memory.tab = SheetTab.Network
        if (!open && enabled) {
            open = true
            refresh()
        }
        syncNetworkVisible()
    }

    /** Opens [app]'s databases: in the own window when Databases is there, else on the Data tab. */
    private fun showDatabases(app: DeviceApp) {
        val d = database ?: return
        d.pick(app)
        if (d.popped) d.raise() else select(SheetTab.Database)
    }

    /** The Data tab's locked state: back to the Apps tab, filtered to debuggable apps. */
    private fun showDebuggableApps() {
        database?.dock()
        apps?.onEvent(AppsEvent.Filter(AppFilter.Debuggable))
        select(SheetTab.Apps)
    }

    /**
     * Picks [app] in Logcat (adding `package:mine`) and shows the tab or, while Logcat is in its own window, brings
     * that window forward and leaves the tab as it is. It never starts the stream: Play pulses.
     */
    private fun showInLogcat(app: DeviceApp) {
        val l = logcat
        l?.pick(app.packageName)
        if (l?.popped == true) l.raise() else select(SheetTab.Logcat)
        l?.let { if (it.run == LogcatRun.NotStarted) it.requestNudge() }
    }

    /** Follows the store: new and changed actions show at once; a prompt for a deleted or changed action closes. */
    suspend fun watchActions() {
        val store = store ?: return
        store.actions.collect { list ->
            custom = list
            val ids = list.mapTo(HashSet()) { it.id }
            customState = rememberedToggles(list) + customState.filterKeys { it in ids }
            prompt?.let { p -> if (list.none { it == p.action }) prompt = null }
        }
    }

    fun onEvent(event: QuickActionEvent) {
        when (event) {
            is QuickActionEvent.Toggle -> set(event.toggle, event.on)
            QuickActionEvent.DeveloperOptions -> {
                ran("developer_options")
                launchAction("Could not open Developer options") { openDeveloperOptions() }
            }
            QuickActionEvent.Reboot -> {
                ran("reboot")
                close()
                launchAction("Could not reboot") {
                    reboot()
                    notify("Rebooting…")
                }
            }
            QuickActionEvent.Close -> close()
            QuickActionEvent.RecordMacro -> recordMacro()
            is QuickActionEvent.SelectTab -> {
                if (event.tab != tab) telemetry.track(TelemetryEvent.SheetTabOpened(event.tab.name.lowercase()))
                select(event.tab)
            }
            is QuickActionEvent.CustomToggle -> setCustom(event.id, event.on)
            is QuickActionEvent.RunCustom -> startRun(event.id, event.fromChip)
            is QuickActionEvent.PromptValues -> prompt?.takeIf { it.needsValues }?.let { p ->
                val entered = p.copy(needsValues = false, values = event.values)
                if (entered.needsConfirm) prompt = entered else execute(entered)
            }
            QuickActionEvent.PromptConfirm -> prompt?.takeIf { !it.needsValues }?.let(::execute)
            QuickActionEvent.PromptCancel -> prompt = null
            is QuickActionEvent.Manage -> onManage(event.actionId, event.new)
            is QuickActionEvent.Duplicate -> editStore("Could not duplicate the action") { duplicate(event.id) }
            is QuickActionEvent.MoveToYours -> editStore("Could not move the action") { markAsUser(event.id) }
            is QuickActionEvent.Delete -> editStore("Could not delete the action") { delete(event.id) }
            is QuickActionEvent.LoadPackages -> loadPackages(event.includeSystem)
            is QuickActionEvent.Resize -> widths = widths.with(tab, event.width)
            is QuickActionEvent.ResizeDone -> saveWidth(event.tab, widths[event.tab])
            QuickActionEvent.ResetWidth -> {
                widths = widths.with(tab, SheetWidths.default(tab))
                saveWidth(tab, widths[tab])
            }
            is QuickActionEvent.Apps -> when (val e = event.event) {
                is AppsEvent.ShowInLogcat -> showInLogcat(e.app)
                is AppsEvent.ShowDatabases -> showDatabases(e.app)
                else -> apps?.onEvent(e)
            }
            is QuickActionEvent.Links -> when (val e = event.event) {
                LinksEvent.Save -> links?.saveTemplate()?.let(onNewAction)
                else -> links?.onEvent(e)
            }
            is QuickActionEvent.SaveSend -> onNewAction(sendTemplate(event.name, event.command))
            QuickActionEvent.AskRoot -> database?.askRoot()
            QuickActionEvent.ShowDebuggableApps -> showDebuggableApps()
            QuickActionEvent.TakeBugReport -> onTakeBugReport()
            QuickActionEvent.RecordTrace -> onRecordTrace()
        }
    }

    /** `quick_action_run`: [action] is a built-in's name or `custom`, never anything of a custom action's own. */
    private fun ran(action: String) = telemetry.track(TelemetryEvent.QuickActionRun(action))

    /** Store edits from the sheet; the action may already be gone (deleted in the main window), which is reported. */
    private fun editStore(failure: String, block: ActionStore.() -> Unit) {
        val s = store ?: return
        try {
            s.block()
        } catch (e: Exception) {
            notify("$failure: ${e.message ?: e}")
        }
    }

    /** A newer request replaces an older one still running. */
    private fun loadPackages(includeSystem: Boolean) {
        val d = device ?: return
        packagesJob?.cancel()
        packages = null
        packagesJob = scope.launch {
            packages = try {
                d.packages(includeSystem)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("Could not list apps: ${e.message ?: e}")
                emptyList()
            }
        }
    }

    private fun refresh() {
        val d = device ?: return
        val toggleActions = custom.filterIsInstance<ToggleAction>()
        val switchesAtStart = HashMap(toggleSwitches)
        val customSwitchesAtStart = HashMap(customSwitches)
        scope.launch {
            val read = runCatching { d.read(toggleActions) }.getOrNull() ?: return@launch
            // A toggle being switched keeps its optimistic state until its command answers, and one switched since the
            // read started keeps its state: the sample is older than the switch.
            toggles = read.builtIn + toggles.filterKeys { it in pending || toggleSwitches[it] != switchesAtStart[it] }
            // Only toggles that still exist: one deleted during the read must not get its state back.
            val ids = custom.mapTo(HashSet()) { it.id }
            customState = customState + read.custom.filterKeys {
                it in ids && it !in customPending && customSwitches[it] == customSwitchesAtStart[it]
            }
        }
    }

    private fun set(toggle: QuickToggle, on: Boolean) {
        val d = device ?: return
        if (toggle in pending) return
        ran(toggle.name)
        val before = toggles[toggle]
        val targets = followers()
        val turns = takeTurns(targets, "builtin:${toggle.name}")
        pending = pending + toggle
        toggleSwitches.merge(toggle, 1, Int::plus)
        toggles = toggles + (toggle to on)
        scope.launch {
            try {
                val ok = try {
                    d.set(toggle, on)
                    true
                } catch (e: Exception) {
                    toggles = toggles + (toggle to before)
                    notify("Could not turn ${toggle.label} ${if (on) "on" else "off"}: ${e.message ?: e}")
                    false
                } finally {
                    pending = pending - toggle
                }
                // Followers are set to the leader's new state, never flipped: theirs may already differ.
                if (ok) toggleResult(targets, runOn(targets, toggle.setCommand(on), turns))
            } finally {
                turns.forEach(::endTurn)
            }
        }
    }

    /** Flips at once, runs the on or off command as written (braces stay literal), flips back when it fails. */
    private fun setCustom(id: String, on: Boolean) {
        val action = custom.firstOrNull { it.id == id } as? ToggleAction ?: return
        val r = runner ?: return
        if (id in customPending) return
        ran("custom")
        val before = customState[id]
        val targets = followers()
        val turns = takeTurns(targets, "custom:$id")
        val cmd = if (on) action.on else action.off
        customPending = customPending + id
        customSwitches.merge(id, 1, Int::plus)
        customState = customState + (id to on)
        scope.launch {
            try {
                val ok = try {
                    r.runChecked(cmd)
                    if (action.read == null) memory.setToggle(serial, id, on)
                    true
                } catch (e: Exception) {
                    customState = customState + (id to before)
                    notify(failure("Could not turn ${action.name} ${if (on) "on" else "off"}", e))
                    false
                } finally {
                    customPending = customPending - id
                }
                if (ok) {
                    val failures = runOn(targets, cmd, turns) { f ->
                        // A follower's sheet shows the state it was set to, like the leader's.
                        if (action.read == null) memory.setToggle(f.serial, id, on)
                    }
                    toggleResult(targets, failures)
                }
            } finally {
                turns.forEach(::endTurn)
            }
        }
    }

    /**
     * The last queued command of each follower's toggle, by (follower serial, toggle key); it completes once that
     * command has run. Followers' toggle commands run one after another in tap order, so a quick on-then-off cannot
     * leave a slow follower on. The leader's own toggle is never held back by them. Used on the UI thread.
     */
    private val followerTurns = HashMap<Pair<String, String>, CompletableDeferred<Unit>>()

    /** One follower's place in its toggle's queue, taken at tap time: it runs after [previous] completes. */
    private class Turn(val key: Pair<String, String>, val previous: CompletableDeferred<Unit>?, val mine: CompletableDeferred<Unit>)

    private fun takeTurns(targets: List<FollowRunner>, toggleKey: String): List<Turn> = targets.map { f ->
        val key = f.serial to toggleKey
        val mine = CompletableDeferred<Unit>()
        Turn(key, followerTurns.put(key, mine), mine)
    }

    /** Lets the next command in [turn]'s queue run; safe to call more than once. */
    private fun endTurn(turn: Turn) {
        turn.mine.complete(Unit)
        if (followerTurns[turn.key] === turn.mine) followerTurns.remove(turn.key)
    }

    /** A toggle switch reports its followers only when one failed; a run-once action always does. */
    private fun toggleResult(targets: List<FollowRunner>, failures: List<Pair<String, String>>) {
        if (failures.isNotEmpty()) notify(followResult(targets.size + 1, failures))
    }

    /** A run-once tap: the variable prompt, then the confirm dialog, then the run; the steps it doesn't need are skipped. */
    private fun startRun(id: String, fromChip: Boolean) {
        val found = custom.firstOrNull { it.id == id }
        if (found is StepsAction) {
            // A macro tile plays here with the title-bar chip; nothing starts while the tab records, reviews or plays.
            val m = macros ?: return
            if (m.screen.value == MacrosScreen.Library || m.screen.value == MacrosScreen.FirstTime) {
                ran("custom")
                // A macro that left text out asks for it in the tab.
                if (m.needsText(id)) showMacrosTab()
                m.play(id)
            }
            return
        }
        val action = found as? RunOnceAction ?: return
        val toConsole = fromChip || action.output == OutputTarget.Shell
        if (toConsole && console?.running == true) {
            notify(ShellConsole.BUSY_MESSAGE)
            return
        }
        if (!toConsole && id in customPending) return
        ran("custom")
        // The mirror confirms only actions marked to (not every AI-made one, as Run on many does).
        val pendingRun = prepareRun(action) { name -> memory.value(serial, id, name) }.copy(needsConfirm = action.confirm)
        promptToConsole = toConsole
        if (pendingRun.needsValues) {
            // Each prompt asks the device again: apps change, and an earlier load may have failed.
            packagesJob?.cancel()
            packages = null
        }
        if (pendingRun.needsValues || pendingRun.needsConfirm) prompt = pendingRun else execute(pendingRun)
    }

    private fun execute(pending: PendingRun) {
        prompt = null
        val action = pending.action
        if (custom.none { it == action }) return
        memory.setValues(serial, action.id, pending.values)
        val cmd = CommandTemplate.substitute(action.command, pending.values)
        if (promptToConsole) {
            val c = console ?: return
            // The console may have become busy while the prompt was open: refuse before switching tabs.
            if (c.running) {
                notify(ShellConsole.BUSY_MESSAGE)
                return
            }
            select(SheetTab.Shell)
            c.runAction(action.name, cmd)
            return
        }
        val r = runner ?: return
        if (action.id in customPending) return
        val targets = followers()
        customPending = customPending + action.id
        scope.launch {
            try {
                if (targets.isEmpty()) {
                    try {
                        val out = r.runChecked(cmd)
                        if (action.output == OutputTarget.Toast) notify(firstLine(out))
                    } catch (e: Exception) {
                        notify(failure("Could not run ${action.name}", e))
                    }
                    return@launch
                }
                // The leader first, then every follower whatever the leader's result: the command is the same.
                val (out, leaderFailure) = try {
                    r.runChecked(cmd) to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to (title() to reason(e))
                }
                val result = followResult(targets.size + 1, listOfNotNull(leaderFailure) + runOn(targets, cmd))
                notify(if (out != null && action.output == OutputTarget.Toast) "${firstLine(out)} · $result" else result)
            } finally {
                customPending = customPending - action.id
            }
        }
    }

    /**
     * Runs [cmd] on every follower at once and returns the failures as (title, reason) in [targets]' order;
     * [onSuccess] runs for each follower whose command succeeded. With [turns] (one per target), each follower waits
     * for its previous command for the same toggle first, and lets the next one run when done.
     */
    private suspend fun runOn(
        targets: List<FollowRunner>,
        cmd: String,
        turns: List<Turn>? = null,
        onSuccess: (FollowRunner) -> Unit = {},
    ): List<Pair<String, String>> = coroutineScope {
        targets.mapIndexed { i, f ->
            async {
                val turn = turns?.get(i)
                try {
                    turn?.previous?.await()
                    f.runner.runChecked(cmd)
                    onSuccess(f)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    f.title to reason(e)
                } finally {
                    turn?.let(::endTurn)
                }
            }
        }.awaitAll().filterNotNull()
    }

    /** Custom toggles without a read command, at the state they were last set to on this device. */
    private fun rememberedToggles(actions: List<CustomAction>): Map<String, Boolean?> =
        actions.filterIsInstance<ToggleAction>().filter { it.read == null }.associate { it.id to memory.toggle(serial, it.id) }

    private fun launchAction(failure: String, block: suspend DeviceQuickActions.() -> Unit) {
        val d = device ?: return
        scope.launch {
            try {
                d.block()
            } catch (e: Exception) {
                notify("$failure: ${e.message ?: e}")
            }
        }
    }

    private companion object {
        /**
         * Runs [cmd] buffered (30 s limit) and returns its output; throws with the device's last line when it fails.
         * No exit code (a command that ended the shell, like `reboot` or `exit`) counts as success.
         */
        suspend fun ShellRunner.runChecked(cmd: String): String {
            val result = run(cmd)
            val code = result.exitCode
            if (code != null && code != 0) {
                throw IOException(result.output.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: "exit code $code")
            }
            return result.output
        }

        /** The first non-blank line of a Toast action's output, or "Done". */
        fun firstLine(out: String): String = out.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "Done"

        /** Why a device failed, for the result line. */
        fun reason(e: Exception): String = e.message ?: e.toString()

        /** The timeout explains itself; other failures read "[what]: message", as the built-ins do. */
        fun failure(what: String, e: Exception): String =
            if (e is ShellTimeoutException) e.message!! else "$what: ${e.message ?: e}"
    }
}

/**
 * The quick actions of [serial]: disabled without adb or while the session is disconnected. [onManage] opens the
 * Actions editor in the main window (on an action, a blank new one, or just the screen).
 */
@Composable
fun rememberQuickActions(
    serial: String,
    session: ScrcpySession,
    adb: AdbClient?,
    notify: (String) -> Unit,
    onManage: (actionId: String?, new: Boolean) -> Unit = { _, _ -> },
    /** Opens the Actions editor on a new action filled from a template (the Links tab's Save as quick action). */
    onNewAction: (ActionTemplate) -> Unit = {},
    /** This device's title, for the result line of a run that also went to [followers]. */
    title: String = serial,
    /** The windows following this one right now (none unless it leads). */
    followers: () -> List<FollowRunner> = { emptyList() },
    /** The Bug report tile was tapped. */
    onTakeBugReport: () -> Unit = {},
    /** The Bug report tile's state, read with the sheet's state. */
    bugReportTile: () -> BugReportTileState = { BugReportTileState() },
    /** The Record trace tile was tapped. */
    onRecordTrace: () -> Unit = {},
    /** The Record trace tile's state, read with the sheet's state. */
    traceTile: () -> TraceTileState = { TraceTileState() },
    /** Asks for a folder on the computer (the Apps tab's Save APK to…); null when cancelled. */
    chooseFolder: suspend (title: String) -> java.nio.file.Path? = { null },
    /** Brings the window to the front (a repro's steps arrived as a macro draft). */
    onFront: () -> Unit = {},
    store: ActionStore = koinInject(),
    memory: QuickActionsMemory = koinInject(),
    history: ShellHistory = koinInject(),
    settings: AppSettings = koinInject(),
    tools: BundledTools = koinInject(),
    iconCacheDir: AppIconCacheDir = koinInject(),
    linkStore: LinkStore = koinInject(),
    sendStore: com.programmersbox.scrcpyviewer.send.SendStore = koinInject(),
    inspectFindings: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings = koinInject(),
    telemetry: Telemetry = koinInject(),
    // Not the CA itself: building it (an RSA key, or reading ca.p12) waits until a capture starts, off the UI thread.
    koin: Koin = getKoin(),
    captures: CaptureRegistry = koinInject(),
    logcatBuffers: LogcatBufferRegistry = koinInject(),
    databaseRoots: DatabaseRootRegistry = koinInject(),
): QuickActions {
    val currentNotify by rememberUpdatedState(notify)
    val currentChooseFolder by rememberUpdatedState(chooseFolder)
    val currentOnManage by rememberUpdatedState(onManage)
    val currentOnNewAction by rememberUpdatedState(onNewAction)
    val currentTitle by rememberUpdatedState(title)
    val currentFollowers by rememberUpdatedState(followers)
    val currentOnTakeBugReport by rememberUpdatedState(onTakeBugReport)
    val currentBugReportTile by rememberUpdatedState(bugReportTile)
    val currentOnRecordTrace by rememberUpdatedState(onRecordTrace)
    val currentTraceTile by rememberUpdatedState(traceTile)
    // The macro recording reads the session the window has now.
    val currentSession by rememberUpdatedState(session)
    val scope = rememberCoroutineScope()
    val actions = remember(serial, adb) {
        val runner = adb?.let { ShellRunner(it, serial) }
        val apps = AppExplorer(
            device = adb?.let { DeviceApps(it, serial, { tools.serverJarOrNull }, tools.serverVersion) },
            iconLoader = adb?.let { AppIconLoader(it, serial, iconCacheDir.path) },
            scope = scope,
            notify = { currentNotify(it) },
            chooseFolder = { currentChooseFolder(it) },
        )
        val setup = runner?.let { PhoneSetup(it, serial) }
        // One read of the installed packages per window, shared by the Network and Data tabs' app pickers.
        val installed = setup?.let { InstalledApps(it::installedPackages, scope) }
        QuickActions(
            device = adb?.let { DeviceQuickActions(it, serial) },
            scope = scope,
            serial = serial,
            store = store,
            runner = runner,
            console = ShellConsole(runner, history, scope, { currentNotify(it) }),
            memory = memory,
            onManage = { id, new -> currentOnManage(id, new) },
            onNewAction = { currentOnNewAction(it) },
            widths = settings.settings.value.let {
                SheetWidths.fromSettings(
                    it.quickActionsWidth, it.shellWidth, it.appsWidth, it.filesWidth, it.logcatWidth, it.linksWidth, it.databaseWidth,
                    it.networkWidth, it.inspectWidth, it.macrosWidth,
                )
            },
            // Only the tab that changed: another mirror window may have saved the others since this one opened.
            saveWidth = { tab, width ->
                val dp = width.value.roundToInt()
                settings.update {
                    when (tab) {
                        SheetTab.Actions -> it.copy(quickActionsWidth = dp)
                        SheetTab.Apps -> it.copy(appsWidth = dp)
                        SheetTab.Shell -> it.copy(shellWidth = dp)
                        SheetTab.Files -> it.copy(filesWidth = dp)
                        SheetTab.Database -> it.copy(databaseWidth = dp)
                        SheetTab.Send -> it.copy(linksWidth = dp)
                        SheetTab.Logcat -> it.copy(logcatWidth = dp)
                        SheetTab.Network -> it.copy(networkWidth = dp)
                        SheetTab.Inspect -> it.copy(inspectWidth = dp)
                        SheetTab.Macros -> it.copy(macrosWidth = dp)
                    }
                }
            },
            apps = apps,
            title = { currentTitle },
            followers = { currentFollowers() },
            logcat = adb?.let { LogcatController(LogcatSource(it, serial), scope, { msg -> currentNotify(msg) }) },
            links = runner?.let { LinksState(serial, it, linkStore, { apps.listed }, scope) },
            send = runner?.let { com.programmersbox.scrcpyviewer.ui.mirror.send.SendState(serial, com.programmersbox.scrcpyviewer.send.SendRunner(it), sendStore, scope, apps = { apps.listed }) },
            inspect = adb?.let { client ->
                com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState(
                    serial, com.programmersbox.scrcpyviewer.inspect.DumperSource(koin.get<com.programmersbox.scrcpyviewer.inspect.ScreenDumper>()), scope, { cmd -> client.shell(serial, cmd) },
                    deviceName = { currentTitle },
                    notify = { msg -> currentNotify(msg) },
                    findings = inspectFindings,
                    live = com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState(
                        com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.liveControl(
                            serial,
                            koin.get<com.programmersbox.scrcpyviewer.inspect.live.LiveLayout>(),
                            koin.get<com.programmersbox.scrcpyviewer.inspect.live.CompanionSetup>(),
                            koin.get<com.programmersbox.scrcpyviewer.state.AppSettings>(),
                            koin.get<com.programmersbox.scrcpyviewer.adb.DeviceTracker>().devices,
                        ),
                        scope,
                    // Opening the mirror finds a service turned on from the phone (rate-limited).
                    ).also { it.onShown() },
                )
            },
            runMany = koin.getOrNull<com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation>(),
            macros = adb?.let { client ->
                val macroRunner = koin.get<MacroRunner>()
                MacrosState(
                    serial, store, macroRunner,
                    recordSource = {
                        val s = currentSession
                        val e = s.values.entries
                        RecordSource(
                            sent = s.sent.map { it.message },
                            signature = { s.frames.value?.let(::frameSignature) },
                            frameSize = { s.frameSize.value },
                            display = { macroRunner.displaySize(serial) },
                            tree = com.programmersbox.scrcpyviewer.inspect.DumperSource(koin.get<com.programmersbox.scrcpyviewer.inspect.ScreenDumper>()),
                            serial = serial,
                            uhidMouse = s.controlEnabled && e["mouse"] == "uhid",
                            uhidKeyboard = s.controlEnabled && e["keyboard"] == "uhid",
                            controlEnabled = s.controlEnabled,
                            camera = e["video-source"] == "camera",
                        )
                    },
                    scope = scope,
                )
            },
            database = if (adb != null && runner != null) {
                DatabaseController(
                    devices = DeviceDatabases(adb, runner, serial),
                    probe = RootProbe(runner),
                    apps = { apps.listed },
                    tempRoot = databaseTempRoot(serial),
                    parentScope = scope,
                    notify = { msg -> currentNotify(msg) },
                    launch = { app -> apps.onEvent(AppsEvent.Launch(app)) },
                    installedApps = installed,
                )
            } else {
                null
            },
            network = if (adb != null && runner != null && setup != null) {
                // One condition per window: the session of every capture run shapes through it.
                val shaper = com.programmersbox.scrcpyviewer.capture.Shaper()
                NetworkController(
                    serial = serial,
                    installer = CompanionInstaller(
                        adb, runner, serial, tools.companionApkOrNull ?: java.nio.file.Path.of("scrcpy-vwr-capture.apk"),
                        BuildInfo.COMPANION_VERSION_CODE.toInt(), setup,
                    ),
                    setup = setup,
                    sessionFactory = { sink -> CaptureSession(
                            serial, adb, setup, { koin.get<CertAuthority>() }, captures.scope, sink,
                            emulatorHostAccess = { settings.settings.value.emulatorHostAccess },
                            blockQuic = { settings.settings.value.blockQuic },
                            ipv6Upstream = ::detectGlobalIpv6,
                            shaper = shaper,
                        )
                    },
                    probe = RootProbe(runner),
                    apps = { apps.listed },
                    parentScope = scope,
                    registry = captures,
                    notify = { msg -> currentNotify(msg) },
                    telemetry = telemetry,
                    autoStart = settings.settings.value.autoStartNetwork,
                    saveAutoStart = { on -> settings.update { it.copy(autoStartNetwork = on) } },
                    installedApps = installed,
                    // The agent banner's Take back: the tool's Ask me grant on this window ends.
                    agentTakeBack = { tool -> koin.get<com.programmersbox.scrcpyviewer.agent.AgentGrants>().takeBack(serial, tool) },
                    shaper = shaper,
                    radios = com.programmersbox.scrcpyviewer.capture.AdbPhoneRadios { runner.run(it).output },
                    onUsb = { !com.programmersbox.scrcpyviewer.adb.isTcpSerial(serial) },
                    radioRepair = koin.getOrNull<com.programmersbox.scrcpyviewer.capture.RadioRepair>(),
                )
            } else {
                null
            },
            telemetry = telemetry,
            onTakeBugReport = { currentOnTakeBugReport() },
            bugReportTile = { currentBugReportTile() },
            onRecordTrace = { currentOnRecordTrace() },
            traceTile = { currentTraceTile() },
        ) { currentNotify(it) }
    }
    val currentOnFront by rememberUpdatedState(onFront)
    DisposableEffect(actions) {
        // A repro's Open as macro for this phone lands in this window's Macros tab.
        val drafts = actions.macros?.let {
            koin.getOrNull<com.programmersbox.scrcpyviewer.macros.MacroDrafts>()?.join(serial) { name, steps ->
                actions.openMacroDraft(name, steps)
                currentOnFront()
            }
        }
        actions.logcat?.let { logcatBuffers.register(serial, it) }
        actions.database?.let { databaseRoots.register(serial, it) }
        onDispose {
            drafts?.close()
            actions.logcat?.let { logcatBuffers.unregister(serial, it) }
            actions.database?.let { databaseRoots.unregister(serial, it) }
            actions.database?.close()
            actions.network?.close()
            actions.inspect?.setMinimized(true)
        }
    }
    LaunchedEffect(actions) { actions.watchActions() }
    LaunchedEffect(actions) { actions.links?.watch() }
    LaunchedEffect(actions, session) {
        session.status.collect { actions.onSessionStatus(it) }
    }
    return actions
}

/** Where the Data tab keeps its pulled copies for [serial]; deleted when the mirror window closes. */
internal fun databaseTempRoot(serial: String): java.nio.file.Path =
    java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "scrcpyvwr-databases", serial.replace(Regex("[^A-Za-z0-9._-]"), "_"))
