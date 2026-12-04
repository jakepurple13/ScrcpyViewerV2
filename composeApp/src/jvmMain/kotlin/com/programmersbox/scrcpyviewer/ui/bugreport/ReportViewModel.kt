package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.NotABugReport
import com.programmersbox.scrcpyviewer.bugreport.PerfettoUiServer
import com.programmersbox.scrcpyviewer.bugreport.ServeResult
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.searchCounts
import com.programmersbox.scrcpyviewer.bugreport.timelineMatches
import com.programmersbox.scrcpyviewer.bugreport.sections.AppDetail
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryData
import com.programmersbox.scrcpyviewer.bugreport.sections.KeptAwakeData
import com.programmersbox.scrcpyviewer.bugreport.sections.NetworkData
import com.programmersbox.scrcpyviewer.bugreport.sections.buildAppDetail
import com.programmersbox.scrcpyviewer.bugreport.sections.readAppOps
import com.programmersbox.scrcpyviewer.bugreport.sections.readAppPermissions
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.MemoryData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.buildTimeline
import com.programmersbox.scrcpyviewer.bugreport.sections.readDropbox
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.HeatData
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportHealth
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.UidNames
import com.programmersbox.scrcpyviewer.bugreport.sections.isBinaryEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.readApps
import com.programmersbox.scrcpyviewer.bugreport.sections.readBattery
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.readHeat
import com.programmersbox.scrcpyviewer.bugreport.sections.readRunning
import com.programmersbox.scrcpyviewer.bugreport.sections.readCpu
import com.programmersbox.scrcpyviewer.bugreport.sections.CpuData
import com.programmersbox.scrcpyviewer.bugreport.sections.RunningData
import com.programmersbox.scrcpyviewer.bugreport.runningMatches
import com.programmersbox.scrcpyviewer.bugreport.cpuMatches
import com.programmersbox.scrcpyviewer.bugreport.graphicsMatches
import com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData
import com.programmersbox.scrcpyviewer.bugreport.sections.readGraphics
import com.programmersbox.scrcpyviewer.bugreport.powerMatches
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.readPower
import com.programmersbox.scrcpyviewer.bugreport.radiosMatches
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.readRadios
import com.programmersbox.scrcpyviewer.bugreport.setupMatches
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.bugreport.sections.readSetup
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.sections.readTraces
import com.programmersbox.scrcpyviewer.bugreport.sections.readKeptAwake
import com.programmersbox.scrcpyviewer.bugreport.sections.readKernelLogs
import com.programmersbox.scrcpyviewer.bugreport.sections.FileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.readFileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.readMemory
import com.programmersbox.scrcpyviewer.bugreport.sections.readNetwork
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import com.programmersbox.scrcpyviewer.bugreport.sections.readReportEntries
import com.programmersbox.scrcpyviewer.bugreport.sections.readReportHealth
import com.programmersbox.scrcpyviewer.bugreport.sections.readStorage
import com.programmersbox.scrcpyviewer.bugreport.sections.readUidNames
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessionStarter
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGrouping
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimedOutNote
import com.programmersbox.scrcpyviewer.ui.common.openWebUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.LocalDate

/** A report window's file: opening, open, or not openable. */
sealed interface ReportState {
    data object Loading : ReportState

    data class Ready(val file: BugReportFile, val overview: Overview, val crashes: List<CrashEvent>) : ReportState

    data class Failed(val message: String) : ReportState
}

/** One section's data: parsing, parsed, or not in this report. */
sealed interface SectionState<out T> {
    data object Loading : SectionState<Nothing>

    data class Ready<T>(val data: T) : SectionState<T>

    data object Missing : SectionState<Nothing>
}

/**
 * One report window's state, for [zip]: opens the report under [cacheDir] (Overview and Crashes first, then
 * [health]), then parses each other section once, the first time it is asked for ([section]). Created and closed with
 * its window: [close] stops the work and closes the report's files. Runs on a child of [parentScope].
 * [perfettoServer] makes the one-shot server behind "Open in Perfetto UI"; [openBrowser] opens its URL, false when it
 * can't. With [traceTool], Trace opens traces in the app too ([inApp]); [startTraceSession] starts their processor.
 */
