package com.programmersbox.scrcpyviewer.bugreport.trace

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

sealed interface ToolState {
    data object NotDownloaded : ToolState
    data class Downloading(val bytes: Long, val total: Long, val bytesPerSecond: Long) : ToolState
    data object Verifying : ToolState
    data class Ready(val path: Path, val version: String, val bytes: Long) : ToolState
    /** An older version is installed; the pinned one is downloaded only when the user agrees. */
    data class UpdateAvailable(val installed: Ready, val pinned: ToolBuild) : ToolState
    data class Failed(val reason: ToolFailure) : ToolState
}

enum class ToolFailure { Offline, ChecksumMismatch, DiskFull, Unsupported, Other }

/**
 * Owns Perfetto's `trace_processor_shell` under [dir] (`<data dir>/tools/trace_processor`): one folder per version,
 * holding the binary. App-wide, so there is one download at a time and every window that asks joins it.
 *
 * A download goes to a `.part` file in [dir], is checked against [ToolBuild.bytes] and [ToolBuild.sha256], made
 * executable, then moved into `<dir>/<version>/` in one step. Cancel, failure or a mismatch deletes the `.part`
 * file, so the tools folder only ever holds verified binaries; a `.part` file left by a crash is deleted on start.
 * On start an install of the pinned version is trusted when its size matches (it was hashed once, after download).
 */
