package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.deleteEntry
import com.programmersbox.scrcpyviewer.emulator.deleteTree
import com.programmersbox.scrcpyviewer.emulator.installedImages
import com.programmersbox.scrcpyviewer.emulator.isLink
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

/** [Busy]: another install, maybe by another copy of the app, is running in the same SDK. */
enum class InstallProblem { Offline, Damaged, DiskFull, Busy, Other }

/** An install that failed and left the SDK as it was. */
class InstallException(val problem: InstallProblem, cause: Throwable? = null) : IOException(problem.name, cause)

/** The app's own folder in an SDK. A download is on the same disk there, so the last step is only a move. */
private const val HOME = ".scrcpy-vwr"
private const val LOCK = "lock"
private const val PREVIOUS = "previous"
private const val IMAGES = "system-images"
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
 * Installs Android versions into an SDK that Android Studio and other copies of the app use too. Everything is prepared
 * in a folder of its own inside [HOME] and checked there, then moved into place, so a cancel or a failure leaves the SDK
 * as it was. [freeSpace] is what is left on the disk of a folder.
 */
class PackageInstaller internal constructor(
    private val client: HttpClient,
    private val freeSpace: (Path) -> Long,
    private val disk: Disk,
) {
    constructor(client: HttpClient, freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace }) :
        this(client, freeSpace, Disk())

    /**
     * Downloads [pkg] and installs it at [target], its own folder in [sdkRoot]. Returns at once when [target] is already
     * installed. Throws an [InstallException] when it fails. A cancel waits until everything temporary is deleted; one that
     * comes after the last step leaves the version installed. [onStep] is called on a background thread.
     */
    suspend fun install(pkg: RemotePackage, sdkRoot: Path, target: Path, onStep: (InstallStep) -> Unit) =
        withContext(Dispatchers.IO) {
            try {
                requireOwnFolder(pkg, sdkRoot, target)
                if (isInstalled(target, sdkRoot)) return@withContext
                val home = sdkRoot.resolve(HOME)
                refuseLinks(home, sdkRoot)
                refuseLinks(target, sdkRoot)
                Files.createDirectories(home)
                val context = currentCoroutineContext()
                val lock = waitForLock(home) { context.ensureActive() } ?: throw InstallException(InstallProblem.Busy)
                lock.use {
                    // The one that held the lock may have installed the same version.
                    if (!isInstalled(target, sdkRoot)) installLocked(pkg, sdkRoot, target, onStep)
                }
            } catch (e: Exception) {
                // A cancel can also surface as an error of the connection it closed.
                currentCoroutineContext().ensureActive()
                throw e as? InstallException ?: InstallException(problemOf(e), e)
            }
        }

    private suspend fun installLocked(pkg: RemotePackage, sdkRoot: Path, target: Path, onStep: (InstallStep) -> Unit) {
        val folder = sdkRoot.resolve(HOME).resolve("install-${UUID.randomUUID()}")
        // First, since they take up space.
        deleteInstallFolders(sdkRoot)
        // The zip, and twice that unpacked: more than any image needs. Checked again when the real size is known.
        requireSpace(sdkRoot, 3 * pkg.size)
        val context = currentCoroutineContext()
        try {
            Files.createDirectory(folder)
            val zip = folder.resolve("image.zip")
            download(pkg, sdkRoot, zip, onStep)
            onStep(InstallStep.Unpacking)
            requireSpace(sdkRoot, unpackedSize(zip))
            val ready = onDisk(sdkRoot) { unpack(zip, folder.resolve("unpacked"), disk) { context.ensureActive() } }
            for (name in listOf("system.img", "source.properties")) {
                if (!hasContent(ready.resolve(name))) throw ZipException("No $name")
            }
            // Last, as it is what makes Android Studio take a folder for a package.
            onDisk(sdkRoot) { writePackageXml(pkg, ready.resolve("package.xml")) }
            // A power cut must not leave a version that is listed but has empty files.
            Files.walk(ready).use { it.toList() }.filter { Files.isDirectory(it) }.forEach(::forceFolder)
            context.ensureActive()
            moveIn(ready, folder, sdkRoot, target) { context.ensureActive() }
        } finally {
            cleanUp(folder, sdkRoot)
        }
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

    /**
     * Moves [ready] to [target]. Something incomplete there is moved into [folder] first; [cleanUp] deletes it, or puts it
     * back when this fails. An install that appeared meanwhile is kept, and [ready] is not needed.
     */
    private fun moveIn(ready: Path, folder: Path, sdkRoot: Path, target: Path, ensureActive: () -> Unit) {
        if (isInstalled(target, sdkRoot)) return
        refuseLinks(target, sdkRoot)
        val made = mutableListOf<Path>()
        try {
            for (parent in listOf(target.parent.parent.parent, target.parent.parent, target.parent)) {
                if (Files.isDirectory(parent)) continue
                Files.createDirectory(parent)
                made.add(parent)
            }
            if (exists(target)) {
                // Its path in the SDK is kept, so that it can be put back even after a crash.
                val aside = folder.resolve(PREVIOUS).resolve(sdkRoot.resolve(IMAGES).relativize(target))
                Files.createDirectories(aside.parent)
                move(target, aside, ensureActive)
            }
            move(ready, target, ensureActive)
        } catch (e: Exception) {
            if (isInstalled(target, sdkRoot)) return
            // One that something else has used since isn't empty, and stays.
            made.asReversed().forEach { runCatching { Files.delete(it) } }
            throw e
        }
        // Before what was moved aside is deleted.
        generateSequence(target.parent) { it.parent }.take(4).forEach(::forceFolder)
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

    /** Deletes an install's [folder], but never something it moved aside that has no replacement: that goes back. */
    private fun cleanUp(folder: Path, sdkRoot: Path) {
        runCatching {
            val previous = folder.resolve(PREVIOUS)
            Files.list(folder).use { it.toList() }.filter { it != previous }.forEach { runCatching { deleteEntry(it) } }
            if (exists(previous)) putBack(previous, sdkRoot)
            deleteTree(folder)
        }
    }

    /** Throws when something in [previous] has to stay there. */
    private fun putBack(previous: Path, sdkRoot: Path) {
        val images = Files.walk(previous, 3).use { s -> s.filter { previous.relativize(it).nameCount == 3 }.toList() }
        for (image in images) {
            val target = sdkRoot.resolve(IMAGES).resolve(previous.relativize(image))
            if (isInstalled(target, sdkRoot)) continue
            // Kept until that is gone or complete. Nothing says which of the two is worth more.
            if (exists(target)) throw IOException("Something else is at $target")
            refuseLinks(target, sdkRoot)
            Files.createDirectories(target.parent)
            move(image, target)
        }
    }

    /**
     * Deletes what installs left in [sdkRoot] when the app was killed. Does nothing while an install is running there, in
     * this copy of the app or another.
     */
    fun deleteLeftovers(sdkRoot: Path) {
        runCatching {
            val home = sdkRoot.resolve(HOME)
            if (!exists(home)) return
            refuseLinks(home, sdkRoot)
            takeLock(home)?.use { deleteInstallFolders(sdkRoot) }
        }
    }

    /** Only for the one that holds the lock: any install folder is then a leftover. */
    private fun deleteInstallFolders(sdkRoot: Path) {
        Files.list(sdkRoot.resolve(HOME)).use { it.toList() }
            .filter { installFolder.matches(it.name) && Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) && !isLink(it) }
            .forEach { cleanUp(it, sdkRoot) }
    }
}

