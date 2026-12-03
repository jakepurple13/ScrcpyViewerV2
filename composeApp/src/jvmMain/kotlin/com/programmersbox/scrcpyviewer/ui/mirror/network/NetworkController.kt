package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.CaptureControl
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.InstallResult
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.ui.mirror.apps.InstalledApps
import com.programmersbox.scrcpyviewer.ui.mirror.apps.PickerSection
import com.programmersbox.scrcpyviewer.ui.mirror.apps.pickerSections
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.MqttStripper
import com.programmersbox.scrcpyviewer.capture.heldBytes
import com.programmersbox.scrcpyviewer.capture.PhoneSetup
import com.programmersbox.scrcpyviewer.capture.RootAccess
import com.programmersbox.scrcpyviewer.capture.RootCaCleanup
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.database.SuStyle
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The pseudo-package of full-tunnel flows the phone couldn't tie to an app (uid -1; the exchange keeps the reason in
 * [Exchange.uidReason]). Not a valid Android package name, so it never clashes with one.
 */
const val UNKNOWN_APP = ":unknown"

/** [UNKNOWN_APP]'s label in the app filter. */
const val UNKNOWN_APP_LABEL = "Unknown app (one of your watched apps)"

/**
 * All apps mode's pseudo-package for flows without an owner (uid -1): any app on the phone, so never shown in Picked
 * apps views. The exchange keeps its [Exchange.uidReason].
 */
const val UNKNOWN_ANY = ":unknown-any"

/** [UNKNOWN_ANY]'s label in the app filter. */
const val UNKNOWN_ANY_LABEL = "Unknown app"

/** Prefix of the pseudo-package of a uid with no known package: `uid:<n>`, labelled "Android uid <n>". */
const val UID_PREFIX = "uid:"

/** The pseudo-package of [uid] when no package is known for it. */
fun uidPackage(uid: Int): String = "$UID_PREFIX$uid"

/** One app with stored exchanges: its package, label, how many it has and whether it is a system app. */
data class AppSeen(val pkg: String, val label: String, val count: Int, val system: Boolean)

/**
 * One stored exchange as an AI agent reads it: a copy of the store entry, never the entry itself. [pkgs] are the
 * packages it is stored under, [seq] its place in the store (counts up for the controller's life), and [bodyDropped]
 * says its bodies were let go to save memory.
 */
data class StoredExchange(val exchange: Exchange, val pkgs: Set<String>, val seq: Long, val bodyDropped: Boolean)

/** The capture as an AI agent sees it, read in one step on the controller's dispatcher ([NetworkController.agentState]). */
data class AgentCaptureState(
    val session: SessionState,
    val starting: Boolean,
    val mode: CaptureMode,
    val watched: Set<String>,
    val agentApps: Map<String, Set<String>>,
    val companion: CompanionStatus?,
    val companionMismatch: CompanionMismatch?,
    val tunnelAvailable: Boolean,
    val privateDnsStrict: Boolean,
    val unattributed: Int,
    val userStarted: Boolean,
    val appsSeen: List<AppSeen>,
    val droppedBodies: Int,
    /** The other VPN's name while the start waits for the user to confirm turning it off ([NetConfirm.OtherVpn]). */
    val otherVpn: String? = null,
    /** The tools holding All apps ([NetworkController.setAgentMode]). */
    val holdingAll: Set<String> = emptySet(),
    /** The mode the user chose; [mode] differs from it while a tool holds All apps. */
    val userMode: CaptureMode = CaptureMode.Picked,
)

/**
 * What an agent's clear did ([NetworkController.clearAgentRows]): [removed] exchanges deleted; [kept] when some of the
 * agent's rows stayed because something else watches their app; [lastId] the newest stored id after it.
 */
data class AgentClear(val removed: Int, val kept: Boolean, val lastId: Long)

/**
 * A question the Network tab asks before going on: the dialog's [title], [message], optional [bullets] under it, and
 * the confirm button ([action]).
 */
sealed interface NetConfirm {
    val title: String
    val message: String
    val action: String
    val bullets: List<String> get() = emptyList()

    /** The dismiss button's label. */
    val dismiss: String get() = "Cancel"

    /**
     * Switching to All apps: every app's traffic goes through this computer. Asked on each switch. [tool] (its friendly
     * name) when an AI agent asks: the question names it, and dismissing is Don't allow (a minute's refusal).
     */
    data class WholePhone(val device: String, val tool: String? = null) : NetConfirm {
        override val title: String get() = if (tool != null) "Let $tool watch every app?" else "Watch every app?"
        override val message: String
            get() = "Every app on $device sends its traffic through this computer while watching."
        override val bullets: List<String>
            get() = listOf(
                "If Scrcpy Vwr closes or the cable comes out, apps reconnect within 5 seconds.",
                "Banking and other pinned apps show host names only.",
                "Nothing leaves this computer.",
            )
        override val action: String get() = "Watch all apps"
        override val dismiss: String get() = if (tool != null) "Don't allow" else "Cancel"
    }

    /** Another app's VPN is on; capture would turn it off for the whole phone. */
    data class OtherVpn(val name: String) : NetConfirm {
        override val title: String get() = "Turn off $name's VPN?"
        override val message: String
            get() = "$name is using the phone's VPN. Starting capture turns it off for the whole phone."
        override val action: String get() = "Start watching"
    }

    /**
     * An AI agent ([tool], its friendly name) asks to control capture on [device] under "Ask me": to [action] ("start
     * watching", "watch every app"), on [app] when it names one. Allow lets it control this mirror window until it
     * closes.
     */
    data class AgentControl(val tool: String, val verb: String, val app: String?, val device: String) : NetConfirm {
        /** Asking for All apps ([WHOLE_PHONE_VERB]): the prompt names the whole phone and carries its warnings. */
        val wholePhone: Boolean get() = verb == WHOLE_PHONE_VERB

        override val title: String
            get() = if (wholePhone) "Let $tool watch the whole phone?" else "Let $tool control capture?"
        override val message: String
            get() = "$tool wants to $verb${app?.let { " $it" } ?: ""} on $device. " +
                (if (wholePhone) WholePhone(device).message + " " else "") +
                "It can then start, stop and change apps in this window until you close it."
        override val bullets: List<String> get() = if (wholePhone) WholePhone(device).bullets else emptyList()
        override val action: String get() = "Allow"
        override val dismiss: String get() = "Don't allow"

        companion object {
            /** The action of an agent asking for All apps: its one prompt covers control and the whole phone. */
            const val WHOLE_PHONE_VERB = "watch every app"
        }
    }

    data object Uninstall : NetConfirm {
        override val title: String = "Uninstall the companion app?"
        override val message: String =
            "Capture stops, the certificate is removed, and Scrcpy Vwr Companion is uninstalled from this phone. On a " +
                "phone without root, remove the user certificate by hand in Settings (Encryption & credentials, User " +
                "credentials). You can install it again any time from this tab."
        override val action: String = "Uninstall"
    }

    /** The user asked to replace the installed companion with this app's (a release that doesn't match). */
    data object ReinstallToMatch : NetConfirm {
        override val title: String = "Reinstall the companion app?"
        override val message: String =
            "Scrcpy Vwr Companion is uninstalled from this phone and this Scrcpy Vwr's version installed in its place. " +
                "Its VPN permission and the HTTPS certificate are lost; you may need to install the certificate again."
        override val action: String = "Reinstall"
    }

    /** The installed companion was signed with another key, so it must be removed before the bundled one installs. */
    data object Reinstall : NetConfirm {
        override val title: String = "Reinstall the companion app?"
        override val message: String =
            "The companion on the phone was signed with another key, so it must be uninstalled and installed again. " +
                "Its VPN permission and the HTTPS certificate are lost; you may need to install the certificate again."
        override val action: String = "Reinstall"
    }
}

/** The user's answer to an agent's question ([NetworkController.askAgent]). */
enum class AgentAnswer {
    Allowed,

    /** Don't allow: the tool is refused for a minute. */
    Denied,

    /** Esc or a click outside: refused this once. */
    Dismissed,

    /** The mirror window closed first. */
    Closed,
}

/**
 * Why a capture ended, for `network_capture_stopped` (sent snake_case). [Autostart]: the auto-start switch stopped it
 * because no tab or window was watching. [Agent]: the last AI agent let go of a capture agents started.
 */
enum class StopReason { User, WindowClosed, AppQuit, Disconnected, Phone, Error, Autostart, Agent }