class TraceProcessorTool(
    private val client: HttpClient,
    private val dir: Path,
    override val build: ToolBuild? = currentBuild(),
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : TraceTool {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** The latest download job; it may still be finishing (cleaning up after a cancel) when it is no longer active. */
    private var job: Job? = null

    private val _state = MutableStateFlow(if (build == null) ToolState.Failed(ToolFailure.Unsupported) else ToolState.NotDownloaded)
    override val state: StateFlow<ToolState> = _state.asStateFlow()

    private val _scanned = MutableStateFlow(false)
    override val scanned: StateFlow<Boolean> = _scanned.asStateFlow()

    /** Reads what is on disk off the caller's thread; [download] and [remove] wait for it. */
    internal val initialScan: Job = scope.launch {
        val found = runCatching { deleteTempFiles(); scan() }.getOrDefault(ToolState.NotDownloaded)
        synchronized(lock) { if (job == null) _state.value = found }
        _scanned.value = true
    }

    /**
     * Downloads, verifies and installs the pinned build, or joins the download already running; returns when it ends.
     * Cancelling the caller doesn't stop the download (another window may be waiting on it); [cancel] does.
     */
    override suspend fun download() {
        initialScan.join()
        while (true) {
            var restart = false
            val next: Job = synchronized(lock) {
                val previous = job
                when {
                    previous != null && !previous.isCompleted -> {
                        // A cancelled job still deleting its .part file: wait for it, then start a new one.
                        restart = previous.isCancelled
                        previous
                    }
                    build == null -> {
                        _state.value = ToolState.Failed(ToolFailure.Unsupported)
                        return
                    }
                    _state.value is ToolState.Ready -> return
                    else -> start(build)
                }
            }
            next.join()
            if (!restart) return
        }
    }

    /** Called under [lock]. */
    private fun start(build: ToolBuild): Job {
        // Set before the job is scheduled, so every window shows the download from the moment it is asked for.
        _state.value = ToolState.Downloading(0, build.bytes, 0)
        val started = scope.launch { install(build) }
        job = started
        // For a cancel that lands before the job starts: install's catch never runs then.
        started.invokeOnCompletion { cause ->
            if (cause is CancellationException) publish(started) { runCatching { scan() }.getOrDefault(ToolState.NotDownloaded) }
        }
        return started
    }

    /** Sets the state only while [from] is still the current job, so a finishing old job can't overwrite a new one. */
    private inline fun publish(from: Job, state: () -> ToolState) {
        synchronized(lock) { if (job === from) _state.value = state() }
    }

    /** Stops a running download; the partial file is deleted and the state goes back to what is on disk. */
    override fun cancel() {
        synchronized(lock) { job?.cancel() }
    }

    /**
     * Stops a running download, waits until it has cleaned up, then deletes every installed version; the state
     * becomes [ToolState.NotDownloaded].
     */
    override suspend fun remove() {
        initialScan.join()
        withContext(Dispatchers.IO) {
            while (true) {
                val running = synchronized(lock) {
                    job?.takeIf { !it.isCompleted } ?: run {
                        dir.toFile().deleteRecursively()
                        // What is left on disk (a locked .exe on Windows survives the delete), not a forced NotDownloaded.
                        _state.value = runCatching { scan() }.getOrDefault(ToolState.NotDownloaded)
                        null
                    }
                } ?: return@withContext
                running.cancelAndJoin()
            }
        }
    }

    private suspend fun install(build: ToolBuild) {
        val me = currentCoroutineContext().job
        val temp = dir.resolve("${build.platform.fileName}.${build.version}$TEMP_SUFFIX")
        try {
            Files.createDirectories(dir)
            Files.deleteIfExists(temp)
            fetch(build, temp) { progress -> publish(me) { progress } }
            publish(me) { ToolState.Verifying }
            if (Files.size(temp) != build.bytes || sha256(temp) != build.sha256) throw ChecksumMismatchException()
            makeExecutable(temp)
            val target = dir.resolve(build.version).resolve(build.platform.fileName)
            Files.createDirectories(target.parent)
            currentCoroutineContext().ensureActive()
            move(temp, target)
            deleteOtherVersions(build.version)
            publish(me) { ToolState.Ready(target, build.version, build.bytes) }
        } catch (e: CancellationException) {
            runCatching { Files.deleteIfExists(temp) }
            publish(me) { runCatching { scan() }.getOrDefault(ToolState.NotDownloaded) }
            throw e
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(temp) }
            publish(me) { ToolState.Failed(classifyFailure(e)) }
        }
    }

    private suspend fun fetch(build: ToolBuild, temp: Path, progress: (ToolState.Downloading) -> Unit) {
        client.prepareGet(build.url).execute { response ->
            if (!response.status.isSuccess()) throw IOException("HTTP ${response.status.value}")
            val channel = response.bodyAsChannel()
            val meter = SpeedMeter()
            meter.add(clockMs(), 0)
            Files.newOutputStream(temp).use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = channel.readAvailable(buffer, 0, buffer.size)
                    if (n == -1) break
                    if (n == 0) continue
                    total += n
                    // Never write more than the pinned size: a wrong or endless body can't fill the disk.
                    if (total > build.bytes) throw ChecksumMismatchException()
                    out.write(buffer, 0, n)
                    progress(ToolState.Downloading(total, build.bytes, meter.add(clockMs(), total)))
                }
            }
        }
    }

    /** What is installed: the pinned version (right size), else the newest other version, else nothing. */
    private fun scan(): ToolState {
        val build = build ?: return ToolState.Failed(ToolFailure.Unsupported)
        val pinned = dir.resolve(build.version).resolve(build.platform.fileName)
        if (pinned.isRegularFile() && Files.size(pinned) == build.bytes) {
            return ToolState.Ready(pinned, build.version, build.bytes)
        }
        val older = versionDirs()
            .filter { it.name != build.version }
            .map { it.resolve(build.platform.fileName) }
            .filter { it.isRegularFile() }
            .maxWithOrNull(compareBy(VERSION_ORDER) { it.parent.name })
            ?: return ToolState.NotDownloaded
        return ToolState.UpdateAvailable(ToolState.Ready(older, older.parent.name, Files.size(older)), build)
    }

    private fun versionDirs(): List<Path> = if (dir.isDirectory()) dir.listDirectoryEntries().filter { it.isDirectory() } else emptyList()

    private fun deleteTempFiles() {
        if (!dir.isDirectory()) return
        dir.listDirectoryEntries("*$TEMP_SUFFIX").forEach { Files.deleteIfExists(it) }
    }

    private fun deleteOtherVersions(keep: String) {
        versionDirs().filter { it.name != keep }.forEach { runCatching { it.toFile().deleteRecursively() } }
    }

    private companion object {
        const val TEMP_SUFFIX = ".part"

        /** Compares `v59.1` and `v100.0` by their numbers, not as text. */
        val VERSION_ORDER = Comparator<String> { a, b ->
            val x = Regex("\\d+").findAll(a).map { it.value.toLong() }.toList()
            val y = Regex("\\d+").findAll(b).map { it.value.toLong() }.toList()
            (0 until maxOf(x.size, y.size)).asSequence()
                .map { (x.getOrNull(it) ?: 0).compareTo(y.getOrNull(it) ?: 0) }
                .firstOrNull { it != 0 } ?: a.compareTo(b)
        }

        fun sha256(file: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun makeExecutable(file: Path) {
            file.toFile().setExecutable(true, false)
            // Not on Windows (no POSIX view); the .exe needs nothing there.
            runCatching { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x")) }
        }

        fun move(from: Path, to: Path) {
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}

internal class ChecksumMismatchException : Exception("size or SHA-256 doesn't match the pinned build")

/**
 * Why a download failed. Offline also covers the network going away mid-way (a reset, or the EOF of a cut-off body),
 * so the card offers a retry. DiskFull is best effort: the JDK has no type for it, only the OS message.
 */
internal fun classifyFailure(e: Throwable): ToolFailure {
    val chain = generateSequence(e) { it.cause }.toList()
    if (chain.any { it is ChecksumMismatchException }) return ToolFailure.ChecksumMismatch
    if (chain.any { it.isOffline() }) return ToolFailure.Offline
    val noSpace = chain.any { c ->
        c is IOException && c.message.orEmpty().lowercase().let {
            "no space left" in it || "not enough space" in it || "disk full" in it
        }
    }
    return if (noSpace) ToolFailure.DiskFull else ToolFailure.Other
}

private fun Throwable.isOffline() = this is EOFException || this is UnknownHostException || this is ConnectException ||
    this is NoRouteToHostException || this is SocketTimeoutException || this is SocketException ||
    this is UnresolvedAddressException || this is HttpRequestTimeoutException || this is ConnectTimeoutException

/** Download speed in bytes per second, averaged over the last [windowMs]. */
internal class SpeedMeter(private val windowMs: Long = 2_000) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** Records [totalBytes] received by [timeMs] and returns the current speed. */
    fun add(timeMs: Long, totalBytes: Long): Long {
        samples.addLast(timeMs to totalBytes)
        while (samples.size > 1 && timeMs - samples.first().first > windowMs) samples.removeFirst()
        val (t0, b0) = samples.first()
        val dt = timeMs - t0
        return if (dt <= 0) 0 else (totalBytes - b0) * 1000 / dt
    }
}
