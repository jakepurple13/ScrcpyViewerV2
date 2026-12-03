package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** The sidebar's section groups, in order. */
enum class ReportGroup(val label: String) {
    Report("Report"),
    Problems("Problems"),
    Device("Device"),
    Everything("Everything"),
}

/** A report window's sidebar sections, in order; entries stay sorted by [group]. */
enum class ReportSection(val label: String, val group: ReportGroup) {
    Overview("Overview", ReportGroup.Report),
    Health("Report health", ReportGroup.Report),
    Timeline("Timeline", ReportGroup.Report),
    Crashes("Crashes & ANRs", ReportGroup.Problems),
    Logcat("Logcat", ReportGroup.Problems),
    KernelLog("Kernel log", ReportGroup.Problems),
    Running("What was running", ReportGroup.Device),
    Cpu("CPU", ReportGroup.Device),
    Memory("Memory", ReportGroup.Device),
    Graphics("Graphics", ReportGroup.Device),
    Battery("Battery", ReportGroup.Device),
    Power("Power & Doze", ReportGroup.Device),
    KeptAwake("Kept awake", ReportGroup.Device),
    Heat("Heat", ReportGroup.Device),
    Network("Network", ReportGroup.Device),
    Radios("Radios", ReportGroup.Device),
    Storage("Storage", ReportGroup.Device),
    Setup("Device setup", ReportGroup.Device),
    Apps("Apps", ReportGroup.Device),
    Trace("Trace", ReportGroup.Everything),
    Services("All services", ReportGroup.Everything),
    Properties("Properties", ReportGroup.Everything),
    Files("Files", ReportGroup.Everything),
}

/** Where a report came from: taken from a connected phone, or a file the user opened. */
enum class ReportSource { FromDevice, Imported }

/**
 * One open report window: [zip] shown from [source], opening on [start] (and Logcat's [logcatQuery], if any).
 * [cascade] counts up with each window opened, so a new window never lands on an open one's offset.
 */
data class OpenReport(
    val zip: Path,
    val source: ReportSource,
    val start: ReportSection,
    val logcatQuery: String?,
    val cascade: Int = 0,
)

/** Where a raw text window opens in its file. */
sealed interface RawTarget {
    /** The first line. */
    data object Top : RawTarget

    /** The line holding byte [offset] of the file (a crash's first trace line), highlighted briefly. */
    data class Byte(val offset: Long) : RawTarget

    /** Line [n], counted from 1 as the window shows it, highlighted briefly. */
    data class Line(val n: Int) : RawTarget
}

/**
 * What an opened report tells its raw text windows: the [deviceName] for their titles, and its main text file
 * ([mainName] in the zip, extracted at [mainPath]) with its [sections] for the jump list.
 */
data class LoadedReport(val deviceName: String, val mainName: String, val mainPath: Path, val sections: List<Section>)

/** A raw text window: zip [entry] of [zip], at [target]. */
data class RawRequest(val zip: Path, val entry: String, val target: RawTarget)

/** Where opened reports cache their extracted main text. */
@JvmInline
value class BugReportCacheDir(val path: Path)

/** Recent keeps this many report files. */
const val RECENT_BUG_REPORTS = 10

/**
 * The open report windows (hosted in `Main.kt`, one per zip), their raw text windows and Recent. A report opens only
 * when the zip looks like a bug report; otherwise [errors] says why. Opening one already open asks its window to come
 * forward ([focusRequests]). Reports taken from a phone ([BugReportJobs.finished] `Done`) open as
 * [ReportSource.FromDevice]: it subscribes as it is created, so the app creates it at start. Each report that opens
 * a window sends `bugreport_opened` with its [ReportSource]; a refused file or a window brought forward sends nothing.
 */