/**
 * The Network tab of one mirror window: the companion's lifecycle, one capture, the exchanges it saw and the views
 * (the sheet's tab and own windows) that show them. Everything works without the UI, so other front ends can drive it.
 *
 * Capture runs from [start] until [stop], [close] (the mirror window closing), the phone going away, or (with
 * [autoStart] on) no view watching any more. In [CaptureMode.Picked] ([mode]) the watched set is the union of the
 * views' apps and the AI agents' ([agentApps]), and only exchanges of a watched app are stored (up to [capacity], oldest dropped first); the rest are
 * counted in [unattributed]. In [CaptureMode.All] every app's are stored, and each view narrows them by its
 * [NetworkView.appFilter]. Flows the phone couldn't tie to an app are stored under [UNKNOWN_APP] (Picked apps) or
 * [UNKNOWN_ANY] (All apps), and uids with no known package under `uid:<n>`. Their
 * bodies, raw TCP and UDP captures, websocket message text, MQTT packets and DNS answers share [bodyBudget] bytes:
 * past it, the oldest exchanges lose them (listed in [droppedBodies]) but stay, keeping their metadata (the last
 * [MqttStripper.MaxKept] MQTT packets without payloads, the DNS question and rcode, UDP counts, bytes and timing).
 *
 * Snapshot state changes only on [parentScope]'s dispatcher; exchanges arrive on proxy threads and are applied in
 * batches at most every [flushMs].
 */