/** 3 times the zip (itself, and twice that unpacked), and 4 GB for the files the emulator makes when it runs. */
internal fun spaceNeeded(downloadBytes: Long): Long = 3 * downloadBytes + 4L * 1024 * 1024 * 1024

private fun exists(path: Path): Boolean = Files.exists(path, LinkOption.NOFOLLOW_LINKS)

/** Refuses any [target] but the folder [pkg]'s path names: the SDK holds much that isn't ours. */
private fun requireOwnFolder(pkg: RemotePackage, sdkRoot: Path, target: Path) {
    val (api, tag, abi) = imagePath(pkg.path) ?: throw IOException("Not a system image: ${pkg.path}")
    val own = sdkRoot.resolve(IMAGES).resolve(api).resolve(tag).resolve(abi)
    if (own.toAbsolutePath() != target.toAbsolutePath()) throw IOException("${pkg.path} doesn't belong at $target")
}

/**
 * Whether Android Studio or the app would list what is at [target]. An empty file is what a power cut can leave of a full
 * one, and [installedImages] doesn't look at that. It does list an image without a package.xml, which old tools made.
 */
private fun isInstalled(target: Path, sdkRoot: Path): Boolean {
    if (!hasContent(target.resolve("system.img")) || !hasContent(target.resolve("source.properties"))) return false
    val packageXml = target.resolve("package.xml")
    if (exists(packageXml)) return hasContent(packageXml)
    return installedImages(sdkRoot, listOf(target.name)).any { it.dir.toAbsolutePath() == target.toAbsolutePath() }
}

internal fun hasContent(file: Path): Boolean =
    runCatching { Files.isRegularFile(file) && Files.size(file) > 0 }.getOrDefault(false)

/** Throws when [path], or a folder between it and [sdkRoot], is a link or a file: writing there could land anywhere. */
private fun refuseLinks(path: Path, sdkRoot: Path) {
    val root = sdkRoot.toAbsolutePath()
    generateSequence(path.toAbsolutePath()) { it.parent }.takeWhile { it != root }.filter(::exists).forEach {
        if (isLink(it) || !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS)) throw IOException("$it is not a plain folder")
    }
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
