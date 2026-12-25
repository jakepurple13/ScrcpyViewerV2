package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.emulator.packages.hasEmulator
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorOrigins
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.NoSuchFileException
import java.nio.file.FileVisitResult
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** Starts the emulator process; tests swap in a fake so no emulator ever runs. */
fun interface ProcessStarter {
    /** Starts [command] with [env] added to the environment, stdin empty, stdout and stderr written to [log]. */
    fun start(command: List<String>, env: Map<String, String>, log: Path): EmulatorProcess
}

/** A started emulator process. [exit] completes with its exit code. */
interface EmulatorProcess {
    val exit: Deferred<Int>
    fun destroy()
    fun destroyForcibly()
}

enum class BootStage { Starting, Booting, WaitingForAdb }

/** An AVD's launcher state; an AVD missing from [EmulatorLauncher.states] is [Stopped]. */
sealed interface AvdState {
    data object Stopped : AvdState

    /** [startedAt] is the [EmulatorLauncher] clock (wall time, ms) when it was started. */
    data class Booting(val serial: String, val stage: BootStage, val startedAt: Long, val cold: Boolean) : AvdState

    data class Running(val serial: String) : AvdState

    data class Stopping(val serial: String) : AvdState

    /** [cold] repeats on Retry: a failed Cold boot retries cold. [problem]: this computer can't run any emulator yet. */
    data class Failed(val reason: String, val cold: Boolean, val problem: AccelProblem? = null) : AvdState
}

/**
 * A snackbar from the launcher. [logFile] backs a "Show log" action, [startAvdId] a "Start" action for that new AVD;
 * [mirrorSerial] is set when a mirror was requested.
 */
data class EmulatorNotice(
    val text: String,
    val logFile: Path? = null,
    val mirrorSerial: String? = null,
    val startAvdId: String? = null,
)

internal const val BOOT_TIMEOUT_MS = 4 * 60_000L
internal const val STOP_WAIT_MS = 20_000L
internal const val POLL_MS = 1_000L
private const val KILL_TIMEOUT_MS = 10_000L
private const val AVD_NAME_TIMEOUT_MS = 10_000L
private const val BOOT_CHECK_TIMEOUT_MS = 5_000L
private const val DESTROY_GRACE_MS = 5_000L
private const val FIRST_PORT = 5554
private const val LAST_PORT = 5682

private const val BEING_UPDATED = "Android Emulator is being updated. Try again in a moment."
internal const val BOOT_TIMEOUT_REASON = "Android didn't finish booting in 4 minutes."

private val emulatorSerial = Regex("""emulator-\d+""")

/**
 * Starts AVDs headless, watches their boot, and stops any running emulator (also ones started elsewhere, matched to
 * their AVD with `adb emu avd name`). App-wide: a boot carries on while another screen shows. Quitting the app leaves
 * the emulators running (the process is never destroyed on exit), and the next launch lists them as Running.
 */
