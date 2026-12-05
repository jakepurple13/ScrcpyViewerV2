package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime

/** Copying entries out of a report zip into its cache folder; bug reports and the traces library share it. */
object ReportZip {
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
    fun cacheKey(zip: Path): String {
        val id = "${zip.toAbsolutePath().normalize()}|${zip.getLastModifiedTime().toMillis()}|${Files.size(zip)}"
        return MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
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
