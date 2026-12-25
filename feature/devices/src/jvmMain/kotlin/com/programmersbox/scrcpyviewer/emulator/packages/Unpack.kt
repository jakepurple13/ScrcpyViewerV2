package com.programmersbox.scrcpyviewer.emulator.packages

import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Unpacks [zip] into the new folder [into] and returns the single top folder. A [ZipException] when the zip is broken,
 * names a file outside that folder, or doesn't hold what its directory lists. Names are all checked before anything is
 * written. [ensureActive] is called often, and stops the work by throwing.
 */
internal fun unpack(zip: Path, into: Path, ensureActive: () -> Unit): Path = ZipFile(zip.toFile()).use { file ->
    val entries = file.entries().toList()
    val top = entries.map(::topFolder).distinct().singleOrNull() ?: throw ZipException("Not one top folder")
    Files.createDirectories(into)
    for (entry in entries) {
        ensureActive()
        try {
            val target = into.resolve(entry.name)
            if (entry.isDirectory) {
                Files.createDirectories(target)
            } else {
                Files.createDirectories(target.parent)
                file.getInputStream(entry).use { writeEntry(entry, it, target, ensureActive) }
            }
        } catch (e: FileAlreadyExistsException) {
            throw ZipException("Listed twice: ${entry.name}").initCause(e)
        } catch (e: InvalidPathException) {
            throw ZipException("Not a file name: ${entry.name}").initCause(e)
        }
    }
    into.resolve(top)
}

/** What [zip] takes on disk once unpacked, as its directory says. [unpack] holds it to that. */
internal fun unpackedSize(zip: Path): Long = ZipFile(zip.toFile()).use { file ->
    file.entries().asSequence().fold(0L) { total, entry ->
        (total + entry.size).also { if (entry.size < 0 || it < 0) throw ZipException("Impossible size: ${entry.name}") }
    }
}

/**
 * The first folder of [entry]'s name. A [ZipException] for a file outside any folder, and for a name that could leave
 * the folder it is unpacked into: `..`, an absolute path or a drive. Windows also ignores dots and spaces at the end.
 */
private fun topFolder(entry: ZipEntry): String {
    val parts = entry.name.removeSuffix("/").split('/')
    val unsafe = entry.name.any { it == '\\' || it == ':' || it < ' ' } ||
        parts.any { it.isEmpty() || it.endsWith('.') || it.endsWith(' ') }
    if (unsafe) throw ZipException("Unsafe name: ${entry.name}")
    if (parts.size == 1 && !entry.isDirectory) throw ZipException("Not in a folder: ${entry.name}")
    return parts.first()
}

private fun writeEntry(entry: ZipEntry, input: InputStream, target: Path, ensureActive: () -> Unit) {
    var total = 0L
    Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            ensureActive()
            val n = input.read(buffer)
            if (n == -1) break
            total += n
            if (total > entry.size) break
            out.write(buffer, 0, n)
        }
    }
    if (total != entry.size) throw ZipException("Not the size listed: ${entry.name}")
}
