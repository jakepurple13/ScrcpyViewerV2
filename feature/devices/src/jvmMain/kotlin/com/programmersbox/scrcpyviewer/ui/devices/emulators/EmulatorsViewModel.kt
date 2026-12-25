package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.packages.title
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.EmulatorDownloads
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.EmulatorCatalog
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.NO_LIST
import com.programmersbox.scrcpyviewer.emulator.createRefusal
import com.programmersbox.scrcpyviewer.emulator.foldersOnTheWay
import com.programmersbox.scrcpyviewer.emulator.installRefusal
import com.programmersbox.scrcpyviewer.emulator.isNeeded
import com.programmersbox.scrcpyviewer.emulator.isSameVersion
import com.programmersbox.scrcpyviewer.emulator.licenseToAccept
import com.programmersbox.scrcpyviewer.emulator.namesBeingCreated
import com.programmersbox.scrcpyviewer.emulator.notAccepted
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.avdFingerprint
import com.programmersbox.scrcpyviewer.emulator.avdOrder
import com.programmersbox.scrcpyviewer.emulator.EmulatorEnvironment
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.installFolder
import com.programmersbox.scrcpyviewer.emulator.sdkRoot
import com.programmersbox.scrcpyviewer.emulator.packages.installSpace
import com.programmersbox.scrcpyviewer.emulator.userNames
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.defaultViewModelScope
import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/**
 * One AVD in the Emulators section. [size] is null until its folder has been measured (or when that failed). While
 * [wiping], its data is being deleted: it cannot start or be wiped again.
 */
data class EmulatorRow(
    val avd: Avd,
    val state: AvdState,
    val size: Long?,
    val prefs: EmulatorPrefs,
    val wiping: Boolean = false,
    /** An emulator process of ours for it has not exited yet (the row may already read Stopped): no wipe until then. */
    val exiting: Boolean = false,
    /** Its files are being deleted: it cannot start, be wiped or be deleted again. */
    val deleting: Boolean = false,
    /** Where turning on Windows Hypervisor Platform is, when it failed for want of that. */
    val turnOn: TurnOnStatus = TurnOnStatus.NotAsked,
)

/**
 * An Android version of the SDK, and the names of the emulators on it: Gradle managed devices and new emulators that wait
 * for it too. [size] is null until measured.
 */
data class InstalledVersion(val image: SystemImage, val users: List<String>, val size: Long?)

/** Where the lists of versions to download are. */
enum class RemoteState { NotLoaded, Loading, Loaded, Failed }

