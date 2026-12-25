package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.deleteEntry
import com.programmersbox.scrcpyviewer.emulator.deleteTree
import com.programmersbox.scrcpyviewer.emulator.isLink
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipException
import kotlin.io.path.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface InstallStep {
    data class Downloading(val bytes: Long, val total: Long) : InstallStep
    data object Unpacking : InstallStep
}

/**
 * [Busy]: another install, maybe by another copy of the app, is running in the same SDK. [OtherFiles]: where the package
 * goes is a folder of the user's own, [InstallException.folder].
 */
enum class InstallProblem { Offline, Damaged, DiskFull, Busy, OtherFiles, Other }

/** An install that failed and left the SDK as it was. */
class InstallException(val problem: InstallProblem, cause: Throwable? = null, val folder: Path? = null) :
    IOException(problem.name, cause)

/** The app's own folder in an SDK. A download is on the same disk there, so the last step is only a move. */
private const val HOME = ".scrcpy-vwr"
private const val LOCK = "lock"
private const val PREVIOUS = "previous"

/** What [PREVIOUS] is called once it has a replacement, and is only there to be deleted. */
private const val REPLACED = "replaced"
private val installFolder = Regex("install-[0-9a-f-]{36}")

/** Often enough to look smooth. */
private const val PROGRESS_NANOS = 100_000_000L

private const val RETRY_MILLIS = 200L

/** 5 seconds. */
private const val MOVE_TRIES = 25

/** 2 seconds: enough for a [PackageInstaller.deleteLeftovers] to finish, which takes the same lock. */
private const val LOCK_TRIES = 10

/** With less left than this, a write that failed is taken to have failed for lack of space. */
private const val FULL_BYTES = 64L * 1024 * 1024

/** The [HOME] folders this process holds the lock of. */
private val heldHere = ConcurrentHashMap.newKeySet<Path>()

/**
 * Installs Android versions and tools into an SDK that Android Studio and other copies of the app use too. Everything is
 * prepared in a folder of its own inside [HOME] and checked there, then moved into place, so a cancel or a failure leaves
 * the SDK as it was. [freeSpace] is what is left on the disk of a folder, and [os] the system that the tools are for.
 */
