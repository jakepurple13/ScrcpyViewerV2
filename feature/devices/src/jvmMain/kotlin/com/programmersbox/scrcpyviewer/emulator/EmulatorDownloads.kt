package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.InstallException
import com.programmersbox.scrcpyviewer.emulator.packages.InstallProblem
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.PackageInstaller
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.accept
import com.programmersbox.scrcpyviewer.emulator.packages.isTool
import com.programmersbox.scrcpyviewer.emulator.packages.licensesFolder
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where a new emulator is on its way to being a real one. */
sealed interface PendingState {
    data object Waiting : PendingState
    data class Downloading(val bytes: Long, val total: Long) : PendingState

    /** [tool]: Google's emulator or platform-tools, not an Android version. */
    data class Unpacking(val tool: Boolean = false) : PendingState

    /** The new Android Emulator is ready, but an emulator still runs on the one it replaces. */
    data object WaitingForStop : PendingState
    data object Creating : PendingState
    data class Failed(val reason: String) : PendingState
}

/** [avdId] is set once it is created, so its row can carry on as the real one. */
data class PendingEmulator(val key: Long, val new: NewAvd, val state: PendingState, val avdId: String? = null)

/** What the user is told of either tool: few know platform-tools. */
private const val TOOL_NAME = "Android Emulator"

/** How often to look whether the emulators that an update waits for are gone. */
private const val STOP_CHECK_MS = 2_000L

/**
 * The new emulators that aren't real yet: each waits for its Android version, and the tools that are missing, to be
 * installed, then is created. Also the emulators that wait for those tools to start. App-wide, so a download carries on
 * while another screen shows. One package is installed at a time, for every emulator that needs it, and the one added
 * first goes first. Nothing here is kept after a quit.
 *
 * Every function but [keepOnly] returns at once, and all can be called from any thread.
 */
