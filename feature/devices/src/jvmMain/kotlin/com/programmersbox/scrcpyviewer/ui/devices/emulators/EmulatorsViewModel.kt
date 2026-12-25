package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.packages.offeredImages
import com.programmersbox.scrcpyviewer.emulator.packages.isAccepted
import com.programmersbox.scrcpyviewer.emulator.packages.title
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.RemoteImages
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.EmulatorDownloads
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.emulator.ImageUse
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.avdFingerprint
import com.programmersbox.scrcpyviewer.emulator.avdHome
import com.programmersbox.scrcpyviewer.emulator.avdOrder
import com.programmersbox.scrcpyviewer.emulator.EmulatorEnvironment
import com.programmersbox.scrcpyviewer.emulator.findSdk
import com.programmersbox.scrcpyviewer.emulator.hostAbis
import com.programmersbox.scrcpyviewer.emulator.imageFolder
import com.programmersbox.scrcpyviewer.emulator.imageUse
import com.programmersbox.scrcpyviewer.emulator.installedImages
import com.programmersbox.scrcpyviewer.emulator.readAvdsOrNull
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import java.nio.file.Files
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
)

/** Where the lists of versions to download are. */
enum class RemoteState { NotLoaded, Loading, Loaded, Failed }

data class EmulatorsUiState(
    /** Null until the first read finishes. */
    val sdk: SdkLookup? = null,
    /** Catalog AVDs, sorted by name; empty unless [sdk] is [SdkLookup.Found]. */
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
    /** By license id, those the user has to accept before downloading a version of [offers]. */
    val licensesToAccept: Map<String, License> = emptyMap(),
    /** By AVD id, the [PendingEmulator.key] it had, so that its row can stay the same one. */
    val rowKeys: Map<String, Long> = emptyMap(),
) {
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

/** Of the versions that [pending] emulators are getting. A failed one gets nothing until it is retried. */
private fun foldersOnTheWay(pending: List<PendingEmulator>): Set<Path> =
    pending.filter { it.state !is PendingState.Failed && it.new.image.download != null }.mapTo(mutableSetOf()) { it.new.image.dir }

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
     * Creates an emulator, as chosen in the New emulator dialog. [acceptedLicense] is the one the user ticked there: a
     * version whose license still has to be accepted isn't downloaded without it.
     */
    data class Create(val new: NewAvd, val acceptedLicense: License? = null) : EmulatorEvent

    /** The New emulator dialog opened, or its Retry was pressed. */
    data object LoadVersions : EmulatorEvent

    /** Drops a new emulator that isn't created yet. */
    data class CancelPending(val key: Long) : EmulatorEvent
    data class RetryPending(val key: Long) : EmulatorEvent

    /** Delete emulator, once confirmed in the dialog. [withImage] also deletes the Android version only it used. */
    data class Delete(val avdId: String, val withImage: Boolean) : EmulatorEvent
    data class SetExpanded(val expanded: Boolean) : EmulatorEvent
    data class SdkChosen(val path: String) : EmulatorEvent
    data object Reload : EmulatorEvent
}

private data class Catalog(
    val sdk: SdkLookup? = null,
    val avds: List<Avd> = emptyList(),
    val images: List<SystemImage> = emptyList(),
    val deletableImages: Map<String, SystemImage> = emptyMap(),
    val offers: List<SystemImage> = emptyList(),
    val freeSpace: Long? = null,
    val emulatorVersion: Revision? = null,
    val licensesToAccept: Map<String, License> = emptyMap(),
    /** [offers] were made with Google's lists. */
    val withRemote: Boolean = false,
    /** [avds] are all there are: the folder they are in could be read. */
    val complete: Boolean = false,
)

/** What comes from the catalog and from the new emulators, taken together so that a row never shows in both or neither. */
private data class Listing(val catalog: Catalog, val pending: List<PendingEmulator>, val remote: RemoteState)

