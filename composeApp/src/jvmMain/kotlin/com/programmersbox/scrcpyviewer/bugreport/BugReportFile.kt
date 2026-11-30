package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.RandomAccessFile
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
    private val mainPath: Path,
    val header: ReportHeader,
    val sections: List<Section>,
    val items: List<ZipItem>,
) : AutoCloseable {
    private val raf = RandomAccessFile(mainPath.toFile(), "r")

    /** Opens the cached main file for a line read; tests replace it to observe closing. */
    internal var openMain: () -> InputStream = { mainPath.inputStream() }

    /** Section titled exactly [title], else the first whose title starts with it; ignores case. */
    fun section(title: String): Section? =
        sections.firstOrNull { it.title.equals(title, ignoreCase = true) }
            ?: sections.firstOrNull { it.title.startsWith(title, ignoreCase = true) }

    /** The `DUMP OF SERVICE` block for [service], or null if the report has none. */
    fun dumpsys(service: String): Section? = sections.firstOrNull { it.title.equals("DUMPSYS $service", ignoreCase = true) }

    /**
     * Lazily reads the lines of [s] from the extracted file, without loading the range into memory.
     * Each iteration opens its own stream. The stream closes only after the sequence is fully consumed:
     * stopping early with `first()` or `take()` leaves it open until garbage collection.
     * For partial reads use [useLines], which always closes the stream.
     */
    fun lines(s: Section): Sequence<String> = sequence {
        openMain().use { input -> yieldAll(rangeLines(input, s)) }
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
            val src = BoundedInputStream(input, (s.end - s.start).coerceAtLeast(0)).buffered()
            var offset = s.start
            val buf = java.io.ByteArrayOutputStream()
            val seq = generateSequence {
                buf.reset()
                var read = 0L
                var sawAny = false
                while (true) {
                    val b = src.read()
                    if (b < 0) break
                    sawAny = true
                    read++
                    if (b == '\n'.code) break
                    buf.write(b)
                }
                if (!sawAny) null else {
                    val line = OffsetLine(offset, buf.toByteArray().toString(Charsets.UTF_8).removeSuffix("\r"))
                    offset += read
                    line
                }
            }.constrainOnce()
            block(seq)
        }

    private fun rangeLines(input: InputStream, s: Section): Sequence<String> {
        input.skipNBytes(s.start)
        val reader = BoundedInputStream(input, (s.end - s.start).coerceAtLeast(0)).bufferedReader(Charsets.UTF_8)
        return generateSequence { reader.readLine() }.constrainOnce()
    }

    /** All of [s] as one string. */
    fun text(s: Section): String {
        val size = (s.end - s.start).coerceAtLeast(0)
        require(size <= Int.MAX_VALUE) { "Section too large to read at once: ${s.title}" }
        val bytes = ByteArray(size.toInt())
        synchronized(raf) {
            raf.seek(s.start)
            raf.readFully(bytes)
        }
        return bytes.toString(Charsets.UTF_8).removeSuffix("\n").removeSuffix("\r")
    }

    /** Text of a small zip entry such as an ANR or tombstone; null if there is no such entry. */
    fun entryText(name: String): String? = ZipFile(zipPath.toFile()).use { zip ->
        zip.getEntry(name)?.let { zip.getInputStream(it).readBytes().toString(Charsets.UTF_8) }
    }

    /** Copies zip entry [name] into [dir] under its file name and returns the new path. */
    fun extract(name: String, dir: Path): Path {
        dir.createDirectories()
        val target = dir.resolve(name.substringAfterLast('/'))
        ZipFile(zipPath.toFile()).use { zip ->
            val entry = zip.getEntry(name) ?: throw NoSuchElementException("No entry $name in $zipPath")
            zip.getInputStream(entry).use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        }
        return target
    }

    override fun close() = raf.close()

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

        private fun cacheKey(zip: Path): String {
            val id = "${zip.toAbsolutePath().normalize()}|${zip.getLastModifiedTime().toMillis()}"
            return MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}

/** One line of the main text with the byte offset where it starts. */
data class OffsetLine(val offset: Long, val text: String)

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