class EmulatorLauncher(
    private val adb: AdbClient,
    private val devices: StateFlow<List<Device>>,
    private val settings: AppSettings,
    private val mirrors: MirrorRequests,
    private val logDir: Path,
    private val scope: CoroutineScope,
    private val starter: ProcessStarter = SystemProcessStarter,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isPortFree: (Int) -> Boolean = ::loopbackPortFree,
    /**
     * Where "Mirror when ready" finds the row on screen and requests the mirror: the UI thread, since the row's
     * bounds come from Compose layout coordinates. Tests pass their own.
     */
    private val uiContext: CoroutineContext = Dispatchers.Main,
    /** Deletes an AVD folder's data for [wipe]: [wipeAvdData] off the main thread. Tests can hold a wipe midway. */
    private val wipeData: suspend (Path) -> Unit = { withContext(Dispatchers.IO) { wipeAvdData(it) } },
    /** Gets an `emulator_started` event for each start that ends Running or Failed; a Stopped one sends nothing. */
    private val telemetry: Telemetry = Telemetry.Noop,
    /** Deletes an AVD's files for [delete], but no folder that holds one of the given paths. Tests can hold it midway. */
    private val deleteAvd: suspend (Avd, List<Path>) -> Unit = { avd, keep -> deleteAvdFiles(avd, keep) },
    /**
     * Deletes an image of an SDK root for [delete] and [launchDeleteImages], unless it holds one of the given paths. Tests
     * make it fail.
     */
    private val deleteImage: (SystemImage, Path, List<Path>) -> Unit = { image, sdkRoot, keep -> deleteSystemImage(image, sdkRoot, keep) },
    /** A folder's size on disk in bytes, or null: what [delete] and [launchDeleteImages] say they freed. */
    private val sizeOf: (Path) -> Long? = { avdSize(it) },
    /** Where [create] writes, and [delete] measures and deletes. Tests stay on their own thread. */
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val os: OpenPlatform = OpenPlatform.current(),
    /** Starts the emulator's own check for virtualization with a command and what to add to its environment. */
    private val startCheck: (List<String>, Map<String, String>) -> EmulatorProcess = ::startQuietly,
    /** Runs the command that asks for administrator rights to its end, and gives its exit code. */
    private val runElevated: suspend (List<String>) -> Int = ::exitCodeOf,
    /** Java's word for this computer's processor. On Windows it can be wrong. */
    arch: String = System.getProperty("os.arch"),
    /** [EmulatorEnvironment.realArch]. */
    private val realArch: suspend () -> String? = { null },
) {
    private class Session(
        val avdId: String,
        val name: String,
        val serial: String,
        val cold: Boolean,
        val startedAt: Long,
        val log: Path,
        val process: EmulatorProcess,
        val quiet: Boolean,
    ) {
        var job: Job? = null
    }

    /** A start that waits to hear whether this computer can run an emulator. It has no process yet, but holds its port. */
    private class Check(
        val avd: Avd,
        val sdk: AndroidSdk,
        val cold: Boolean,
        val quiet: Boolean,
        val port: Int,
        val startedAt: Long,
    ) {
        val serial get() = "emulator-$port"
    }

    private sealed interface Outcome {
        data object Ready : Outcome
        data class Exited(val code: Int) : Outcome
    }

    private val lock = Any()
    private val _states = MutableStateFlow<Map<String, AvdState>>(emptyMap())
    private val _bootingSerials = MutableStateFlow<Set<String>>(emptySet())
    private val _notices = MutableSharedFlow<EmulatorNotice>(extraBufferCapacity = 16)
    // Changed under [lock].
    private val _wiping = MutableStateFlow<Set<String>>(emptySet())
    private val _deleting = MutableStateFlow<Set<String>>(emptySet())
    private val _deletingImages = MutableStateFlow<Set<Path>>(emptySet())
    private val _turnOnStatus = MutableStateFlow(TurnOnStatus.NotAsked)

    /**
     * One create at a time, so two can't pick the same id, and none during a delete. The delete frees the id, and a new
     * AVD that took it would pass for the deleted one when the image is checked, and lose that image. Nor during the delete
     * of an Android version, which the new AVD could be on.
     */
    private val createLock = Mutex()

    // All guarded by [lock].
    private val sessions = HashMap<String, Session>()
    private val external = HashMap<String, String>()
    private val asked = HashSet<Pair<String, Long?>>()
    // Processes we started that have not exited yet, serial to AVD id: their ports stay taken even after the row is
    // Stopped, and their AVD cannot be wiped (the emulator may still be saving its snapshot).
    private val live = HashMap<String, String>()
    private val _alive = MutableStateFlow<Set<String>>(emptySet())
    /** How many [whileNoneStarts] run. */
    private var startBlocks = 0

    /** By AVD id, the starts that are being checked. None during [whileNoneStarts]. */
    private val checks = HashMap<String, Check>()

    /** By [Check], its job. One that was dropped stays until its process is told to end. */
    private val checkJobs = HashMap<Check, Job>()

    /** The emulator programs whose check passed. Only for this run of the app: the user can turn it off again. */
    private val accelerated = HashSet<Path>()

    /** By AVD id; Stopped AVDs are absent. */
    val states: StateFlow<Map<String, AvdState>> = _states.asStateFlow()

    /** Serials of emulators this launcher is booting: the connected rows leave them out until they are ready. */
    val bootingSerials: StateFlow<Set<String>> = _bootingSerials.asStateFlow()

    val notices: SharedFlow<EmulatorNotice> = _notices.asSharedFlow()

    /** A notice about an emulator that this launcher doesn't know yet, such as one that is still downloading. */
    internal fun announce(text: String) {
        _notices.tryEmit(EmulatorNotice(text))
    }

    /** AVD ids whose data is being wiped: they cannot start until it finishes. */
    val wiping: StateFlow<Set<String>> = _wiping.asStateFlow()

    /** AVD ids being deleted: they cannot start or be wiped. */
    val deleting: StateFlow<Set<String>> = _deleting.asStateFlow()

    /** The folders ([SystemImage.dir]) of the Android versions that [launchDeleteImages] is deleting. */
    internal val deletingImages: StateFlow<Set<Path>> = _deletingImages.asStateFlow()

    /**
     * AVD ids with an emulator process we started that has not exited yet. Its row can read Stopped or Failed before
     * then (a Stop before adb listed it, a Stop while it saves its snapshot, a boot timeout): it cannot be wiped yet.
     */
    val processAlive: StateFlow<Set<String>> = _alive.asStateFlow()

    /** Where [launchTurnOn] is. */
    val turnOnStatus: StateFlow<TurnOnStatus> = _turnOnStatus.asStateFlow()

    private val _supported = MutableStateFlow(hasEmulator(os, arch))

    /** Whether Google has an Android Emulator for this computer. Goes by Java's word until [checkSupported] knows better. */
    val supported: StateFlow<Boolean> = _supported.asStateFlow()

    /** Once for this run of the app: a computer keeps its processor. */
    private val supportCheck = scope.async(ioContext, CoroutineStart.LAZY) {
        if (os != OpenPlatform.Windows || !_supported.value) return@async
        realArch()?.let { _supported.value = hasEmulator(os, it) }
    }

    /** [supported], once this computer's real processor is known. The first call finds that out, in up to 5 seconds. */
    internal suspend fun checkSupported(): Boolean {
        supportCheck.await()
        return supported.value
    }

    init {
        scope.launch { devices.collect(::onDevices) }
    }

    fun stateOf(avdId: String): AvdState = _states.value[avdId] ?: AvdState.Stopped

    /**
     * Starts [avd] unless it is already booting, running or stopping. [cold] adds `-no-snapshot-load`. Refused, with a
     * notice, while it is being wiped or deleted: it would boot on half-deleted images. So are all during
     * [whileNoneStarts].
     *
     * The first start asks the emulator whether this computer can run it, and fails with an [AccelProblem] when not. The
     * AVD is Booting meanwhile. macOS always can. Where Google has no emulator it isn't asked: nothing would fix it.
     */
    internal fun start(avd: Avd, sdk: AndroidSdk, cold: Boolean = false): Unit = synchronized(lock) {
        // One that is under way shows that in its row.
        if (underWay(avd) == null) tryStart(avd, sdk, cold)?.let { _notices.tryEmit(EmulatorNotice(it)) }
    }

    /**
     * [start] that returns why it was refused instead of a notice, or null. A [quiet] one shows neither the emulator's
     * window nor a mirror window, and leaves the saved [EmulatorPrefs] as they are. That ends with this run: a later
     * [start], also one after it failed, goes by what is saved.
     */
    internal fun tryStart(avd: Avd, sdk: AndroidSdk, cold: Boolean = false, quiet: Boolean = false): String? = synchronized(lock) {
        val refusal = startRefusal(avd)
        if (refusal == null) startNow(avd, sdk, cold, quiet)
        refusal
    }

    /** Why [tryStart] would refuse [avd] now, or null. */
    internal fun startRefusal(avd: Avd): String? = synchronized(lock) {
        underWay(avd) ?: when {
            avd.id in _wiping.value -> "${avd.name} is still being wiped. Start it once that finishes."
            avd.id in _deleting.value -> "${avd.name} is being deleted."
            startBlocks > 0 -> BEING_UPDATED
            else -> null
        }
    }

    /** What [avd] is doing that a start would have no effect on. */
    private fun underWay(avd: Avd): String? = when (stateOf(avd.id)) {
        is AvdState.Booting -> "${avd.name} is already starting."
        is AvdState.Running -> "${avd.name} is already running."
        is AvdState.Stopping -> "${avd.name} is still stopping."
        AvdState.Stopped, is AvdState.Failed -> null
    }

    /** Callers hold [lock]. */
    private fun startNow(avd: Avd, sdk: AndroidSdk, cold: Boolean, quiet: Boolean) {
        val port = freePort() ?: return noPort(avd, cold)
        val check = Check(avd, sdk, cold, quiet, port, clock())
        if (os == OpenPlatform.Mac || sdk.emulator in accelerated) return launchEmulator(check)
        checks[avd.id] = check
        set(avd.id, AvdState.Booting(check.serial, BootStage.Starting, check.startedAt, cold))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val code = if (checkSupported()) withContext(ioContext) { accelCheck(sdk, startCheck) } else null
            checked(check, code)
        }
        checkJobs[check] = job
        job.invokeOnCompletion { synchronized(lock) { checkJobs.remove(check) } }
        job.start()
    }

    /** Goes on with a start whose [check] ended with [code]. One that was stopped or refused meanwhile is over. */
    private fun checked(check: Check, code: Int?): Unit = synchronized(lock) {
        val avd = check.avd
        if (checks[avd.id] !== check) return
        checks.remove(avd.id)
        val problem = code?.let { accelProblem(it, os) }
        if (problem == null) {
            if (code == 0) accelerated.add(check.sdk.emulator)
            launchEmulator(check)
        } else {
            startFailed(avd, check.cold, problem.sentence, problem)
            _notices.tryEmit(EmulatorNotice("${avd.name} didn't start."))
        }
        // One of the same AVD that came up meanwhile was left aside.
        if (avd.id !in sessions) rematch()
    }

    /** Ends the start [check] is for: its row is Stopped, and its check is killed soon after. Callers hold [lock]. */
    private fun dropCheck(check: Check) {
        checks.remove(check.avd.id)
        checkJobs[check]?.cancel()
        set(check.avd.id, AvdState.Stopped)
        rematch()
    }

    /** The serials that no new emulator can get. Callers hold [lock]. */
    private fun takenSerials(): Set<String> =
        devices.value.map { it.serial }.toSet() + sessions.values.map { it.serial } + live.keys + checks.values.map { it.serial }

    /** [first] if it is free, else the lowest that is. Callers hold [lock]. */
    private fun freePort(first: Int? = null): Int? {
        val taken = takenSerials()
        return first?.let { pickPort(taken, it..it, isPortFree) } ?: pickPort(taken, isFree = isPortFree)
    }

    private fun noPort(avd: Avd, cold: Boolean) =
        startFailed(avd, cold, "Couldn't start the emulator: no free port from $FIRST_PORT to $LAST_PORT")

    /** For a start that got no process. Callers hold [lock]. */
    private fun startFailed(avd: Avd, cold: Boolean, reason: String, problem: AccelProblem? = null) {
        set(avd.id, AvdState.Failed(reason, cold, problem))
        telemetry.track(TelemetryEvent.EmulatorStarted(coldBoot = cold, success = false, bootSeconds = 0))
    }

    /** Makes the process of the start that [check] was for. Callers hold [lock]. */
    private fun launchEmulator(check: Check) {
        val avd = check.avd
        val sdk = check.sdk
        val cold = check.cold
        // Its port can be gone: an emulator started elsewhere doesn't know that it was held.
        val port = freePort(first = check.port) ?: return noPort(avd, cold)
        val prefs = settings.settings.value.emulatorPrefs[avd.id] ?: EmulatorPrefs()
        val log = logDir.resolve("${avd.id}.log")
        val process = try {
            Files.createDirectories(logDir)
            starter.start(emulatorCommand(sdk, avd, port, prefs.showWindow && !check.quiet, cold), emulatorEnv(sdk) + avdEnv(avd), log)
        } catch (e: Exception) {
            return startFailed(avd, cold, "Couldn't start the emulator: ${e.message ?: e::class.simpleName}")
        }
        val session = Session(avd.id, avd.name, "emulator-$port", cold, check.startedAt, log, process, check.quiet)
        sessions[avd.id] = session
        live[session.serial] = avd.id
        _alive.value = live.values.toSet()
        set(avd.id, AvdState.Booting(session.serial, BootStage.Starting, session.startedAt, cold))
        session.job = scope.launch { boot(session) }
        scope.launch {
            process.exit.await()
            synchronized(lock) {
                live -= session.serial
                _alive.value = live.values.toSet()
            }
        }
    }

    /**
     * Turns on Windows Hypervisor Platform, once at a time, in the app-wide scope: closing what asked for it doesn't stop
     * it. Windows asks the user for administrator rights. When that is all it takes, [avd] is started again if it still
     * has failed for want of the feature. Does nothing when only a restart is missing.
     */
    internal fun launchTurnOn(avd: Avd, sdk: AndroidSdk) {
        synchronized(lock) {
            if (_turnOnStatus.value == TurnOnStatus.Waiting || _turnOnStatus.value == TurnOnStatus.RestartNeeded) return
            _turnOnStatus.value = TurnOnStatus.Waiting
        }
        scope.launch {
            val result = withContext(ioContext) { turnOnHypervisorPlatform(runElevated) }
            synchronized(lock) {
                // Before the status, which would ask again as long as a start has the problem.
                if (result == TurnOn.Done) featureIsOn(avd, sdk)
                _turnOnStatus.value = when (result) {
                    TurnOn.RestartNeeded -> TurnOnStatus.RestartNeeded
                    TurnOn.Failed -> TurnOnStatus.Failed
                    TurnOn.Done, TurnOn.Refused -> TurnOnStatus.NotAsked
                }
            }
        }
    }

    /** No emulator is without the feature any more. Callers hold [lock]. */
    private fun featureIsOn(avd: Avd, sdk: AndroidSdk) {
        val failed = _states.value.filterValues { (it as? AvdState.Failed)?.problem == AccelProblem.WindowsFeatureOff }
        failed.keys.forEach { set(it, AvdState.Stopped) }
        (failed[avd.id] as? AvdState.Failed)?.let { start(avd, sdk, it.cold) }
    }

    /**
     * Runs [action], which replaces the emulator's own files, while [start] refuses every AVD. A start that came just
     * before has made its process by the time [action] runs, so that can still find it. One that is still being checked
     * is refused too: it would start an emulator that isn't the one that was checked, or isn't there.
     */
    internal suspend fun whileNoneStarts(action: suspend () -> Unit) {
        val ending = synchronized(lock) {
            startBlocks++
            if (checks.isNotEmpty()) _notices.tryEmit(EmulatorNotice(BEING_UPDATED))
            checks.values.toList().forEach(::dropCheck)
            checkJobs.values.toList()
        }
        try {
            // Until then a check could still start its process, from the files that [action] replaces.
            ending.joinAll()
            action()
        } finally {
            synchronized(lock) { startBlocks-- }
        }
    }

    /**
     * Stops [avdId]. Still being checked: that ends, and no emulator starts.
     * Booting and not yet listed by adb: our process is destroyed and the row is Stopped at once.
     * Listed by adb: `emu kill`, then Stopped when the serial leaves; still listed after [STOP_WAIT_MS], our own
     * process is destroyed, while one started elsewhere returns to Running with "Couldn't stop <[name]>.".
     * Returns false when there is nothing to stop, or it is stopping already.
     */
    fun stop(avdId: String, name: String = avdId): Boolean = synchronized(lock) {
        checks[avdId]?.let {
            dropCheck(it)
            return true
        }
        val current = stateOf(avdId)
        val session = sessions[avdId]
        val serial = when (current) {
            is AvdState.Booting -> current.serial
            is AvdState.Running -> current.serial
            else -> return false
        }
        session?.job?.cancel()
        if (session != null && devices.value.none { it.serial == serial }) {
            sessions.remove(avdId)
            set(avdId, AvdState.Stopped)
            scope.launch { destroy(session.process) }
            rematch()
            return true
        }
        set(avdId, AvdState.Stopping(serial))
        scope.launch { stopListed(avdId, session?.name ?: name, serial, session) }
        true
    }

    /**
     * Deletes [avd]'s user data, cache and snapshots ([WIPE_ENTRIES], with [wipeAvdData]), so its next start is a cold
     * boot on fresh data, and says how it went in a notice. Refused while the AVD is Booting, Running or Stopping, or
     * runs on any emulator adb lists: ours, one started elsewhere, or one not matched to an AVD yet (asked with `adb emu
     * avd name`; one that cannot say refuses the wipe too). A Start of the AVD is refused until the wipe ends.
     */
    internal suspend fun wipe(avd: Avd): Result<Unit> {
        val result = runWipe(avd)
        val text = result.fold(
            onSuccess = { "Wiped ${avd.name}. Next start is a cold boot." },
            onFailure = { "Couldn't wipe ${avd.name}: ${failureText(it)}" },
        )
        _notices.tryEmit(EmulatorNotice(text))
        return result
    }

    /**
     * [wipe] in the launcher's app-wide scope: the wipe and its snackbar finish even when the screen that asked for it
     * goes away.
     */
    internal fun launchWipe(avd: Avd): Deferred<Result<Unit>> = scope.async { wipe(avd) }

    private suspend fun runWipe(avd: Avd): Result<Unit> = whileUnused(avd, _wiping) { wipeData(avd.dir) }

    /**
     * Writes the files of a new AVD into [avdHome], and says how it went in a notice that offers to start it. Without
     * [failureNotice] only a success is announced: the caller shows the failure itself.
     */
    internal suspend fun create(new: NewAvd, avdHome: Path, failureNotice: Boolean = true): Result<Avd> {
        val result = try {
            Result.success(createLock.withLock { withContext(ioContext) { createFiles(new, avdHome) } })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.fold(
            onSuccess = { _notices.tryEmit(EmulatorNotice("${it.name} was created.", startAvdId = it.id)) },
            onFailure = {
                if (failureNotice) _notices.tryEmit(EmulatorNotice("Couldn't create ${new.name}: ${failureText(it)}"))
            },
        )
        return result
    }

    /** [create] in the launcher's app-wide scope, like [launchWipe]. */
    internal fun launchCreate(new: NewAvd, avdHome: Path): Deferred<Result<Avd>> = scope.async { create(new, avdHome) }

    private fun createFiles(new: NewAvd, avdHome: Path): Avd {
        // Deleted since it was chosen. A delete takes this file first, so a half-deleted image counts as gone too.
        if (!Files.isRegularFile(new.image.dir.resolve("source.properties"))) {
            throw AvdRefused("${new.image.title} is no longer on this computer")
        }
        // Google's lists name some tags otherwise than the image does, and the image is what an AVD goes by.
        val image = if (new.image.download == null) new.image else installedImage(new.image)
        // One deleted elsewhere, as in Android Studio, can have left its state under the same id.
        return createAvd(new.copy(image = image), avdHome).also { forget(it.id) }
    }

    /** Drops the saved [EmulatorPrefs] and failed start of [avdId], which a new AVD with the same id must not get. */
    private fun forget(avdId: String) {
        settings.update { it.copy(emulatorPrefs = it.emulatorPrefs - avdId) }
        synchronized(lock) {
            if (stateOf(avdId) is AvdState.Failed) set(avdId, AvdState.Stopped)
        }
    }

    /**
     * Deletes [avd]'s files and saved [EmulatorPrefs], then [image] when one is given, and says how it went in a notice.
     * Refused in the same cases as [wipe]. The image is only deleted after the AVD, and only when no other AVD in
     * [avdHomes] uses it by then, nor a new one that isn't there yet ([isNeeded]): one may have been made since the user was
     * asked. An image that stays does not fail the delete. Returns the bytes freed, where a size that can't be measured
     * counts as 0.
     */
    internal suspend fun delete(
        avd: Avd,
        image: SystemImage?,
        sdkRoot: Path,
        avdHomes: List<Path>,
        isNeeded: (SystemImage) -> Boolean = { false },
    ): Result<Long> {
        val result = whileUnused(avd, _deleting) {
            withContext(ioContext) { deleteFiles(avd, image, sdkRoot, avdHomes, isNeeded) }
        }
        val text = result.fold(
            onSuccess = { it.notice },
            onFailure = { avdDeleteFailure(avd, it) },
        )
        _notices.tryEmit(EmulatorNotice(text))
        return result.map { it.freed }
    }

    /** [delete] in the launcher's app-wide scope, like [launchWipe]. */
    internal fun launchDelete(
        avd: Avd,
        image: SystemImage?,
        sdkRoot: Path,
        avdHomes: List<Path>,
        isNeeded: (SystemImage) -> Boolean = { false },
    ): Deferred<Result<Long>> = scope.async { delete(avd, image, sdkRoot, avdHomes, isNeeded) }

    /**
     * Deletes those of [images] that no emulator uses, in the launcher's app-wide scope like [launchWipe], and says how it
     * went in one notice. Right before each goes, every AVD in [avdHomes] is read again, and [isNeeded] is asked about the new
     * emulators that aren't there yet: either can have come since the user was asked. Leaves out what is being deleted
     * already. Returns the ones deleted.
     */
    internal fun launchDeleteImages(
        images: List<SystemImage>,
        sdkRoot: Path,
        avdHomes: List<Path>,
        isNeeded: (SystemImage) -> Boolean,
    ): Deferred<List<SystemImage>> {
        val claimed = synchronized(lock) {
            images.distinctBy { it.dir }.filter { it.dir !in _deletingImages.value }
                .also { new -> _deletingImages.value += new.map { it.dir } }
        }
        return scope.async {
            try {
                deleteImages(claimed, sdkRoot, avdHomes, isNeeded)
            } finally {
                synchronized(lock) { _deletingImages.value -= claimed.map { it.dir }.toSet() }
            }
        }
    }

    private suspend fun deleteImages(
        images: List<SystemImage>,
        sdkRoot: Path,
        avdHomes: List<Path>,
        isNeeded: (SystemImage) -> Boolean,
    ): List<SystemImage> {
        if (images.isEmpty()) return emptyList()
        val results = withContext(ioContext) {
            images.map { image ->
                // Before the lock, as it can take long.
                val size = imageFolder(image.dir, sdkRoot)?.let(sizeOf)
                createLock.withLock {
                    deleteIfUnused(image, size, avdHomes, isNeeded) { deleteImage(it, sdkRoot, avdHomes) }
                }
            }
        }
        _notices.tryEmit(EmulatorNotice(deleteNotice(results)))
        return results.filterIsInstance<VersionDelete.Deleted>().map { it.image }
    }

    /**
     * Returns once no Android version is being deleted. An install that is listed as needing its version before it calls this
     * is safe from [launchDeleteImages]: one that is running ends first, and a later one asks and keeps that version.
     */
    internal suspend fun awaitDeletes() = createLock.withLock {}

    /** Why [delete] would refuse [avd] now, or null. Adb isn't asked what the emulators started elsewhere run. */
    internal fun deleteRefusal(avd: Avd, sdkRoot: Path, avdHomes: List<Path>): Throwable? =
        synchronized(lock) { claimedReason(avd.id, _deleting) ?: busyReason(avd.id) }?.let(::AvdRefused)
            ?: runCatching { checkedAvdFolder(avd, keptFolders(sdkRoot, avdHomes)) }.exceptionOrNull()

    private fun keptFolders(sdkRoot: Path, avdHomes: List<Path>) = avdHomes + listOf(sdkRoot, sdkRoot.resolve("system-images"))

    private class Deleted(val freed: Long, val notice: String)

    private suspend fun deleteFiles(
        avd: Avd,
        image: SystemImage?,
        sdkRoot: Path,
        avdHomes: List<Path>,
        isNeeded: (SystemImage) -> Boolean,
    ): Deleted {
        val keep = keptFolders(sdkRoot, avdHomes)
        // Checked before measuring, since a corrupt path can be the whole disk. Measuring can take long enough for an
        // emulator to start elsewhere, so [deleteAvd] checks everything again, its locks included.
        val folder = checkedAvdFolder(avd, keep)
        val avdBytes = sizeOf(folder)
        val imageBytes = image?.let { imageFolder(it.dir, sdkRoot) }?.let(sizeOf)
        val imageStays = createLock.withLock {
            deleteAvd(avd, keep)
            forget(avd.id)
            image?.let { deleteUnusedImage(avd, it, sdkRoot, avdHomes, isNeeded(it)) }
        }
        if (imageStays != null) return Deleted(avdBytes ?: 0, "Deleted ${avd.name}. $imageStays")
        val sizes = if (image == null) listOf(avdBytes) else listOf(avdBytes, imageBytes)
        return Deleted(sizes.sumOf { it ?: 0 }, "Deleted ${avd.name}.${freedText(sizes)}")
    }

    /** Deletes [image] unless it is [needed], or an AVD other than the deleted [avd] may use it. Returns why it stays, or null. */
    private fun deleteUnusedImage(avd: Avd, image: SystemImage, sdkRoot: Path, avdHomes: List<Path>, needed: Boolean): String? =
        when (if (needed) ImageUse.Shared else imageUse(avd, image, avdHomes)) {
            ImageUse.Shared -> "${image.title} was kept: another emulator uses it."
            ImageUse.Unknown -> "${image.title} was kept: couldn't tell if another emulator uses it."
            ImageUse.OnlyThis -> runCatching { deleteImage(image, sdkRoot, avdHomes) }
                .exceptionOrNull()?.let { deleteFailure(image, it) }
        }

    /**
     * Runs [action] on [avd]'s files with its id in [claims] ([_wiping] or [_deleting]), which keeps it from starting.
     * Refused when it is claimed already, or runs on any emulator: see [wipe].
     */
    private suspend fun <T> whileUnused(avd: Avd, claims: MutableStateFlow<Set<String>>, action: suspend () -> T): Result<T> {
        val asked = synchronized(lock) {
            (claimedReason(avd.id, claims) ?: busyReason(avd.id))?.let { return Result.failure(AvdRefused(it)) }
            claims.value += avd.id
            unmatchedEmulators()
        }
        try {
            for (serial in asked) {
                val id = avdNameOf(serial) ?: return Result.failure(AvdRefused("couldn't tell which AVD $serial runs"))
                if (id == avd.id) return Result.failure(AvdRefused("it's running"))
            }
            // Checked again: an emulator may have started (or been matched to it) while the others answered.
            synchronized(lock) {
                busyReason(avd.id)?.let { return Result.failure(AvdRefused(it)) }
                if ((unmatchedEmulators() - asked).isNotEmpty()) return Result.failure(AvdRefused("an emulator is starting. Try again"))
            }
            return Result.success(action())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        } finally {
            synchronized(lock) { claims.value -= avd.id }
        }
    }

    /** Why [avdId] can't be added to [claims]: it is being wiped or deleted. Callers hold [lock]. */
    private fun claimedReason(avdId: String, claims: MutableStateFlow<Set<String>>): String? = when (avdId) {
        in _wiping.value -> if (claims === _wiping) "it's already being wiped" else "it's still being wiped"
        in _deleting.value -> if (claims === _deleting) "it's already being deleted" else "it's being deleted"
        else -> null
    }

    /** Why [avdId] cannot be wiped or deleted now, or null when it can. Callers hold [lock]. */
    private fun busyReason(avdId: String): String? {
        val state = stateOf(avdId)
        return when {
            state is AvdState.Stopping -> "it's still stopping"
            state !is AvdState.Stopped && state !is AvdState.Failed -> "it's running"
            sessions.containsKey(avdId) || avdId in external.values -> "it's running"
            avdId in live.values -> "it's still stopping"
            else -> null
        }
    }

    /** Emulators adb lists that are neither ours nor matched to an AVD: any of them could be running one. */
    private fun unmatchedEmulators(): Set<String> {
        val ours = sessions.values.map { it.serial }.toSet()
        return devices.value.map { it.serial }.filter { emulatorSerial.matches(it) && it !in external && it !in ours }.toSet()
    }

    private suspend fun boot(session: Session) {
        val outcome = withTimeoutOrNull(BOOT_TIMEOUT_MS) {
            coroutineScope {
                val stages = async { awaitReady(session); Outcome.Ready }
                select<Outcome> {
                    session.process.exit.onAwait { Outcome.Exited(it) }
                    stages.onAwait { it }
                }.also { stages.cancel() }
            }
        }
        when (outcome) {
            Outcome.Ready -> ready(session)
            is Outcome.Exited -> fail(session, exitReason(session, outcome.code))
            null -> {
                synchronized(lock) {
                    if (sessions[session.avdId] !== session) return
                    set(session.avdId, AvdState.Stopping(session.serial))
                }
                val listed = devices.value.any { it.serial == session.serial }
                if (!listed || !killAndWait(session.serial)) destroy(session.process)
                fail(session, BOOT_TIMEOUT_REASON, timedOut = true)
            }
        }
    }

    private suspend fun awaitReady(session: Session) {
        val serial = session.serial
        devices.first { list -> list.any { it.serial == serial } }
        setStage(session, BootStage.Booting)
        while (!bootCompleted(serial)) delay(POLL_MS)
        setStage(session, BootStage.WaitingForAdb)
        devices.first { list -> list.any { it.serial == serial && it.state == DeviceState.Device && it.info != null } }
    }

    private suspend fun bootCompleted(serial: String): Boolean = try {
        withTimeoutOrNull(BOOT_CHECK_TIMEOUT_MS) { adb.shell(serial, "getprop sys.boot_completed") }?.trim() == "1"
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun setStage(session: Session, stage: BootStage) {
        synchronized(lock) {
            if (sessions[session.avdId] === session && stateOf(session.avdId) is AvdState.Booting) {
                set(session.avdId, AvdState.Booting(session.serial, stage, session.startedAt, session.cold))
            }
        }
    }

    /** Test seam for the ready/stop race: what the boot does once [avdId]'s emulator is ready. */
    internal fun onReady(avdId: String) {
        synchronized(lock) { sessions[avdId] }?.let(::ready)
    }

    /** Test seam for the exit/stop race: what the boot does when [avdId]'s process exits with [code]. */
    internal fun onExited(avdId: String, code: Int) {
        synchronized(lock) { sessions[avdId] }?.let { fail(it, exitReason(it, code)) }
    }

    private fun exitReason(session: Session, code: Int): String {
        val reason = failureReason(session.log)
        return "Emulator exited (code $code)." + (reason?.let { " $it" } ?: "")
    }

    /** Only a session still booting becomes Running: a Stop that got in first wins. */
    private fun ready(session: Session) {
        synchronized(lock) {
            if (sessions[session.avdId] !== session || stateOf(session.avdId) !is AvdState.Booting) return
            set(session.avdId, AvdState.Running(session.serial))
        }
        val took = clock() - session.startedAt
        telemetry.track(TelemetryEvent.EmulatorStarted(coldBoot = session.cold, success = true, bootSeconds = took / 1000))
        // Only warm boots feed the progress estimate; a cold boot's time would overstate the next warm one.
        if (!session.cold && !session.quiet) {
            settings.update { s ->
                val prefs = s.emulatorPrefs[session.avdId] ?: EmulatorPrefs()
                s.copy(emulatorPrefs = s.emulatorPrefs + (session.avdId to prefs.copy(lastBootMillis = took)))
            }
        }
        if (!session.quiet && settings.settings.value.emulatorPrefs[session.avdId]?.mirrorWhenReady == true) {
            // The window grows out of the emulator's row when it is on screen. The row's bounds are read on the UI
            // thread, where Compose lays it out; the row registers them while Booting, so they are there already.
            scope.launch(uiContext) {
                MirrorOrigins.buttonOnScreen(session.serial)?.let { MirrorOrigins.record(it) }
                mirrors.request(session.serial)
            }
            _notices.tryEmit(EmulatorNotice("${session.name} is ready. Opening its mirror window…", mirrorSerial = session.serial))
        } else {
            _notices.tryEmit(EmulatorNotice("${session.name} is ready."))
        }
    }

    /**
     * Only a session still booting fails, so a user Stop never ends as Failed. [timedOut]: the boot timeout set
     * Stopping itself before stopping the emulator, so that Stopping is accepted too.
     */
    private fun fail(session: Session, reason: String, timedOut: Boolean = false) {
        synchronized(lock) {
            if (sessions[session.avdId] !== session) return
            val state = stateOf(session.avdId)
            if (state !is AvdState.Booting && !(timedOut && state == AvdState.Stopping(session.serial))) return
            sessions.remove(session.avdId)
            set(session.avdId, AvdState.Failed(reason, session.cold))
            rematch()
        }
        val took = clock() - session.startedAt
        telemetry.track(TelemetryEvent.EmulatorStarted(coldBoot = session.cold, success = false, bootSeconds = took / 1000))
        _notices.tryEmit(EmulatorNotice("${session.name} didn't start.", logFile = session.log))
    }

    private suspend fun stopListed(avdId: String, name: String, serial: String, session: Session?) {
        val gone = killAndWait(serial)
        if (!gone && session != null) destroy(session.process)
        val couldNotStop = synchronized(lock) {
            if (session != null && sessions[avdId] === session) {
                sessions.remove(avdId)
                rematch()
            }
            if (stateOf(avdId) != AvdState.Stopping(serial)) return
            if (gone || session != null) {
                set(avdId, AvdState.Stopped)
                false
            } else {
                set(avdId, AvdState.Running(serial))
                true
            }
        }
        if (couldNotStop) _notices.tryEmit(EmulatorNotice("Couldn't stop $name."))
    }

    /** `emu kill`, then true once [serial] leaves the device list, false when it is still there after [STOP_WAIT_MS]. */
    private suspend fun killAndWait(serial: String): Boolean = withTimeoutOrNull(STOP_WAIT_MS) {
        try {
            adb.execWithTimeout(KILL_TIMEOUT_MS, "-s", serial, "emu", "kill")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Still wait: the tracker says whether it went.
        }
        devices.first { list -> list.none { it.serial == serial } }
    } != null

    private suspend fun destroy(process: EmulatorProcess) {
        process.destroy()
        if (withTimeoutOrNull(DESTROY_GRACE_MS) { process.exit.await() } == null) process.destroyForcibly()
    }

    private fun onDevices(list: List<Device>) {
        val toAsk = synchronized(lock) {
            val listed = list.map { it.serial }.toSet()
            val gone = external.filterKeys { it !in listed }
            for ((serial, id) in gone) {
                external.remove(serial)
                if (stateOf(id) == AvdState.Running(serial)) set(id, AvdState.Stopped)
            }
            // Ours that were Running and have gone (closed or crashed): Stopped, following the tracker.
            sessions.values.filter { it.serial !in listed && stateOf(it.avdId) == AvdState.Running(it.serial) }
                .forEach {
                    sessions.remove(it.avdId)
                    set(it.avdId, AvdState.Stopped)
                }
            val keys = list.map { it.serial to it.transportId }.toSet()
            asked.retainAll(keys)
            list.filter { d ->
                emulatorSerial.matches(d.serial) && d.state == DeviceState.Device &&
                    d.serial !in external && sessions.values.none { it.serial == d.serial } &&
                    asked.add(d.serial to d.transportId)
            }
        }
        for (device in toAsk) scope.launch { identify(device) }
    }

    /** Maps an emulator we did not start (or started before a relaunch) to its AVD: it then shows as Running. */
    private suspend fun identify(device: Device) {
        val id = avdNameOf(device.serial)
        synchronized(lock) {
            if (id == null) {
                asked.remove(device.serial to device.transportId)
                return
            }
            if (devices.value.none { it.serial == device.serial }) return
            if (id in checks || sessions.containsKey(id) || sessions.values.any { it.serial == device.serial }) {
                // Ours is booting this AVD (or owns the serial): ask again once that session ends.
                asked.remove(device.serial to device.transportId)
                return
            }
            external[device.serial] = id
            val current = stateOf(id)
            if (current is AvdState.Stopped || current is AvdState.Failed) set(id, AvdState.Running(device.serial))
        }
    }

    /** The AVD id the emulator on [serial] runs (`adb emu avd name`), or null when it cannot say. */
    private suspend fun avdNameOf(serial: String): String? {
        val result = try {
            adb.execWithTimeout(AVD_NAME_TIMEOUT_MS, "-s", serial, "emu", "avd", "name")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return result?.takeIf { it.exitCode == 0 }?.stdout?.lineSequence()?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() && it != "OK" }
    }

    /** After a session ends: emulators of its AVD it was hiding are matched again. The lock is reentrant. */
    private fun rematch() = onDevices(devices.value)

    /** Callers hold [lock]. */
    private fun set(avdId: String, state: AvdState) {
        val next = if (state == AvdState.Stopped) _states.value - avdId else _states.value + (avdId to state)
        _states.value = next
        _bootingSerials.value = next.values.filterIsInstance<AvdState.Booting>().map { it.serial }.toSet()
    }
}

/**
 * What a wipe deletes inside an AVD folder: the snapshots (first, so a wipe stopped by an error never leaves a
 * snapshot to load over fresh data), then the user data and cache images (raw and qcow2 overlay).
 */
internal val WIPE_ENTRIES = listOf("snapshots", "userdata-qemu.img", "userdata-qemu.img.qcow2", "cache.img", "cache.img.qcow2")

/**
 * A running emulator's lock files in its AVD folder (also one started elsewhere that adb does not list yet). Both stay
 * behind after it exits (`multiinstance.lock` in every AVD that ever booted, `hardware-qemu.ini.lock` after a crash),
 * so only a held one counts: see [heldAvdLock].
 */
internal const val PID_LOCK = "hardware-qemu.ini.lock"
internal const val INSTANCE_LOCK = "multiinstance.lock"

private val pidText = Regex("""\d+""")

/** True while a process with [pid] runs. */
private fun pidAlive(pid: Long): Boolean = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

/**
 * The name of a lock in [root] that a running emulator holds, or null when there is none (or only stale ones).
 * [PID_LOCK] holds the emulator's pid (a file, or on Windows a folder with a `pid` file): held while that process is
 * alive; unreadable or not a number counts as stale. [INSTANCE_LOCK] is held while another process has a file lock on
 * it: a lock we get is released at once; when the platform cannot say, it does not refuse.
 */
internal fun heldAvdLock(root: Path, alive: (Long) -> Boolean = ::pidAlive): String? {
    val pidLock = root.resolve(PID_LOCK)
    val pidFile = if (Files.isDirectory(pidLock, LinkOption.NOFOLLOW_LINKS)) pidLock.resolve("pid") else pidLock
    val pid = runCatching {
        if (!Files.isRegularFile(pidFile, LinkOption.NOFOLLOW_LINKS)) null
        else pidText.find(Files.readString(pidFile))?.value?.toLongOrNull()
    }.getOrNull()
    if (pid != null && alive(pid)) return PID_LOCK

    val instance = root.resolve(INSTANCE_LOCK)
    if (Files.isRegularFile(instance, LinkOption.NOFOLLOW_LINKS)) {
        val held = try {
            FileChannel.open(instance, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
                val lock = channel.tryLock()
                lock?.release()
                lock == null
            }
        } catch (_: OverlappingFileLockException) {
            true
        } catch (_: Exception) {
            // No way to tell (no write access, locks unsupported): not counted as held.
            false
        }
        if (held) return INSTANCE_LOCK
    }
    return null
}

/** A create, wipe or delete refused before it changed anything; the message completes "Couldn't wipe <name>: …". */
internal class AvdRefused(message: String) : Exception(message)

/** Why [avd] wasn't deleted. */
internal fun avdDeleteFailure(avd: Avd, e: Throwable): String = "Couldn't delete ${avd.name}: ${failureText(e)}"

/** The end of "Couldn't create <name>: …", and the same for wipe and delete, for [e], with a full stop. */
internal fun failureText(e: Throwable): String {
    val text = when (e) {
        is AvdRefused -> e.message.orEmpty()
        is FileSystemException -> listOfNotNull(e.file?.let { runCatching { Path.of(it).fileName?.toString() }.getOrNull() ?: it }, e.reason ?: plainReason(e))
            .joinToString(": ")
        else -> e.message.orEmpty()
    }
    return text.ifBlank { e::class.simpleName.orEmpty() }.removeSuffix(".") + "."
}

/** For the exceptions that carry only a path: a file name alone doesn't say what went wrong. */
private fun plainReason(e: FileSystemException): String? = when (e) {
    is AccessDeniedException -> "access denied"
    is FileAlreadyExistsException -> "already exists"
    is NoSuchFileException -> "not found"
    else -> null
}

/**
 * Deletes [WIPE_ENTRIES] inside [dir] (missing ones are fine) and nothing else. Every entry must resolve inside the
 * folder's real path, or nothing is deleted and this throws [AvdRefused]. A symbolic link (or Windows junction)
 * among them is deleted itself, never what it points at; `snapshots` is deleted file by file without following links.
 */
internal fun wipeAvdData(dir: Path) {
    // A symlinked AVD folder is fine: where it points is the AVD.
    val root = dir.toRealPath()
    // The catalog's `path=` can name any folder: only one with an AVD's config.ini is wiped.
    if (!Files.isRegularFile(root.resolve("config.ini"), LinkOption.NOFOLLOW_LINKS)) {
        throw AvdRefused("its folder has no config.ini. Nothing was deleted")
    }
    heldAvdLock(root)?.let { throw AvdRefused("it's running ($it is held)") }
    val entries = WIPE_ENTRIES.map { root.resolve(it) }.filter { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }
    // All checked before any is deleted: a wipe either refuses or deletes.
    for (entry in entries) {
        val real = try {
            entry.toRealPath()
        } catch (_: IOException) {
            null
        }
        if (entry.parent != root || real == null || real == root || !real.startsWith(root)) {
            throw AvdRefused("${entry.fileName} points outside its AVD folder. Nothing was deleted")
        }
    }
    entries.forEach { deleteEntry(it) }
}

/** True for a symbolic link or a Windows junction, which can read as a directory. */
internal fun isLink(path: Path): Boolean {
    val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    return attrs.isSymbolicLink || attrs.isOther
}

/** Deletes [entry]: a folder with everything in it, a link (or junction) itself. */
internal fun deleteEntry(entry: Path, delete: (Path) -> Unit = { Files.delete(it) }) {
    if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS) && !isLink(entry)) deleteTree(entry, delete) else delete(entry)
}