private data class LauncherState(
    val avds: Map<String, AvdState>,
    val wiping: Set<String>,
    val alive: Set<String>,
    val deleting: Set<String>,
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
    remoteImages: RemoteImages,
    scope: CoroutineScope = defaultViewModelScope(),
    private val os: OpenPlatform = OpenPlatform.current(),
    private val io: CoroutineContext = Dispatchers.IO,
    /** Shows an AVD folder in Finder / Explorer (its parent folder on Linux); tests record it instead. */
    private val reveal: (Path) -> Unit = { revealInFolder(it, os) },
    /** A cheap check of whether a folder changed since it was last measured (see [avdFingerprint]). */
    private val fingerprintOf: (Path) -> Any? = ::avdFingerprint,
    /** [RemoteImages.load]; tests give their own lists. */
    private val loadVersions: suspend () -> Result<List<RemotePackage>> = remoteImages::load,
    /** What is left on the disk of a folder. */
    private val freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
) : ViewModel(scope) {
    private val env = environment.env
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
        combine(catalog, downloads.pending, loading, ::Listing), sizes,
        combine(launcher.states, launcher.wiping, launcher.processAlive, launcher.deleting, ::LauncherState),
        launcher.bootingSerials, settings.settings,
    ) { listing, sizes, launched, booting, s ->
        val cat = listing.catalog
        // A catalog read can find an AVD's files before the queue says it is created: it stays pending until then.
        val making = listing.pending.filter { it.avdId == null && it.state == PendingState.Creating }.map { it.new.name }
        val avds = cat.avds.filterNot { it.name in making }
        val listed = avds.mapTo(mutableSetOf()) { it.id }
        val pending = listing.pending.filter { new ->
            val id = new.avdId?.takeIf { it in listed } ?: return@filter true
            rowKeys[id] = new.key
            false
        }
        EmulatorsUiState(
            sdk = cat.sdk,
            // Only catalog AVDs: the launcher's map may hold others (an emulator of a Gradle managed device).
            rows = avds.map { avd ->
                EmulatorRow(
                    avd, launched.avds[avd.id] ?: AvdState.Stopped, sizes[avd.dir], s.emulatorPrefs[avd.id] ?: EmulatorPrefs(),
                    wiping = avd.id in launched.wiping,
                    exiting = avd.id in launched.alive,
                    deleting = avd.id in launched.deleting,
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
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, EmulatorsUiState(expanded = settings.settings.value.emulatorsExpanded, home = home))

    init {
        // The first read comes from the Devices screen's Reload as it opens.
        // A stop (here or elsewhere) changes the AVD's size on disk: read the catalog again once it is Stopped.
        viewModelScope.launch {
            var before = launcher.states.value.keys
            launcher.states.collect { now ->
                val stopped = before - now.keys
                // A run changes the folder even if its fingerprint happens to look the same: always measure it again.
                catalog.value.avds.filter { it.id in stopped }.forEach { measuredAs.remove(it.dir) }
                if (stopped.isNotEmpty()) reload()
                before = now.keys
            }
        }
        // An install that ended changes the versions and the free space, and a created emulator has to be listed.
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
            is EmulatorEvent.Reveal -> catalog.value.avds.firstOrNull { it.id == event.avdId }?.let { reveal(it.dir) }
            is EmulatorEvent.Wipe -> wipe(event.avdId)
            is EmulatorEvent.Create -> create(event.new, event.acceptedLicense)
            EmulatorEvent.LoadVersions -> load()
            is EmulatorEvent.CancelPending -> cancel(event.key)
            is EmulatorEvent.RetryPending -> downloads.retry(event.key)
            is EmulatorEvent.Delete -> delete(event.avdId, event.withImage)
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
        val current = catalog.value
        if (current.avds.any { it.id == avdId }) return start(current, avdId, cold)
        // The notice of a queued one can ask before the catalog is read with it.
        val remote = packages
        viewModelScope.launch { start(withContext(io) { readCatalog(remote) }, avdId, cold) }
    }

    private fun start(from: Catalog, avdId: String, cold: Boolean) {
        val sdk = (from.sdk as? SdkLookup.Found)?.sdk ?: return
        val avd = from.avds.firstOrNull { it.id == avdId } ?: return
        launcher.start(avd, sdk, cold)
        reload(measure = false)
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
            loadVersions().fold(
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
        val avd = catalog.value.avds.firstOrNull { it.id == avdId } ?: return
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
    private fun create(new: NewAvd, acceptedLicense: License?) {
        val current = catalog.value
        refusal(new, acceptedLicense, current)?.let { return launcher.announce("Couldn't create ${new.name}: $it") }
        if (new.image.download != null) {
            val sdk = (current.sdk as? SdkLookup.Found)?.sdk ?: return
            downloads.add(new, sdk.root, avdHome(env, home))
            return
        }
        val result = launcher.launchCreate(new, avdHome(env, home))
        viewModelScope.launch {
            val avd = result.await().getOrNull() ?: return@launch
            // Listed before the catalog is read again: the notice's Start looks it up here. A read that ended just now
            // can have it already.
            catalog.update { c ->
                c.copy(
                    avds = (c.avds.filter { it.id != avd.id } + avd).sortedWith(avdOrder),
                    deletableImages = c.deletableImages.filterValues { it.sysdir != avd.sysdir },
                )
            }
            reload()
        }
    }

    /** Why [new] can't be created with what [current] says, or null. */
    private fun refusal(new: NewAvd, acceptedLicense: License?, current: Catalog): String? {
        val license = new.image.download?.license
        return when (val sdk = current.sdk) {
            null, is SdkLookup.NotFound -> "No Android SDK found."
            is SdkLookup.NoEmulator -> "Android Emulator isn't installed."
            // Its version is in, or goes to, a folder of the SDK the dialog showed.
            is SdkLookup.Found -> "the SDK folder changed.".takeUnless { new.image.dir.startsWith(sdk.sdk.root) }
        } ?: needsNewerEmulator(new.image, current.emulatorVersion)?.let { "Needs emulator ${it.label}." }
            ?: spaceProblem(new.image, current.freeSpace, new.image.isIn(foldersOnTheWay(downloads.pending.value)))
            ?: license?.takeIf { it.id in current.licensesToAccept && acceptedLicense != it }?.let { "the ${it.title} isn't accepted." }
    }

    /** Runs and reports like [wipe]. The launcher checks again that nothing else uses the image. */
    private fun delete(avdId: String, withImage: Boolean) {
        val current = catalog.value
        val sdk = (current.sdk as? SdkLookup.Found)?.sdk ?: return
        val avd = current.avds.firstOrNull { it.id == avdId } ?: return
        // One that stopped being deletable while the dialog was open is passed on too: the launcher keeps it and says why.
        val image = if (withImage) {
            (current.deletableImages[avdId] ?: current.images.firstOrNull { it.sysdir == avd.sysdir })
                ?.takeUnless { isNeeded(it, downloads.pending.value.filter { new -> new.avdId == null }) }
        } else {
            null
        }
        val result = launcher.launchDelete(avd, image, sdk.root, avdHome(env, home))
        viewModelScope.launch {
            if (result.await().isSuccess) {
                // A new AVD can get the same folder, and an image can come back. Stopped first, or a measurement still
                // running could put a size back. An image that was kept is measured again.
                sizeJob?.cancel()
                val gone = listOfNotNull(avd.dir, image?.dir)
                sizes.update { known -> known.filterKeys { it !in gone } }
                gone.forEach { measuredAs.remove(it) }
                catalog.update { it.copy(avds = it.avds - avd) }
            }
            // Also after a failure: it may have deleted some of the files, or found the AVD gone.
            reload()
        }
    }

    /** Deleting a failed one needs no words: there was nothing left to cancel. */
    private fun cancel(key: Long) {
        val was = downloads.cancel(key) ?: return
        if (was !is PendingState.Failed) launcher.announce("Download canceled")
    }

    private fun updatePrefs(avdId: String, change: (EmulatorPrefs) -> EmulatorPrefs) = settings.update { s ->
        s.copy(emulatorPrefs = s.emulatorPrefs + (avdId to change(s.emulatorPrefs[avdId] ?: EmulatorPrefs())))
    }

    private fun isNeeded(image: SystemImage, pending: List<PendingEmulator>): Boolean =
        pending.any { it.new.image.sysdir == image.sysdir }

    private fun readCatalog(remote: List<RemotePackage>?): Catalog {
        val sdk = findSdk(settings.settings.value.androidSdkPath, env, home, os)
        if (sdk !is SdkLookup.Found) return Catalog(sdk, withRemote = remote != null)
        val root = sdk.sdk.root
        downloads.deleteLeftovers(root)
        val avdHome = avdHome(env, home)
        val listed = readAvdsOrNull(avdHome)
        val avds = listed.orEmpty()
        val abis = hostAbis()
        val images = installedImages(root, abis)
        val deletable = avds.mapNotNull { avd ->
            images.firstOrNull { it.sysdir == avd.sysdir }
                // The launcher would refuse any other folder, such as one behind a link.
                ?.takeIf { imageFolder(it.dir, root) != null }
                ?.takeIf { imageUse(avd, avdHome) == ImageUse.OnlyThis }
                ?.let { avd.id to it }
        }
        val offered = offeredImages(remote.orEmpty(), images, root, abis)
        val unaccepted = offered.mapNotNull { it.download?.license }.distinct().filterNot { isAccepted(it, root) }
        return Catalog(
            sdk, avds, images, deletable.toMap(),
            offers = (images + offered).sortedWith(compareByDescending<SystemImage> { it.api }.thenBy { it.sysdir }),
            freeSpace = listOfNotNull(freeOn(root), freeOn(avdHome)).minOrNull(),
            emulatorVersion = sdk.sdk.emulatorVersion?.let(::parseRevision),
            licensesToAccept = unaccepted.associateBy { it.id },
            withRemote = remote != null,
            complete = listed != null,
        )
    }

    /** What is free where [dir] is, or will be: on the disk of the nearest folder that exists. */
    private fun freeOn(dir: Path): Long? {
        val there = generateSequence(dir.toAbsolutePath()) { it.parent }.firstOrNull { Files.isDirectory(it) } ?: return null
        return runCatching { freeSpace(there) }.getOrNull()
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
        // Only of these can the read say that they are gone: one created meanwhile may come too late for it.
        val created = downloads.pending.value.filter { it.avdId != null }
        loadJob = viewModelScope.launch {
            val next = withContext(io) { readCatalog(remote) }
            catalog.value = next
            if (next.complete) created.filter { new -> next.avds.none { it.id == new.avdId } }.forEach { downloads.settled(it.key) }
            // After the catalog is out, so that whatever is added from here on is for its SDK.
            downloads.keepOnly((next.sdk as? SdkLookup.Found)?.sdk?.root).forEach {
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

/** "36", "36.1" or "36.1.9", or null for anything else. */
private fun parseRevision(text: String): Revision? {
    val parts = text.split('.').map { it.toIntOrNull() ?: return null }
    if (parts.size > 3) return null
    return Revision(parts[0], parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
}