class ReportViewModel(
    val zip: Path,
    private val cacheDir: Path,
    parentScope: CoroutineScope,
    start: ReportSection = ReportSection.Overview,
    logcatQuery: String? = null,
    private val openFile: suspend (Path, Path) -> BugReportFile = BugReportFile::open,
    private val buildLog: suspend (BugReportFile) -> ReportLog = ReportLog::build,
    private val perfettoServer: () -> PerfettoUiServer = { PerfettoUiServer() },
    private val openBrowser: (String) -> Boolean = { openWebUrl(it) },
    traceTool: TraceTool? = null,
    startTraceSession: TraceSessionStarter? = null,
) : AutoCloseable {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))

    /** The built-in trace: one processor session per window, stopped by [close]. Null without a [TraceTool]. */
    val inApp: InAppTrace? = traceTool?.let { tool ->
        if (startTraceSession == null) InAppTrace(tool, scope, ::extract) else InAppTrace(tool, scope, ::extract, startTraceSession)
    }
    private val lock = Any()
    private var closed = false

    // Each opened handle is either kept here (and closed by close()) or, opened after close(), closed at once.
    private var file: BugReportFile? = null
    private var builtLog: ReportLog? = null
    private var logcatState: ReportLogcatState? = null
    private var log: Deferred<ReportLog>? = null
    private val sections = HashMap<ReportSection, MutableStateFlow<SectionState<*>>>()
    private var uidNames: UidNames? = null
    private var crashSummaryFlow: MutableStateFlow<CrashSummary?>? = null
    private val appDetails = HashMap<String, MutableStateFlow<SectionState<AppDetail>>>()
    private var mainTextState: RawTextState? = null

    private val _state = MutableStateFlow<ReportState>(ReportState.Loading)
    val state: StateFlow<ReportState> = _state.asStateFlow()

    /** The section on screen. */
    var selected by mutableStateOf(start)
        private set

    /** The crash type Crashes shows, or null for all of them. */
    var crashFilter: CrashType? by mutableStateOf(null)

    /** How Crashes groups its cards: by day (the default) or by app. Not saved between windows. */
    var crashGrouping by mutableStateOf(CrashGrouping.Time)

    /** The crash Crashes scrolls to, opens and flashes next; the screen sets it back to null once it has. */
    var crashFocus: CrashEvent? by mutableStateOf(null)

    /** The package Apps shows a page for, or null; kept while switching sections in this window, never saved. */
    var selectedApp: String? by mutableStateOf(null)

    /**
     * Whether Radios shows its private details (Wi-Fi network name and addresses, Bluetooth name, paired device
     * names). Off in every new window, kept while switching sections in this one, never saved.
     */
    var showPrivate by mutableStateOf(false)

    /** A query Logcat takes up when it next shows ("Show in Logcat"), then clears. */
    var pendingLogcatQuery by mutableStateOf(logcatQuery)

    private var searchText by mutableStateOf("")
    private val searchQuery = MutableStateFlow("")

    /** "Search whole report". Each change recounts [searchCounts] after a short pause, cancelling the last count. */
    var search: String
        get() = searchText
        set(value) {
            searchText = value
            searchQuery.value = value
            synchronized(lock) { logcatState }?.search = value
        }

    private val _searchCounts = MutableStateFlow<Map<ReportSection, Int>>(emptyMap())

    /**
     * Matches per section for [search], filled in as each section is counted (every section starts at 0); empty when
     * there is no search.
     */
    val searchCounts: StateFlow<Map<ReportSection, Int>> = _searchCounts.asStateFlow()

    private val _parsing = MutableStateFlow<Set<ReportSection>>(emptySet())

    /** Sections parsing for the first time (a spinner on their sidebar item). */
    val parsing: StateFlow<Set<ReportSection>> = _parsing.asStateFlow()

    private val _perfetto = MutableStateFlow<PerfettoOpen>(PerfettoOpen.Idle())

    /** Where "Open in Perfetto UI" is, for [perfettoTrace]. */
    val perfettoState: StateFlow<PerfettoOpen> = _perfetto.asStateFlow()

    private val _perfettoTrace = MutableStateFlow<TraceFile?>(null)

    /** The trace last asked to open in Perfetto UI, whose card shows [perfettoState]; null before the first. */
    val perfettoTrace: StateFlow<TraceFile?> = _perfettoTrace.asStateFlow()

    private var perfettoJob: Job? = null

    private val _health = MutableStateFlow<ReportHealth?>(null)

    /**
     * What dumpstate could not collect, read right after the report opens (for the toolbar chip and the sidebar
     * badge, before Report health is shown); null while opening, or when the report failed to open or its health
     * can't be read.
     */
    val health: StateFlow<ReportHealth?> = _health.asStateFlow()

    private val _badges = MutableStateFlow<Map<ReportSection, SectionBadge>>(emptyMap())

    /**
     * Each section's sidebar badge: Crashes' count once the report is open, Memory's kills and Heat's dot once those
     * sections have parsed. Memory and Heat start parsing as soon as the report opens, in the background.
     */
    val badges: StateFlow<Map<ReportSection, SectionBadge>> = _badges.asStateFlow()

    init {
        scope.launch {
            _state.value = try {
                // Not cancellable: a close() mid-open still gets the file, here, and closes it.
                val opened = withContext(NonCancellable) { keep(openFile(zip, cacheDir), { file = it }) }
                    ?: return@launch
                withContext(Dispatchers.IO) {
                    val overview = readOverview(opened, readProperties(opened))
                    val year = opened.header.takenAt?.year ?: LocalDate.now().year
                    ReportState.Ready(opened, overview, readCrashes(opened, year))
                }
            } catch (e: NotABugReport) {
                ReportState.Failed(e.message ?: "This file isn't a bug report Scrcpy Vwr can read.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReportState.Failed("Couldn't open ${zip.fileName}: ${e.message}")
            }
            val ready = _state.value as? ReportState.Ready ?: return@launch
            _health.value = try {
                withContext(Dispatchers.IO) { readReportHealth(ready.file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.log(System.Logger.Level.WARNING, "Couldn't read report health from ${zip.fileName}", e)
                null
            }
        }
        scope.launch { countMatches() }
        scope.launch { trackBadges() }
    }

    private suspend fun trackBadges() {
        val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready ?: return
        combine(section(ReportSection.Memory), section(ReportSection.Heat)) { memory, heat ->
            buildMap {
                if (ready.crashes.isNotEmpty()) put(ReportSection.Crashes, SectionBadge.Count(ready.crashes.size, alert = true))
                val kills = ((memory as? SectionState.Ready<*>)?.data as? MemoryData)?.kills?.size ?: 0
                if (kills > 0) put(ReportSection.Memory, SectionBadge.Count(kills, alert = false))
                val status = ((heat as? SectionState.Ready<*>)?.data as? HeatData)?.status
                if (status != null && status != "none") put(ReportSection.Heat, SectionBadge.Dot)
            }
        }.collect { _badges.value = it }
    }

    @OptIn(FlowPreview::class)
    private suspend fun countMatches() {
        searchQuery.debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MILLIS }.collectLatest { q ->
            if (q.isEmpty()) {
                _searchCounts.value = emptyMap()
                return@collectLatest
            }
            val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready ?: return@collectLatest
            // The log's own entries once Logcat or Memory has built it; else searchCounts scans the log text.
            val log = synchronized(lock) { builtLog }
            // Each section keeps its last count until its new one arrives, so badges don't blink; searchCounts
            // counts every section (a failing one as 0) but Timeline, What was running, CPU, Graphics, Power & Doze,
            // Radios and Device setup, counted beside it.
            coroutineScope {
                // The Timeline section itself, built once (with the log) the first time a search or the section
                // asks, so its badge always counts the rows it shows.
                launch {
                    val timeline = settled(ReportSection.Timeline) as? TimelineData
                    val n = timeline?.let { timelineMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Timeline to n) }
                }
                // What was running's own data, its windows decoded once.
                launch {
                    val running = settled(ReportSection.Running) as? RunningData
                    val n = running?.let { runningMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Running to n) }
                }
                // CPU's own processes, parsed once.
                launch {
                    val cpu = settled(ReportSection.Cpu) as? CpuData
                    val n = cpu?.let { cpuMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Cpu to n) }
                }
                // Graphics' own apps, parsed once.
                launch {
                    val graphics = settled(ReportSection.Graphics) as? GraphicsData
                    val n = graphics?.let { graphicsMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Graphics to n) }
                }
                // Power & Doze's own wake sources, parsed once.
                launch {
                    val power = settled(ReportSection.Power) as? PowerData
                    val n = power?.let { powerMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Power to n) }
                }
                // Radios' carrier, parsed once; private names and addresses are never counted.
                launch {
                    val radios = settled(ReportSection.Radios) as? RadiosData
                    val n = radios?.let { radiosMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Radios to n) }
                }
                // Device setup's own packages, types and keys, parsed once; account names are never read.
                launch {
                    val setup = settled(ReportSection.Setup) as? SetupData
                    val n = setup?.let { setupMatches(it, q) } ?: 0
                    _searchCounts.update { it + (ReportSection.Setup to n) }
                }
                searchCounts(ready.file, log, q, ready.crashes).collect { (s, n) -> _searchCounts.update { it + (s to n) } }
            }
        }
    }

    /**
     * Copies zip entry [name] out to the report's `extracted` folder in the cache, for Show in Finder, and returns its
     * path. Copied once, through a `.part` file ([BugReportFile.extractOnce]). The folder is deleted when the window
     * closes.
     */
    suspend fun extract(name: String): Path {
        val ready = _state.value as? ReportState.Ready ?: throw IllegalStateException("The report isn't open yet.")
        return BugReportFile.extractOnce(ready.file.zipPath, name, extractedDir(ready.file))
    }

    private fun extractedDir(file: BugReportFile): Path = file.mainPath.parent.resolve("extracted")

    /**
     * The last file Files opened as a tree, kept so going back and forth doesn't decode it again. Dropped when the
     * window shows another section.
     */
    @Volatile
    private var lastTree: Pair<String, FileTree>? = null

    /** Zip entry [name] read as a tree ([readFileTree]) on the IO dispatcher. */
    suspend fun fileTree(name: String): FileTree {
        lastTree?.let { (n, t) -> if (n == name) return t }
        val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready
            ?: return FileTree.Failed("The report couldn't be opened")
        return withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            readFileTree(ready.file, name) { job.ensureActive() }
        }.also { if (selected == ReportSection.Files) lastTree = name to it }
    }

    /**
     * Opens [trace] in Perfetto UI: copies it out ([extract]), serves it once on 127.0.0.1:9001 and sends the browser
     * to it ([perfettoState] follows along). One server at a time: a call while one is starting or waiting is ignored.
     * The window closing stops the server and frees the port. Returns false when the call was ignored.
     */
    fun openInPerfetto(trace: TraceFile): Boolean {
        synchronized(lock) {
            if (closed || perfettoJob?.isActive == true) return false
            _perfettoTrace.value = trace
            _perfetto.value = PerfettoOpen.Starting
            perfettoJob = scope.launch { _perfetto.value = servePerfetto(trace) }
            return true
        }
    }

    private suspend fun servePerfetto(trace: TraceFile): PerfettoOpen {
        val path = try {
            extract(trace.entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PerfettoOpen.Failed("Couldn't copy ${trace.name} out of the report: ${e.message}")
        }
        val result = try {
            perfettoServer().serveOnce(path) { url ->
                // The server keeps waiting either way: a URL opened by hand still gets the trace.
                _perfetto.value = if (openBrowser(url)) PerfettoOpen.Waiting(url) else PerfettoOpen.NoBrowser(url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServeResult.Failed(e.message ?: "Serving the trace failed")
        }
        return when (result) {
            ServeResult.Served -> PerfettoOpen.Opened
            ServeResult.TimedOut -> PerfettoOpen.Idle(TimedOutNote)
            ServeResult.PortBusy -> PerfettoOpen.PortBusy(path)
            is ServeResult.Failed -> PerfettoOpen.Failed(result.message)
        }
    }

    /**
     * "Open in Perfetto UI" on the built-in trace card: opens [trace] there and, unless the trace is already open
     * here, closes the card. A call ignored (a server is already busy) leaves the card as it is.
     */
    fun openInPerfettoFromCard(trace: TraceFile) {
        if (!openInPerfetto(trace)) return
        val app = inApp ?: return
        if (app.phase.value !is InAppPhase.Ready) app.dismiss()
    }

    /** Shows Crashes filtered to [type] (null for all). */
    fun goCrashes(type: CrashType?) {
        crashFilter = type
        go(ReportSection.Crashes)
    }

    /** Shows Crashes on [e]: scrolled to it, open, with a flash. A filter on another type clears so [e] shows. */
    fun goCrash(e: CrashEvent) {
        if (crashFilter != null && crashFilter != e.type) crashFilter = null
        crashFocus = e
        go(ReportSection.Crashes)
    }

    /** Shows [section]; with a [logcatQuery], Logcat opens filtered to it. */
    fun go(section: ReportSection, logcatQuery: String? = null) {
        if (logcatQuery != null) {
            val shown = synchronized(lock) { logcatState }
            if (shown != null) shown.query = logcatQuery else pendingLogcatQuery = logcatQuery
        }
        // The kept tree only saves a decode while Files is on screen; elsewhere it is just memory.
        if (section != ReportSection.Files) lastTree = null
        selected = section
    }

    /**
     * The Logcat section's filter state over [log], made the first time Logcat shows and kept with the window: it
     * starts on [pendingLogcatQuery] (then cleared), the window's [search], and `mine` on the newest crash's app.
     */
    fun logcat(log: ReportLog): ReportLogcatState = synchronized(lock) {
        logcatState ?: run {
            val crashes = (_state.value as? ReportState.Ready)?.crashes.orEmpty()
            val query = pendingLogcatQuery
            pendingLogcatQuery = null
            ReportLogcatState(log, scope, query, startingMine(crashes), searchText).also { logcatState = it }
        }
    }

    /** The Logcat state while Logcat is the section on screen (for the window's keys), else null. */
    fun shownLogcat(): ReportLogcatState? =
        if (selected == ReportSection.Logcat) synchronized(lock) { logcatState } else null

    /** [s]'s data, parsed in the background the first time it is asked for. */
    fun section(s: ReportSection): StateFlow<SectionState<*>> = synchronized(lock) {
        sections[s]?.let { return it }
        val flow = MutableStateFlow<SectionState<*>>(SectionState.Loading)
        sections[s] = flow
        _parsing.update { it + s }
        scope.launch {
            try {
                val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready
                flow.value = if (ready == null) SectionState.Missing else withContext(Dispatchers.IO) { parse(s, ready) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A format this parser doesn't know reads as "Not in this report", never an error.
                flow.value = SectionState.Missing
            } finally {
                _parsing.update { it - s }
            }
        }
        flow
    }

    private suspend fun parse(s: ReportSection, r: ReportState.Ready): SectionState<*> {
        val f = r.file
        val data: Any? = when (s) {
            ReportSection.Overview -> r.overview
            ReportSection.Health -> _health.value ?: readReportHealth(f)
            ReportSection.Crashes -> r.crashes
            ReportSection.Timeline -> timeline(r)
            ReportSection.Logcat -> log()
            ReportSection.Battery -> readBattery(f, uidNames(f))
            ReportSection.Memory -> readMemory(f, log())
            ReportSection.Services -> readReportEntries(f)
            ReportSection.Properties -> readProperties(f).takeIf { it.isNotEmpty() }
            ReportSection.Files -> f.items
            ReportSection.Apps -> readApps(f)
            ReportSection.KeptAwake -> readKeptAwake(f, uidNames(f))
            ReportSection.Network -> readNetwork(f, uidNames(f))
            ReportSection.Storage -> readStorage(f)
            ReportSection.Heat -> readHeat(f)
            ReportSection.Running -> readRunning(f)
            ReportSection.Cpu -> readCpu(f, readProperties(f))
            ReportSection.Graphics -> readGraphics(f)
            ReportSection.Power -> readPower(f)
            ReportSection.Radios -> readRadios(f, f.header)
            ReportSection.Setup -> readSetup(f)
            ReportSection.Trace -> readTraces(f)
            // This boot's and the previous boot's lines, each read once as a stream (never the whole section as one
            // string).
            ReportSection.KernelLog -> readKernelLogs(f)
        }
        return if (data == null) SectionState.Missing else SectionState.Ready(data)
    }

    /**
     * The Timeline: the log, [r]'s crashes, and Memory's kills and Battery's level history, taken from those sections
     * once they settle (asking for them if not yet asked; one missing gives no events), never parsed again. A report
     * whose log can't be built still gets the rest.
     */
    private suspend fun timeline(r: ReportState.Ready): TimelineData {
        val f = r.file
        val kills = (settled(ReportSection.Memory) as? MemoryData)?.kills.orEmpty()
        val battery = (settled(ReportSection.Battery) as? BatteryData)?.history.orEmpty()
        val log = try {
            log()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val zone = reportZone()
        val taken = f.header.takenAt?.atZone(zone)?.toInstant()?.toEpochMilli()
        return buildTimeline(log, r.crashes, kills, battery, readDropbox(f, zone), taken, zone)
    }

    /**
     * Crashes' summary cards (why processes ended, the system health log), read in the background the first time
     * Crashes asks, never while the report opens. Null until read; a report whose parts can't be read gets an empty
     * summary.
     */
    fun crashSummary(): StateFlow<CrashSummary?> = synchronized(lock) {
        crashSummaryFlow?.let { return it }
        val flow = MutableStateFlow<CrashSummary?>(null)
        crashSummaryFlow = flow
        scope.launch {
            val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready
            flow.value = try {
                if (ready == null) CrashSummary(null, emptyList()) else withContext(Dispatchers.IO) { readCrashSummary(ready.file, reportZone()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.log(System.Logger.Level.WARNING, "Couldn't read the crash summary from ${zip.fileName}", e)
                CrashSummary(null, emptyList())
            }
        }
        flow
    }

    /**
     * [pkg]'s app page, built in the background the first time it is asked for and kept with the window: the data
     * Graphics, Memory, Battery, Kept awake, Network, Crashes and the exit info already parsed (asked for if not yet,
     * never parsed twice), plus its permissions and app ops, read for this package only. Missing when the report
     * failed to open; a part that can't be read is left empty.
     */
    fun appDetail(pkg: String): StateFlow<SectionState<AppDetail>> = synchronized(lock) {
        appDetails[pkg]?.let { return it }
        val flow = MutableStateFlow<SectionState<AppDetail>>(SectionState.Loading)
        appDetails[pkg] = flow
        scope.launch {
            val ready = _state.first { it !is ReportState.Loading } as? ReportState.Ready
            flow.value = try {
                if (ready == null) SectionState.Missing else SectionState.Ready(buildDetail(ready, pkg))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.log(System.Logger.Level.WARNING, "Couldn't gather $pkg's page from ${zip.fileName}", e)
                SectionState.Missing
            }
        }
        flow
    }

    private suspend fun buildDetail(r: ReportState.Ready, pkg: String): AppDetail = coroutineScope {
        // The five sections are asked for at once, so their parses run side by side.
        val graphics = async { settled(ReportSection.Graphics) }
        val memory = async { settled(ReportSection.Memory) }
        val battery = async { settled(ReportSection.Battery) }
        val keptAwake = async { settled(ReportSection.KeptAwake) }
        val network = async { settled(ReportSection.Network) }
        @Suppress("UNCHECKED_CAST")
        val app = (settled(ReportSection.Apps) as? List<AppInfo>)?.firstOrNull { it.pkg == pkg }
            ?: AppInfo(pkg, null, null, null, null, null, null)
        val exits = crashSummary().first { it != null }?.exits?.exits.orEmpty()
        val (permissions, ops) = withContext(Dispatchers.IO) {
            val f = r.file
            val p = try { readAppPermissions(f, pkg) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            val o = try { readAppOps(f, pkg) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            p to o
        }
        buildAppDetail(
            app, r.crashes, exits,
            graphics = graphics.await() as? GraphicsData,
            memory = memory.await() as? MemoryData,
            battery = battery.await() as? BatteryData,
            keptAwake = keptAwake.await() as? KeptAwakeData,
            network = network.await() as? NetworkData,
            permissions = permissions,
            appOps = ops,
        )
    }

    /** [s]'s data once it has parsed, or null when it is not in this report. */
    private suspend fun settled(s: ReportSection): Any? =
        (section(s).first { it !is SectionState.Loading } as? SectionState.Ready<*>)?.data

    /**
     * A reader over the report's main text (All services shows its sections in it), made the first time it is asked for
     * and kept with the window: its line index is built once, and [close] closes it. Throws before the report is open.
     */
    fun mainText(): RawTextState {
        val ready = _state.value as? ReportState.Ready ?: throw IllegalStateException("The report isn't open yet.")
        val f = ready.file
        return synchronized(lock) {
            mainTextState ?: RawTextState(f.mainName.substringAfterLast('/'), scope) { RawSource(f.mainPath, f.sections) }
                // Asked for after close(): handed back already closed.
                .also { if (closed) it.close() else mainTextState = it }
        }
    }

    /**
     * A new reader over zip entry [entry], copied out with [extract] as it loads. The caller closes it; the window
     * closing stops it too.
     */
    fun fileText(entry: String): RawTextState =
        RawTextState(entry.substringAfterLast('/'), scope) { RawSource(extract(entry), emptyList()) }

    /**
     * What All services shows for [entry]: [mainText] for a section or service (the caller moves it to the entry and
     * must not close it), a new [fileText] for a text file (the caller closes it), or null for a binary file
     * ([isBinaryEntry] on its first 8 KB). Throws [NoSuchFileException] for a file the zip lacks. Reads the zip: call
     * it off the UI thread.
     */
    fun textFor(entry: ReportEntry): RawTextState? {
        if (entry.section != null) return mainText()
        val name = entry.zipEntry ?: return null
        val ready = _state.value as? ReportState.Ready ?: throw IllegalStateException("The report isn't open yet.")
        val head = ready.file.entryHead(name) ?: throw NoSuchFileException(name)
        return if (isBinaryEntry(name, head)) null else fileText(name)
    }

    /** App names for the report's uids, read once for Battery, Kept awake and Network (a second reader may race it). */
    private fun uidNames(f: BugReportFile): UidNames =
        synchronized(lock) { uidNames } ?: readUidNames(f).also { synchronized(lock) { uidNames = it } }

    /** The report's log index, built once for Logcat and Memory. */
    private suspend fun log(): ReportLog {
        val ready = _state.value as ReportState.Ready
        val deferred = synchronized(lock) {
            log ?: scope.async(Dispatchers.IO) {
                // Not cancellable: a close() mid-build still gets the log, here, and closes it.
                withContext(NonCancellable) { keep(buildLog(ready.file), { builtLog = it }) }
                    ?: throw CancellationException("Report closed")
            }.also { log = it }
        }
        return deferred.await()
    }

    /** Stores [opened] with [store] and returns it, or closes it and returns null when [close] has already run. */
    private fun <T : AutoCloseable> keep(opened: T, store: (T) -> Unit): T? {
        val kept = synchronized(lock) { if (closed) false else true.also { store(opened) } }
        if (!kept) opened.close()
        return opened.takeIf { kept }
    }

    /**
     * Stops parsing, any Perfetto UI server and the built-in trace's processor, and closes the report, its log and its main text reader; one still
     * opening closes as soon as it is open.
     */
    override fun close() {
        val (f, l, lc) = synchronized(lock) {
            closed = true
            Triple(file, builtLog, logcatState)
        }
        val text = synchronized(lock) { mainTextState }
        // A waiting Perfetto UI server closes its socket as it is cancelled.
        synchronized(lock) { perfettoJob }?.cancel()
        // Cancels a starting trace processor; a running one is stopped off this thread.
        inApp?.close()
        scope.cancel()
        text?.close()
        // The filter stops and is waited for before its log closes under it.
        lc?.close()
        l?.close()
        f?.close()
        // Files copied out for Show in Finder are temporary: they go with the window.
        f?.let { runCatching { extractedDir(it).toFile().deleteRecursively() } }
    }
}

/** How long typing pauses before the whole report is searched. */
private const val SEARCH_DEBOUNCE_MILLIS = 150L

private val logger = System.getLogger("scrcpyviewer.ReportViewModel")
