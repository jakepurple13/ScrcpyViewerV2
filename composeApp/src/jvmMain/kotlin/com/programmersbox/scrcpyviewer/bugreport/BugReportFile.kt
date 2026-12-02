package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.EntryKind
import com.programmersbox.scrcpyviewer.bugreport.sections.dumpsysParents
import com.programmersbox.scrcpyviewer.bugreport.sections.kindOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.inputStream

/**
 * An opened bug report zip. The main text is extracted once into a cache directory and read by byte range,
 * so big reports never load whole into memory.
 */
class BugReportFile private constructor(
    val zipPath: Path,
    val mainName: String,
    internal val mainPath: Path,
    val header: ReportHeader,
    val sections: List<Section>,
    val items: List<ZipItem>,
) : AutoCloseable {
    /** Set by [close]. The file holds no handle of its own (each read opens and closes its stream); tests read this. */
    @Volatile
    internal var isClosed = false
        private set

    /** Opens the cached main file for a line read; tests replace it to observe closing. */
    internal var openMain: () -> InputStream = { mainPath.inputStream() }

    /** Section titled exactly [title], else the first whose title starts with it; ignores case. */
    fun section(title: String): Section? =
        sections.firstOrNull { it.title.equals(title, ignoreCase = true) }
            ?: sections.firstOrNull { it.title.startsWith(title, ignoreCase = true) }

    /**
     * The `DUMP OF SERVICE` block for [service], or null if the report has none. A service dumped at two priorities
     * (a short CRITICAL part and the full NORMAL one) gives its longest block.
     */
    fun dumpsys(service: String): Section? =
        sections.filter { it.title.equals("DUMPSYS $service", ignoreCase = true) }.maxByOrNull { it.end - it.start }

    /**
     * Every `DUMP OF SERVICE` block for [service]: CRITICAL first, then HIGH, then the rest (NORMAL or unsplit), each
     * group in report order. Android 11+ dumps some services (activity, window, notification) at two priorities, and
     * some facts are only in the short CRITICAL block.
     */
    fun dumpsysAll(service: String): List<Section> {
        val parents = dumpsysParents(sections)
        return sections.filter { it.title.equals("DUMPSYS $service", ignoreCase = true) }
            .sortedBy { parents.kindOf(it) ?: EntryKind.Service }
    }

    /**
     * Opens a stream over [s], passes its lines to [block] and closes the stream in `finally`,
     * whatever [block] consumed. The sequence is valid only inside [block] and can be read once.
     */
    fun <T> useLines(s: Section, block: (Sequence<String>) -> T): T =
        openMain().use { input -> block(rangeLines(input, s)) }

    /**
     * Like [useLines] but splits on `\n` over the raw bytes, so each line carries its exact absolute byte
     * offset in the main text whatever the line endings or encoding errors. The text is decoded as UTF-8
     * with one trailing `\r` removed. The stream closes in `finally`.
     */
    fun <T> useOffsetLines(s: Section, block: (Sequence<OffsetLine>) -> T): T =
        openMain().use { input ->
            input.skipNBytes(s.start)
            val reader = OffsetLineReader(input, s.start, (s.end - s.start).coerceAtLeast(0))
            block(generateSequence { reader.next() }.constrainOnce())
        }

    private fun rangeLines(input: InputStream, s: Section): Sequence<String> {
        input.skipNBytes(s.start)
        val reader = BoundedInputStream(input, (s.end - s.start).coerceAtLeast(0)).bufferedReader(Charsets.UTF_8)
        return generateSequence { reader.readLine() }.constrainOnce()
    }

    /** Text of a small zip entry such as an ANR or tombstone; null if there is no such entry. */
    fun entryText(name: String): String? = entryBytes(name)?.toString(Charsets.UTF_8)

    /**
     * Bytes of a small zip entry such as a protobuf tombstone; null if there is no such entry. At most [max] + 1 bytes
     * are read, so a caller can tell an entry over [max] by its size.
     */
    fun entryBytes(name: String, max: Int = Int.MAX_VALUE - 1): ByteArray? = ZipFile(zipPath.toFile()).use { zip ->
        zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readNBytes(max + 1) } }
    }

    /** At most [max] bytes from the start of zip entry [name] (to tell text from binary); null if there is no such entry. */
    fun entryHead(name: String, max: Int = 8192): ByteArray? = ZipFile(zipPath.toFile()).use { zip ->
        zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readNBytes(max) } }
    }

    override fun close() {
        isClosed = true
    }

    companion object {
        /** Opens [zip], indexes its sections and caches the main text under [cacheDir]. Throws [NotABugReport]. */
        suspend fun open(zip: Path, cacheDir: Path): BugReportFile = withContext(Dispatchers.IO) {
            try {
                ZipFile(zip.toFile()).use { zf ->
                    val mainEntry = zf.getEntry("main_entry.txt") ?: throw NotABugReport()
                    val mainName = zf.getInputStream(mainEntry).readBytes().toString(Charsets.UTF_8).trim()
                    val entry = zf.getEntry(mainName) ?: throw NotABugReport()
                    val dir = cacheDir.resolve(cacheKey(zip))
                    val main = dir.resolve(mainName.substringAfterLast('/'))
                    if (!main.exists()) {
                        dir.createDirectories()
                        val part = dir.resolve(main.fileName.toString() + ".part")
                        zf.getInputStream(entry).use { Files.copy(it, part, StandardCopyOption.REPLACE_EXISTING) }
                        Files.move(part, main, StandardCopyOption.REPLACE_EXISTING)
                    }
                    val (header, sections) = main.inputStream().use(::buildSectionIndex)
                    val items = zf.entries().asSequence().filterNot { it.isDirectory }
                        .map { ZipItem(it.name, it.size) }.toList()
                    BugReportFile(zip, mainName, main, header, sections, items)
                }
            } catch (e: ZipException) {
                throw NotABugReport()
            } catch (e: EOFException) {
                throw NotABugReport()
            }
        }

        /**
         * Zip entry [name] of [zip] as a file in [dir] under its path in the zip ([extractedPath]), copied out unless it
         * is already there (through a `.part` file, so a copy cut short is never taken for a whole one). Throws if there
         * is no such entry.
         */
        suspend fun extractOnce(zip: Path, name: String, dir: Path): Path = withContext(Dispatchers.IO) {
            val target = extractedPath(dir, name)
            if (target.exists()) return@withContext target
            target.parent.createDirectories()
            ZipFile(zip.toFile()).use { zf ->
                val entry = zf.getEntry(name) ?: throw NoSuchElementException("No entry $name in ${zip.fileName}")
                val part = target.resolveSibling(target.fileName.toString() + ".part")
                zf.getInputStream(entry).use { Files.copy(it, part, StandardCopyOption.REPLACE_EXISTING) }
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
            }
            target
        }

        /**
         * The name of [zip]'s folder in the cache: its path, modified time and size, hashed (the size tells apart two
         * saves under one name within one modified-time tick). Throws if [zip] is gone.
         */
        internal fun cacheKey(zip: Path): String {
            val id = "${zip.toAbsolutePath().normalize()}|${zip.getLastModifiedTime().toMillis()}|${Files.size(zip)}"
            return MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Where zip entry [name] goes under [dir]: its path in the zip, so entries with the same file name in different
 * folders never share a file. Each part is made safe (empty and `.` parts dropped, `..` and characters a file system
 * refuses replaced by `_`), so the result always stays inside [dir]; an entry that leaves nothing is refused.
 */
internal fun extractedPath(dir: Path, name: String): Path {
    val parts = name.split('/', '\\')
        .filter { it.isNotEmpty() && it != "." }
        .map { part -> if (part == "..") "_" else part.replace(unsafeNameChars, "_") }
    require(parts.isNotEmpty()) { "Not a file entry: $name" }
    val base = dir.toAbsolutePath().normalize()
    val target = parts.fold(base) { path, part -> path.resolve(part) }.normalize()
    check(target.startsWith(base) && target != base) { "Entry $name leaves its folder" }
    return target
}

private val unsafeNameChars = Regex("[:*?\"<>|\\u0000-\\u001f]")

/** One line of the main text with the byte offset where it starts. */
data class OffsetLine(val offset: Long, val text: String)

/**
 * Splits at most [limit] bytes of [input] on `\n` through a 64 KB chunk buffer. [start] is the absolute offset of
 * the first byte. Only complete lines are decoded, so a multi-byte character split across chunks stays whole.
 */
private class OffsetLineReader(private val input: InputStream, start: Long, private var limit: Long) {
    private val buf = ByteArray(64 * 1024)
    private var pos = 0
    private var lim = 0
    private var offset = start
    private val carry = java.io.ByteArrayOutputStream()

    private fun fill(): Boolean {
        if (limit <= 0) return false
        val n = input.read(buf, 0, minOf(buf.size.toLong(), limit).toInt())
        if (n <= 0) return false
        limit -= n
        pos = 0
        lim = n
        return true
    }

    fun next(): OffsetLine? {
        carry.reset()
        while (true) {
            if (pos == lim && !fill()) break
            var i = pos
            while (i < lim && buf[i] != NL) i++
            if (i < lim) {
                val line = if (carry.size() == 0) {
                    lineAt(buf, pos, i - pos, consumed = i - pos + 1L)
                } else {
                    carry.write(buf, pos, i - pos)
                    val bytes = carry.toByteArray()
                    lineAt(bytes, 0, bytes.size, consumed = bytes.size + 1L)
                }
                pos = i + 1
                return line
            }
            carry.write(buf, pos, lim - pos)
            pos = lim
        }
        if (carry.size() == 0) return null
        val bytes = carry.toByteArray()
        return lineAt(bytes, 0, bytes.size, consumed = bytes.size.toLong())
    }

    private fun lineAt(bytes: ByteArray, from: Int, len: Int, consumed: Long): OffsetLine {
        val n = if (len > 0 && bytes[from + len - 1] == CR) len - 1 else len
        val line = OffsetLine(offset, String(bytes, from, n, Charsets.UTF_8))
        offset += consumed
        return line
    }

    private companion object {
        const val NL = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
    }
}

/** Reads at most [limit] bytes of [source]. */
private class BoundedInputStream(source: InputStream, private var limit: Long) : FilterInputStream(source) {
    override fun read(): Int {
        if (limit <= 0) return -1
        return super.read().also { if (it >= 0) limit-- }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (limit <= 0) return -1
        val n = super.read(b, off, minOf(len.toLong(), limit).toInt())
        if (n > 0) limit -= n
        return n
    }
}
