package com.programmersbox.scrcpyviewer.open

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.receiveAsFlow
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readLines
import kotlin.io.path.writeLines

/** The repro files among the app's launch arguments: what Explorer and Linux file managers pass on a double-click. */
fun reproArgs(args: Array<String>): List<Path> = args.mapNotNull { arg ->
    runCatching { Paths.get(arg) }.getOrNull()
        ?.takeIf { it.extension.equals("vwrrepro", ignoreCase = true) && it.isRegularFile() }
        ?.toAbsolutePath()?.normalize()
}

/**
 * Hands files opened from the OS to the copy of the app that is already running.
 *
 * Windows and Linux start a new process for each double-clicked file (macOS sends the running app an event instead).
 * The running copy [claim]s a lock file in [inbox] and [watch]es it; a new copy started with files sees the lock is
 * taken, writes their paths as one `*.open` file there, and exits. The lock goes with the process, so a crashed copy
 * never leaves a stale claim behind.
 */
class OpenFileHandoff(private val inbox: Path, private val pollMs: Long = 300) {
    private val lockFile = inbox.resolve("running.lock")
    private var held: Pair<FileChannel, FileLock>? = null

    /** Takes the lock for this run; false when another copy holds it. */
    fun claim(): Boolean {
        if (held != null) return true
        val lock = tryLock() ?: return false
        held = lock
        return true
    }

    /** Leaves [files] for the running copy. False, leaving nothing, when no copy is running. */
    fun handOff(files: List<Path>): Boolean {
        if (files.isEmpty()) return false
        tryLock()?.let { (channel, lock) ->
            lock.release()
            channel.close()
            return false
        }
        val name = UUID.randomUUID().toString()
        val part = inbox.resolve("$name.part")
        part.writeLines(files.map { it.toString() })
        Files.move(part, inbox.resolve("$name.open"), StandardCopyOption.ATOMIC_MOVE)
        return true
    }

    /** Reads each handoff once, oldest first, and passes its files to [onOpen]. */
    fun watch(scope: CoroutineScope, onOpen: (Path) -> Unit): Job = scope.launch(Dispatchers.IO) {
        while (isActive) {
            val pending = runCatching { inbox.listDirectoryEntries("*.open") }.getOrDefault(emptyList())
                .sortedBy { runCatching { Files.getLastModifiedTime(it) }.getOrNull() }
            for (handoff in pending) {
                val lines = runCatching { handoff.readLines() }.getOrDefault(emptyList())
                runCatching { Files.deleteIfExists(handoff) }
                lines.filter { it.isNotBlank() }.map { Paths.get(it) }.filter { it.isRegularFile() }.forEach(onOpen)
            }
            delay(pollMs)
        }
    }

    private fun tryLock(): Pair<FileChannel, FileLock>? {
        Files.createDirectories(inbox)
        val channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val lock = try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null // This process holds it already (another handoff in the same app, as in tests).
        }
        if (lock == null) channel.close()
        return lock?.let { channel to it }
    }
}

/**
 * Repro files the OS asked this copy to open: from its launch arguments, from a second copy ([OpenFileHandoff]), and
 * on macOS from Finder's open event, which can come before the app has built its windows. Collect once.
 */
object OsOpenedFiles {
    private val pending = kotlinx.coroutines.channels.Channel<Path>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    val files: kotlinx.coroutines.flow.Flow<Path> = pending.receiveAsFlow()

    fun offer(file: Path) {
        pending.trySend(file)
    }

    /**
     * Finder sends a double-clicked file to the running app as an open event, not as an argument. Nucleus' Tao
     * backend passes it on as a `file:` deep link ([dev.nucleusframework.application.NucleusApplicationScope.onDeepLink]).
     */
    fun offerUri(uri: java.net.URI) {
        if (!uri.scheme.equals("file", ignoreCase = true)) return
        val path = runCatching { Paths.get(uri) }.getOrNull() ?: return
        reproArgs(arrayOf(path.toString())).forEach(::offer)
    }
}
