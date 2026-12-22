package com.programmersbox.scrcpyviewer.repro.library

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.programmersbox.scrcpyviewer.repro.ReproManifest
import com.programmersbox.scrcpyviewer.repro.open.MAX_TEXT_BYTES
import com.programmersbox.scrcpyviewer.repro.open.MarkKind
import com.programmersbox.scrcpyviewer.repro.open.REPRO_EXTENSION
import com.programmersbox.scrcpyviewer.repro.open.TimelineMark
import com.programmersbox.scrcpyviewer.repro.open.readHar
import com.programmersbox.scrcpyviewer.traces.TraceTrash
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.zip.ZipFile
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * One row of the Repros list, read from the zip's manifest and parts. [parts] are labels such as "Video", "Steps 14",
 * "Network 38". [unreadable] for a file that isn't a repro (it is still listed, so it can be deleted).
 */
data class ReproSummary(
    val file: Path,
    val modified: Instant,
    val bytes: Long,
    val phone: String? = null,
    val savedAtMs: Long? = null,
    val lengthMs: Long? = null,
    val note: String? = null,
    val parts: List<String> = emptyList(),
    val crash: Boolean = false,
    val hasScreenshot: Boolean = false,
    val marks: List<TimelineMark> = emptyList(),
    val startMs: Long? = null,
    val unreadable: Boolean = false,
) {
    /** When it was saved, or the file's time for an unreadable one: the list's order and day. */
    val atMs: Long get() = savedAtMs ?: modified.toEpochMilli()
}

private val json = Json { ignoreUnknownKeys = true }
private val EPOCH = Regex("""^\s*(\d+)\.(\d{3})\s""")
private const val MAX_SUMMARY_TEXT = MAX_TEXT_BYTES

/** Reads [file]'s summary; never throws. The log is streamed line by line for crashes; other text is capped at the repro window's cap. */
fun readReproSummary(file: Path): ReproSummary {
    val modified = runCatching { file.getLastModifiedTime().toInstant() }.getOrDefault(Instant.EPOCH)
    val bytes = runCatching { Files.size(file) }.getOrDefault(0)
    val base = ReproSummary(file, modified, bytes)
    return runCatching {
        ZipFile(file.toFile()).use { zip ->
            fun text(name: String): String? = zip.getEntry(name)?.let { e ->
                zip.getInputStream(e).use { it.readNBytes(MAX_SUMMARY_TEXT) }.decodeToString()
            }
            val m = json.decodeFromString(ReproManifest.serializer(), text("manifest.json")!!)
            val marks = mutableListOf<TimelineMark>()
            val parts = mutableListOf<String>()
            if (m.segments.any { zip.getEntry(it) != null }) parts += "Video"
            text("steps.json")?.let { s ->
                val times = runCatching { json.parseToJsonElement(s).jsonObject["times"]!!.jsonArray.map { it.jsonPrimitive.long } }.getOrDefault(emptyList())
                times.forEach { marks += TimelineMark(it, MarkKind.Step) }
                parts += "Steps ${times.size}"
            }
            var crash = false
            zip.getEntry("logcat.txt")?.let { e ->
                parts += "Logcat"
                zip.getInputStream(e).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val fatal = "FATAL EXCEPTION" in line
                        if (fatal || "ANR in " in line) {
                            crash = true
                            if (fatal) EPOCH.find(line)?.let { t ->
                                marks += TimelineMark(t.groupValues[1].toLong() * 1000 + t.groupValues[2].toLong() - (m.phoneOffsetMs ?: 0), MarkKind.Crash)
                            }
                        }
                    }
                }
            }
            text("network.har")?.let { h ->
                val requests = readHar(h)
                requests.filter { it.failed || (it.status ?: 0) >= 400 }.forEach { marks += TimelineMark(it.atMs, MarkKind.FailedRequest) }
                parts += "Network ${requests.size}"
            }
            val shot = zip.getEntry("screenshot.png") != null
            if (shot) parts += "Screenshot"
            if (zip.getEntry("device.json") != null) parts += "Device"
            if (zip.getEntry("bugreport.zip") != null) parts += "Bug report"
            base.copy(
                phone = m.model, savedAtMs = m.savedAtMs, lengthMs = (m.endMs - m.startMs).coerceAtLeast(0), note = m.note?.takeIf { it.isNotBlank() },
                parts = parts, crash = crash, hasScreenshot = shot, marks = marks.sortedBy { it.atMs }, startMs = m.startMs,
            )
        }
    }.getOrElse { base.copy(unreadable = true) }
}

