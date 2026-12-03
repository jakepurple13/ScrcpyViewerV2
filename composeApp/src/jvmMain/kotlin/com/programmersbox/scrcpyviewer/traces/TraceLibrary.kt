package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.ZipItem
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.sections.traceExtensions
import com.programmersbox.scrcpyviewer.bugreport.sections.traceFilesIn
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.formatBytes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** Where recorded traces are saved: `~/Downloads/Scrcpy Vwr/Traces`. */
@JvmInline
value class TracesDir(val path: Path)

/** Where a trace in the list comes from. */
enum class TraceGroup { Recorded, Opened, InReports }

/** One row of the Traces list. [detail] is a second line (size, folder, or report and size). */
data class TraceEntry(
    val key: TraceKey,
    val group: TraceGroup,
    val name: String,
    val detail: String,
    val modified: Instant,
    val bytes: Long,
    val reportName: String? = null,
)

/** `file:<path>` or `report:<zip>!<entry>`: how settings name a trace. */
fun TraceKey.settingsKey(): String = when (this) {
    is TraceKey.File -> "file:$path"
    is TraceKey.InReport -> "report:$zip!$entry"
}

private fun Path.norm(): Path = toAbsolutePath().normalize()

private fun Path.isTraceFile(): Boolean = traceExtensions.any { name.endsWith(it) }

/**
 * The Traces list's data: traces recorded into [dir], trace files the user opened from elsewhere, and traces inside
 * bug reports (the [recentReports] and the zips in [reportsDir]). Nothing watches the disk: [refresh] reads it.
 * Disk work runs on [io]; report zips are scanned after the rest is shown, and a zip whose path and modified time
 * are unchanged is not read again.
 */