class BugReportWindows internal constructor(
    private val settings: AppSettings,
    finished: Flow<BugReportJob>,
    private val scope: CoroutineScope,
    private val validate: suspend (Path) -> Unit = ::checkBugReport,
    private val cacheDir: Path? = null,
    private val telemetry: Telemetry = Telemetry.Noop,
) {
    constructor(
        settings: AppSettings,
        jobs: BugReportJobs,
        scope: AppScope,
        cacheDir: BugReportCacheDir,
        telemetry: Telemetry,
    ) : this(settings, jobs.finished, scope, cacheDir = cacheDir.path, telemetry = telemetry)

    // Opens run one at a time, in the order asked: two opens of one file never both add a window.
    private val requests = Channel<OpenRequest>(Channel.UNLIMITED)

    // The next window's cascade step; touched only by the open queue's consumer.
    private var nextCascade = 0

    private val _open = MutableStateFlow<List<OpenReport>>(emptyList())
    val open: StateFlow<List<OpenReport>> = _open.asStateFlow()

    private val _focusRequests = MutableSharedFlow<Path>(extraBufferCapacity = 16)

    /** A report asked to open again: its window comes forward and flashes. */
    val focusRequests: SharedFlow<Path> = _focusRequests.asSharedFlow()

    private val _recent = MutableStateFlow(loadRecent())

    /** The last [RECENT_BUG_REPORTS] opened report files, newest first. */
    val recent: StateFlow<List<Path>> = _recent.asStateFlow()

    private val _raw = MutableStateFlow<List<RawRequest>>(emptyList())
    val raw: StateFlow<List<RawRequest>> = _raw.asStateFlow()

    private val _rawFocusRequests = MutableSharedFlow<RawRequest>(extraBufferCapacity = 16)

    /** A raw window asked to open again, at [RawRequest.target]: it comes forward and moves there. */
    val rawFocusRequests: SharedFlow<RawRequest> = _rawFocusRequests.asSharedFlow()

    private val _loaded = MutableStateFlow<Map<Path, LoadedReport>>(emptyMap())

    /** Each open report that has finished opening, by zip ([reportLoaded]); a report leaves it when it closes. */
    val loaded: StateFlow<Map<Path, LoadedReport>> = _loaded.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Why a report didn't open, for a toast. */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    init {
        pruneCache()
        scope.launch { for (request in requests) handle(request) }
        // Undispatched: subscribed before this returns, so a job that finishes right after is not missed.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            finished.collect { job ->
                val done = job.state as? JobState.Done ?: return@collect
                // An agent reads its report through bugreport_summary; the user's screen stays as it is.
                if (job.origin == ReportOrigin.Agent) return@collect
                open(done.zip, ReportSource.FromDevice)
            }
        }
    }

    /**
     * Opens [zip] in its own window, or brings its window forward when it is already open. Why it didn't open goes to
     * [onError] (on any thread) when given, so the window that asked says it; else to [errors] (the main window).
     */
    fun open(
        zip: Path,
        source: ReportSource = ReportSource.Imported,
        start: ReportSection = ReportSection.Overview,
        logcatQuery: String? = null,
        onError: ((String) -> Unit)? = null,
    ) {
        requests.trySend(OpenRequest(OpenReport(zip.toAbsolutePath().normalize(), source, start, logcatQuery), onError))
    }

    /** An open waiting its turn, and where its error goes (null: [errors]). */
    private class OpenRequest(val report: OpenReport, val onError: ((String) -> Unit)?)

    private suspend fun handle(asked: OpenRequest) {
        val request = asked.report
        val key = request.zip
        if (_open.value.any { it.zip == key }) {
            _focusRequests.emit(key)
            return
        }
        val problem = try {
            validate(key)
            null
        } catch (e: NotABugReport) {
            e.message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Anything else too: one bad file must not stop later opens.
            if (Files.notExists(key)) "${key.fileName} is no longer there." else "Couldn't open ${key.fileName}: ${e.message}"
        }
        if (problem != null) {
            if (Files.notExists(key)) forget(key)
            val onError = asked.onError
            if (onError != null) onError(problem) else _errors.emit(problem)
            return
        }
        // Recent first: whoever sees the window open sees it in Recent too.
        remember(key)
        telemetry.track(TelemetryEvent.BugReportOpened(request.source.name))
        _open.update { it + request.copy(cascade = nextCascade++) }
    }

    /** Its window closed: the report and its raw windows leave the lists, and the cache is pruned ([pruneCache]). */
    fun close(zip: Path) {
        val key = zip.toAbsolutePath().normalize()
        _open.update { list -> list.filterNot { it.zip == key } }
        _raw.update { list -> list.filterNot { it.zip == key } }
        // Not `it - key`: a Path is an Iterable of its parts, so that would remove the parts.
        _loaded.update { map -> map.filterKeys { it != key } }
        pruneCache()
    }

    /**
     * Cached report text is big (one extracted main file per report, up to ~180 MB): keeps the folders of open windows
     * and of the [CACHED_CLOSED_REPORTS] newest other Recent reports ([reportCacheKeep]), and deletes the rest. Runs
     * at start and each time a window closes.
     */
    private fun pruneCache() {
        val dir = cacheDir ?: return
        scope.launch(Dispatchers.IO) { pruneReportCache(dir) { reportCacheKeep(_recent.value, _open.value.map { it.zip }) } }
    }

    /** [zip]'s window has opened its report: its raw text windows read [report]. Ignored once the window has closed. */
    fun reportLoaded(zip: Path, report: LoadedReport) {
        val key = zip.toAbsolutePath().normalize()
        _loaded.update { if (_open.value.any { o -> o.zip == key }) it + (key to report) else it }
    }

    /** Opens zip [entry] of [zip] in a raw text window at [at]; one already open moves there and comes forward. */
    fun openRaw(zip: Path, entry: String, at: RawTarget) {
        val request = RawRequest(zip.toAbsolutePath().normalize(), entry, at)
        var existed = false
        _raw.update { list ->
            existed = list.any { it.zip == request.zip && it.entry == entry }
            if (existed) list.map { if (it.zip == request.zip && it.entry == entry) request else it } else list + request
        }
        if (existed) _rawFocusRequests.tryEmit(request)
    }

    fun closeRaw(zip: Path, entry: String) {
        val key = zip.toAbsolutePath().normalize()
        _raw.update { list -> list.filterNot { it.zip == key && it.entry == entry } }
    }

    private fun loadRecent(): List<Path> {
        val saved = settings.settings.value.recentBugReports
        val kept = saved.mapNotNull { runCatching { Path.of(it) }.getOrNull() }.filter(Files::exists)
        if (kept.size != saved.size) settings.update { it.copy(recentBugReports = kept.map(Path::toString)) }
        return kept
    }

    private fun remember(zip: Path) = saveRecent((listOf(zip) + _recent.value.filterNot { it == zip }).take(RECENT_BUG_REPORTS))

    private fun forget(zip: Path) = saveRecent(_recent.value.filterNot { it == zip })

    private fun saveRecent(list: List<Path>) {
        _recent.value = list
        settings.update { it.copy(recentBugReports = list.map(Path::toString)) }
    }
}