data class EmulatorsUiState(
    /** Null until the first read finishes. */
    val sdk: SdkLookup? = null,
    /** Catalog AVDs, sorted by name. */
    val rows: List<EmulatorRow> = emptyList(),
    val expanded: Boolean = true,
    /** Emulators still booting: the connected rows leave them out until they are ready. */
    val hiddenSerials: Set<String> = emptySet(),
    /** The user's home folder, shown as `~` in the SDK line. */
    val home: Path? = null,
    /** The Android versions installed in the SDK that run on this computer, newest first. */
    val images: List<SystemImage> = emptyList(),
    /** By [SystemImage.sysdir], the size on disk of each image measured so far. */
    val imageSizes: Map<String, Long> = emptyMap(),
    /** By AVD id, its image when no other AVD uses it and it can be deleted: deleting the AVD can take that along. */
    val deletableImages: Map<String, SystemImage> = emptyMap(),
    /** [images] and the versions that can be downloaded, newest first. */
    val offers: List<SystemImage> = emptyList(),
    val remote: RemoteState = RemoteState.NotLoaded,
    /** The new emulators that have no row in [rows] yet. */
    val pending: List<PendingEmulator> = emptyList(),
    /** What is free for a new emulator, or null when that can't be read. */
    val freeSpace: Long? = null,
    /** The installed emulator's version, or null when that can't be read. */
    val emulatorVersion: Revision? = null,
    /** By license id, those the user has to accept before downloading a version of [offers] or a tool. */
    val licensesToAccept: Map<String, License> = emptyMap(),
    /** By AVD id, the [PendingEmulator.key] it had, so that its row can stay the same one. */
    val rowKeys: Map<String, Long> = emptyMap(),
    /** Where downloads go, or why they can't. Null until the first read finishes. */
    val installFolder: InstallFolder? = null,
    /** Google has an Android Emulator for this computer. */
    val supported: Boolean = true,
    val tools: EmulatorTools = EmulatorTools(),
    /** By AVD id, the emulators that wait for their tools to start. */
    val installing: Map<String, PendingState> = emptyMap(),
    /** [images] with who uses them. When an AVD can't be read, only the users that are known. */
    val versions: List<InstalledVersion> = emptyList(),
    /**
     * Those of [versions] that can be deleted: no emulator uses them, and they aren't being deleted. Empty while the size of
     * one isn't known, when an AVD can't be read, and when nothing can be written in the SDK.
     */
    val unused: List<InstalledVersion> = emptyList(),
    /** By [SystemImage.sysdir], those of [versions] that are being deleted. */
    val deletingVersions: Set<String> = emptySet(),
) {
    /** What to download before anything can start: empty when nothing is missing, null as in [EmulatorTools]. */
    val toolsNeeded: List<RemotePackage>? get() = tools.needed

    /** What creating with [image] downloads besides the image; null when it can't be used. */
    fun toolsFor(image: SystemImage): List<RemotePackage>? = tools.forImage(image)

    /** The folders ([SystemImage.dir]) of the versions that a new emulator is getting. */
    val downloading: Set<Path> by lazy { foldersOnTheWay(pending) }

    /** The names a new emulator can't have. */
    val takenNames: Set<String> by lazy { (rows.map { it.avd.name } + pending.map { it.new.name }).toSet() }

    /**
     * By serial, the display name of each catalog AVD with an emulator on it (ours, or one started elsewhere once
     * matched): the connected rows title an emulator with it instead of its system model.
     */
    val avdNames: Map<String, String> by lazy {
        rows.mapNotNull { row ->
            val serial = when (val st = row.state) {
                is AvdState.Booting -> st.serial
                is AvdState.Running -> st.serial
                is AvdState.Stopping -> st.serial
                else -> null
            }
            serial?.let { it to row.avd.name }
        }.toMap()
    }
}

sealed interface EmulatorEvent {
    data class Start(val avdId: String) : EmulatorEvent
    data class ColdBoot(val avdId: String) : EmulatorEvent
    data class Stop(val avdId: String) : EmulatorEvent
    data class Retry(val avdId: String) : EmulatorEvent
    data class ToggleMirror(val avdId: String) : EmulatorEvent
    data class ToggleWindow(val avdId: String) : EmulatorEvent

    /** Show in Finder / Show in folder: the AVD's folder in the file manager. */
    data class Reveal(val avdId: String) : EmulatorEvent

    /** Wipe data, once confirmed in the dialog. */
    data class Wipe(val avdId: String) : EmulatorEvent

    /**
     * Creates an emulator, as chosen in the New emulator dialog. [acceptedLicenses] are those the user ticked there:
     * nothing whose license still has to be accepted is downloaded without it.
     */
    data class Create(val new: NewAvd, val acceptedLicenses: Set<License> = emptySet()) : EmulatorEvent

    /** Downloads the missing tools, once confirmed in the dialog, then starts. */
    data class InstallAndStart(val avdId: String, val cold: Boolean, val acceptedLicenses: Set<License>) : EmulatorEvent

    /** Drops the download of tools that an emulator waits for to start. */
    data class CancelInstall(val avdId: String) : EmulatorEvent
    data class RetryInstall(val avdId: String) : EmulatorEvent

    /** Turn on, in the dialog behind Fix…: only then does Windows ask for administrator rights. Starts the emulator after. */
    data class TurnOnVirtualization(val avdId: String) : EmulatorEvent

    /** The New emulator dialog opened, or its Retry was pressed. */
    data object LoadVersions : EmulatorEvent

    /** Drops a new emulator that isn't created yet. */
    data class CancelPending(val key: Long) : EmulatorEvent
    data class RetryPending(val key: Long) : EmulatorEvent

    /** Delete emulator, once confirmed in the dialog. [withImage] also deletes the Android version only it used. */
    data class Delete(val avdId: String, val withImage: Boolean) : EmulatorEvent

    /** Deletes Android versions, by [SystemImage.sysdir]. Only those in [EmulatorsUiState.unused] go. */
    data class DeleteVersions(val sysdirs: Set<String>) : EmulatorEvent
    data class SetExpanded(val expanded: Boolean) : EmulatorEvent
    data class SdkChosen(val path: String) : EmulatorEvent
    data object Reload : EmulatorEvent
}