class PackageInstaller internal constructor(
    private val client: HttpClient,
    private val freeSpace: (Path) -> Long,
    private val disk: Disk,
    private val os: OpenPlatform = OpenPlatform.current(),
) {
    constructor(client: HttpClient, freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace }) :
        this(client, freeSpace, Disk())

    /**
     * Downloads [pkg] and installs it at [target], its own folder in [sdkRoot]. Returns at once when what is installed there
     * will do: any revision of an image, or the same or a newer one of a tool. Throws an [InstallException] when it fails. A
     * cancel waits until everything temporary is deleted; one that comes after the last step leaves the package installed.
     *
     * [beforeReplace] is only called to replace a tool, even an incomplete one, since that can be running too. It is called
     * once the new package is ready, and must call `move`, which replaces the old one. It may wait first, until nothing uses
     * that, and is still in charge when it has to go back. Without it, the old one is replaced at once.
     * [onStep] is called on a background thread.
     */
    suspend fun install(
        pkg: RemotePackage,
        sdkRoot: Path,
        target: Path,
        // Not "= { it() }": the Kotlin 2.4.21 compiler crashes on that when only tests leave it out.
        beforeReplace: (suspend (move: suspend () -> Unit) -> Unit)? = null,
        onStep: (InstallStep) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val made = mutableListOf<Path>()
        try {
            val kind = ownKind(pkg, sdkRoot, target, os)
            if (kind.hasAtLeast(pkg.revision, sdkRoot)) return@withContext
            val home = sdkRoot.resolve(HOME)
            refuseLinks(home, sdkRoot)
            refuseLinks(target, sdkRoot)
            refuseOtherFiles(kind, sdkRoot)
            makeFolders(home, made)
            val context = currentCoroutineContext()
            val lock = waitForLock(home) { context.ensureActive() } ?: throw InstallException(InstallProblem.Busy)
            lock.use {
                // First, since they take up space, and what one puts back may do.
                deleteInstallFolders(sdkRoot)
                // The one that held the lock may have installed the same package.
                if (!kind.hasAtLeast(pkg.revision, sdkRoot)) installLocked(pkg, kind, sdkRoot, beforeReplace ?: { it() }, onStep)
            }
        } catch (e: Exception) {
            // Only empty ones go. Once the lock was there, its file stays and keeps them.
            made.asReversed().forEach { runCatching { Files.delete(it) } }
            // A cancel can also surface as an error of the connection it closed.
            currentCoroutineContext().ensureActive()
            throw e as? InstallException ?: InstallException(problemOf(e), e)
        }
    }

    private suspend fun installLocked(
        pkg: RemotePackage,
        kind: PackageKind,
        sdkRoot: Path,
        beforeReplace: suspend (move: suspend () -> Unit) -> Unit,
        onStep: (InstallStep) -> Unit,
    ) {
        val folder = sdkRoot.resolve(HOME).resolve("install-${UUID.randomUUID()}")
        // Checked again when the real size is known.
        requireSpace(sdkRoot, kind.spaceFactor * pkg.size)
        val context = currentCoroutineContext()
        try {
            Files.createDirectory(folder)
            val zip = folder.resolve("image.zip")
            download(pkg, sdkRoot, zip, onStep)
            onStep(InstallStep.Unpacking)
            requireSpace(sdkRoot, unpackedSize(zip))
            val ready = onDisk(sdkRoot) { unpack(zip, folder.resolve("unpacked"), disk) { context.ensureActive() } }
            requirePackage(ready, kind)
            // Last, as it is what makes Android Studio take a folder for a package.
            onDisk(sdkRoot) { writePackageXml(pkg, ready.resolve("package.xml")) }
            // A power cut must not leave a version that is listed but has empty files.
            Files.walk(ready).use { it.toList() }.filter { Files.isDirectory(it) }.forEach(::forceFolder)
            context.ensureActive()
            val move = Move(ready, folder, sdkRoot, kind, pkg.revision) { context.ensureActive() }
            if (kind.program != null && exists(kind.folderIn(sdkRoot)) && !kind.hasAtLeast(pkg.revision, sdkRoot)) {
                var moved = false
                beforeReplace {
                    context.ensureActive()
                    moveIn(move)
                    moved = true
                }
                check(moved) { "The new package was never moved in" }
            } else {
                moveIn(move)
            }
        } finally {
            cleanUp(folder, sdkRoot)
        }
    }

    /** Throws when [ready], as unpacked, isn't a package of [kind] that works. */
    private fun requirePackage(ready: Path, kind: PackageKind) {
        if (kind.topFolder.let { it != null && it != ready.name }) throw ZipException("Not ${kind.topFolder}: ${ready.name}")
        for (name in kind.neededFiles) if (!hasContent(ready.resolve(name))) throw ZipException("No $name")
        // Windows has no such thing, and its zips don't say.
        val program = kind.program?.takeIf { os != OpenPlatform.Windows } ?: return
        if (!Files.isExecutable(ready.resolve(program))) throw ZipException("$program can't be executed")
    }

    /** A free space that can't be read doesn't block. */
    private fun requireSpace(sdkRoot: Path, needed: Long) {
        val free = runCatching { freeSpace(sdkRoot) }.getOrNull() ?: return
        if (free < needed) throw InstallException(InstallProblem.DiskFull)
    }

    private fun writePackageXml(pkg: RemotePackage, file: Path) {
        val options = arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        FileChannel.open(file, *options).use { out ->
            disk.write(file, out, ByteBuffer.wrap(packageXml(pkg).encodeToByteArray()))
            disk.force(file, out)
        }
    }

    /** Makes the names in [folder] last through a power cut. Best effort: Windows can't open a folder for this. */
    private fun forceFolder(folder: Path) {
        runCatching { FileChannel.open(folder, StandardOpenOption.READ).use { disk.force(folder, it) } }
    }

    /**
     * Runs a write to the SDK's disk, whose errors would otherwise pass for the connection's. The system's message comes in
     * the user's language, so the space left right then also tells a full disk. A bad zip is never one.
     */
    private inline fun <T> onDisk(sdkRoot: Path, write: () -> T): T = try {
        write()
    } catch (e: IOException) {
        val full = e !is ZipException &&
            (isDiskFull(e) || runCatching { freeSpace(sdkRoot) }.getOrDefault(Long.MAX_VALUE) < FULL_BYTES)
        throw InstallException(if (full) InstallProblem.DiskFull else InstallProblem.Other, e)
    }

    /**
     * Failures to write [zip], and wrong answers, are sorted where they happen. Anything else is the connection's, and
     * comes in many types: a refused certificate (a login page in between) is not even an [IOException].
     */
    private suspend fun download(pkg: RemotePackage, sdkRoot: Path, zip: Path, onStep: (InstallStep) -> Unit) {
        try {
            client.prepareGet(pkg.url).execute { response ->
                if (!response.status.isSuccess()) {
                    val problem = if (response.status.isNetworks()) InstallProblem.Offline else InstallProblem.Other
                    throw InstallException(problem, IOException("HTTP ${response.status.value}"))
                }
                save(response, pkg, sdkRoot, zip, onStep)
            }
        } catch (e: InstallException) {
            throw e
        } catch (e: Exception) {
            throw InstallException(InstallProblem.Offline, e)
        }
    }

    private suspend fun save(
        response: HttpResponse,
        pkg: RemotePackage,
        sdkRoot: Path,
        zip: Path,
        onStep: (InstallStep) -> Unit,
    ) {
        val channel = response.bodyAsChannel()
        val sha1 = MessageDigest.getInstance("SHA-1")
        var total = 0L
        var reported: Long? = null
        onDisk(sdkRoot) { FileChannel.open(zip, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE) }.use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = channel.readAvailable(buffer, 0, buffer.size)
                if (n == -1) break
                if (n == 0) continue
                total += n
                // Never write more than listed: a wrong or endless body can't fill the disk.
                if (total > pkg.size) throw InstallException(InstallProblem.Damaged, IOException("Longer than listed"))
                onDisk(sdkRoot) { disk.write(zip, out, ByteBuffer.wrap(buffer, 0, n)) }
                sha1.update(buffer, 0, n)
                val now = System.nanoTime()
                if (total == pkg.size || reported.let { it == null || now - it >= PROGRESS_NANOS }) {
                    reported = now
                    onStep(InstallStep.Downloading(total, pkg.size))
                }
            }
            onDisk(sdkRoot) { out.close() }
        }
        // A connection lost between two reads ends the body without throwing.
        channel.closedCause?.let { throw it }
        if (total < (response.contentLength() ?: 0)) throw EOFException("The connection closed early")
        if (total != pkg.size || sha1.digest().toHexString() != pkg.sha1) {
            throw InstallException(InstallProblem.Damaged, IOException("The size or SHA-1 isn't the listed one"))
        }
    }

    /** Puts [ready] in place in [sdkRoot]. What is in the way goes into [folder]. */
    private class Move(
        val ready: Path,
        val folder: Path,
        val sdkRoot: Path,
        val kind: PackageKind,
        val revision: Revision,
        val ensureActive: () -> Unit,
    )

    /**
     * Something older or incomplete that is in the way is moved into the install's folder first, and goes back when this
     * fails; [cleanUp] deletes it, or tries again. The user's own files are never moved. One that will do and appeared
     * meanwhile is kept, and ours isn't needed.
     */
    private fun moveIn(new: Move) {
        val sdkRoot = new.sdkRoot
        if (new.kind.hasAtLeast(new.revision, sdkRoot)) return
        val target = new.kind.folderIn(sdkRoot)
        val previous = new.folder.resolve(PREVIOUS)
        refuseLinks(target, sdkRoot)
        // Again: what is moved aside is deleted later.
        refuseOtherFiles(new.kind, sdkRoot)
        val parents = generateSequence(target.parent) { it.parent }.take(new.kind.folder.size).toList()
        val made = mutableListOf<Path>()
        try {
            for (folder in parents.asReversed() + new.kind.emptyFolders.map(sdkRoot::resolve)) {
                if (exists(folder)) continue
                Files.createDirectory(folder)
                made.add(folder)
            }
            if (exists(target)) {
                // Its path in the SDK is kept, so that it can be put back even after a crash.
                val aside = new.kind.folderIn(previous)
                Files.createDirectories(aside.parent)
                move(target, aside, new.ensureActive)
            }
            move(new.ready, target, new.ensureActive)
        } catch (e: Exception) {
            if (new.kind.hasAtLeast(new.revision, sdkRoot)) return
            // Now, while the caller still keeps others from using it.
            if (exists(previous)) runCatching { putBack(previous, sdkRoot) }
            // One that something else has used since isn't empty, and stays.
            made.asReversed().forEach { runCatching { Files.delete(it) } }
            throw e
        }
        // Before what was moved aside is deleted.
        parents.forEach(::forceFolder)
    }

    /**
     * Moves [from] to [to], for a few seconds if need be: Windows refuses while a virus scanner or the search has a file in
     * it open, as they do with new files. [ensureActive] is called between tries, and stops them by throwing.
     */
    private fun move(from: Path, to: Path, ensureActive: () -> Unit = {}) {
        for (attempt in 1..MOVE_TRIES) {
            try {
                return disk.move(from, to)
            } catch (e: FileSystemException) {
                // Java has no type for "in use": it is one of these two. The others say what is really wrong.
                val inUse = e is AccessDeniedException || e.javaClass == FileSystemException::class.java
                if (!inUse || isDiskFull(e) || exists(to) || attempt == MOVE_TRIES) throw e
            }
            disk.pause(RETRY_MILLIS)
            ensureActive()
        }
    }

    private fun waitForLock(home: Path, ensureActive: () -> Unit): Closeable? {
        repeat(LOCK_TRIES) {
            takeLock(home)?.let { return it }
            disk.pause(RETRY_MILLIS)
            ensureActive()
        }
        return takeLock(home)
    }

    /**
     * Deletes an install's [folder], but never something it moved aside that has no replacement: that goes back. One that has
     * is renamed first, so that what a delete cut short leaves of it never passes for the whole.
     */
    private fun cleanUp(folder: Path, sdkRoot: Path) {
        runCatching {
            val previous = folder.resolve(PREVIOUS)
            Files.list(folder).use { it.toList() }.filter { it != previous }.forEach { runCatching { deleteEntry(it) } }
            if (exists(previous)) {
                putBack(previous, sdkRoot)
                if (packagesIn(previous, os).isNotEmpty()) {
                    move(previous, folder.resolve(REPLACED))
                    forceFolder(folder)
                }
            }
            deleteTree(folder)
        }
    }

    /** Throws when something in [previous] has to stay there. */
    private fun putBack(previous: Path, sdkRoot: Path) {
        for (kind in packagesIn(previous, os)) {
            if (kind.isComplete(sdkRoot)) {
                if (kind.canReplace(previous)) continue
                throw IOException("Not Google's: ${kind.folderIn(previous)}")
            }
            val target = kind.folderIn(sdkRoot)
            // Kept until that is gone or complete. Nothing says which of the two is worth more.
            if (exists(target)) throw IOException("Something else is at $target")
            refuseLinks(target, sdkRoot)
            Files.createDirectories(target.parent)
            move(kind.folderIn(previous), target)
        }
    }

    /**
     * Deletes what installs left in [sdkRoot] when the app was killed. Does nothing while an install is running there, in
     * this copy of the app or another. Returns whether there was something, so the SDK may have changed.
     */
    fun deleteLeftovers(sdkRoot: Path): Boolean = runCatching {
        val home = sdkRoot.resolve(HOME)
        if (!exists(home)) return false
        refuseLinks(home, sdkRoot)
        takeLock(home)?.use { deleteInstallFolders(sdkRoot) } == true
    }.getOrDefault(false)

    /** Only for the one that holds the lock: any install folder is then a leftover. */
    private fun deleteInstallFolders(sdkRoot: Path): Boolean {
        val leftovers = Files.list(sdkRoot.resolve(HOME)).use { it.toList() }
            .filter { installFolder.matches(it.name) && Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) && !isLink(it) }
        leftovers.forEach { cleanUp(it, sdkRoot) }
        return leftovers.isNotEmpty()
    }
}