/**
 * Throws [NotABugReport] unless [zip] is a zip with `main_entry.txt` naming an entry it holds: the cheap part of
 * [BugReportFile.open], so a wrong file is refused before a window opens. IO errors pass through.
 */
suspend fun checkBugReport(zip: Path) = withContext(Dispatchers.IO) {
    try {
        ZipFile(zip.toFile()).use { zf ->
            val mainEntry = zf.getEntry("main_entry.txt") ?: throw NotABugReport()
            val mainName = zf.getInputStream(mainEntry).readBytes().toString(Charsets.UTF_8).trim()
            if (mainName.isEmpty() || zf.getEntry(mainName) == null) throw NotABugReport()
        }
    } catch (e: ZipException) {
        throw NotABugReport()
    }
}

/**
 * Deletes every folder in [cacheDir] that isn't the cache of one of [keep] ([reportCacheKeep]), with what it
 * holds. [keep] is read after listing, so a report opened meanwhile (in Recent before its file opens) keeps its
 * folder. Failures are skipped: a locked folder is tried again next launch.
 */
internal fun pruneReportCache(cacheDir: Path, keep: () -> Collection<Path>) {
    if (!Files.isDirectory(cacheDir)) return
    val entries = Files.list(cacheDir).use { it.toList() }
    val kept = keep().mapNotNull { runCatching { BugReportFile.cacheKey(it) }.getOrNull() }.toSet()
    entries.filter { it.fileName.toString() !in kept }.forEach { runCatching { it.toFile().deleteRecursively() } }
}

/** Closed reports whose extracted text stays cached, the newest in Recent; each can be up to ~180 MB. */
const val CACHED_CLOSED_REPORTS = 2

/** The reports whose cache folders stay: every [open] window's, then the [CACHED_CLOSED_REPORTS] newest other [recent]. */
internal fun reportCacheKeep(recent: List<Path>, open: List<Path>): List<Path> =
    open + recent.filterNot { it in open }.take(CACHED_CLOSED_REPORTS)