/** An [EmulatorCatalog], and what it can't say because it changes between two reads. */
private data class Catalog(
    val read: EmulatorCatalog = EmulatorCatalog(),
    /** Being created without a download. One leaves with the first read that began after its create ended. */
    val creating: List<NewAvd> = emptyList(),
    /** The folders of the versions being deleted. One leaves with the first read that began after its delete ended. */
    val deletingVersions: Set<Path> = emptySet(),
)

/** What comes from the catalog and from the new emulators, taken together so that a row never shows in both or neither. */
private data class Listing(
    val catalog: Catalog,
    val pending: List<PendingEmulator>,
    val installing: Map<String, PendingState>,
    val remote: RemoteState,
)

private data class LauncherState(
    val avds: Map<String, AvdState>,
    val wiping: Set<String>,
    val alive: Set<String>,
    val deleting: Set<String>,
    val turnOn: TurnOnStatus,
    val supported: Boolean = true,
)

/**
 * The Devices screen's Emulators section: the catalog (the SDK, its AVDs and Android versions, read off the main
 * thread), each AVD's launcher state, and its saved preferences. The catalog is read when the screen opens (it sends
 * [EmulatorEvent.Reload]), after a new SDK folder is chosen, and after a start, stop, wipe, create or delete. The sizes
 * of AVDs and images (`du`, up to 30 s each) are measured in the background on those reads except after a start: a
 * running emulator's size need not refresh, and a Stop measures again.
 * A folder whose fingerprint is unchanged since it was measured keeps its size without running `du` again.
 *
 * It also holds what the New emulator dialog needs ([EmulatorEvent.LoadVersions]) and the new emulators that aren't real
 * yet ([EmulatorDownloads]).
 */