@Stable
class NetworkController(
    val serial: String,
    private val installer: CompanionInstaller,
    private val setup: PhoneSetup,
    sessionFactory: (onExchange: (Exchange) -> Unit) -> CaptureControl,
    private val probe: RootProbe,
    /** The device's apps for the app picker; null until the Apps tab has listed them. */
    val apps: () -> List<DeviceApp>?,
    parentScope: CoroutineScope,
    private val registry: CaptureRegistry,
    private val notify: (String) -> Unit,
    private val telemetry: Telemetry,
    autoStart: Boolean,
    private val saveAutoStart: (Boolean) -> Unit,
    /** The phone's name for the All apps question ("Every app on Galaxy A15 ..."). */
    private val deviceName: () -> String = { serial },
    private val io: CoroutineContext = Dispatchers.IO,
    private val computerName: () -> String = ::localComputerName,
    private val clock: () -> Long = System::currentTimeMillis,
    private val flushMs: Long = FLUSH_MS,
    private val capacity: Int = CAPACITY,
    private val bodyBudget: Long = BODY_BUDGET,
    /** The mirror window's installed packages, shared with the Data tab; null reads them through [setup] alone. */
    installedApps: InstalledApps? = null,
    /**
     * The banner's Take back for [tool]: ends its Ask me grant on this window
     * ([com.programmersbox.scrcpyviewer.agent.PermissionGate.takeBack]) before [takeBackAgent] drops its watch list.
     */
    private val agentTakeBack: (tool: String) -> Unit = {},
) {
    private val scope = CoroutineScope(
        parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) +
            CoroutineExceptionHandler { _, e -> notify(e.message ?: e.toString()) },
    )

    /** [parentScope]'s dispatcher, where every piece of this controller's state changes; the agent API hops onto it. */
    private val home: CoroutineContext = parentScope.coroutineContext[ContinuationInterceptor] ?: EmptyCoroutineContext

    private val installedApps = installedApps ?: InstalledApps(setup::installedPackages, scope, io)

    /** Exchanges from the proxy threads, waiting for the next batch. Never blocks the sender. */
    private val incoming = Channel<Exchange>(Channel.UNLIMITED)
    private val capture: CaptureControl = sessionFactory { incoming.trySend(it) }

    /** The phone's companion compared with the bundled one; null until checked. */
    var companion by mutableStateOf<CompanionStatus?>(null)
        private set
    var session by mutableStateOf<SessionState>(SessionState.Off())
        private set

    /** True while an install, update, reinstall or uninstall runs. */
    var companionBusy by mutableStateOf(false)
        private set
    private var confirmState by mutableStateOf<NetConfirm?>(null)

    /**
     * The question showing, if any. Clearing it shows the next queued agent question ([askAgent]), so a user's dialog
     * that covered one gives it back once answered.
     */
    var confirm: NetConfirm?
        get() = confirmState
        private set(value) {
            val next = value ?: agentAsks.firstOrNull()?.question
            if (value == null && next != null) confirmHost = sheet.id
            confirmState = next
        }

    /**
     * The view whose window shows [confirm]: the one whose button asked ([NetworkView.id]; the sheet's is 0). Only that
     * window composes the dialog, so N open windows don't show N copies.
     */
    var confirmHost by mutableIntStateOf(0)
        private set
    var root by mutableStateOf(RootState.Unknown)
        private set
    var rootCaInstalled by mutableStateOf(false)
        private set

    /** True from [start] until capture is up or the start gave up: the checks, the su prompt, the phone setup. */
    var starting by mutableStateOf(false)
        private set

    /** Stored exchanges whose bodies were let go to stay under the memory budget ("Body dropped to save memory"). */
    var droppedBodies by mutableStateOf<Set<Long>>(emptySet())
        private set

    /**
     * Connections from apps nobody watches: the ones the capture refused before the proxy ([CaptureControl.refused])
     * plus exchanges of an app no longer watched when they arrived. Shown under the list as "N connections from other
     * apps refused".
     */
    var unattributed by mutableIntStateOf(0)
        private set

    /** How the phone's companion's release differs from this app's (null: the same); the tab's banner says so. */
    var companionMismatch by mutableStateOf<CompanionMismatch?>(null)
        private set

    /** The phone's companion is of an older release than this app: the tab asks to update it (Reinstall). */
    val companionOutdated: Boolean get() = companionMismatch == CompanionMismatch.Older

    /** The phone's companion is of a newer release than this app: the tab asks to update Scrcpy Vwr (or Reinstall). */
    val companionNewer: Boolean get() = companionMismatch == CompanionMismatch.Newer

    /** Picked apps (the views' apps) or All apps (every app but the companion). Kept for the window's life. */
    var mode by mutableStateOf(CaptureMode.Picked)
        private set

    /**
     * False once the phone said it can't run the full tunnel: All apps is then refused ([NO_TUNNEL]) and picked apps
     * go through the phase-1 proxy.
     */
    var tunnelAvailable by mutableStateOf(true)
        private set

    /**
     * True while the phone's Private DNS is set to a specific provider ([privateDnsStrict]): its lookups are encrypted,
     * so they show as encrypted connections and the tab says so.
     */
    var privateDnsStrict by mutableStateOf(false)
        private set

    /** Stored exchanges per package ([UNKNOWN_APP] included), refreshed with the views; [appsSeen] reads it. */
    private var seenCounts by mutableStateOf<Map<String, Int>>(emptyMap())

    private var autoStartState by mutableStateOf(autoStart)

    /** "Start watching when I open this tab"; saved on change. */
    var autoStart: Boolean
        get() = autoStartState
        set(value) {
            if (value == autoStartState) return
            autoStartState = value
            saveAutoStart(value)
        }

    private var nextId = 1
    val sheet: NetworkView = NetworkView(0).also(::hook)
    var windows by mutableStateOf<List<NetworkView>>(emptyList())
        private set

    /** True while the sheet's view has moved into a window; the sheet's tab then lists the windows. */
    var sheetAway by mutableStateOf(false)
        private set

    /** Runs after every [dock]; the sheet sets it to show the Network tab again. */
    var onDock: () -> Unit = {}

    private val _agentApps = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /**
     * Each AI agent's own watch list, by tool id (its MCP client name, "claude-code"): joined with the views' apps in
     * [watched], never written into a view. A tool with an empty list keeps its entry until [removeAgent].
     */
    val agentApps: StateFlow<Map<String, Set<String>>> = _agentApps.asStateFlow()

    /**
     * One stretch of a tool's All apps: the [Stored.seq]s from [start] up to [end] (exclusive), null while it lasts.
     */
    private class AllWindow(val start: Long, var end: Long? = null) {
        fun covers(seq: Long): Boolean = seq >= start && (end?.let { seq < it } ?: true)
    }

    /**
     * The tools that switched to All apps ([setAgentMode]) and the stretches it was in effect for them, oldest first;
     * the last is open while the tool holds All apps. Touched only on [home].
     */
    private val agentAll = HashMap<String, MutableList<AllWindow>>()

    /** The mode the user last chose ([requestMode], [confirmWholePhone]); restored when no agent holds All apps. */
    private var userMode = CaptureMode.Picked

    /**
     * True when the running capture was started by the user (Start, or auto-start on showing the tab) rather than by
     * an agent; false once it stops. An agent never stops a capture the user started.
     */
    var userStarted by mutableStateOf(false)
        private set

    /** A question an agent waits on ([askAgent]) and the user's answer. */
    private class AgentAsk(val question: NetConfirm, val answer: CompletableDeferred<AgentAnswer>)

    /** Agent questions in the order asked; the first shows whenever no other question does. Touched only on [home]. */
    private val agentAsks = ArrayDeque<AgentAsk>()

    /** Whether the start waiting on [NetConfirm.OtherVpn] came from an agent, so its confirm starts it the same way. */
    private var pendingAgentStart = false

    private var tabVisible = false
    @Volatile
    private var startJob: Job? = null
    private var closed = false
    private var su: SuStyle? = null
    private var rootAsked = false
    private var watchedNow: Set<String> = emptySet()

    /** Installed packages by uid; a shared uid lists every package on it. */
    private var uids by mutableStateOf<Map<Int, List<String>>>(emptyMap())

    /** Every installed package, launchable or not, for the app picker; null until first read ([loadInstalled]). */
    val installed: List<InstalledPackage>? get() = installedApps.list

    /** True while [loadInstalled] reads the phone's packages. */
    val loadingInstalled: Boolean get() = installedApps.loading

    /**
     * [pkgs]: the watched packages on the exchange's uid (several when they share it); a view of any one shows it.
     * Clear in one view takes its package out; the exchange is forgotten once none is left.
     */
    private class Stored(var pkgs: Set<String>, var exchange: Exchange, val seq: Long) {
        /** Bytes [exchange]'s body taps (raw TCP and UDP captures too), websocket text and MQTT packets hold; 0 once dropped. */
        var bodyBytes = 0L
        var bodyDropped = false

        /** True once [appended] carried this exchange finished; nothing more is emitted for it. */
        var finishSent = false

        /** True for [EMIT_THROTTLE_MS] after an open flow's emit; [emitPending] then waits for the window's end. */
        var throttled = false
        var emitPending = false

        /** Strips this exchange's MQTT payloads once its bodies are dropped; reused across its later reports. */
        val mqtt by lazy { MqttStripper() }

        /**
         * [e] without what counts toward the budget. Metadata stays: the last [MqttStripper.MaxKept] MQTT packets
         * without payloads, the DNS question, rcode and resolver (not the answers), UDP counts, bytes and timing.
         */
        fun withoutBodies(e: Exchange): Exchange {
            val kept = mqtt.strip(e.mqtt, e.mqttDropped)
            return e.copy(
                requestBody = null, responseBody = null, wsMessages = emptyList(), wsTextBytes = 0,
                mqtt = kept.packets, mqttBytes = 0, mqttDropped = kept.dropped,
                dns = e.dns?.let { if (it.answers.isEmpty()) it else it.copy(answers = emptyList()) },
            )
        }
    }

    /** The [Stored.seq] the next stored exchange gets: counts up for the controller's life. */
    private var nextSeq = 0L

    /** Sum of [Stored.bodyBytes]. */
    private var bodyTotal = 0L

    /** By [Exchange.id], oldest first. Touched only on [scope]. */
    private val store = LinkedHashMap<Long, Stored>()
    private val dropped = LinkedHashSet<Long>()

    /** Epoch ms the running capture started at (Watching), or -1; cleared by the one `stopped` event it gets. */
    private val runStartedAt = AtomicLong(-1)

    @Volatile
    private var stopReason: StopReason? = null

    @Volatile
    private var rootUsed = false

    init {
        registry.register(this)
        // Either tab's picker reading the packages refreshes the uids too.
        this.installedApps.onLoaded { uids = uidMap(it) }
        scope.launch { capture.state.collect(::onState) }
        scope.launch { capture.rootCaInstalled.collect { rootCaInstalled = it } }
        scope.launch { capture.companionMismatch.collect { companionMismatch = it } }
        scope.launch { capture.privateDns.collect { privateDnsStrict = privateDnsStrict(it) } }
        scope.launch {
            capture.tunnelAvailable.collect { available ->
                tunnelAvailable = available
                if (!available && mode == CaptureMode.All) {
                    applyMode(CaptureMode.Picked)
                    notify(NO_TUNNEL)
                }
            }
        }
        scope.launch {
            var counted = capture.refused.value
            capture.refused.collect { n ->
                if (n > counted) unattributed += n - counted
                counted = n
            }
        }
        scope.launch { flushLoop() }
    }

    /**
     * The packages captured in Picked apps: every view's (the sheet's app unless it moved into a window, and each
     * window's) and every agent's ([agentApps]).
     */
    fun watched(): Set<String> = buildSet {
        if (!sheetAway) sheet.app?.let { add(it.packageName) }
        windows.forEach { w -> w.app?.let { add(it.packageName) } }
        _agentApps.value.values.forEach(::addAll)
    }

    /*
     * The agent API below is suspending and runs on [home], the dispatcher where this controller's state lives (the
     * store, the snapshot state, the watch lists): a tool call from any thread (the MCP server's) is safe, and each
     * call is one step the exchange flush can't interleave with.
     */

    /**
     * Replaces [tool]'s watch list with [apps]. Starts capture when it isn't running and [apps] has any (unless
     * [start] is false: a release, which only lets go of apps), without touching any view (no picked app, no app
     * filter reset). An empty list may stop a capture nothing watches any more ([stopIfIdle]).
     */
    suspend fun setAgentApps(tool: String, apps: Set<String>, start: Boolean = true, epoch: Long? = null): Boolean = withContext(home) {
        if (closed) return@withContext false
        if (epoch != null && epoch != epochOf(tool)) return@withContext false
        _agentApps.update { it + (tool to apps) }
        watchedChanged()
        if (apps.isEmpty()) stopIfIdle() else if (start && !running()) launchStart(checkVpn = true, byUser = false)
        true
    }

    /** The chip's ×: [tool] stops watching [pkg] ([setAgentApps] with the rest, never starting capture). */
    suspend fun removeAgentApp(tool: String, pkg: String): Unit = withContext(home) {
        val apps = _agentApps.value[tool] ?: return@withContext
        if (pkg in apps) setAgentApps(tool, apps - pkg, start = false)
    }

    /**
     * The tools that called a tool on this device in the last [AGENT_RECENT_MS] ([noteAgentCall]), the latest last.
     * The agent banner shows while any has.
     */
    var agentRecent by mutableStateOf<List<String>>(emptyList())
        private set

    /** Each recent tool's timer: it leaves [agentRecent] [AGENT_RECENT_MS] after its last call. Touched only on [home]. */
    private val recentTimers = HashMap<String, Job>()

    /** [tool] read or controlled this device's capture just now: it shows in the agent banner for [AGENT_RECENT_MS]. */
    suspend fun noteAgentCall(tool: String): Unit = withContext(home) {
        if (closed) return@withContext
        agentRecent = agentRecent - tool + tool
        recentTimers.remove(tool)?.cancel()
        recentTimers[tool] = scope.launch {
            delay(AGENT_RECENT_MS)
            recentTimers.remove(tool)
            agentRecent = agentRecent - tool
        }
    }

    /**
     * The banner's Take back: [tool] loses its Ask me grant (its next control call asks again), leaves the banner, and
     * stops watching, as `stop_capture` ([removeAgent]).
     */
    suspend fun takeBackAgent(tool: String) {
        withContext(home) {
            agentTakeBack(tool)
            takeBacks[tool] = (takeBacks[tool] ?: 0) + 1
            agentsGranted = agentsGranted - tool
            recentTimers.remove(tool)?.cancel()
            agentRecent = agentRecent - tool
        }
        removeAgent(tool)
    }

    /**
     * The tools holding an Ask me grant on this window ([noteAgentGranted]), until Take back, the user's Stop or the
     * window closing. The banner stays while any does, so Take back stays reachable.
     */
    var agentsGranted by mutableStateOf<List<String>>(emptyList())
        private set

    /** The user allowed [tool] to control this window ([com.programmersbox.scrcpyviewer.agent.PermissionGate]). */
    suspend fun noteAgentGranted(tool: String): Unit = withContext(home) {
        if (!closed && tool !in agentsGranted) agentsGranted = agentsGranted + tool
    }

    /** How many times the user took [tool] back on this window. Touched only on [home]. */
    private val takeBacks = HashMap<String, Int>()

    /**
     * A stamp of the user's say over [tool] on this window: it changes when the user takes it back ([takeBackAgent])
     * or presses Stop. An agent call reads it before asking the gate and passes it to [setAgentApps] and
     * [setAgentMode], which do nothing once it moved on, so a call in flight can't undo a Take back.
     */
    suspend fun agentEpoch(tool: String): Long = withContext(home) { epochOf(tool) }

    private fun epochOf(tool: String): Long = (userStops.toLong() shl 32) + (takeBacks[tool] ?: 0)

    /** The tools holding All apps ([setAgentMode]), for the "Whole phone · <tool>" chip. */
    var agentsHoldingAll by mutableStateOf<List<String>>(emptyList())
        private set

    /**
     * The AI tools this window holds: a watch list with apps, an Ask me grant, or All apps. They count toward the agent
     * server's limit on distinct tools ([com.programmersbox.scrcpyviewer.agent.AgentServer.MAX_TOOL_NAMES]).
     */
    fun agentToolsInUse(): Set<String> =
        _agentApps.value.filterValues { it.isNotEmpty() }.keys + agentsGranted + agentsHoldingAll

    private fun syncHolders() {
        val now = agentAll.keys.filter(::holdsAll).sorted()
        if (now != agentsHoldingAll) agentsHoldingAll = now
    }

    /** True while [confirm] is an agent's question ([askAgent]): the mirror window shows it whatever tab is open. */
    val agentAsking: Boolean
        get() = confirm?.let { c -> agentAsks.any { it.question === c } } == true

    /** [pkg]'s name from the Apps tab's list, else [pkg]. */
    fun appLabel(pkg: String): String = apps().orEmpty().firstOrNull { it.packageName == pkg }?.label ?: pkg

    /**
     * Drops [tool]'s watch list and its hold on All apps: the mode returns to the user's once no tool holds it. Capture
     * stops only when nothing is watched, no other tool holds All apps and the user didn't start it (or auto-start
     * started it and the tab is hidden).
     */
    suspend fun removeAgent(tool: String): Unit = withContext(home) {
        if (tool !in _agentApps.value && tool !in agentAll) return@withContext
        _agentApps.update { it - tool }
        // Watched set first: a flush in Picked apps must never store the removed tool's apps under a stale set.
        watchedChanged()
        releaseAll(tool)
        agentAll.remove(tool)
        syncHolders()
        stopIfIdle()
    }

    /**
     * [tool] asks for [m]. All apps switches at once, without [NetConfirm.WholePhone] (the agent permission gate has
     * decided already; [requestMode] still asks the user), and starts capture when it isn't running; refused with
     * [NO_TUNNEL] when the phone can't run the full tunnel. Picked apps lets go of [tool]'s All apps: the mode returns
     * to the user's choice once no tool holds it.
     */
    suspend fun setAgentMode(tool: String, m: CaptureMode, epoch: Long? = null): Boolean = withContext(home) {
        if (closed) return@withContext false
        if (epoch != null && epoch != epochOf(tool)) return@withContext false
        when (m) {
            CaptureMode.All -> {
                if (!tunnelAvailable) {
                    notify(NO_TUNNEL)
                    return@withContext true
                }
                applyMode(CaptureMode.All)
                if (!holdsAll(tool)) agentAll.getOrPut(tool) { mutableListOf() } += AllWindow(nextSeq)
                syncHolders()
                if (!running()) launchStart(checkVpn = true, byUser = false)
            }
            CaptureMode.Picked -> {
                releaseAll(tool)
                stopIfIdle()
            }
        }
        true
    }

    /**
     * Removes the stored exchanges of [tool]'s apps that nothing else watches: an app a view or another tool also
     * watches keeps its rows (the result says so, with the newest id, so the agent's reads can skip them instead);
     * other packages on a shared uid keep theirs. With an empty list: the exchanges stored while [tool]'s All apps was
     * in effect (from its switch until it let go, or the mode left All apps), except those of an app something else
     * watches. Neither kind is removed while the user chose All apps with a view showing every app (the result says
     * kept, so the agent's reads skip them instead). Never touches anything else.
     */
    suspend fun clearAgentRows(tool: String): AgentClear = withContext(home) {
        val apps = _agentApps.value[tool].orEmpty()
        val windows = agentAll[tool].orEmpty()
        val shared = sharedApps(tool)
        val everything = userMode == CaptureMode.All && mode == CaptureMode.All && allViews().any { it.appFilter.isEmpty() }
        val gone = mutableListOf<Long>()
        var kept = false
        when {
            apps.isNotEmpty() -> for ((id, s) in store) {
                val mine = s.pkgs.filter { it in apps }
                if (mine.isEmpty()) continue
                // The user's All apps with a view showing every app sees these rows too: keep them all.
                val removable = if (everything) emptySet() else mine.filterNot { it in shared }.toSet()
                if (removable.size < mine.size) kept = true
                when {
                    removable.isEmpty() -> Unit
                    removable.containsAll(s.pkgs) -> gone += id
                    else -> s.pkgs -= removable
                }
            }
            windows.isNotEmpty() -> for ((id, s) in store) {
                if (windows.none { it.covers(s.seq) }) continue
                if (everything || s.pkgs.any { it in shared }) kept = true else gone += id
            }
            else -> return@withContext AgentClear(0, kept = false, lastId = store.keys.maxOrNull() ?: 0L)
        }
        gone.forEach(::forget)
        val goneIds = gone.toHashSet()
        allViews().forEach { v -> if (v.selected in goneIds) v.selected = null }
        refreshViews()
        AgentClear(gone.size, kept, store.keys.maxOrNull() ?: 0L)
    }

    /** Apps something other than [tool] watches: a view's app (or app filter in All apps) or another tool's list. */
    private fun sharedApps(tool: String): Set<String> = buildSet {
        if (!sheetAway) sheet.app?.let { add(it.packageName) }
        windows.forEach { w -> w.app?.let { add(it.packageName) } }
        if (mode == CaptureMode.All) allViews().forEach { addAll(it.appFilter) }
        _agentApps.value.forEach { (t, apps) -> if (t != tool) addAll(apps) }
    }

    /**
     * Shows [question] (in the mirror window, after any question already showing) and waits for the user's
     * [AgentAnswer]; [AgentAnswer.Closed] when the mirror window closed. Cancelling the wait (a timeout) takes the
     * question away.
     */
    suspend fun askAgent(question: NetConfirm): AgentAnswer {
        val ask = withContext(home) {
            if (closed) return@withContext null
            AgentAsk(question, CompletableDeferred()).also {
                agentAsks += it
                if (confirm == null) {
                    confirmHost = sheet.id
                    confirm = question
                }
            }
        } ?: return AgentAnswer.Closed
        try {
            return ask.answer.await()
        } finally {
            withContext(NonCancellable + home) {
                if (agentAsks.remove(ask) && confirm === ask.question) confirm = null
            }
        }
    }

    /** [askAgent] with "Let [tool] watch every app?" for this phone. */
    suspend fun askAgentWholePhone(tool: String): AgentAnswer = askAgent(NetConfirm.WholePhone(deviceName(), tool))

    /** [askAgent] with "Let [tool] control capture?" for this phone. */
    suspend fun askAgentControl(tool: String, action: String, app: String?): AgentAnswer =
        askAgent(NetConfirm.AgentControl(tool, action, app, deviceName()))

    /**
     * The user's Allow on the agent question [shown] (the instance the dialog composed). Ignored unless [shown] is
     * still the question showing: a late or double click never answers a question that replaced it.
     */
    fun allowAgentControl(shown: NetConfirm) {
        answerAgent(AgentAnswer.Allowed, shown)
    }

    /** The user's Don't allow on the agent question [shown]; ignored unless it is still showing. */
    fun denyAgentControl(shown: NetConfirm) {
        answerAgent(AgentAnswer.Denied, shown)
    }

    /**
     * Answers the agent question [shown] when it is the one showing (the same instance); false when it isn't, or the
     * question showing is the user's own.
     */
    private fun answerAgent(answer: AgentAnswer, shown: NetConfirm): Boolean {
        val current = confirm ?: return false
        if (current !== shown) return false
        val ask = agentAsks.firstOrNull { it.question === current } ?: return false
        agentAsks.remove(ask)
        confirm = null
        ask.answer.complete(answer)
        return true
    }

    private val _appended = MutableSharedFlow<StoredExchange>(
        extraBufferCapacity = APPENDED_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * Stored exchanges as they change, for waiters: each once when it finishes
     * ([com.programmersbox.scrcpyviewer.capture.Timing.totalMs] set), and an open [LIVE_KINDS] flow (websocket, MQTT,
     * TCP, UDP, encrypted tunnel) also when it opens and on its updates, at most every [EMIT_THROTTLE_MS]. An exchange
     * may come several times; collectors dedupe. Emitted on the controller's dispatcher; a slow collector loses the
     * oldest, never blocks the flush.
     */
    val appended: SharedFlow<StoredExchange> = _appended.asSharedFlow()

    /**
     * A copy of every stored exchange, oldest first. Runs on [home], like the agent API. Copied once per store change
     * ([storeChanged]): agent reads between two flushes share one list, so polling agents cost the UI thread at most
     * one copy per flush.
     */
    suspend fun snapshot(): List<StoredExchange> = withContext(home) {
        snapshotCache ?: store.values.map { it.copyOut() }.also {
            snapshotCopies++
            snapshotCache = it
        }
    }

    /** The last [snapshot], until the store changes. */
    private var snapshotCache: List<StoredExchange>? = null

    /** How many times [snapshot] copied the store; for tests. */
    internal var snapshotCopies = 0
        private set

    /** The stored exchanges (or their packages) changed: the next [snapshot] copies them again. */
    private fun storeChanged() {
        snapshotCache = null
    }

    /** A copy of exchange [id] as stored, or null when it isn't. */
    suspend fun storedExchange(id: Long): StoredExchange? = withContext(home) { store[id]?.copyOut() }

    /** The [StoredExchange.seq] the next stored exchange will get. */
    suspend fun nextSeq(): Long = withContext(home) { nextSeq }

    /** The capture's state for an agent, read in one step on [home]. */
    suspend fun agentState(): AgentCaptureState = withContext(home) {
        AgentCaptureState(
            session = session, starting = starting, mode = mode, watched = watched(), agentApps = _agentApps.value,
            companion = companion, companionMismatch = companionMismatch,
            tunnelAvailable = tunnelAvailable,
            privateDnsStrict = privateDnsStrict, unattributed = unattributed, userStarted = userStarted,
            appsSeen = appsSeen(), droppedBodies = droppedBodies.size,
            otherVpn = (confirm as? NetConfirm.OtherVpn)?.name, holdingAll = agentAll.keys.filter(::holdsAll).toSet(),
            userMode = userMode,
        )
    }

    private fun Stored.copyOut() = StoredExchange(exchange, pkgs.toSet(), seq, bodyDropped)

    /** True while [tool]'s All apps is in effect: its last window is still open. */
    private fun holdsAll(tool: String): Boolean = agentAll[tool]?.lastOrNull()?.let { it.end == null } == true

    private fun anyHoldsAll(): Boolean = agentAll.keys.any(::holdsAll)

    /** Ends every open All apps window at the next stored exchange: the mode is leaving All apps. */
    private fun closeAllWindows() {
        agentAll.values.forEach { ws -> ws.lastOrNull()?.let { if (it.end == null) it.end = nextSeq } }
        syncHolders()
    }

    /** Lets go of [tool]'s All apps; the last one out puts back the user's mode. */
    private fun releaseAll(tool: String) {
        if (!holdsAll(tool)) return
        agentAll.getValue(tool).last().end = nextSeq
        syncHolders()
        if (!anyHoldsAll()) applyMode(if (tunnelAvailable) userMode else CaptureMode.Picked)
    }

    /** True while an agent watches an app or holds All apps. */
    private fun agentsWatching(): Boolean = anyHoldsAll() || _agentApps.value.values.any { it.isNotEmpty() }

    /**
     * After an agent let go: auto-start's stop when the tab is hidden and no window or agent watches, else the stop of
     * a capture only agents kept.
     */
    private fun stopIfIdle() {
        if (autoStartIdle()) stopNow(StopReason.Autostart) else stopIfAgentsLeft()
    }

    /** Stops a capture the agents started once nothing is watched any more and no tool holds All apps. */
    private fun stopIfAgentsLeft() {
        if (running() && !userStarted && !anyHoldsAll() && watched().isEmpty()) stopNow(StopReason.Agent)
    }


    /**
     * Asks to switch to [m]. All apps asks first ([NetConfirm.WholePhone], in view [host]'s window) and is refused with
     * a note when the phone can't run the full tunnel; Picked apps switches at once. A running capture follows
     * ([CaptureControl.setMode]: the phone re-establishes its VPN once); a stopped one starts in [mode].
     */
    fun requestMode(m: CaptureMode, host: Int = 0) {
        if (m == mode) return
        when (m) {
            CaptureMode.Picked -> {
                userMode = CaptureMode.Picked
                applyMode(CaptureMode.Picked)
            }
            CaptureMode.All -> if (!tunnelAvailable) {
                notify(NO_TUNNEL)
            } else {
                confirmHost = host
                confirm = NetConfirm.WholePhone(deviceName())
            }
        }
    }

    /** The answer to [NetConfirm.WholePhone]: switches to All apps. */
    fun confirmWholePhone(shown: NetConfirm? = confirm) {
        // A click for a question that has since gone (or been replaced) does nothing.
        if (shown == null || confirm !== shown) return
        if (answerAgent(AgentAnswer.Allowed, shown)) return
        confirm = null
        if (!tunnelAvailable) return notify(NO_TUNNEL)
        userMode = CaptureMode.All
        applyMode(CaptureMode.All)
    }

    private fun applyMode(m: CaptureMode) {
        if (m == mode) return
        // Leaving All apps (the user, a lost tunnel or the last agent letting go) ends every agent's hold on it.
        if (m == CaptureMode.Picked) closeAllWindows()
        mode = m
        capture.setMode(m)
        refreshViews()
    }

    /** How many times [appsSeen] worked the list out; for tests. */
    @Volatile
    internal var appsSeenRuns = 0
        private set

    /**
     * [appsSeen] for composition: worked out again only when the counts, the Apps tab's list or the installed packages
     * change, never on a recomposition alone. Every view of this controller shares it.
     */
    val appsSeenNow: State<List<AppSeen>> = derivedStateOf { appsSeen() }

    /**
     * The apps with stored exchanges, most first then by label: system apps too, and [UNKNOWN_APP], [UNKNOWN_ANY] and
     * `uid:<n>` buckets when they have any (`uid:<n>` counts as system). Labels come from the Apps tab's list, else the
     * package name.
     */
    fun appsSeen(): List<AppSeen> {
        appsSeenRuns++
        val counts = seenCounts
        if (counts.isEmpty()) return emptyList()
        val listed = apps().orEmpty().associateBy { it.packageName }
        val systemPkgs = installed.orEmpty().filter { it.system }.mapTo(HashSet()) { it.name }
        return counts.map { (pkg, n) ->
            val app = listed[pkg]
            when {
                pkg == UNKNOWN_APP -> AppSeen(pkg, UNKNOWN_APP_LABEL, n, system = false)
                pkg == UNKNOWN_ANY -> AppSeen(pkg, UNKNOWN_ANY_LABEL, n, system = false)
                pkg.startsWith(UID_PREFIX) -> AppSeen(pkg, "Android uid ${pkg.removePrefix(UID_PREFIX)}", n, system = true)
                else -> AppSeen(pkg, app?.label ?: pkg, n, system = app?.system ?: (pkg in systemPkgs))
            }
        }.sortedWith(compareByDescending<AppSeen> { it.count }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    /**
     * The app the list's App column names for [e] (All apps mode): the first of its packages in [filter], else its
     * first. Null when [e] isn't stored.
     */
    fun appOf(e: Exchange, filter: Set<String>): String? {
        val pkgs = store[e.id]?.pkgs ?: return null
        return pkgs.firstOrNull { it in filter } ?: pkgs.firstOrNull()
    }

    /** The latest snapshot of exchange [id], or null when it isn't stored. */
    fun exchange(id: Long): Exchange? = store[id]?.exchange

    fun httpsMode(view: NetworkView): HttpsMode = when {
        rootCaInstalled && (root == RootState.Rooted || root == RootState.AdbRoot) -> HttpsMode.AllApps
        view.appRows.any { it.kind != Kind.Encrypted && (it.url.startsWith("https://") || it.url.startsWith("wss://")) } ->
            HttpsMode.Decrypted
        else -> HttpsMode.HostOnly
    }

    fun refreshCompanion() {
        scope.launch { checkCompanion() }
    }

    /** Installs the bundled companion; [host] is the asking view, where a key-mismatch question shows. */
    fun install(host: Int = 0) {
        confirmHost = host
        scope.launch { busy { installNow() } }
    }

    /** `adb install -r` over the old companion; a key mismatch asks to [reinstall]. */
    fun update(host: Int = 0) = install(host)

    /** Asks before [reinstall] (a companion newer than this app's, say), in view [host]'s window. */
    fun requestReinstall(host: Int = 0) {
        confirmHost = host
        confirm = NetConfirm.ReinstallToMatch
    }

    /** Stops capture, uninstalls the companion (removing the root CA) and installs the bundled one. */
    fun reinstall() {
        confirm = null
        scope.launch {
            busy {
                stopFor(StopReason.User)
                val result = withContext(io) { installer.reinstall(rootAccess(ask = true)) }
                if (result.rootCa == RootCaCleanup.MayRemain) notify(CA_MAY_REMAIN)
                handleInstall(result.install)
            }
        }
    }

    /** Asks before [uninstall], in view [host]'s window. */
    fun requestUninstall(host: Int = 0) {
        confirmHost = host
        confirm = NetConfirm.Uninstall
    }

    /** Stops capture, then uninstalls the companion and removes the root CA where root allows. */
    fun uninstall() {
        confirm = null
        scope.launch {
            busy {
                stopFor(StopReason.User)
                val cleanup = withContext(io) { installer.uninstall(rootAccess(ask = true)) }
                if (cleanup == RootCaCleanup.MayRemain) notify(CA_MAY_REMAIN)
                checkCompanion()
            }
        }
    }

    /** The dialog's Cancel, or an agent question's Don't allow (which refuses the tool for a minute). */
    fun dismissConfirm(shown: NetConfirm? = confirm) {
        if (shown == null || confirm !== shown) return
        if (answerAgent(AgentAnswer.Denied, shown)) return
        confirm = null
    }

    /**
     * Esc or a click outside the dialog: [dismissConfirm] for the user's own questions; an agent's question is
     * answered [AgentAnswer.Dismissed], refused for this call only (no minute's lock).
     */
    fun escapeConfirm(shown: NetConfirm? = confirm) {
        if (shown == null || confirm !== shown) return
        if (answerAgent(AgentAnswer.Dismissed, shown)) return
        confirm = null
    }

    /**
     * Start watching. Installs nothing: with the companion missing or out of date it only updates [companion], so the
     * tab offers Install or Update. Another app's VPN asks first ([NetConfirm.OtherVpn]).
     */
    fun start(host: Int = 0) {
        confirmHost = host
        launchStart(checkVpn = true, byUser = true)
    }

    fun confirmOtherVpn() {
        confirm = null
        launchStart(checkVpn = false, byUser = !pendingAgentStart)
    }

    /**
     * The user's Stop. It takes back All apps from the agents too: the next start asks the user again.
     *
     * Called from a click, on the UI thread: that is [home] (the mirror window's composition scope runs on the Swing
     * thread), so its writes to the agents' lists never interleave with an agent call's step on [home].
     */
    fun stop() {
        applyMode(if (tunnelAvailable) userMode else CaptureMode.Picked)
        closeAllWindows()
        // The user is in charge: every agent lets go of this phone and must ask again to start.
        userStops++
        agentsGranted = emptyList()
        if (_agentApps.value.isNotEmpty()) {
            _agentApps.value = emptyMap()
            watchedChanged()
        }
        stopNow(StopReason.User)
    }

    /**
     * How many times the user pressed Stop in this window; agent grants made before a Stop no longer count
     * ([com.programmersbox.scrcpyviewer.agent.PermissionGate]).
     */
    @Volatile
    var userStops = 0
        private set

    @OptIn(DelicateCoroutinesApi::class)
    private fun launchStart(checkVpn: Boolean, byUser: Boolean) {
        if (running()) {
            // Start on a capture an agent began: the user owns it from now on.
            if (byUser) userStarted = true
            return
        }
        starting = true
        userStarted = byUser
        pendingAgentStart = !byUser
        // A new session the user started: every view's app filter starts with every app again. An agent's start
        // never touches the user's views.
        if (byUser) allViews().forEach { it.appFilter = emptySet() }
        // ATOMIC: the body (and its finally) runs even when a stop cancels the job before it is dispatched, so
        // starting can't stay true. A cancelled job throws at startNow's first suspension.
        startJob = scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                startNow(checkVpn, byUser)
            } finally {
                starting = false
            }
        }
    }

    /** Cancels a start still in its checks at once (so it can't start after this), then stops capture. */
    private fun stopNow(reason: StopReason) {
        startJob?.cancel()
        scope.launch { stopFor(reason) }
    }

    /**
     * Opens a window. The first moves the sheet's view into it; later ones ("Watch another app") start on an app no
     * view watches yet ([suggestedApp]: debug builds first, then user apps), or on Pick an app when none is left.
     */
    fun popOut(): NetworkView {
        val w = NetworkView(nextId++).also(::hook)
        if (!sheetAway) {
            sheetAway = true
            w.copyFrom(sheet)
            sheet.reset()
        } else {
            w.app = suggestedApp()
        }
        windows = windows + w
        watchedChanged()
        return w
    }

    /**
     * A user app no view watches yet, debug builds first. Never a system app or the companion: capture covers only
     * apps the user would pick. Null when none is left or the list isn't loaded (the picker then asks).
     */
    private fun suggestedApp(): DeviceApp? {
        val taken = watched()
        return apps().orEmpty()
            .filter { !it.system && it.packageName != COMPANION_PACKAGE && it.packageName !in taken }
            .sortedBy { !it.debuggable }
            .firstOrNull()
    }

    /**
     * Reads every installed package for the app picker, off the UI thread; each open of the picker reads them again
     * (the cached list shows meanwhile). Does nothing while a read runs. A failed read keeps the Apps tab's list.
     * The list is the window's ([InstalledApps]), shared with the Data tab. The companion is checked again too.
     */
    fun loadInstalled() {
        installedApps.load()
        refreshCompanion()
    }

    /** The app picker's groups for [query]: the Apps tab's apps plus every other installed package. */
    fun pickerSections(query: String): List<PickerSection> = pickerSections(apps(), installed, query)

    /**
     * How many other packages share [pkg]'s uid. The phone's VPN routes by uid, so watching [pkg] shows their traffic
     * too. 0 when it has its uid to itself, or the packages haven't been read yet.
     */
    fun sharedUidCount(pkg: String): Int =
        uids.values.filter { pkg in it }.flatMapTo(HashSet()) { it }.minus(pkg).size

    /**
     * Whether Put back on window [id] loses nothing: the sheet shows the windows' card, no app, or the same app. Else
     * the sheet's own app would silently leave the watched set.
     */
    fun canDock(id: Int): Boolean {
        val w = windows.firstOrNull { it.id == id } ?: return false
        return sheetAway || sheet.app == null || sheet.app == w.app
    }

    /** Brings window [id] to the front (its [NetworkView.raiseRequests] counts up). */
    fun raise(id: Int) {
        windows.firstOrNull { it.id == id }?.let { it.raiseRequests++ }
    }

    /**
     * Put back: window [id]'s view replaces the sheet's, and the window closes; the other windows keep theirs. Does
     * nothing unless [canDock].
     */
    fun dock(id: Int) {
        if (!canDock(id)) return
        val w = windows.firstOrNull { it.id == id } ?: return
        if (confirmHost == id) confirmHost = sheet.id
        sheet.copyFrom(w)
        sheetAway = false
        windows = windows - w
        if (!sheet.paused) sheet.appRows = rowsFor(sheet)
        watchedChanged()
        onDock()
    }

    fun closeWindow(id: Int) {
        val w = windows.firstOrNull { it.id == id } ?: return
        windows = windows - w
        // A question that window was asking moves to the sheet rather than going unseen.
        if (confirmHost == id) confirmHost = sheet.id
        if (windows.isEmpty()) sheetAway = false
        watchedChanged()
        stopIfUnwatched()
    }

    /**
     * Removes the stored exchanges [view] shows and shows the result. Picked apps: its app's (every exchange when it
     * has none) and [UNKNOWN_APP]'s, which it shows too. All apps: its [NetworkView.appFilter]'s apps (every exchange
     * when the filter is empty). An exchange on a shared uid that another package also shows stays for it: only the
     * cleared packages leave it.
     */
    fun clear(view: NetworkView) {
        val pkgs: Set<String>? = when (mode) {
            CaptureMode.Picked -> view.app?.packageName?.let { setOf(it, UNKNOWN_APP) }
            CaptureMode.All -> view.appFilter.ifEmpty { null }
        }
        val gone = mutableListOf<Long>()
        for ((id, s) in store) {
            when {
                pkgs == null || pkgs.containsAll(s.pkgs) -> gone += id
                s.pkgs.any { it in pkgs } -> s.pkgs -= pkgs
            }
        }
        gone.forEach(::forget)
        // Hosts passed through after a rejected certificate get another chance at being read.
        capture.forgetPassThrough()
        view.selected = null
        view.appRows = rowsFor(view)
        refreshViews()
    }

    /**
     * The sheet's Network tab was shown or hidden. With [autoStart], showing it starts capture and hiding may stop it.
     * The companion is checked on the first show only: Start, the app picker and the install buttons check it again.
     */
    fun onTabVisible(visible: Boolean) {
        tabVisible = visible
        if (visible) {
            if (companion == null) refreshCompanion()
            if (autoStart && !running()) start()
        } else {
            stopIfUnwatched()
        }
    }

    /** The mirror window is closing: capture stops (on the registry's scope, which outlives this one). */
    fun close() {
        if (closed) return
        closed = true
        registry.unregister(this)
        val asks = agentAsks.toList()
        agentAsks.clear()
        asks.forEach { it.answer.complete(AgentAnswer.Closed) }
        store.keys.forEach { MqttRowCache.forget(this, it) }
        store.values.forEach { BodyCache.forget(it.exchange) }
        registry.scope.launch { stopFor(StopReason.WindowClosed) }
        scope.cancel()
    }

    /** Stops capture for [reason], cancelling a start in progress; safe from any thread, touches no snapshot state. */
    internal suspend fun stopFor(reason: StopReason) {
        startJob?.cancel()
        stopReason = reason
        try {
            capture.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(System.Logger.Level.WARNING, "Stopping capture failed", e)
        }
        trackStop(reason)
    }

    private fun running() = starting || session is SessionState.Starting || session is SessionState.Watching

    private fun stopIfUnwatched() {
        if (autoStartIdle()) stopNow(StopReason.Autostart)
    }

    /** Auto-start's capture with nothing watching: the tab hidden, no window, no agent. */
    private fun autoStartIdle(): Boolean =
        autoStart && !tabVisible && windows.isEmpty() && running() && !agentsWatching()

    private fun hook(view: NetworkView) {
        view.onAppChange = { v ->
            if (!v.paused) v.appRows = rowsFor(v)
            watchedChanged()
        }
        view.onPauseChange = { v -> if (!v.paused) v.appRows = rowsFor(v) }
        view.onAppFilterChange = { v -> if (!v.paused && mode == CaptureMode.All) v.appRows = rowsFor(v) }
    }

    private fun watchedChanged() {
        val now = watched()
        if (now == watchedNow) return
        watchedNow = now
        capture.setPackages(now)
        // A newly picked app may have been installed since the last read; [startNow] reads them anyway.
        if (!running()) return
        scope.launch {
            fetchUids()
            refreshViews()
        }
    }

    private suspend fun fetchUids() {
        try {
            uids = withContext(io) { setup.packageUids() }
        } catch (e: IOException) {
            log.log(System.Logger.Level.WARNING, "Could not read package uids", e)
        }
    }

    /** Every package on [uid]; another user's uid matches by app id. */
    private fun packagesOf(uid: Int): List<String> =
        uids[uid] ?: uids.entries.firstOrNull { it.key % 100_000 == uid % 100_000 }?.value.orEmpty()

    private suspend fun checkCompanion(): CompanionStatus {
        val status = withContext(io) { installer.status() }
        companion = status
        return status
    }

    private suspend fun installNow() {
        handleInstall(withContext(io) { installer.install() })
    }

    private suspend fun handleInstall(result: InstallResult) {
        when (result) {
            // The bundled companion is on the phone now; the next start checks again.
            InstallResult.Ok -> companionMismatch = null
            InstallResult.SignatureMismatch -> confirm = NetConfirm.Reinstall
            is InstallResult.Failed -> notify("Couldn't install Scrcpy Vwr Companion: ${result.msg}")
        }
        checkCompanion()
    }

    private suspend fun busy(block: suspend () -> Unit) {
        companionBusy = true
        try {
            block()
        } finally {
            companionBusy = false
        }
    }

    private suspend fun startNow(checkVpn: Boolean, byUser: Boolean) {
        if (checkCompanion() != CompanionStatus.Current) return
        if (checkVpn) {
            val other = withContext(io) { setup.otherVpn() }
            if (other != null) {
                confirm = NetConfirm.OtherVpn(other)
                return
            }
        }
        val access = rootAccess(ask = true)
        rootUsed = access != RootAccess.None
        fetchUids()
        // Started from the setup screen, which has no app picker: watch a likely app rather than none. With the app
        // list not loaded yet, capture starts watching nothing and the panel's picker sets the app.
        // All apps needs no picked app.
        // An agent's start never picks an app for the user.
        if (byUser && mode == CaptureMode.Picked && !sheetAway && watched().isEmpty()) {
            suggestedApp()?.let { sheet.app = it }
        }
        val packages = watched().also { watchedNow = it }
        val name = withContext(io) { computerName() }
        // A stop during the checks cancelled this job: never start after it.
        currentCoroutineContext().ensureActive()
        val startMode = mode
        withContext(io) { capture.start(packages, name, access, startMode) }
        // A switch while the start ran may have found no run to tell: send the latest mode now that one exists.
        if (mode != startMode) capture.setMode(mode)
    }

    /** Detects root once, silently; with [ask], runs `su` once (the phone may prompt). */
    private suspend fun rootAccess(ask: Boolean): RootAccess {
        if (root == RootState.Unknown) {
            root = try {
                withContext(io) { probe.detect() }
            } catch (_: IOException) {
                RootState.None
            }
        }
        if (ask && root == RootState.Available && !rootAsked) {
            rootAsked = true
            root = RootState.Asking
            val (state, style) = try {
                withContext(io) { probe.ask() }
            } catch (_: IOException) {
                RootState.Denied to null
            }
            root = state
            su = style
        }
        return when (root) {
            RootState.AdbRoot -> RootAccess.AdbRoot
            RootState.Rooted -> su?.let { RootAccess.Su(it) } ?: RootAccess.None
            else -> RootAccess.None
        }
    }

    private fun onState(s: SessionState) {
        session = s
        if (s is SessionState.Off || s is SessionState.Failed || s == SessionState.StoppedOnPhone) userStarted = false
        when (s) {
            is SessionState.Watching -> if (runStartedAt.compareAndSet(-1, clock())) {
                telemetry.track(TelemetryEvent.NetworkCaptureStarted(rooted = rootUsed, appsWatched = s.packages.size))
            }
            SessionState.StoppedOnPhone -> trackStop(StopReason.Phone)
            is SessionState.Failed -> trackStop(StopReason.Error)
            is SessionState.Off -> trackStop(if (s.reason != null) StopReason.Disconnected else stopReason ?: StopReason.User)
            SessionState.Starting -> Unit
        }
        // The phone went away: its rendered bodies (up to six taps of 2 MB) go; showing one again renders it again.
        if (s is SessionState.Off && s.reason != null) store.values.forEach { BodyCache.forget(it.exchange) }
    }

    private fun trackStop(reason: StopReason) {
        val began = runStartedAt.getAndSet(-1)
        if (began < 0) return
        telemetry.track(TelemetryEvent.NetworkCaptureStopped((clock() - began) / 60_000, reason.name))
    }

    private suspend fun flushLoop() {
        while (true) {
            val batch = mutableListOf(incoming.receive())
            delay(flushMs)
            while (true) batch += incoming.tryReceive().getOrNull() ?: break
            applyBatch(batch)
        }
    }

    private fun applyBatch(batch: List<Exchange>) {
        var lost = 0
        val touched = LinkedHashSet<Long>()
        for (e in batch) {
            val stored = store[e.id]
            if (stored != null) {
                setExchange(stored, e)
                touched += e.id
                continue
            }
            if (e.id in dropped) continue
            val pkgs = ownersOf(e)
            if (pkgs.isEmpty()) {
                dropped += e.id
                if (dropped.size > capacity) dropped.remove(dropped.first())
                lost++
                continue
            }
            store[e.id] = Stored(pkgs, e, nextSeq++).also { setExchange(it, e) }
            touched += e.id
            if (store.size > capacity) forget(store.keys.first())
        }
        if (lost > 0) unattributed += lost
        dropBodiesOverBudget()
        refreshViews()
        announce(touched)
    }

    /**
     * Emits on [appended] each of [ids] still stored: once when it finishes, and while a [LIVE_KINDS] flow is open, on
     * its updates at most every [EMIT_THROTTLE_MS] (the last update in a window goes out when the window ends). Does
     * nothing while nobody listens.
     */
    private fun announce(ids: Collection<Long>) {
        if (_appended.subscriptionCount.value == 0) return
        for (id in ids) {
            val s = store[id] ?: continue
            if (s.finishSent) continue
            if (s.exchange.timing.totalMs != null) {
                s.finishSent = true
                s.emitPending = false
                _appended.tryEmit(s.copyOut())
            } else if (s.exchange.kind in LIVE_KINDS) {
                if (s.throttled) s.emitPending = true else emitThrottled(id, s)
            }
        }
    }

    /** Emits [s] now and holds its next update back for [EMIT_THROTTLE_MS]. */
    private fun emitThrottled(id: Long, s: Stored) {
        _appended.tryEmit(s.copyOut())
        s.throttled = true
        scope.launch {
            delay(EMIT_THROTTLE_MS)
            s.throttled = false
            if (s.emitPending && !s.finishSent && store[id] === s) {
                s.emitPending = false
                emitThrottled(id, s)
            }
        }
    }

    /**
     * The packages [e] is stored under; empty drops it. A flow without an owner (uid -1) goes under [UNKNOWN_APP] in
     * Picked apps (full-tunnel flows only, with their reason: one of the watched apps) and [UNKNOWN_ANY] in All apps
     * (any app). In Picked apps, one accepted while the phone could still tunnel every app ([Exchange.anyApp]: during a
     * switch from All apps) is dropped: it may be an unpicked app's. All apps: every package on the uid, `uid:<n>`
     * ([uidPackage]) when none is known. Picked apps: a shared uid's traffic belongs to whichever of its packages the
     * views or agents watch; a uid with no known package is dropped (never record the traffic of an app neither a
     * view nor an agent watches).
     */
    private fun ownersOf(e: Exchange): Set<String> {
        if (e.uid < 0) {
            return when {
                mode == CaptureMode.All -> setOf(UNKNOWN_ANY)
                e.anyApp -> emptySet()
                e.uidReason != null -> setOf(UNKNOWN_APP)
                else -> emptySet()
            }
        }
        val all = packagesOf(e.uid)
        return when (mode) {
            CaptureMode.All -> if (all.isEmpty()) setOf(uidPackage(e.uid)) else all.toCollection(LinkedHashSet())
            CaptureMode.Picked -> all.filterTo(LinkedHashSet()) { it in watchedNow }
        }
    }

    /** Stores [e] in [s], keeping its bodies out once they were dropped, and keeps [bodyTotal] up to date. */
    private fun setExchange(s: Stored, e: Exchange) {
        if (s.bodyDropped) {
            s.exchange = s.withoutBodies(e)
            return
        }
        s.exchange = e
        val held = (e.requestBody?.heldBytes ?: 0L) + (e.responseBody?.heldBytes ?: 0L) + e.wsTextBytes + e.mqttBytes +
            (e.dns?.heldBytes ?: 0L)
        bodyTotal += held - s.bodyBytes
        s.bodyBytes = held
    }

    private fun forget(id: Long) {
        val s = store.remove(id) ?: return
        storeChanged()
        bodyTotal -= s.bodyBytes
        if (s.bodyDropped) droppedBodies = droppedBodies - id
        MqttRowCache.forget(this, id)
        BodyCache.forget(s.exchange)
    }

    private fun dropBodiesOverBudget() {
        if (bodyTotal <= bodyBudget) return
        val stripped = mutableSetOf<Long>()
        for ((id, s) in store) {
            if (bodyTotal <= bodyBudget) break
            if (s.bodyBytes == 0L) continue
            bodyTotal -= s.bodyBytes
            s.bodyBytes = 0
            s.bodyDropped = true
            BodyCache.forget(s.exchange)
            s.exchange = s.withoutBodies(s.exchange)
            // The timeline's cached rows hold the packets with their payloads.
            MqttRowCache.forget(this, id)
            stripped += id
        }
        droppedBodies = droppedBodies + stripped
    }

    private fun allViews(): List<NetworkView> = listOf(sheet) + windows

    /** Shows the store in every view that isn't paused and recounts [seenCounts]: one pass over the store each. */
    private fun refreshViews() {
        storeChanged()
        allViews().forEach { v -> if (!v.paused) v.appRows = rowsFor(v) }
        val counts = HashMap<String, Int>()
        for (s in store.values) for (p in s.pkgs) counts[p] = (counts[p] ?: 0) + 1
        seenCounts = counts
    }

    /**
     * [view]'s rows, oldest first. Picked apps: its app's and [UNKNOWN_APP]'s (one of the watched apps). All apps:
     * those of its [NetworkView.appFilter]'s apps, every app's when it is empty.
     */
    private fun rowsFor(view: NetworkView): List<Exchange> = when (mode) {
        CaptureMode.Picked -> {
            val pkg = view.app?.packageName
            if (pkg == null) {
                emptyList()
            } else {
                store.values.mapNotNull { if (pkg in it.pkgs || UNKNOWN_APP in it.pkgs) it.exchange else null }
            }
        }
        CaptureMode.All -> {
            val f = view.appFilter
            if (f.isEmpty()) {
                store.values.map { it.exchange }
            } else {
                store.values.mapNotNull { s -> if (s.pkgs.any { it in f }) s.exchange else null }
            }
        }
    }

    companion object {
        /** Exchanges kept per device. */
        const val CAPACITY = 5_000

        /** Memory all stored request and response bodies, websocket message text and MQTT packets of one device may hold. */
        const val BODY_BUDGET = 256L * 1024 * 1024

        /** Exchanges [appended] keeps for a slow collector before dropping the oldest. */
        private const val APPENDED_BUFFER = 1_024

        /** Shortest gap between two [appended] emits of one open flow. */
        const val EMIT_THROTTLE_MS = 250L

        /** Kinds that may stay open for long: [appended] carries them while open, not only once finished. */
        val LIVE_KINDS: Set<Kind> = setOf(Kind.WebSocket, Kind.Mqtt, Kind.Tcp, Kind.Udp, Kind.Encrypted)

        /** The longest exchanges wait before the views show them. */
        const val FLUSH_MS = 100L

        const val CA_MAY_REMAIN = "The certificate may stay trusted until the phone restarts."

        /** Shown when All apps is asked for (or lost) on a phone that can't run the full tunnel. */
        const val NO_TUNNEL = "This phone can't run the full tunnel; watching picked apps only"

        /** How long after an agent's last call on a device the mirror window's agent banner stays. */
        const val AGENT_RECENT_MS = 30_000L

        private val log: System.Logger = System.getLogger("scrcpyviewer.NetworkController")

        private fun uidMap(packages: List<InstalledPackage>): Map<Int, List<String>> {
            val byUid = LinkedHashMap<Int, MutableList<String>>()
            for (p in packages) p.uids.forEach { byUid.getOrPut(it) { mutableListOf() } += p.name }
            return byUid
        }
    }
}

/** This computer's name as the companion shows it ("Studio", not "Studio.local"). */
internal fun localComputerName(): String = try {
    InetAddress.getLocalHost().hostName.removeSuffix(".local")
} catch (_: Exception) {
    "this computer"
}

/**
 * True for a strict Private DNS label ("strict:<host>", the phone set to a specific provider): its lookups are DNS over
 * TLS to that provider, which no tunnel can turn back into port 53. "automatic" falls back to plain DNS while
 * capturing, so it is not strict; "off" and an unknown mode (null) aren't either.
 */
internal fun privateDnsStrict(label: String?): Boolean = label?.startsWith("strict:") == true