/**
 * The Repros list: every `.vwrrepro` in [dir], newest first. Nothing watches the folder: [refresh] reads it (each time
 * the screen shows, and after a save, a drop or a delete). A file whose modified time is unchanged is not read again.
 * Disk work runs on [io].
 */
private const val PICTURE_DECODES = 3

class ReproLibrary(
    val dir: Path,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val trash: TraceTrash = TraceTrash.System,
    private val read: (Path) -> ReproSummary = ::readReproSummary,
    private val decode: (ByteArray, Int) -> ImageBitmap? = ::scaledPicture,
) {
    private val _entries = MutableStateFlow<List<ReproSummary>>(emptyList())
    val entries: StateFlow<List<ReproSummary>> = _entries.asStateFlow()

    private val cache = HashMap<Path, Pair<FileTime, ReproSummary>>()
    // Keyed by file, its modified time and the height; a picture of a replaced file is never shown.
    private val pictures = HashMap<Triple<Path, FileTime?, Int>, ImageBitmap>()

    // A few decodes at a time: the list asks for every row's picture at once, each a full-size PNG decode.
    private val decodes = Semaphore(PICTURE_DECODES)
    private var job: Job? = null

    // Counts refreshes: a slow older one (its reads block, so cancelling can't stop it) never writes over a newer list.
    private val generation = AtomicLong()

    fun refresh() {
        job?.cancel()
        val mine = generation.incrementAndGet()
        job = scope.launch(io) {
            val files = runCatching {
                Files.list(dir).use { s ->
                    s.filter { it.isRegularFile() && it.name.endsWith(".$REPRO_EXTENSION", ignoreCase = true) }.toList()
                }
            }.getOrDefault(emptyList())
            val found = files.mapNotNull { f ->
                val time = runCatching { f.getLastModifiedTime() }.getOrNull() ?: return@mapNotNull null
                synchronized(cache) { cache[f]?.takeIf { it.first == time }?.second } ?: read(f).also { s ->
                    synchronized(cache) { cache[f] = time to s }
                }
            }
            val kept = files.toSet()
            synchronized(cache) {
                if (generation.get() != mine) return@launch
                cache.keys.retainAll(kept)
                _entries.value = found.sortedByDescending { it.atMs }
            }
            synchronized(pictures) { pictures.keys.retainAll { it.first in kept } }
        }
    }

    /** [file]'s screenshot, scaled to [heightPx] tall; null without one. Cached. */
    suspend fun screenshot(file: Path, heightPx: Int): ImageBitmap? {
        val time = withContext(io) { runCatching { file.getLastModifiedTime() }.getOrNull() }
        val key = Triple(file, time, heightPx)
        synchronized(pictures) { if (key in pictures) return pictures[key] }
        val bitmap = decodes.withPermit {
            withContext(io) {
                runCatching {
                    val png = ZipFile(file.toFile()).use { z -> z.getEntry("screenshot.png")?.let { e -> z.getInputStream(e).use { it.readBytes() } } }
                        ?: return@runCatching null
                    decode(png, heightPx)
                }.getOrNull()
            }
        }
        // Only a picture is kept: a read that failed is tried again the next time the row shows.
        if (bitmap != null) synchronized(pictures) { pictures[key] = bitmap }
        return bitmap
    }

    /** Moves [file] to the system trash and drops its row; false when it was kept (the move failed). */
    suspend fun trash(file: Path): Boolean {
        val gone = withContext(io) { trash.trash(file) }
        if (gone) {
            synchronized(cache) { cache.remove(file) }
            _entries.update { list -> list.filterNot { it.file == file } }
        }
        return gone
    }
}

/** [png] scaled to [heightPx] tall; the full-size decode is freed at once, not left to the garbage collector. */
fun scaledPicture(png: ByteArray, heightPx: Int): ImageBitmap = Image.makeFromEncoded(png).use { image ->
    val h = heightPx.coerceAtMost(image.height)
    val w = (image.width.toLong() * h / image.height).toInt().coerceAtLeast(1)
    Surface.makeRasterN32Premul(w, h).use { surface ->
        surface.canvas.drawImageRect(image, Rect.makeWH(w.toFloat(), h.toFloat()))
        surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
    }
}
