package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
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

    /** First section whose title starts with [title], ignoring case. */
    fun section(title: String): Section? = sections.firstOrNull { it.title.startsWith(title, ignoreCase = true) }

    /** The `DUMP OF SERVICE` block for [service], or null if the report has none. */
    fun dumpsys(service: String): Section? = sections.firstOrNull { it.title.equals("DUMPSYS $service", ignoreCase = true) }

    /** Lines of [s]. Reads the range up front, so the sequence stays valid after [close]. */
    fun lines(s: Section): Sequence<String> = text(s).lineSequence()

    /** All of [s] as one string. */
    fun text(s: Section): String {
        val size = (s.end - s.start).coerceAtLeast(0)
        require(size <= Int.MAX_VALUE) { "Section too large to read at once: ${s.title}" }
        val bytes = ByteArray(size.toInt())
        synchronized(raf) {
            raf.seek(s.start)
            raf.readFully(bytes)
        }
        return bytes.toString(Charsets.UTF_8).removeSuffix("\n")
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