@KoinViewModel
class EmulatorsViewModel(
    private val launcher: EmulatorLauncher,
    private val settings: AppSettings,
    /** Env, home and folder sizes: the machine's in the app, fakes in tests (no real SDK read, no `du`). */
    // Given at Koin start (startAppKoin); the class-level @Provided isn't seen across modules.
    @Provided environment: EmulatorEnvironment,
    private val downloads: EmulatorDownloads,
    /** Reads the catalog, and creates and deletes. */
    private val control: EmulatorControl,
    scope: CoroutineScope = defaultViewModelScope(),
    private val os: OpenPlatform = OpenPlatform.current(),
    private val io: CoroutineContext = Dispatchers.IO,
    /** Shows an AVD folder in Finder / Explorer (its parent folder on Linux); tests record it instead. */
    private val reveal: (Path) -> Unit = { revealInFolder(it, os) },
    /** A cheap check of whether a folder changed since it was last measured (see [avdFingerprint]). */
    private val fingerprintOf: (Path) -> Any? = ::avdFingerprint,
) : ViewModel(scope) {
    private val home = environment.home
    private val sizeOf = environment.sizeOf
    private val catalog = MutableStateFlow(Catalog())

    /** By folder, for AVDs and images. */
    private val sizes = MutableStateFlow<Map<Path, Long>>(emptyMap())
    private var loadJob: Job? = null
    private var sizeJob: Job? = null
    private var measurePending = false

    /** Google's lists, once loaded. They stay in use while newer ones load, and when that fails. */
    private var packages: List<RemotePackage>? = null
    private var versionsJob: Job? = null

    /** Stays [RemoteState.Loading] after a load: the state is Loaded once the catalog holds its versions. */
    private val loading = MutableStateFlow(RemoteState.NotLoaded)
    private val rowKeys = mutableMapOf<String, Long>()

    /** A folder's fingerprint when its size in [sizes] was measured: unchanged ones are not measured again. */
    private val measuredAs = mutableMapOf<Path, Any>()

    val state: StateFlow<EmulatorsUiState> = combine(
        combine(catalog, downloads.pending, downloads.installing, loading, ::Listing), sizes,
        combine(launcher.states, launcher.wiping, launcher.processAlive, launcher.deleting, launcher.turnOnStatus, ::LauncherState)
            .combine(launcher.supported) { launched, supported -> launched.copy(supported = supported) },
        launcher.bootingSerials, settings.settings,
    ) { listing, sizes, launched, booting, s ->
        val cat = listing.catalog.read
        val deleting = listing.catalog.deletingVersions
        // A catalog read can find an AVD's files before the queue says it is created: it stays pending until then.
        val making = namesBeingCreated(listing.pending)
        val avds = cat.avds.filterNot { it.name in making }
        val listed = avds.mapTo(mutableSetOf()) { it.id }
        val pending = listing.pending.filter { new ->
            val id = new.avdId?.takeIf { it in listed } ?: return@filter true
            rowKeys[id] = new.key
            false
        }
        val versions = cat.images.map { image ->
            val coming = (pending.map { it.new } + listing.catalog.creating).filter { isSameVersion(it.image, image) }.map { it.name }
            InstalledVersion(image, userNames(cat.users[image.sysdir].orEmpty() + coming), sizes[image.dir])
        }
        val unused = versions.filter { it.users.isEmpty() && it.image in cat.deletableVersions && it.image.dir !in deleting }
        EmulatorsUiState(
            sdk = cat.sdk,
            // Only catalog AVDs: the launcher's map may hold others (an emulator of a Gradle managed device).
            rows = avds.map { avd ->
                val state = launched.avds[avd.id] ?: AvdState.Stopped
                EmulatorRow(
                    avd, state, sizes[avd.dir], s.emulatorPrefs[avd.id] ?: EmulatorPrefs(),
                    wiping = avd.id in launched.wiping,
                    exiting = avd.id in launched.alive,
                    deleting = avd.id in launched.deleting,
                    turnOn = launched.turnOn.takeIf { (state as? AvdState.Failed)?.problem == AccelProblem.WindowsFeatureOff }
                        ?: TurnOnStatus.NotAsked,
                )
            },
            expanded = s.emulatorsExpanded,
            hiddenSerials = booting,
            home = home,
            images = cat.images,
            imageSizes = cat.images.mapNotNull { image -> sizes[image.dir]?.let { image.sysdir to it } }.toMap(),
            deletableImages = cat.deletableImages.filterValues { !isNeeded(it, pending) },
            offers = cat.offers,
            remote = if (cat.withRemote) RemoteState.Loaded else listing.remote,
            pending = pending,
            freeSpace = cat.freeSpace,
            emulatorVersion = cat.emulatorVersion,
            licensesToAccept = cat.licensesToAccept,
            rowKeys = rowKeys.toMap(),
            installFolder = cat.installFolder,
            supported = launched.supported,
            tools = cat.tools,
            installing = listing.installing,
            versions = versions,
            unused = unused.takeIf { all -> all.none { it.size == null } }.orEmpty(),
            deletingVersions = cat.images.filter { it.dir in deleting }.mapTo(mutableSetOf()) { it.sysdir },
        )
    }.stateIn(
        viewModelScope, SharingStarted.Eagerly,
        EmulatorsUiState(expanded = settings.settings.value.emulatorsExpanded, home = home, supported = launcher.supported.value),
    )

    init {
        // The first read comes from the Devices screen's Reload as it opens.
        // A stop (here or elsewhere) changes the AVD's size on disk: read the catalog again once it is Stopped.
        viewModelScope.launch {
            var before = launcher.states.value.keys
            launcher.states.collect { now ->
                val stopped = before - now.keys
                // A run changes the folder even if its fingerprint happens to look the same: always measure it again.
                catalog.value.read.avds.filter { it.id in stopped }.forEach { measuredAs.remove(it.dir) }
                if (stopped.isNotEmpty()) reload()
                before = now.keys
            }
        }
        // An install that ended changes the versions, the tools and the free space, and a created emulator has to be listed.
        viewModelScope.launch {
            var before = emptySet<Pair<Long, Any>>()
            downloads.pending.collect { pending ->
                val now = pending.mapNotNullTo(mutableSetOf()) { new ->
                    val ended = new.state == PendingState.Creating || new.state is PendingState.Failed
                    if (ended || new.avdId != null) new.key to (new.avdId ?: new.state) else null
                }
                if ((now - before).isNotEmpty()) reload()
                before = now
            }
        }
        // Creates and deletes, also those that an agent asked for.
        var ended = control.work.value.ended
        viewModelScope.launch {
            control.work.collect { now ->
                catalog.update { it.copy(creating = (it.creating + now.creating).distinct()) }
                if (now.ended != ended) reload()
                ended = now.ended
            }
        }
        // Not only those asked for here: a view model that is gone by now can have asked too.
        viewModelScope.launch {
            var before = emptySet<Path>()
            launcher.deletingImages.collect { now ->
                catalog.update { it.copy(deletingVersions = it.deletingVersions + now) }
                if (!now.containsAll(before)) reload()
                before = now
            }
        }
        // An emulator that an app killed halfway had moved aside is back only after the first read.
        val cleanups = downloads.cleanups.value
        viewModelScope.launch { downloads.cleanups.dropWhile { it == cleanups }.collect { reload() } }
        // Not waited for: the rows don't need it.
        viewModelScope.launch { launcher.checkSupported() }
        // Tools for a start leave the list once it is started, or canceled.
        viewModelScope.launch {
            var before = emptyMap<String, PendingState>()
            downloads.installing.collect { now ->
                val failed = now.any { (id, state) -> state is PendingState.Failed && before[id] != state }
                if (failed || before.keys.any { it !in now }) reload()
                before = now
            }
        }
        // Only after the state lists the row: dropped earlier, it could be in neither list for a moment.
        viewModelScope.launch {
            state.collect { s ->
                val listed = s.rows.mapTo(mutableSetOf()) { it.avd.id }
                downloads.pending.value.filter { it.avdId in listed }.forEach { downloads.settled(it.key) }
            }
        }
    }

    fun onEvent(event: EmulatorEvent) {
        when (event) {
            is EmulatorEvent.Start -> start(event.avdId, cold = false)
            is EmulatorEvent.ColdBoot -> start(event.avdId, cold = true)
            is EmulatorEvent.Retry -> start(event.avdId, cold = (row(event.avdId)?.state as? AvdState.Failed)?.cold == true)
            is EmulatorEvent.Stop -> launcher.stop(event.avdId, row(event.avdId)?.avd?.name ?: event.avdId)
            is EmulatorEvent.ToggleMirror -> updatePrefs(event.avdId) { it.copy(mirrorWhenReady = !it.mirrorWhenReady) }
            is EmulatorEvent.ToggleWindow -> updatePrefs(event.avdId) { it.copy(showWindow = !it.showWindow) }
            is EmulatorEvent.Reveal -> catalog.value.read.avds.firstOrNull { it.id == event.avdId }?.let { reveal(it.dir) }
            is EmulatorEvent.Wipe -> wipe(event.avdId)
            is EmulatorEvent.Create -> create(event.new, event.acceptedLicenses)
            is EmulatorEvent.InstallAndStart -> installAndStart(event)
            is EmulatorEvent.CancelInstall -> announceCanceled(downloads.cancelInstall(event.avdId))
            is EmulatorEvent.RetryInstall -> downloads.retryInstall(event.avdId)
            is EmulatorEvent.TurnOnVirtualization -> turnOnVirtualization(event.avdId)
            EmulatorEvent.LoadVersions -> load()
            is EmulatorEvent.CancelPending -> cancel(event.key)
            is EmulatorEvent.RetryPending -> downloads.retry(event.key)
            is EmulatorEvent.Delete -> delete(event.avdId, event.withImage)
            is EmulatorEvent.DeleteVersions -> deleteVersions(event.sysdirs)
            is EmulatorEvent.SetExpanded -> settings.update { it.copy(emulatorsExpanded = event.expanded) }
            is EmulatorEvent.SdkChosen -> {
                // Saved even when it is not an SDK: the section then says what it found there.
                settings.update { it.copy(androidSdkPath = event.path) }
                reload()
            }
            EmulatorEvent.Reload -> reload()
        }
    }

    private fun row(avdId: String): EmulatorRow? = state.value.rows.firstOrNull { it.avd.id == avdId }

    private fun start(avdId: String, cold: Boolean) {
        val current = catalog.value.read
        if (current.avds.any { it.id == avdId } && current.tools.needed?.isEmpty() == true) return start(current, avdId, cold)
        // The notice of a queued one can ask before the catalog is read with it, or with the tools it brought.
        val remote = packages
        viewModelScope.launch { start(control.read(remote), avdId, cold) }
    }

    private fun start(from: EmulatorCatalog, avdId: String, cold: Boolean) {
        val sdk = (from.sdk as? SdkLookup.Found)?.sdk ?: return
        val avd = from.avds.firstOrNull { it.id == avdId } ?: return
        // With tools missing, the dialog asks first and sends InstallAndStart.
        if (from.tools.needed?.isEmpty() != true) return
        launcher.start(avd, sdk, cold)
        reload(measure = false)
    }

    private fun turnOnVirtualization(avdId: String) {
        val current = catalog.value.read
        val sdk = (current.sdk as? SdkLookup.Found)?.sdk ?: return
        current.avds.firstOrNull { it.id == avdId }?.let { launcher.launchTurnOn(it, sdk) }
    }

    /** The dialog's checks are made again, as for [create]. */
    private fun installAndStart(event: EmulatorEvent.InstallAndStart) {
        val current = catalog.value.read
        val avd = current.avds.firstOrNull { it.id == event.avdId } ?: return
        val tools = current.tools.needed
        if (tools?.isEmpty() == true) return start(current, avd.id, event.cold)
        val root = current.sdk?.sdkRoot
        val reason = current.installRefusal(launcher.supported.value)
            ?: NO_LIST.takeIf { tools == null }
            ?: current.licenseToAccept(tools.orEmpty(), event.acceptedLicenses)?.let(::notAccepted)
            ?: shortOfSpace(installSpace(tools.orEmpty()), current.freeSpace)
        if (reason != null) return launcher.announce("Couldn't start ${avd.name}: $reason")
        downloads.installTools(avd, root ?: return, tools ?: return, event.cold)
    }

    /**
     * Asks for Google's lists, which are only loaded again when they are old, and reads again what may have changed since
     * the dialog was last open.
     */
    private fun load() {
        val running = versionsJob?.isActive == true
        if (running && packages == null) return
        reload(measure = false)
        if (running) return
        if (packages == null) loading.value = RemoteState.Loading
        versionsJob = viewModelScope.launch {
            control.loadVersions().fold(
                onSuccess = {
                    if (it != packages) {
                        packages = it
                        reload(measure = false)
                    }
                },
                onFailure = { if (packages == null) loading.value = RemoteState.Failed },
            )
        }
    }

    /**
     * The launcher refuses a running AVD and reports the result as a snackbar, in its own scope so both happen even if
     * this view model is cleared midway; a wipe frees space, so sizes are read again.
     */
    private fun wipe(avdId: String) {
        val avd = catalog.value.read.avds.firstOrNull { it.id == avdId } ?: return
        val result = launcher.launchWipe(avd)
        viewModelScope.launch {
            if (result.await().isSuccess) {
                measuredAs.remove(avd.dir)
                reload()
            }
        }
    }

    /**
     * Runs and reports like [wipe]. A version to download goes to the queue instead. The dialog's checks are made again,
     * as what it showed can be out of date. The dialog has closed by then, so a notice says why nothing happens.
     */
    private fun create(new: NewAvd, acceptedLicenses: Set<License>) {
        val current = catalog.value.read
        current.createRefusal(new.image, launcher.supported.value, foldersOnTheWay(downloads.pending.value), acceptedLicenses)
            ?.let { return launcher.announce("Couldn't create ${new.name}: $it") }
        val result = control.launchCreate(new, current.sdk?.sdkRoot ?: return, current.tools.forImage(new.image).orEmpty()) ?: return
        viewModelScope.launch {
            val avd = result.await().getOrNull() ?: return@launch
            // Listed before the catalog is read again: the notice's Start looks it up here. A read that ended just now
            // can have it already.
            updateRead { c ->
                c.copy(
                    avds = (c.avds.filter { it.id != avd.id } + avd).sortedWith(avdOrder),
                    deletableImages = c.deletableImages.filterValues { it.sysdir != avd.sysdir },
                    users = c.users + (new.image.sysdir to c.users[new.image.sysdir].orEmpty() + avd.name),
                )
            }
        }
    }

    private fun updateRead(change: (EmulatorCatalog) -> EmulatorCatalog) = catalog.update { it.copy(read = change(it.read)) }

    /** Runs and reports like [wipe]. The launcher checks again that nothing else uses the image. */
    private fun delete(avdId: String, withImage: Boolean) {
        val current = catalog.value.read
        val root = current.sdk?.sdkRoot ?: return
        val avd = current.avds.firstOrNull { it.id == avdId } ?: return
        // One that stopped being deletable while the dialog was open is passed on too: the launcher keeps it and says why.
        val image = if (withImage) {
            (current.deletableImages[avdId] ?: current.images.firstOrNull { it.sysdir == avd.sysdir })
                ?.takeUnless(control::isAwaited)
        } else {
            null
        }
        val result = control.launchDelete(avd, image, root)
        viewModelScope.launch {
            if (result.await().isSuccess) {
                // A new AVD can get the same folder, and an image can come back. Stopped first, or a measurement still
                // running could put a size back. An image that was kept is measured again.
                sizeJob?.cancel()
                val gone = listOfNotNull(avd.dir, image?.dir)
                sizes.update { known -> known.filterKeys { it !in gone } }
                gone.forEach { measuredAs.remove(it) }
                updateRead { it.copy(avds = it.avds - avd) }
            }
            // Also after a failure: it may have deleted some of the files, or found the AVD gone.
            reload()
        }
    }

    /** Runs and reports like [wipe]. The launcher checks each again, also against the new emulators that come meanwhile. */
    private fun deleteVersions(sysdirs: Set<String>) {
        val now = state.value
        val root = now.sdk?.sdkRoot ?: return
        val images = now.unused.map { it.image }.filter { it.sysdir in sysdirs }
        if (images.isEmpty()) return
        val result = control.launchDeleteImages(images, root)
        catalog.update { c -> c.copy(deletingVersions = c.deletingVersions + images.map { it.dir }) }
        viewModelScope.launch {
            // As in [delete].
            val gone = result.await().map { it.dir }
            sizeJob?.cancel()
            sizes.update { known -> known.filterKeys { it !in gone } }
            gone.forEach { measuredAs.remove(it) }
            reload()
        }
    }

    /** Deleting a failed one needs no words: there was nothing left to cancel. */
    private fun cancel(key: Long) = announceCanceled(downloads.cancel(key))

    private fun announceCanceled(was: PendingState?) {
        if (was == null) return
        if (was !is PendingState.Failed) launcher.announce("Download canceled")
    }

    private fun updatePrefs(avdId: String, change: (EmulatorPrefs) -> EmulatorPrefs) = settings.update { s ->
        s.copy(emulatorPrefs = s.emulatorPrefs + (avdId to change(s.emulatorPrefs[avdId] ?: EmulatorPrefs())))
    }

    /**
     * Reads the catalog off the main thread, then measures each AVD and image folder unless [measure] is false (the
     * sizes already known stay, and a measuring read still in progress carries on); a newer read replaces it.
     */
    private fun reload(measure: Boolean = true) {
        loadJob?.cancel()
        // A measuring read this one replaces before it got to measure still measures.
        val measuring = measure || measurePending
        measurePending = measuring
        val remote = packages
        loadJob = viewModelScope.launch {
            // A version whose delete ends during the read can still be in it, and an emulator can be missing from it.
            val deleting = launcher.deletingImages.value
            val creating = control.work.value.creating
            val next = control.read(remote)
            catalog.update { last ->
                Catalog(
                    next,
                    creating = last.creating.filter { it in creating || it in control.work.value.creating },
                    deletingVersions = last.deletingVersions intersect (deleting + launcher.deletingImages.value),
                )
            }
            // After the catalog is out, so that whatever is added from here on is for its SDK.
            downloads.keepOnly(next.sdk?.sdkRoot).forEach {
                launcher.announce("Canceled ${it.new.name}: the SDK folder changed.")
            }
            measurePending = false
            if (!measuring) return@launch
            sizeJob?.cancel()
            sizeJob = viewModelScope.launch {
                for (dir in next.avds.map { it.dir } + next.images.map { it.dir }) {
                    // Each visit to the Devices tab reads the catalog again: only measure folders that changed.
                    val print = withContext(io) { fingerprintOf(dir) }
                    if (print != null && measuredAs[dir] == print && dir in sizes.value) continue
                    // Interruptible, so a newer read cancelling this one also stops the running `du`.
                    val size = runInterruptible(io) { sizeOf(dir) } ?: continue
                    sizes.update { it + (dir to size) }
                    if (print != null) measuredAs[dir] = print else measuredAs.remove(dir)
                }
            }
        }
    }
}