class TraceLibrary internal constructor(
    dir: TracesDir,
    private val reportsDir: BugReportSaveDir,
    cacheDir: BugReportCacheDir,
    private val recentReports: StateFlow<List<Path>>,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val trash: TraceTrash,
    private val io: CoroutineDispatcher,
    /** Test hook: runs in the local scan after the opened list is read and before it is pruned and published. */
    private val afterLocalRead: () -> Unit = {},
    private val scanZip: (Path) -> List<TraceFile>,
) {
    constructor(
        dir: TracesDir,
        reportsDir: BugReportSaveDir,
        cacheDir: BugReportCacheDir,
        recentReports: StateFlow<List<Path>>,
        settings: AppSettings,
        scope: CoroutineScope,
        trash: TraceTrash = TraceTrash.System,
    ) : this(dir, reportsDir, cacheDir, recentReports, settings, scope, trash, Dispatchers.IO, scanZip = ::scanReportZip)

    private val dir = dir.path.norm()

    // A sibling of the report cache, not inside it: that cache deletes every folder that isn't a report's.
    private val extractDir = cacheDir.path.resolveSibling("report-traces-cache")

    private val lock = Any()
    private var local: List<TraceEntry> = emptyList()
    private var reports: List<TraceEntry> = emptyList()
    private var hidden: Set<TraceKey> = emptySet()
    private val zipCache = HashMap<Path, Pair<Long, List<TraceFile>>>()

    /** One lock per extracted trace (cache folder and entry), so one copy runs per target. */
    private val extracting = HashMap<String, Mutex>()
    private var scan: Job? = null

    private val _entries = MutableStateFlow<List<TraceEntry>>(emptyList())

    /** Recorded, then Opened, then InReports; newest first in each. */
    val entries: StateFlow<List<TraceEntry>> = _entries.asStateFlow()

    private val _scanningReports = MutableStateFlow(false)

    /** True while report zips are being read for traces. */
    val scanningReports: StateFlow<Boolean> = _scanningReports.asStateFlow()

    /** Reads the disk again: the traces folder and opened files first, then the reports in the background. */
    fun refresh() {
        synchronized(lock) {
            scan?.cancel()
            _scanningReports.value = true
            scan = scope.launch(io) {
                // Disk work stays outside [lock]: callers of the mutators below never wait on it.
                val me = coroutineContext[Job]
                val found0 = scanLocal()
                ensureActive()
                // Only the newest scan publishes: an older one may have read state a mutator has since changed.
                synchronized(lock) { if (scan === me) { local = found0; publish() } }
                val found = scanReports()
                ensureActive()
                synchronized(lock) {
                    if (scan === me) {
                        reports = found
                        publish()
                    }
                }
            }.also { job ->
                job.invokeOnCompletion {
                    // A cancelled scan is replaced by the next one, which keeps the flag up.
                    synchronized(lock) { if (scan === job) _scanningReports.value = false }
                }
            }
        }
    }

    /** Remembers [files] as opened traces; returns those refused for not having a trace extension. */
    fun addOpened(files: List<Path>): List<Path> {
        val (good, refused) = files.partition { it.isTraceFile() }
        if (good.isNotEmpty()) {
            val added = good.map { it.norm().toString() }
            settings.update { s -> s.copy(openedTraces = added + s.openedTraces.filterNot { it in added }) }
            refresh()
        }
        return refused
    }

    /** Sets the display name only, never the file. Blank resets it. A trace inside a report keeps its name. */
    fun rename(key: TraceKey, name: String) {
        if (key !is TraceKey.File) return
        val k = key.settingsKey()
        settings.update { s ->
            s.copy(traceNames = if (name.isBlank()) s.traceNames - k else s.traceNames + (k to name.trim()))
        }
        synchronized(lock) { publish() }
    }

    /** Opened: forgotten. Recorded: hidden now, its file goes to the trash on [commitRemove]. */
    fun remove(key: TraceKey) {
        if (key !is TraceKey.File) return
        if (key.path.parent == dir) {
            synchronized(lock) {
                hidden = hidden + key
                publish()
            }
        } else {
            settings.update { s ->
                s.copy(
                    openedTraces = s.openedTraces.filterNot { it == key.path.toString() },
                    traceNames = s.traceNames - key.settingsKey(),
                )
            }
            synchronized(lock) {
                local = local.filterNot { it.key == key }
                publish()
            }
            refresh()
        }
    }

    /**
     * The undo window ended: the hidden Recorded file goes to the trash. When moving it fails the file is kept, its
     * row comes back (with its name), and [onFailed] runs (on [io]).
     */
    fun commitRemove(key: TraceKey, onFailed: () -> Unit = {}) {
        if (key !is TraceKey.File) return
        if (synchronized(lock) { key !in hidden }) return
        scope.launch(io) {
            val gone = runCatching { trash.trash(key.path) }.getOrDefault(false)
            if (gone) settings.update { s -> s.copy(traceNames = s.traceNames - key.settingsKey()) }
            synchronized(lock) {
                hidden = hidden - key
                // Kept: shown again now. Gone: the refresh drops it (publishing first would flash it back).
                if (!gone) publish()
            }
            refresh()
            if (!gone) onFailed()
        }
    }

    fun undoRemove(key: TraceKey) {
        synchronized(lock) {
            hidden = hidden - key
            publish()
        }
    }

    /**
     * The trace as a file on disk. A trace inside a report is copied out of the zip into a cache folder once; two
     * callers asking for one trace at once share that copy (they would write the same `.part` file). Runs on [io].
     */
    suspend fun resolve(key: TraceKey): Path = withContext(io) {
        when (key) {
            is TraceKey.File -> if (key.path.exists()) key.path else throw NoSuchFileException(key.path.toString())
            is TraceKey.InReport -> {
                val zip = key.zip.norm()
                val folder = extractDir.resolve(BugReportFile.cacheKey(zip))
                val mutex = synchronized(lock) { extracting.getOrPut("$folder!${key.entry}") { Mutex() } }
                mutex.withLock { BugReportFile.extractOnce(zip, key.entry, folder) }
            }
        }
    }

    private fun scanLocal(): List<TraceEntry> {
        val recorded = runCatching {
            if (!Files.isDirectory(dir)) emptyList()
            else Files.list(dir).use { s -> s.filter { it.isRegularFile() && it.isTraceFile() }.map { it.norm() }.toList() }
        }.getOrDefault(emptyList())
        val saved = settings.settings.value.openedTraces
        afterLocalRead()
        val present = saved.mapNotNull { runCatching { Path.of(it).norm() }.getOrNull() }.filter { it.isRegularFile() }
        // Forget only the paths found missing, from the settings as they are now: an add since the read stays.
        val missing = saved.filter { s -> runCatching { !Path.of(s).norm().isRegularFile() }.getOrDefault(true) }.toSet()
        if (missing.isNotEmpty()) settings.update { s -> s.copy(openedTraces = s.openedTraces.filterNot { it in missing }) }
        return recorded.map { fileEntry(it, TraceGroup.Recorded) } +
            present.distinct().filter { it.parent != dir }.map { fileEntry(it, TraceGroup.Opened) }
    }

    private fun fileEntry(path: Path, group: TraceGroup): TraceEntry {
        val bytes = runCatching { Files.size(path) }.getOrDefault(0L)
        val modified = runCatching { path.getLastModifiedTime().toInstant() }.getOrDefault(Instant.EPOCH)
        return if (group == TraceGroup.Recorded) {
            TraceEntry(TraceKey.File(path), group, path.name.substringBeforeLast('.'), formatBytes(bytes), modified, bytes)
        } else {
            TraceEntry(TraceKey.File(path), group, path.name, "${formatBytes(bytes)} · ${path.parent}", modified, bytes)
        }
    }

    private fun CoroutineScope.scanReports(): List<TraceEntry> {
        val zips = LinkedHashSet<Path>()
        recentReports.value.forEach { zips.add(it.norm()) }
        runCatching {
            if (Files.isDirectory(reportsDir.path)) {
                Files.list(reportsDir.path).use { s -> s.filter { it.name.endsWith(".zip") }.forEach { zips.add(it.norm()) } }
            }
        }
        pruneExtracted(zips)
        val out = ArrayList<TraceEntry>()
        for (zip in zips) {
            ensureActive()
            val mtime = runCatching { zip.getLastModifiedTime().toMillis() }.getOrNull() ?: continue
            val cached = synchronized(lock) { zipCache[zip]?.takeIf { it.first == mtime }?.second }
            // A zip that failed to read is not cached, so the next refresh tries it again.
            val found = cached ?: runCatching { scanZip(zip) }.onSuccess { r -> synchronized(lock) { zipCache[zip] = mtime to r } }
                .getOrDefault(emptyList())
            val modified = Instant.ofEpochMilli(mtime)
            for (t in found) {
                out += TraceEntry(
                    TraceKey.InReport(zip, t.entry), TraceGroup.InReports, t.name,
                    "${zip.name} · ${formatBytes(t.bytes)}", modified, t.bytes, zip.name,
                )
            }
        }
        return out
    }

    /**
     * Deletes the extracted-trace folders of zips that are gone or changed (a folder is named for its zip's path,
     * modified time and size). A folder that won't delete (a file open on Windows) is tried again next refresh.
     */
    private fun pruneExtracted(zips: Collection<Path>) {
        if (!Files.isDirectory(extractDir)) return
        val keep = zips.mapNotNull { runCatching { BugReportFile.cacheKey(it) }.getOrNull() }.toSet()
        val folders = runCatching { Files.list(extractDir).use { it.toList() } }.getOrDefault(emptyList())
        folders.filter { it.name !in keep }.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    // Under [lock]; no disk work.
    private fun publish() {
        val names = settings.settings.value.traceNames
        _entries.value = (local.filterNot { it.key in hidden } + reports)
            .map { e -> names[e.key.settingsKey()]?.let { e.copy(name = it) } ?: e }
            .sortedWith(compareBy<TraceEntry> { it.group.ordinal }.thenByDescending { it.modified })
    }
}

/** The Perfetto traces among a report zip's entries, read from its directory only (no text is extracted). */
internal fun scanReportZip(zip: Path): List<TraceFile> =
    ZipFile(zip.toFile()).use { zf ->
        traceFilesIn(zf.entries().asSequence().filterNot { it.isDirectory }.map { ZipItem(it.name, it.size) }.toList())
    }