/**
 * Deletes [start] and everything in it, one file or empty folder at a time with [delete]. Links are never followed: a
 * link (or junction) inside is deleted itself.
 */
internal fun deleteTree(start: Path, delete: (Path) -> Unit = { Files.delete(it) }) {
    // No FOLLOW_LINKS: a symbolic link is visited as a file, so deleting it removes only the link.
    Files.walkFileTree(start, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            // A Windows junction can read as a directory: delete the junction itself, never walk into it.
            if (dir != start && (attrs.isOther || attrs.isSymbolicLink)) {
                delete(dir)
                return FileVisitResult.SKIP_SUBTREE
            }
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

/** `<sdk>/emulator/emulator -avd <id> -port <port> [-no-window] [-no-snapshot-load]`. */
internal fun emulatorCommand(sdk: AndroidSdk, avd: Avd, port: Int, showWindow: Boolean, cold: Boolean): List<String> =
    buildList {
        add(sdk.emulator.toString())
        addAll(listOf("-avd", avd.id, "-port", port.toString()))
        if (!showWindow) add("-no-window")
        if (cold) add("-no-snapshot-load")
    }

/** An app opened from Finder or the Start menu has neither variable; the emulator needs them to find its images. */
internal fun emulatorEnv(sdk: AndroidSdk): Map<String, String> =
    mapOf("ANDROID_SDK_ROOT" to sdk.root.toString(), "ANDROID_HOME" to sdk.root.toString())

/** Where [avd] is: the emulator doesn't look in every folder that the app does ([avdHomes]). */
private fun avdEnv(avd: Avd): Map<String, String> = mapOf("ANDROID_AVD_HOME" to avd.ini.toAbsolutePath().parent.toString())

/**
 * The lowest even port of [ports] with no `emulator-<port>` in [connected] and both it and the next port
 * free; null when none is.
 */
internal fun pickPort(connected: Set<String>, ports: IntRange = FIRST_PORT..LAST_PORT, isFree: (Int) -> Boolean): Int? =
    (ports step 2).firstOrNull { "emulator-$it" !in connected && isFree(it) && isFree(it + 1) }

private val failureLine = Regex("""(?:ERROR|FATAL)\s*\|\s*(.*)|PANIC:\s*(.*)""")

/** The text after the last `ERROR |`, `FATAL |` or `PANIC:` line of the emulator's [log]; null when there is none. */
internal fun failureReason(log: Path): String? {
    val text = try {
        String(Files.readAllBytes(log), Charsets.UTF_8)
    } catch (_: IOException) {
        return null
    }
    return text.lineSequence().mapNotNull { line ->
        failureLine.find(line)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.trim() }?.takeIf { it.isNotEmpty() }
    }.lastOrNull()
}

/** True when [port] can be bound on 127.0.0.1. */
internal fun loopbackPortFree(port: Int): Boolean = try {
    ServerSocket().use { it.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port)) }
    true
} catch (_: IOException) {
    false
}