class EmulatorDownloads internal constructor(
    private val scope: CoroutineScope,
    /** [PackageInstaller.install]. */
    private val installPackage: suspend (
        pkg: RemotePackage,
        sdkRoot: Path,
        target: Path,
        beforeReplace: suspend (move: suspend () -> Unit) -> Unit,
        onStep: (InstallStep) -> Unit,
    ) -> Unit,
    /** [PackageInstaller.deleteLeftovers]. */
    private val cleanSdk: (Path) -> Boolean,
    /** [EmulatorLauncher.create], without a notice when it fails: the row says why. */
    private val createAvd: suspend (NewAvd, Path) -> Result<Avd>,
    /** [EmulatorLauncher.start]. */
    private val startAvd: (avd: Avd, sdk: AndroidSdk, cold: Boolean) -> Unit,
    /** [EmulatorLauncher.whileNoneStarts]. */
    private val whileNoneStarts: suspend (action: suspend () -> Unit) -> Unit,
    /** [EmulatorLauncher.awaitDeletes]. */
    private val awaitDeletes: suspend () -> Unit,
    /** [emulatorsRunningFrom] an SDK. */
    private val isRunning: (Path) -> Boolean,
    /** [EmulatorLauncher.processAlive]: one that leaves is worth a look before [stopCheckMillis] are over. */
    private val processAlive: StateFlow<Set<String>>,
    private val stopCheckMillis: Long = STOP_CHECK_MS,
    private val os: OpenPlatform = OpenPlatform.current(),
    private val io: CoroutineContext = Dispatchers.IO,
) {
    constructor(installer: PackageInstaller, launcher: EmulatorLauncher, scope: CoroutineScope) : this(
        scope = scope,
        installPackage = { pkg, sdkRoot, target, beforeReplace, onStep ->
            installer.install(pkg, sdkRoot, target, beforeReplace, onStep)
        },
        cleanSdk = installer::deleteLeftovers,
        createAvd = { new, avdHome -> launcher.create(new, avdHome, failureNotice = false) },
        startAvd = launcher::start,
        whileNoneStarts = launcher::whileNoneStarts,
        awaitDeletes = launcher::awaitDeletes,
        isRunning = { emulatorsRunningFrom(it) },
        processAlive = launcher.processAlive,
    )

    /** What an [Entry] is for, once all of its packages are there. */
    private sealed interface Goal {
        class Create(val new: NewAvd, val avdHome: Path) : Goal
        class Start(val avd: Avd, val cold: Boolean) : Goal
    }

    /** A package that goes to [target] in the SDK at [sdkRoot]. */
    private class Item(val pkg: RemotePackage, val sdkRoot: Path, val target: Path) {
        fun isSame(other: Item) = pkg.path == other.pkg.path && sdkRoot.absolute() == other.sdkRoot.absolute()
    }

    /** The rest is guarded by [lock]. */
    private class Entry(val key: Long, val sdkRoot: Path, val goal: Goal, tools: List<RemotePackage>) {
        /** In the order they are installed. */
        val items: List<Item> = buildList {
            tools.mapTo(this) { Item(it, sdkRoot, sdkRoot.resolve(it.path)) }
            (goal as? Goal.Create)?.new?.image?.let { image -> image.download?.let { add(Item(it, sdkRoot, image.dir)) } }
        }

        /** Those not installed yet. An install that ends well takes its own out, so a retry doesn't get it again. */
        var needed = items
            private set

        /** In bytes, of what was [needed] when it began: how much is installed, and all of it. */
        private var installed = 0L
        private var total = 0L

        var state: PendingState = PendingState.Waiting
        var avdId: String? = null

        /** The emulator is being started. */
        var starting = false

        /** Counts the first try and each retry, so what is left of an earlier one can't change a later one. */
        var attempt = 0
        var licensesSaved = false

        /** The install it waits for, once that has started. */
        var install: Install? = null

        val canCancel get() = state != PendingState.Creating && !starting

        /** Waits for an install that hasn't started. */
        val isQueued get() = needed.isNotEmpty() && install == null && state !is PendingState.Failed

        fun needs(item: Item) = needed.any(item::isSame)

        fun nameOf(item: Item) = if (goal is Goal.Create && !item.pkg.isTool) goal.new.image.title else TOOL_NAME

        fun reset() {
            attempt++
            licensesSaved = false
            installed = 0
            total = needed.sumOf { it.pkg.size }
            state = PendingState.Waiting
        }

        fun join(install: Install) {
            this.install = install
            follow(install)
        }

        /** Says what [install] does, but counts the bytes of all its packages. */
        fun follow(install: Install) {
            state = when (val step = install.progress) {
                is PendingState.Downloading -> PendingState.Downloading(installed + step.bytes, total)
                PendingState.Waiting -> if (installed == 0L) step else PendingState.Downloading(installed, total)
                else -> step
            }
        }

        fun installed(item: Item) {
            val (done, rest) = needed.partition(item::isSame)
            installed += done.sumOf { it.pkg.size }
            needed = rest
        }

        /** After all were installed: something is gone again, so a retry asks for each of them. */
        fun failAfterInstall(reason: String) {
            state = PendingState.Failed(reason)
            needed = items
        }

        /** Null for one that only waits to start. */
        fun listed() = (goal as? Goal.Create)?.let { PendingEmulator(key, it.new, state, avdId) }
    }

    /** One install, for every [Entry] that points at it. */
    private class Install(val item: Item) {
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

    private val _cleanups = MutableStateFlow(0)

    /** Counts the times that [deleteLeftovers] found some: an emulator moved aside is back only now. */
    val cleanups: StateFlow<Int> = _cleanups.asStateFlow()

    /** Two that accept the same license at once would write the same file. */
    private val licenseLock = Mutex()

    /** Asks the queue to look for the next install. One is enough for any number of changes. */
    private val changes = Channel<Unit>(Channel.CONFLATED)

    private val _pending = MutableStateFlow<List<PendingEmulator>>(emptyList())

    private val _installing = MutableStateFlow<Map<String, PendingState>>(emptyMap())

    /** By AVD id, the emulators that wait for their tools. One leaves once it is started. */
    val installing: StateFlow<Map<String, PendingState>> = _installing.asStateFlow()

    /** In the order they were added. One that is created stays, with its AVD id, until [settled]. */
    val pending: StateFlow<List<PendingEmulator>> = _pending.asStateFlow()

    init {
        scope.launch {
            for (change in changes) {
                var install = goOn(after = null)
                while (install != null) {
                    install.job.start()
                    // Also waits for a canceled one to clean up: until then it holds the SDK's lock.
                    install.job.join()
                    install = goOn(after = install)
                }
            }
        }
    }

    /**
     * Creates [new] in [avdHome], after installing [tools] and then its version in [sdkRoot], if it has a
     * [SystemImage.download]. The user has accepted the licenses of all of them.
     */
    fun add(new: NewAvd, sdkRoot: Path, avdHome: Path, tools: List<RemotePackage> = emptyList()) {
        synchronized(lock) { add(Entry(++lastKey, sdkRoot, Goal.Create(new, avdHome), tools)) }
    }

    /**
     * Starts [avd] after installing [tools] in [sdkRoot]. The user has accepted their licenses. Does nothing when it
     * waits for tools already, unless that failed: then this replaces it.
     */
    fun installTools(avd: Avd, sdkRoot: Path, tools: List<RemotePackage>, cold: Boolean) {
        synchronized(lock) {
            val before = entries.firstOrNull { it.starts(avd.id) }
            if (before != null && before.state !is PendingState.Failed) return
            before?.let(entries::remove)
            add(Entry(++lastKey, sdkRoot, Goal.Start(avd, cold), tools))
        }
    }

    /** Callers hold [lock]. */
    private fun add(entry: Entry) {
        entries += entry
        begin(entry)
    }

    private fun Entry.starts(avdId: String) = (goal as? Goal.Start)?.avd?.id == avdId

    /** Starts a failed one again. What it installed before is not downloaded again. */
    fun retry(key: Long) = retry { it.key == key }

    /** [retry] for one of [installing]. */
    fun retryInstall(avdId: String) = retry { it.starts(avdId) }

    private fun retry(which: (Entry) -> Boolean) {
        synchronized(lock) {
            entries.firstOrNull { which(it) && it.state is PendingState.Failed }?.let(::begin)
        }
    }

    /**
     * Drops one that waits, downloads, unpacks or failed, and returns what it was doing. Does nothing and returns null
     * once it is being created.
     */
    fun cancel(key: Long): PendingState? = drop { it.key == key }.singleOrNull()?.state

    /** [cancel] for one of [installing]: its emulator won't start. Returns null once it is being started. */
    fun cancelInstall(avdId: String): PendingState? = drop { it.starts(avdId) }.singleOrNull()?.state

    /**
     * Drops those for another SDK than the one at [sdkRoot], or all of them when that is null, except what is being
     * created or started. Returns the new emulators among them. The same folder written in another way is not another SDK.
     */
    suspend fun keepOnly(sdkRoot: Path?): List<PendingEmulator> {
        val roots = synchronized(lock) { entries.filter { it.canCancel }.mapTo(mutableSetOf()) { it.sdkRoot } }
        val others = when {
            sdkRoot == null -> roots
            roots.all { it.absolute() == sdkRoot.absolute() } -> return emptyList()
            else -> withContext(io) { roots.filterTo(mutableSetOf()) { it.real() != sdkRoot.real() } }
        }
        return drop { it.sdkRoot in others }.mapNotNull { it.listed() }
    }

    /** Drops those that [which] is true for and that can be canceled, and stops an install nobody needs any more. */
    private fun drop(which: (Entry) -> Boolean): List<Entry> {
        val unneeded = mutableListOf<Job>()
        val dropped = synchronized(lock) {
            entries.filter { it.canCancel && which(it) }.also { gone ->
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
        cleaned.getOrPut(sdkRoot.absolute()) { scope.launch(io) { if (cleanSdk(sdkRoot)) _cleanups.update { it + 1 } } }
    }

    /** Callers hold [lock]. */
    private fun begin(entry: Entry) {
        entry.reset()
        val attempt = entry.attempt
        val isReady = entry.needed.isEmpty()
        if (isReady) {
            entry.allInstalled()
        } else {
            running?.takeIf { !it.stopped && entry.needs(it.item) }?.let(entry::join)
        }
        publish()
        if (isReady) reachGoals(listOf(entry)) else scope.launch { saveLicenses(entry, attempt) }
    }

    /** All of them before the first download, so that nothing is fetched for one that can't be finished. */
    private suspend fun saveLicenses(entry: Entry, attempt: Int) {
        val saved = licenseLock.withLock {
            withContext(io) {
                try {
                    entry.items.map { it.pkg.license }.distinct().forEach { accept(it, entry.sdkRoot) }
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        val unneeded = synchronized(lock) {
            if (entry !in entries || entry.attempt != attempt) return
            entry.licensesSaved = saved
            // One that joined an install can be past it already, thanks to the same license saved for another emulator.
            if (saved || entry.needed.isEmpty() || entry.state is PendingState.Failed) {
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

    /** Ends the install [after], and returns the next one to start, if any. */
    private fun goOn(after: Install?): Install? = synchronized(lock) {
        val ready = after?.let(::finish).orEmpty()
        val next = nextInstall()
        // Not before the next one is known, or an emulator that goes on with it would say Waiting in between.
        publish()
        reachGoals(ready)
        next
    }

    /**
     * The install that the first waiting emulator needs, for all that wait for the same one. Null when none waits, or
     * when its licenses aren't saved yet: a later one must not overtake it. Callers hold [lock].
     */
    private fun nextInstall(): Install? {
        val first = entries.firstOrNull { it.isQueued } ?: return null
        if (!first.licensesSaved) return null
        val item = first.needed.first()
        val install = Install(item)
        // Not started here, so that [Install.job] is there before anything can need it.
        install.job = scope.launch(start = CoroutineStart.LAZY) {
            install.result = try {
                cleanUp(item.sdkRoot).join()
                // One that is going would still pass for installed, or take the new files with it.
                awaitDeletes()
                installPackage(item.pkg, item.sdkRoot, item.target, { move -> replace(install, move) }) { step ->
                    show(
                        install,
                        when (step) {
                            is InstallStep.Downloading -> PendingState.Downloading(step.bytes, step.total)
                            InstallStep.Unpacking -> PendingState.Unpacking(item.pkg.isTool)
                        },
                    )
                }
                Result.success(Unit)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Result.failure(e)
            }
        }
        entries.filter { it.isQueued && it.needs(item) }.forEach { it.join(install) }
        running = install
        return install
    }

    /**
     * Calls [move], which replaces the tool of [install]. For the emulator only while none runs from this SDK and none can
     * start: it would lose its files.
     */
    private suspend fun replace(install: Install, move: suspend () -> Unit) {
        if (install.item.pkg.path != EMULATOR) return move()
        suspend fun runs() = withContext(io) { isRunning(install.item.sdkRoot) }
        while (true) {
            // From before the check, so that one that stops during it isn't missed.
            val alive = processAlive.value
            if (!runs()) {
                var moved = false
                whileNoneStarts {
                    // One can have started since the check.
                    if (!runs()) {
                        show(install, PendingState.Unpacking(tool = true))
                        move()
                        moved = true
                    }
                }
                if (moved) return
            }
            show(install, PendingState.WaitingForStop)
            withTimeoutOrNull(stopCheckMillis) { processAlive.first { !it.containsAll(alive) } }
        }
    }

    private fun show(install: Install, progress: PendingState) {
        synchronized(lock) {
            install.progress = progress
            entries.filter { it.install === install }.forEach { it.follow(install) }
            publish()
        }
    }

    /**
     * Returns those that have all they need now. Only those that still need [install] go on: one canceled meanwhile is
     * never created or started, even if this ended well. Callers hold [lock].
     */
    private fun finish(install: Install): List<Entry> {
        running = null
        val waiting = entries.filter { it.install === install }
        val installed = install.result?.isSuccess == true
        for (entry in waiting) {
            entry.install = null
            if (installed) {
                entry.installed(install.item)
                if (entry.needed.isEmpty()) entry.allInstalled() else entry.state = PendingState.Waiting
            } else {
                entry.state = PendingState.Failed(installFailure(install.result?.exceptionOrNull(), entry.nameOf(install.item)))
            }
        }
        return waiting.filter { installed && it.needed.isEmpty() }
    }

    /** One that is to start keeps its state, and can still be canceled. Callers hold [lock]. */
    private fun Entry.allInstalled() {
        if (goal is Goal.Create) state = PendingState.Creating
    }

    /** Creates or starts [ready], in the background. */
    private fun reachGoals(ready: List<Entry>) {
        if (ready.isEmpty()) return
        scope.launch {
            // One after the other, so that of two with the same name the first gets the plain id.
            for (entry in ready) {
                when (val goal = entry.goal) {
                    is Goal.Create -> create(entry, goal)
                    is Goal.Start -> start(entry, goal)
                }
            }
        }
    }

    private suspend fun create(entry: Entry, goal: Goal.Create) {
        val result = createAvd(goal.new, goal.avdHome)
        synchronized(lock) {
            result.fold(
                onSuccess = { entry.avdId = it.id },
                onFailure = { entry.failAfterInstall(failureText(it)) },
            )
            publish()
        }
    }

    private suspend fun start(entry: Entry, goal: Goal.Start) {
        // Read again: before the install there was none, and no screen may be left to ask.
        val found = withContext(io) { sdkIn(entry.sdkRoot, os) }
        val sdk = synchronized(lock) {
            if (entry !in entries) return
            if (found == null) {
                entry.failAfterInstall(installFailure(null, TOOL_NAME))
                publish()
            } else {
                entry.starting = true
            }
            found
        } ?: return
        try {
            startAvd(goal.avd, sdk, goal.cold)
        } finally {
            // Only now, so that its row doesn't offer Start in between.
            synchronized(lock) {
                entries -= entry
                publish()
            }
        }
    }

    /** Callers hold [lock]. */
    private fun publish() {
        _pending.value = entries.mapNotNull { it.listed() }
        _installing.value = entries.mapNotNull { entry -> (entry.goal as? Goal.Start)?.let { it.avd.id to entry.state } }.toMap()
    }
}

private fun Path.absolute(): Path = toAbsolutePath().normalize()

/** Without links, and in the case the disk has it in. One that is gone stays as it is written. */
private fun Path.real(): Path = runCatching { toRealPath() }.getOrElse { absolute() }

private fun installFailure(e: Throwable?, name: String): String = when ((e as? InstallException)?.problem) {
    InstallProblem.Offline -> "Download stopped. Check your connection."
    InstallProblem.Damaged -> "The download was damaged. Try again."
    InstallProblem.DiskFull -> "The disk is full."
    InstallProblem.Busy -> "Another copy of Scrcpy Vwr is downloading. Try again when it finishes."
    InstallProblem.OtherFiles -> "${e.folder} has other files in it, so nothing is installed there."
    InstallProblem.Other, null -> "Couldn't install $name."
}
