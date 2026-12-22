package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.logcat.EntryInfo
import com.programmersbox.scrcpyviewer.logcat.FoldResult
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.logcat.LogcatEntry
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import com.programmersbox.scrcpyviewer.logcat.TraceFolder
import com.programmersbox.scrcpyviewer.logcat.parseThreadtime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** A logcat buffer of a saved report. [word] is its `buffer:` filter value. */
enum class LogBuffer(val word: String) { Main("main"), System("system"), Crash("crash"), Events("events"), Radio("radio") }

/** The zone a report's wall-clock times (log lines, header, dropbox) are read in: the viewer's own. */
fun reportZone(): ZoneId = ZoneId.systemDefault()

/** The marker logcat prints when the dump moves to another buffer: `--------- beginning of crash`. */
internal const val BUFFER_MARK = "--------- beginning of "

// `-v uid` adds a uid column after the time, a name (`system`, `u0_a231`) or a number; drop it.
private val uidColumn = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\S+(\s+\d+\s+\d+ [VDIWEAF] )""")

/** Parses one report logcat line, with or without the `-v uid` column; null for markers and other text. */
internal fun parseReportLine(raw: String): LogcatLine? = parseThreadtime(uidColumn.replace(raw, "$1$2"))

/**
 * Every logcat entry of a saved report, kept as a compact index: one slot per entry in parallel primitive arrays,
 * with tags and processes interned. Message text stays on disk and is re-read by byte offset. Entries are stack
 * trace folded like the live tab, and sorted by time across buffers. Close it to release the file.
 */
class ReportLog private constructor(
    private val raf: RandomAccessFile,
    private val offsets: LongArray,
    // Bytes from an entry's first line to the start of its last folded line; 0 for a single line.
    private val spans: IntArray,
    private val levels: ByteArray,
    private val buffers: ByteArray,
    private val pids: IntArray,
    private val tids: IntArray,
    private val tagIds: IntArray,
    private val procIds: IntArray,
    private val times: LongArray,
    private val tagNames: Array<String>,
    private val procNames: Array<String>,
    private val procPkgs: Array<String?>,
    /** Tag to its entry count. */
    val tags: Map<String, Int>,
    /** Packages that own at least one entry. */
    val packages: Set<String>,
    /** When the report was taken; `age:` counts back from here. */
    val takenAtMillis: Long,
) : AutoCloseable {
    val size: Int get() = offsets.size

    /** Bytes held by the per-entry arrays. */
    internal val indexBytes: Long =
        offsets.size * 8L + spans.size * 4L + levels.size + buffers.size + pids.size * 4L + tids.size * 4L +
            tagIds.size * 4L + procIds.size * 4L + times.size * 8L

    fun level(i: Int): LogLevel = LogLevel.entries[levels[i].toInt()]
    fun pid(i: Int): Int = pids[i]
    fun tid(i: Int): Int = tids[i]
    fun timeMillis(i: Int): Long = times[i]
    fun tag(i: Int): String = tagNames[tagIds[i]]
    fun pkg(i: Int): String? = procIds[i].let { if (it < 0) null else procPkgs[it] }
    fun process(i: Int): String? = procIds[i].let { if (it < 0) null else procNames[it] }
    fun buffer(i: Int): LogBuffer = LogBuffer.entries[buffers[i].toInt()]

    /** What a filter knows about entry [i] besides its text. */
    fun info(i: Int): EntryInfo = EntryInfo(pkg(i), process(i), buffer(i).word)

    /** The head line of entry [i], its message read from disk. */
    fun line(i: Int): LogcatLine = parsed(readLines(offsets[i], 0).first(), i)

    /** Entry [i] with its folded stack trace, read from disk. */
    fun entry(i: Int): LogcatEntry = entryOf(readLines(offsets[i], spans[i]), i)

    private fun entryOf(lines: List<String>, i: Int): LogcatEntry {
        val trace = lines.drop(1).mapNotNull { parseReportLine(it)?.message }
        return LogcatEntry(i.toLong(), parsed(lines.first(), i), times[i], trace)
    }

    // The index came from this same text, so a parse failure means the file changed; keep the row readable.
    private fun parsed(raw: String, i: Int): LogcatLine =
        parseReportLine(raw) ?: LogcatLine("", "", pids[i], tids[i], level(i), tag(i), raw)

    @Volatile
    private var closed = false

    /** Entry indexes in file order, so a text filter reads the file front to back. */
    private val byOffset: IntArray by lazy {
        val n = size
        if (n < (1 shl INDEX_BITS) && (offsets.maxOrNull() ?: 0L) < (1L shl (63 - INDEX_BITS))) {
            val keys = LongArray(n) { (offsets[it] shl INDEX_BITS) or it.toLong() }
            keys.sort()
            IntArray(n) { (keys[it] and ((1L shl INDEX_BITS) - 1)).toInt() }
        } else {
            (0 until n).sortedBy { offsets[it] }.toIntArray()
        }
    }

    /**
     * Indexes of the entries passing [query] and containing [search] (in tag, message or trace, ignoring case),
     * in order. `age:` counts back from [takenAtMillis]. Text is read from disk only when a term or [search] needs
     * it: each entry's own bytes, in file order, through one sliding window ([SpanReader]). Runs off the calling
     * thread and checks for cancellation every 4,096 entries. Closing the log mid-run ends it with a
     * [CancellationException], never an I/O error.
     */
    suspend fun filter(query: LogcatQuery, mine: String?, search: String): IntArray = withContext(Dispatchers.IO) {
        if (query.isEmpty && search.isEmpty()) return@withContext IntArray(size) { it }
        val needText = query.needsText || search.isNotEmpty()
        val keep = BooleanArray(size)
        try {
            val reader = if (needText) SpanReader(raf.channel) else null
            for (k in 0 until size) {
                if (k % CANCEL_EVERY == 0) {
                    coroutineContext.ensureActive()
                    if (closed) throw CancellationException(CLOSED)
                }
                val i = if (reader != null) byOffset[k] else k
                val e = if (reader != null) {
                    entryOf(reader.lines(offsets[i], spans[i]), i)
                } else {
                    LogcatEntry(i.toLong(), LogcatLine("", "", pids[i], tids[i], level(i), tag(i), ""), times[i])
                }
                if (!query.matches(e, info(i), mine, takenAtMillis)) continue
                if (search.isNotEmpty() && !contains(e, search)) continue
                keep[i] = true
            }
        } catch (e: IOException) {
            if (closed) throw CancellationException(CLOSED).apply { initCause(e) }
            throw e
        }
        val out = IntArray(keep.count { it })
        var n = 0
        for (i in keep.indices) if (keep[i]) out[n++] = i
        out
    }

    /**
     * Reads entries' lines with positional reads through a window of the file that moves only when an entry falls
     * outside it, so entries asked for in file order cost one read per window, not one per entry. The window grows
     * for an entry longer than it. One per filter run; not thread safe.
     */
    private class SpanReader(private val channel: FileChannel) {
        private var buf = ByteArray(WINDOW)
        private var bufStart = 0L
        private var bufLen = 0
        private val fileLen = channel.size()

        /** Lines from [start] through the end of the line that holds byte `start + minLen`. */
        fun lines(start: Long, minLen: Int): List<String> {
            var need = minLen + 1L
            while (true) {
                if (start < bufStart || start + need > bufStart + bufLen) fill(start, need)
                val off = (start - bufStart).toInt()
                var i = off + minLen
                while (i < bufLen && buf[i] != NEWLINE) i++
                if (i < bufLen || bufStart + bufLen >= fileLen) {
                    val end = minOf(i, bufLen).coerceAtLeast(off)
                    return String(buf, off, end - off, Charsets.UTF_8).split('\n').map { it.removeSuffix("\r") }
                }
                need = bufStart + bufLen - start + LINE_GROW
            }
        }

        private fun fill(start: Long, need: Long) {
            if (buf.size < need) buf = ByteArray(maxOf(need, buf.size * 2L).coerceAtMost(Int.MAX_VALUE - 8L).toInt())
            bufStart = start
            val bb = ByteBuffer.wrap(buf)
            while (bb.hasRemaining()) {
                if (channel.read(bb, start + bb.position()) < 0) break
            }
            bufLen = bb.position()
        }
    }

    private fun contains(e: LogcatEntry, s: String): Boolean =
        e.line.tag.contains(s, ignoreCase = true) || e.line.message.contains(s, ignoreCase = true) ||
            e.trace.any { it.contains(s, ignoreCase = true) }

    /** Lines from [start] through the end of the line that holds byte `start + minLen`. */
    private fun readLines(start: Long, minLen: Int): List<String> {
        val out = ByteArrayOutputStream(minLen + 256)
        synchronized(raf) {
            raf.seek(start)
            val head = ByteArray(minOf(minLen.toLong(), (raf.length() - start).coerceAtLeast(0)).toInt())
            raf.readFully(head)
            out.write(head)
            val chunk = ByteArray(512)
            while (true) {
                val n = raf.read(chunk)
                if (n <= 0) break
                var nl = 0
                while (nl < n && chunk[nl] != '\n'.code.toByte()) nl++
                if (nl < n) {
                    out.write(chunk, 0, nl)
                    break
                }
                out.write(chunk, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8).split('\n').map { it.removeSuffix("\r") }
    }

    override fun close() {
        closed = true
        synchronized(raf) { raf.close() }
    }

    companion object {
        private const val CANCEL_EVERY = 4_096
        private const val WINDOW = 256 * 1024
        private const val LINE_GROW = 4_096L
        private const val NEWLINE = '\n'.code.toByte()
        private const val CLOSED = "The report's log was closed"

        /** Reads the report's log sections into an index. Runs on the IO dispatcher and can be cancelled. */
        suspend fun build(file: BugReportFile): ReportLog = withContext(Dispatchers.IO) {
            Builder(file.mainPath, file.header.takenAt, readProcessTable(file), coroutineContext.job).build {
                for ((title, buffer) in SECTIONS) {
                    val section = file.section(title) ?: continue
                    file.useOffsetLines(section) { readSection(it, buffer) }
                }
            }
        }

        /**
         * Reads a plain threadtime log file (a repro's log) into the same index: one main buffer (buffer markers still
         * switch it), stack traces folded, sorted by time. [takenAtMillis] (0 when unknown) gives the lines' year.
         */
        suspend fun openPlain(file: java.nio.file.Path, takenAtMillis: Long): ReportLog = withContext(Dispatchers.IO) {
            val takenAt = takenAtMillis.takeIf { it > 0 }?.let {
                LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), reportZone())
            }
            Builder(file, takenAt, emptyMap(), coroutineContext.job).build {
                useFileOffsetLines(file) { readSection(it, LogBuffer.Main) }
            }
        }
    }

    private class Builder(
        private val mainPath: java.nio.file.Path,
        private val takenAt: LocalDateTime?,
        private val psProcs: Map<Int, String>,
        private val job: kotlinx.coroutines.Job,
    ) {
        private val zone = reportZone()
        private val year = takenAt?.year ?: LocalDate.now().year

        private var n = 0
        private var offsets = LongArray(1024)
        private var spans = IntArray(1024)
        private var levels = ByteArray(1024)
        private var buffers = ByteArray(1024)
        private var pids = IntArray(1024)
        private var tids = IntArray(1024)
        private var tagIds = IntArray(1024)
        private var procIds = IntArray(1024)
        private var times = LongArray(1024)

        private val tagIndex = HashMap<String, Int>()
        private val tagNames = ArrayList<String>()
        private val procIndex = HashMap<String, Int>()
        private val procNames = ArrayList<String>()
        private val procPkgs = ArrayList<String?>()

        private val started = HashMap<Int, String>() // pid to process, from "Start proc" and am_proc_start
        private var lastTime = 0L

        fun build(read: Builder.() -> Unit): ReportLog {
            read()
            trim()
            sortByTime()
            val tagCounts = IntArray(tagNames.size)
            val used = BooleanArray(procNames.size)
            for (i in 0 until n) {
                tagCounts[tagIds[i]]++
                if (procIds[i] >= 0) used[procIds[i]] = true
            }
            val tags = LinkedHashMap<String, Int>().apply { tagNames.forEachIndexed { id, t -> put(t, tagCounts[id]) } }
            val packages = procPkgs.filterIndexed { id, p -> p != null && used[id] }.filterNotNull().toSet()
            val taken = takenAt?.let { it.atZone(zone).toInstant().toEpochMilli() } ?: (times.maxOrNull() ?: 0L)
            return ReportLog(
                RandomAccessFile(mainPath.toFile(), "r"),
                offsets, spans, levels, buffers, pids, tids, tagIds, procIds, times,
                tagNames.toTypedArray(), procNames.toTypedArray(), procPkgs.toTypedArray(),
                tags, packages, taken,
            )
        }

        fun readSection(lines: Sequence<OffsetLine>, first: LogBuffer) {
            var buffer = first
            var folder = TraceFolder()
            var count = 0
            for ((offset, raw) in lines) {
                if (++count % CANCEL_EVERY == 0) job.ensureActive()
                if (raw.startsWith(BUFFER_MARK)) {
                    val word = raw.removePrefix(BUFFER_MARK).trim()
                    buffer = LogBuffer.entries.firstOrNull { it.word == word } ?: first
                    folder = TraceFolder()
                    continue
                }
                val line = parseReportLine(raw) ?: continue
                when (folder.add(line, n.toLong(), 0L)) {
                    is FoldResult.New -> add(line, offset, buffer)
                    is FoldResult.Appended -> spans[n - 1] = (offset - offsets[n - 1]).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
            }
        }

        private fun add(line: LogcatLine, offset: Long, buffer: LogBuffer) {
            noteStart(line)
            if (n == offsets.size) grow()
            offsets[n] = offset
            spans[n] = 0
            levels[n] = line.level.ordinal.toByte()
            buffers[n] = buffer.ordinal.toByte()
            pids[n] = line.pid
            tids[n] = line.tid
            tagIds[n] = tagIndex.getOrPut(line.tag) { tagNames.add(line.tag); tagNames.size - 1 }
            procIds[n] = (started[line.pid] ?: psProcs[line.pid])?.let(::procId) ?: -1
            times[n] = timeOf(line)
            n++
        }

        private fun noteStart(line: LogcatLine) {
            val m = startProc.find(line.message)
                ?: if (line.tag == "am_proc_start") amProcStart.find(line.message) else null
            if (m != null) m.groupValues[1].toIntOrNull()?.let { started[it] = m.groupValues[2] }
        }

        private fun procId(name: String): Int = procIndex.getOrPut(name) {
            procNames.add(name)
            procPkgs.add(name.substringBefore(':').takeIf { packageName.matches(it) })
            procNames.size - 1
        }

        private fun timeOf(line: LogcatLine): Long {
            val t = runCatching {
                val month = line.date.substring(0, 2).toInt()
                // A report taken in January can hold December lines from the year before.
                val y = if (takenAt != null && month > takenAt.monthValue) year - 1 else year
                LocalDateTime.of(
                    y, month, line.date.substring(3, 5).toInt(),
                    line.time.substring(0, 2).toInt(), line.time.substring(3, 5).toInt(), line.time.substring(6, 8).toInt(),
                    line.time.substring(9, 12).toInt() * 1_000_000,
                ).atZone(zone).toInstant().toEpochMilli()
            }.getOrNull() ?: lastTime
            lastTime = t
            return t
        }

        private fun grow() {
            val c = offsets.size * 2
            offsets = offsets.copyOf(c); spans = spans.copyOf(c); levels = levels.copyOf(c)
            buffers = buffers.copyOf(c); pids = pids.copyOf(c); tids = tids.copyOf(c)
            tagIds = tagIds.copyOf(c); procIds = procIds.copyOf(c); times = times.copyOf(c)
        }

        private fun trim() {
            offsets = offsets.copyOf(n); spans = spans.copyOf(n); levels = levels.copyOf(n)
            buffers = buffers.copyOf(n); pids = pids.copyOf(n); tids = tids.copyOf(n)
            tagIds = tagIds.copyOf(n); procIds = procIds.copyOf(n); times = times.copyOf(n)
        }

        /** Stable sort of every array by time: buffers are dumped one after another, the list reads in time order. */
        private fun sortByTime() {
            if (n < 2 || (1 until n).all { times[it - 1] <= times[it] }) return
            val min = times.min()
            // Pack (time - min, index) in one Long so a primitive sort is stable; skip absurd ranges or sizes.
            if (n >= (1 shl INDEX_BITS) || times.max() - min >= (1L shl (63 - INDEX_BITS))) return
            val keys = LongArray(n) { ((times[it] - min) shl INDEX_BITS) or it.toLong() }
            keys.sort()
            val perm = IntArray(n) { (keys[it] and ((1L shl INDEX_BITS) - 1)).toInt() }
            offsets = LongArray(n) { offsets[perm[it]] }
            spans = IntArray(n) { spans[perm[it]] }
            levels = ByteArray(n) { levels[perm[it]] }
            buffers = ByteArray(n) { buffers[perm[it]] }
            pids = IntArray(n) { pids[perm[it]] }
            tids = IntArray(n) { tids[perm[it]] }
            tagIds = IntArray(n) { tagIds[perm[it]] }
            procIds = IntArray(n) { procIds[perm[it]] }
            times = LongArray(n) { times[perm[it]] }
        }
    }
}

private const val INDEX_BITS = 22

private val SECTIONS = listOf("SYSTEM LOG" to LogBuffer.Main, "EVENT LOG" to LogBuffer.Events, "RADIO LOG" to LogBuffer.Radio)

private val startProc = Regex("""^Start proc (\d+):([^/\s]+)/""")
private val amProcStart = Regex("""^\[\d+,(\d+),\d+,([^,\]]+),""")
private val packageName = Regex("""^[A-Za-z]\w*(\.[A-Za-z_]\w*)+$""")
private val whitespace = Regex("""\s+""")

/**
 * Pid to process name from the `PROCESSES AND THREADS` `ps` table. Columns come from its header; with a `TID`
 * column only main-thread rows count. The name is everything from `CMD` (or `NAME`) on, since names can hold spaces.
 */
private fun readProcessTable(file: BugReportFile): Map<Int, String> {
    val section = file.section("PROCESSES AND THREADS") ?: return emptyMap()
    val out = HashMap<Int, String>()
    file.useLines(section) { lines ->
        var pidCol = -1
        var tidCol = -1
        var nameCol = -1
        for (line in lines) {
            val cols = line.trim().split(whitespace)
            if (pidCol < 0) {
                pidCol = cols.indexOf("PID")
                if (pidCol >= 0) {
                    tidCol = cols.indexOf("TID")
                    nameCol = cols.indexOfFirst { it == "CMD" || it == "NAME" }.takeIf { it >= 0 } ?: cols.lastIndex
                }
                continue
            }
            if (cols.size <= nameCol) continue
            val pid = cols[pidCol].toIntOrNull() ?: continue
            if (tidCol >= 0 && cols[tidCol].toIntOrNull() != pid) continue
            out.putIfAbsent(pid, cols.subList(nameCol, cols.size).joinToString(" "))
        }
    }
    return out
}