/**
 * Starts the emulator with [ProcessBuilder], output to the log file (a file, not a pipe: see `AdbClient.runAdb`).
 * The process is never destroyed on app exit, so emulators outlive the app.
 */
object SystemProcessStarter : ProcessStarter {
    override fun start(command: List<String>, env: Map<String, String>, log: Path): EmulatorProcess =
        startProcess(command, env, ProcessBuilder.Redirect.to(log.toFile()))
}

private fun startProcess(command: List<String>, env: Map<String, String>, output: ProcessBuilder.Redirect): EmulatorProcess {
    val process = ProcessBuilder(command)
        .apply { environment().putAll(env) }
        .redirectInput(ProcessBuilder.Redirect.from(File(if (Os.isWindows) "NUL" else "/dev/null")))
        .redirectErrorStream(true)
        .redirectOutput(output)
        .start()
    return SystemEmulatorProcess(process)
}

/** Starts a program whose exit code is all that matters. */
internal fun startQuietly(command: List<String>, env: Map<String, String>): EmulatorProcess =
    startProcess(command, env, ProcessBuilder.Redirect.DISCARD)

/** Runs [command] to its end, however long that takes. */
internal suspend fun exitCodeOf(command: List<String>): Int = startQuietly(command, emptyMap()).exit.await()

/**
 * Destroys the process tree, not just the launcher: on Windows `emulator.exe` runs qemu as a child, which
 * `Process.destroy` alone leaves running. Children are listed before the parent dies (then they are re-parented and
 * no longer its descendants) and kept, so [destroyForcibly] still reaches them after the grace period.
 */
internal class SystemEmulatorProcess(private val process: Process) : EmulatorProcess {
    private val children = java.util.concurrent.ConcurrentHashMap.newKeySet<ProcessHandle>()

    override val exit: Deferred<Int> = CompletableDeferred<Int>().also { exit ->
        process.onExit().whenComplete { p, _ -> exit.complete(p?.exitValue() ?: -1) }
    }

    override fun destroy() {
        process.descendants().forEach { children += it }
        children.forEach { it.destroy() }
        process.destroy()
    }

    override fun destroyForcibly() {
        process.descendants().forEach { children += it }
        children.forEach { it.destroyForcibly() }
        process.destroyForcibly()
    }
}
