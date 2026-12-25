package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.InstallException
import com.programmersbox.scrcpyviewer.emulator.packages.InstallProblem
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.PackageInstaller
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.accept
import com.programmersbox.scrcpyviewer.emulator.packages.licensesFolder
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where a new emulator is on its way to being a real one. */
sealed interface PendingState {
    data object Waiting : PendingState
    data class Downloading(val bytes: Long, val total: Long) : PendingState
    data object Unpacking : PendingState
    data object Creating : PendingState
    data class Failed(val reason: String) : PendingState
}

/** [avdId] is set once it is created, so its row can carry on as the real one. */
data class PendingEmulator(val key: Long, val new: NewAvd, val state: PendingState, val avdId: String? = null)

/**
 * The new emulators that aren't real yet: each waits for its Android version to be installed, then is created. App-wide,
 * so a download carries on while another screen shows. One version is installed at a time, for every emulator that needs
 * it, and the one added first goes first. Nothing here is kept after a quit.
 *
 * Every function but [keepOnly] returns at once, and all can be called from any thread.
 */
class EmulatorDownloads internal constructor(
    private val scope: CoroutineScope,
    /** [PackageInstaller.install]. */
    private val installVersion: suspend (RemotePackage, Path, Path, (InstallStep) -> Unit) -> Unit,
    /** [PackageInstaller.deleteLeftovers]. */
    private val cleanSdk: (Path) -> Unit,
    /** [EmulatorLauncher.create], without a notice when it fails: the row says why. */
    private val createAvd: suspend (NewAvd, Path) -> Result<Avd>,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    constructor(installer: PackageInstaller, launcher: EmulatorLauncher, scope: CoroutineScope) : this(
        scope = scope,
        installVersion = { pkg, sdkRoot, target, onStep -> installer.install(pkg, sdkRoot, target, onStep = onStep) },
        cleanSdk = installer::deleteLeftovers,
        createAvd = { new, avdHome -> launcher.create(new, avdHome, failureNotice = false) },
    )

    /** An Android version in one SDK. */
    private data class Version(val sdkRoot: Path, val path: String)

    /** The rest is guarded by [lock]. */
    private class Entry(val key: Long, val new: NewAvd, val sdkRoot: Path, val avdHome: Path) {
        val version = new.image.download?.let { Version(sdkRoot.absolute(), it.path) }
        var state: PendingState = PendingState.Waiting
        var avdId: String? = null

        /** Counts the first try and each retry, so what is left of an earlier one can't change a later one. */
        var attempt = 0
        var licenseSaved = false

        /** The install it waits for, once that has started. */
        var install: Install? = null

        fun listed() = PendingEmulator(key, new, state, avdId)
    }

    /** One install, for every [Entry] that points at it. */
    private class Install(val version: Version) {
        lateinit var job: Job

        /** What [Entry.state] is for one that joins now. */
        var progress: PendingState = PendingState.Waiting

        /** Nobody needs it any more. It can still be cleaning up, or end well, but nobody can join it. */
        var stopped = false

        /** Written by [job]. Null when that was canceled or broke. */
        var result: Result<Unit>? = null
    }

    private val lock = Any()

    // All guarded by [lock].
    private val entries = mutableListOf<Entry>()
    private var lastKey = 0L
    private var running: Install? = null
    private val cleaned = HashMap<Path, Job>()

    /** Two that accept the same license at once would write the same file. */
    private val licenseLock = Mutex()

    /** Asks the queue to look for the next install. One is enough for any number of changes. */
    private val changes = Channel<Unit>(Channel.CONFLATED)

    private val _pending = MutableStateFlow<List<PendingEmulator>>(emptyList())

    /** In the order they were added. One that is created stays, with its AVD id, until [settled]. */
    val pending: StateFlow<List<PendingEmulator>> = _pending.asStateFlow()

    init {
        scope.launch {
            for (change in changes) {
                while (true) {
                    val install = synchronized(lock) { nextInstall() } ?: break
                    install.job.start()
                    // Also waits for a canceled one to clean up: until then it holds the SDK's lock.
                    install.job.join()
                    finish(install)
                }
            }
        }
    }

    /**
     * Creates [new] in [avdHome], after installing its version in [sdkRoot] if it has a [SystemImage.download]. The user
     * has accepted that version's license.
     */
    fun add(new: NewAvd, sdkRoot: Path, avdHome: Path) {
        synchronized(lock) {
            val entry = Entry(++lastKey, new, sdkRoot, avdHome)
            entries += entry
            begin(entry)
        }
    }

    /** Starts a failed one again, from the beginning. */
    fun retry(key: Long) {
        synchronized(lock) {
            entries.firstOrNull { it.key == key && it.state is PendingState.Failed }?.let(::begin)
        }
    }

    /**
     * Drops one that waits, downloads, unpacks or failed, and returns what it was doing. Does nothing and returns null
     * once it is being created.
     */
    fun cancel(key: Long): PendingState? {
        val entry = drop { it.key == key }.singleOrNull() ?: return null
        return entry.state
    }

    /**
     * Drops those for another SDK than the one at [sdkRoot], or all of them when that is null, except what is being
     * created, and returns them. The same folder written in another way is not another SDK.
     */
    suspend fun keepOnly(sdkRoot: Path?): List<PendingEmulator> {
        val roots = synchronized(lock) { entries.filter { it.state != PendingState.Creating }.mapTo(mutableSetOf()) { it.sdkRoot } }
        val others = when {
            sdkRoot == null -> roots
            roots.all { it.absolute() == sdkRoot.absolute() } -> return emptyList()
            else -> withContext(io) { roots.filterTo(mutableSetOf()) { it.real() != sdkRoot.real() } }
        }
        return drop { it.sdkRoot in others }.map { it.listed() }
    }

    /** Drops those that [which] is true for and that aren't being created, and stops an install nobody needs any more. */
    private fun drop(which: (Entry) -> Boolean): List<Entry> {
        val unneeded = mutableListOf<Job>()
        val dropped = synchronized(lock) {
            entries.filter { it.state != PendingState.Creating && which(it) }.also { gone ->
                if (gone.isEmpty()) return emptyList()
                entries -= gone.toSet()
                gone.mapNotNullTo(unneeded, ::leaveInstall)
                publish()
            }
        }
        unneeded.forEach { it.cancel() }
        // One of them may have been the one the queue waited for.
        changes.trySend(Unit)
        return dropped
    }

    /** The catalog lists the AVD of a created one now, or found that it is gone, so its row no longer comes from here. */
    fun settled(key: Long) {
        synchronized(lock) {
            if (entries.removeAll { it.key == key && it.avdId != null }) publish()
        }
    }

    /**
     * Deletes what downloads left in [sdkRoot] when the app was killed: once in a session, and before the first install
     * there, so calling this again costs nothing.
     */
    fun deleteLeftovers(sdkRoot: Path) {
        cleanUp(sdkRoot)
    }

    private fun cleanUp(sdkRoot: Path): Job = synchronized(lock) {
        cleaned.getOrPut(sdkRoot.absolute()) { scope.launch(io) { cleanSdk(sdkRoot) } }
    }

    /** Callers hold [lock]. */
    private fun begin(entry: Entry) {
        val attempt = ++entry.attempt
        val download = entry.new.image.download
        if (download == null) {
            entry.state = PendingState.Creating
            scope.launch { create(entry) }
        } else {
            entry.licenseSaved = false
            entry.install = running?.takeIf { it.version == entry.version && !it.stopped }
            entry.state = entry.install?.progress ?: PendingState.Waiting
            scope.launch { saveLicense(entry, attempt, download.license) }
        }
        publish()
    }

    private suspend fun saveLicense(entry: Entry, attempt: Int, license: License) {
        val saved = licenseLock.withLock {
            withContext(io) {
                try {
                    accept(license, entry.sdkRoot)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        val unneeded = synchronized(lock) {
            if (entry !in entries || entry.attempt != attempt) return
            entry.licenseSaved = saved
            // One that joined an install can be past it already, thanks to the same license saved for another emulator.
            if (saved || entry.state == PendingState.Creating || entry.state is PendingState.Failed) {
                null
            } else {
                entry.state = PendingState.Failed("Couldn't save the license in ${licensesFolder(entry.sdkRoot)}.")
                leaveInstall(entry).also { publish() }
            }
        }
        unneeded?.cancel()
        changes.trySend(Unit)
    }

    /** Returns the install's job when [entry] was the last to need it: to cancel, without [lock]. Callers hold [lock]. */
    private fun leaveInstall(entry: Entry): Job? {
        val install = entry.install ?: return null
        entry.install = null
        if (entries.any { it.install === install }) return null
        install.stopped = true
        return install.job
    }

    /**
     * The install that the first waiting emulator needs, for all that wait for the same one. Null when none waits, or
     * when its license isn't saved yet: a later one must not overtake it. Callers hold [lock].
     */
    private fun nextInstall(): Install? {
        val first = entries.firstOrNull { it.state == PendingState.Waiting } ?: return null
        val version = first.version
        val download = first.new.image.download
        if (version == null || download == null || !first.licenseSaved) return null
        val install = Install(version)
        // Not started here, so that [Install.job] is there before anything can need it.
        install.job = scope.launch(start = CoroutineStart.LAZY) {
            install.result = try {
                cleanUp(first.sdkRoot).join()
                installVersion(download, first.sdkRoot, first.new.image.dir) { onStep(install, it) }
                Result.success(Unit)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Result.failure(e)
            }
        }
        entries.filter { it.state == PendingState.Waiting && it.version == version }.forEach { it.install = install }
        running = install
        return install
    }

    private fun onStep(install: Install, step: InstallStep) {
        synchronized(lock) {
            install.progress = when (step) {
                is InstallStep.Downloading -> PendingState.Downloading(step.bytes, step.total)
                InstallStep.Unpacking -> PendingState.Unpacking
            }
            entries.filter { it.install === install }.forEach { it.state = install.progress }
            publish()
        }
    }

    /** Only those that still need [install] go on: one canceled meanwhile is never created, even if this ended well. */
    private fun finish(install: Install) {
        synchronized(lock) {
            running = null
            val waiting = entries.filter { it.install === install }
            val installed = install.result?.isSuccess == true
            for (entry in waiting) {
                entry.install = null
                entry.state = if (installed) {
                    PendingState.Creating
                } else {
                    PendingState.Failed(installFailure(install.result?.exceptionOrNull(), entry.new.image))
                }
            }
            publish()
            // One after the other, so that of two with the same name the first gets the plain id.
            if (installed && waiting.isNotEmpty()) scope.launch { waiting.forEach { create(it) } }
        }
    }

    private suspend fun create(entry: Entry) {
        val result = createAvd(entry.new, entry.avdHome)
        synchronized(lock) {
            result.fold(
                onSuccess = { entry.avdId = it.id },
                onFailure = { entry.state = PendingState.Failed(failureText(it)) },
            )
            publish()
        }
    }

    /** Callers hold [lock]. */
    private fun publish() {
        _pending.value = entries.map { it.listed() }
    }
}

private fun Path.absolute(): Path = toAbsolutePath().normalize()

/** Without links, and in the case the disk has it in. One that is gone stays as it is written. */
private fun Path.real(): Path = runCatching { toRealPath() }.getOrElse { absolute() }

private fun installFailure(e: Throwable?, image: SystemImage): String = when ((e as? InstallException)?.problem) {
    InstallProblem.Offline -> "Download stopped. Check your connection."
    InstallProblem.Damaged -> "The download was damaged. Try again."
    InstallProblem.DiskFull -> "The disk is full."
    InstallProblem.Busy -> "Another copy of Scrcpy Vwr is downloading. Try again when it finishes."
    InstallProblem.Other, null -> "Couldn't install ${image.title}."
}
