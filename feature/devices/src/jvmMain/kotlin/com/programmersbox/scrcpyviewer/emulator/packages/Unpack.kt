package com.programmersbox.scrcpyviewer.emulator.packages

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE
import java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE
import java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** What Windows takes for a device, whatever the extension. */
private val deviceName = Regex("""(con|prn|aux|nul|com[1-9]|lpt[1-9]) *(\..*)?""", RegexOption.IGNORE_CASE)

/**
 * Unpacks [zip] into the new folder [into] and returns the single top folder. A [ZipException] when the zip is broken,
 * names a file outside that folder, or doesn't hold what its directory lists. Names are all checked before anything is
 * written. A file the zip marks as a program can be executed. Every file is on disk for good when this returns.
 * [ensureActive] is called often, and stops the work by throwing.
 */
internal fun unpack(zip: Path, into: Path, disk: Disk = Disk(), ensureActive: () -> Unit): Path = ZipFile(zip.toFile()).use { file ->
    val entries = file.entries().toList()
    val top = entries.map(::topFolder).distinct().singleOrNull() ?: throw ZipException("Not one top folder")
    val programs = executables(zip)
    Files.createDirectories(into)
    for (entry in entries) {
        ensureActive()
        try {
            val target = into.resolve(entry.name)
            if (entry.isDirectory) {
                Files.createDirectories(target)
            } else {
                Files.createDirectories(target.parent)
                val program = entry.name in programs
                file.getInputStream(entry).use { writeEntry(entry, it, target, program, disk, ensureActive) }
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
 * the folder it is unpacked into: `..`, an absolute path or a drive. Windows also ignores dots and spaces at the end, and
 * opens a device for some names. All are refused everywhere, so that a zip works on every system or on none.
 */
private fun topFolder(entry: ZipEntry): String {
    val parts = entry.name.removeSuffix("/").split('/')
    val unsafe = entry.name.any { it == '\\' || it == ':' || it < ' ' } ||
        parts.any { it.isEmpty() || it.endsWith('.') || it.endsWith(' ') || deviceName.matches(it) }
    if (unsafe) throw ZipException("Unsafe name: ${entry.name}")
    if (parts.size == 1 && !entry.isDirectory) throw ZipException("Not in a folder: ${entry.name}")
    return parts.first()
}

private fun writeEntry(
    entry: ZipEntry,
    input: InputStream,
    target: Path,
    program: Boolean,
    disk: Disk,
    ensureActive: () -> Unit,
) {
    var total = 0L
    FileChannel.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            ensureActive()
            val n = input.read(buffer)
            if (n == -1) break
            total += n
            if (total > entry.size) break
            disk.write(target, out, ByteBuffer.wrap(buffer, 0, n))
        }
        if (program) makeExecutable(target)
        disk.force(target, out)
    }
    if (total != entry.size) throw ZipException("Not the size listed: ${entry.name}")
}

/** Only the execute bits are taken from a zip: never setuid, and nothing that lets others write. */
private fun makeExecutable(file: Path) {
    if ("posix" !in file.fileSystem.supportedFileAttributeViews()) return
    val execute = setOf(OWNER_EXECUTE, GROUP_EXECUTE, OTHERS_EXECUTE)
    Files.setPosixFilePermissions(file, Files.getPosixFilePermissions(file) + execute)
}