/** What [packages] take while they are installed: 3 times an image's zip (itself, and twice that unpacked), 4 times a tool's. */
internal fun installSpace(packages: List<RemotePackage>): Long = packages.sumOf { (if (it.isTool) 4 else 3) * it.size }

/** [installSpace], and 4 GB for the files a new emulator makes when it runs. */
internal fun spaceNeeded(packages: List<RemotePackage>): Long = installSpace(packages) + 4L * 1024 * 1024 * 1024

/** Refuses any [target] but the folder [pkg]'s path names: the SDK holds much that isn't ours. */
private fun ownKind(pkg: RemotePackage, sdkRoot: Path, target: Path, os: OpenPlatform): PackageKind {
    val kind = packageKind(pkg.path, os) ?: throw IOException("Neither a system image nor a tool: ${pkg.path}")
    val own = kind.folderIn(sdkRoot)
    if (own.toAbsolutePath() != target.toAbsolutePath()) throw IOException("${pkg.path} doesn't belong at $target")
    return kind
}

/** Makes [folder] and what is missing above it, and adds each to [made] as soon as it is there. */
private fun makeFolders(folder: Path, made: MutableList<Path>) {
    val missing = generateSequence(folder.toAbsolutePath()) { it.parent }.takeWhile { !Files.isDirectory(it) }.toList()
    for (next in missing.asReversed()) {
        try {
            Files.createDirectory(next)
            made.add(next)
        } catch (e: FileAlreadyExistsException) {
            // Another program may have been faster.
            if (!Files.isDirectory(next)) throw e
        }
    }
}

/** Throws when [path], or a folder between it and [sdkRoot], is a link or a file: writing there could land anywhere. */
private fun refuseLinks(path: Path, sdkRoot: Path) {
    val root = sdkRoot.toAbsolutePath()
    generateSequence(path.toAbsolutePath()) { it.parent }.takeWhile { it != root }.filter(::exists).forEach {
        if (isLink(it) || !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS)) throw IOException("$it is not a plain folder")
    }
}

/** Throws when the folder that [kind] goes to is the user's own, and only has the same name. */
private fun refuseOtherFiles(kind: PackageKind, sdkRoot: Path) {
    if (!kind.canReplace(sdkRoot)) throw InstallException(InstallProblem.OtherFiles, folder = kind.folderIn(sdkRoot))
}

/** The lock of [home], or null while an install holds it. The file stays: deleting it would let two hold "the" lock. */
private fun takeLock(home: Path): Closeable? {
    val key = home.toRealPath()
    // Asked before the file is opened: on macOS and Linux, closing it again would end the lock this process has on it.
    if (!heldHere.add(key)) return null
    var channel: FileChannel? = null
    var taken = false
    try {
        channel = FileChannel.open(
            home.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS,
        )
        taken = channel.tryLock() != null
    } catch (_: OverlappingFileLockException) {
        // Held in this process by a class loaded a second time.
    } finally {
        if (!taken) {
            runCatching { channel?.close() }
            heldHere.remove(key)
        }
    }
    if (!taken) return null
    return Closeable {
        runCatching { channel?.close() }
        heldHere.remove(key)
    }
}

/** An answer from something between here and Google: a login page, a proxy or a gateway. */
private fun HttpStatusCode.isNetworks(): Boolean = value in 300..399 || value in setOf(407, 408, 502, 503, 504, 511)

/**
 * A zip that is refused is [InstallProblem.Other], not [InstallProblem.Damaged]: its hash was right, so another download
 * would end the same way.
 */
private fun problemOf(e: Exception): InstallProblem = if (isDiskFull(e)) InstallProblem.DiskFull else InstallProblem.Other

/** Best effort: Java has no type for it, only the system's message. */
internal fun isDiskFull(e: Throwable): Boolean {
    val message = e.message.orEmpty().lowercase()
    return e is IOException && listOf("no space left", "not enough space", "disk full").any { it in message }
}
