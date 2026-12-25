package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.devices.emulators.STORAGE_CHOICES
import com.programmersbox.scrcpyviewer.ui.devices.emulators.choices
import com.programmersbox.scrcpyviewer.ui.devices.emulators.hasPlayStoreChoice
import com.programmersbox.scrcpyviewer.ui.devices.emulators.memoryChoices
import com.programmersbox.scrcpyviewer.ui.devices.emulators.nameError
import com.programmersbox.scrcpyviewer.ui.devices.emulators.newEmulatorForm
import com.programmersbox.scrcpyviewer.ui.devices.emulators.versionChoices
import com.programmersbox.scrcpyviewer.ui.devices.emulators.withDevice
import com.programmersbox.scrcpyviewer.ui.devices.emulators.withImage
import com.programmersbox.scrcpyviewer.ui.devices.emulators.withName
import com.programmersbox.scrcpyviewer.ui.devices.emulators.withPlayStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.CoroutineContext

/**
 * What [EmulatorControl] is doing to the AVDs. [creating] are the new ones without a download, until their files are
 * written. [ended] counts the creates and deletes that are over, so that a screen knows when to read the disk again.
 */
internal data class EmulatorWork(val creating: List<NewAvd> = emptyList(), val ended: Int = 0)

/**
 * Lists, creates, starts, stops and deletes emulators, app-wide and with no screen open: for AI agents, and what the
 * Devices screen does goes through here too, by the same checks.
 *
 * The public functions are for one who can't be asked anything. They never accept a license, never install or update
 * Google's tools, and never delete an Android version. They read the disk each time, off the calling thread, and can be
 * called from any thread, several at once.
 */
class EmulatorControl(
    private val launcher: EmulatorLauncher,
    private val downloads: EmulatorDownloads,
    private val settings: AppSettings,
    environment: EmulatorEnvironment,
    /** Google's lists: [com.programmersbox.scrcpyviewer.emulator.packages.RemoteImages.load]. */
    internal val loadVersions: suspend () -> Result<List<RemotePackage>>,
    private val scope: CoroutineScope,
    os: OpenPlatform = OpenPlatform.current(),
    private val io: CoroutineContext = Dispatchers.IO,
    /** What is left on the disk of a folder. */
    freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
    /** The kinds of processor whose Android versions run on this computer, the preferred one first. */
    abis: List<String> = hostAbis(),
) {
    private val reader = EmulatorCatalogReader(settings, environment, downloads, os, freeSpace, abis)
    private val _work = MutableStateFlow(EmulatorWork())
    internal val work: StateFlow<EmulatorWork> = _work.asStateFlow()

    /** Of two that create at once with the same name, only one may find that name free. */
    private val nameLock = Any()

    /** The catalog, and the new emulators that weren't in it yet when it was read. */
    private class Look(
        val catalog: EmulatorCatalog,
        val pending: List<PendingEmulator>,
        val creating: List<NewAvd>,
        /** [finished] all through the read. */
        val finished: Any,
    ) {
        /** The names a new emulator can't have. */
        val names: Set<String> = (catalog.avds.map { it.name } + pending.map { it.new.name } + creating.map { it.name }).toSet()
    }

    suspend fun emulators(): EmulatorList {
        val look = look(null)
        val catalog = look.catalog
        val making = namesBeingCreated(look.pending) + look.creating.map { it.name }
        val avds = catalog.avds.filterNot { it.name in making }
        val listed = avds.mapTo(mutableSetOf()) { it.id }
        val new = look.pending.filter { it.avdId !in listed }.map { info(it.new, it.state, it.avdId) } +
            look.creating.map { info(it, PendingState.Creating) }
        val real = withContext(io) { avds.map { info(it, catalog.images) } }
        return EmulatorList(
            (real + new).sortedWith(byName({ it.name }, { it.id.orEmpty() })),
            homeProblem(catalog),
        )
    }

    private fun info(avd: Avd, images: List<SystemImage>): EmulatorInfo {
        val state = launcher.stateOf(avd.id)
        val wiping = avd.id in launcher.wiping.value
        val deleting = avd.id in launcher.deleting.value
        val isIdle = (state == AvdState.Stopped || state is AvdState.Failed) && !wiping && !deleting
        return EmulatorInfo(
            id = avd.id, name = avd.name, kind = avd.kind,
            version = images.firstOrNull { it.sysdir.equals(avd.sysdir, ignoreCase = true) }?.title ?: versionOf(avd),
            api = avd.apiLabel, state = state, wiping = wiping, deleting = deleting,
            install = downloads.installing.value[avd.id].takeIf { isIdle }, files = filesOf(avd),
        )
    }

    private fun info(new: NewAvd, state: PendingState, id: String? = null) = EmulatorInfo(
        id = id, name = new.name, kind = new.device.kind, version = new.image.title, api = new.image.api.label,
        state = AvdState.Stopped, install = state,
    )

    /** For an AVD whose Android version isn't on this computer. */
    private fun versionOf(avd: Avd): String? = when (avd.kind) {
        AvdKind.Watch -> "Wear OS"
        AvdKind.Tv -> avd.androidVersion?.let { "Android TV $it" }
        AvdKind.Phone, AvdKind.Tablet -> avd.androidVersion?.let { "Android $it" }
    }

    /** The Android versions for [kind], or for all kinds. */
    suspend fun versions(kind: AvdKind? = null): VersionList {
        val remote = loadVersions().getOrNull()
        val catalog = read(remote)
        // The same as the dialog offers, which has one row for versions that differ only in what the user isn't told.
        val kinds = (kind?.let(::listOf) ?: AvdKind.entries).associateWith { of ->
            listOf(true, false).flatMapTo(mutableSetOf()) { versionChoices(of, it, catalog.offers) }
        }
        val versions = catalog.offers.mapNotNull { image ->
            val its = kinds.filterValues { image in it }.keys.ifEmpty { return@mapNotNull null }
            val download = image.download
            AndroidVersionInfo(
                api = image.api.label, title = image.title, kinds = its, playStore = image.tag in playStoreTags,
                installed = download == null, downloadBytes = download?.size ?: 0,
                licenseAccepted = download == null || catalog.licenseToAccept(listOf(download), emptySet()) == null,
            )
        }
        return VersionList(versions, listLoaded = remote != null, problem = folderRefusal(catalog.installFolder)?.let(::sentence))
    }

    /** What creating [request] would do. Creates and downloads nothing. */
    suspend fun plan(request: CreateRequest): CreatePlan {
        val kind = request.kind
        val devices = deviceProfiles.filter { it.kind == kind }
        val device = request.device?.trim()?.let { asked ->
            devices.firstOrNull { it.id.equals(asked, ignoreCase = true) || it.name.equals(asked, ignoreCase = true) }
                ?: return refused("There is no such ${kind.word}. Choose one of: ${devices.joinToString { it.name }}.")
        }
        if (request.playStore == true && !kind.hasPlayStoreChoice) return refused("Only phones and tablets can have the Play Store.")
        if (request.storageGb != null && request.storageGb !in STORAGE_CHOICES) {
            return refused("Storage is ${oneOf(STORAGE_CHOICES)} GB.")
        }
        val supported = launcher.checkSupported()
        val look = look(loadVersions().getOrNull())
        val catalog = look.catalog
        homeProblem(catalog)?.let { return refused(it) }

        var form = newEmulatorForm(kind, catalog.offers, look.names, catalog.emulatorVersion, catalog.tools)
        if (device != null) form = form.withDevice(device, look.names)
        if (request.playStore != null && kind.hasPlayStoreChoice) form = form.withPlayStore(request.playStore, catalog.offers, look.names)
        val choices = form.choices(catalog.offers)
        // One that needs a newer emulator can't be in the form, but the reason is worth more than another version.
        val image = if (request.api != null) choices.withApi(request.api.trim()) else form.image ?: choices.firstOrNull()
        if (image == null) return refused(noVersion(catalog, supported, choices, request, form.playStore))
        refusal(image, look, supported)?.let { return refused(it) }

        form = form.withImage(image, look.names)
        if (request.memoryGb != null) {
            val memory = form.memoryChoices()
            if (request.memoryGb * 1024 !in memory) return refused("Memory is ${oneOf(memory.map { it / 1024 })} GB for ${image.title}.")
            form = form.copy(memoryMb = request.memoryGb * 1024)
        }
        if (request.storageGb != null) form = form.copy(storageGb = request.storageGb)
        if (request.name != null) form = form.withName(onOneLine(request.name).trim())
        form.nameError(look.names)?.let { return refused(it) }
        return CreatePlan.Ready(
            NewAvd(form.name, form.device, image, form.storageGb, form.memoryMb),
            downloadBytes = image.download?.size ?: 0,
            downloadName = image.title.takeIf { image.download != null },
        )
    }

    /** The one that [asked] names, or the newest of a major version. */
    private fun List<SystemImage>.withApi(asked: String): SystemImage? =
        firstOrNull { it.api.label.equals(asked, ignoreCase = true) } ?: asked.toIntOrNull()?.let { major ->
            val same = filter { it.api.major == major }
            same.firstOrNull { it.api.extension == null } ?: same.firstOrNull()
        }

    /** Why there is no version to create on. [choices] are those there are, if any. */
    private fun noVersion(
        catalog: EmulatorCatalog,
        supported: Boolean,
        choices: List<SystemImage>,
        request: CreateRequest,
        playStore: Boolean,
    ): String {
        val kind = request.kind
        val with = if (!kind.hasPlayStoreChoice) "" else if (playStore) " with the Play Store" else " without the Play Store"
        val asked = request.api?.let { " API ${onOneLine(it).trim()}" }.orEmpty()
        val none = "There is no Android version$asked for a ${kind.word}$with."
        return when {
            choices.isNotEmpty() -> "$none Choose one of: ${choices.joinToString { it.api.label }}."
            else -> catalog.toolsRefusal(supported) ?: folderRefusal(catalog.installFolder) ?: NO_LIST.takeUnless { catalog.withRemote } ?: none
        }
    }

    /**
     * Creates what [plan] says, as the dialog does. One that downloads its version returns once it is accepted, and
     * [emulators] says how it goes on. Without a download this waits until the emulator is there, or gives the reason why it
     * isn't: only a notice says that otherwise. An accepted create carries on when the caller is canceled.
     *
     * Everything is checked again, since the user can have been asked in between. What no longer is as it was planned is
     * refused, never replaced.
     */
    suspend fun create(plan: CreatePlan.Ready): Outcome {
        while (true) createNow(plan.new)?.let { return it.await() }
    }

    /** Null when another create or delete ended since the disk was read: what was read can lack a name. */
    private suspend fun createNow(new: NewAvd): Deferred<Outcome>? {
        val planned = new.image
        val supported = launcher.checkSupported()
        val folder = settings.settings.value.androidSdkPath
        val look = look(if (planned.download == null) null else loadVersions().getOrNull())
        val catalog = look.catalog
        homeProblem(catalog)?.let { return ended(Outcome.Refused(it)) }
        // Another emulator can have brought its version by now. Then nothing is left to download.
        val image = catalog.offers.firstOrNull { isSameVersion(it, planned) }
        val reason = refusal(image ?: planned, look, supported) ?: when {
            image == null && planned.download == null -> "${planned.title} is no longer on this computer."
            image == null -> if (catalog.withRemote) "${planned.title} can't be downloaded any more." else NO_LIST
            image.download != null && image.download != planned.download -> "Google changed the download of ${planned.title}. Try again."
            else -> null
        }
        if (reason != null) return ended(Outcome.Refused(sentence(reason)))
        val root = catalog.sdk?.sdkRoot ?: return ended(Outcome.Refused(sentence(SDK_CHANGED)))
        return synchronized(nameLock) {
            if (finished() != look.finished) return null
            // The rest of this can have changed while the disk was read.
            if (settings.settings.value.androidSdkPath != folder) return ended(Outcome.Refused(sentence(SDK_CHANGED)))
            val names = look.names + downloads.pending.value.map { it.new.name } + work.value.creating.map { it.name }
            nameError(new.name, names)?.let { return ended(Outcome.Refused(it)) }
            accept(new.copy(image = image!!), root)
        }
    }

    private fun accept(new: NewAvd, sdkRoot: Path): Deferred<Outcome> {
        if (new.image.download != null) {
            launchCreate(new, sdkRoot, emptyList())
            return ended(Outcome.Done)
        }
        claim(new)
        // Only now: a delete that is claimed after this look asks [isAwaited] first, and keeps the version.
        if (isBeingDeleted(new.image)) {
            _work.update { EmulatorWork(it.creating - new, it.ended + 1) }
            return ended(Outcome.Refused(beingDeleted(new.image)))
        }
        val result = createClaimed(new)
        return scope.async {
            result.await().fold({ Outcome.Done }, { Outcome.Refused("Couldn't create ${new.name}: ${failureText(it)}") })
        }
    }

    private fun ended(outcome: Outcome): Deferred<Outcome> = CompletableDeferred(outcome)

    /**
     * Starts [avdId]. Returns once that is accepted: [emulators] says how far it is, and why it failed. A [quiet] start
     * shows neither the emulator's window nor a mirror window, whatever is saved for it. [asked] is the one the user was
     * asked about, if they were: another that has its id by now is refused. The same goes for [stop] and [delete].
     */
    suspend fun start(avdId: String, quiet: Boolean, asked: EmulatorInfo? = null): Outcome =
        withStartable(avdId, asked) { avd, sdk -> launcher.tryStart(avd, sdk, quiet = quiet) }

    /** Why [start] would refuse [emulator] now, or null. For before the user is asked. */
    suspend fun startRefusal(emulator: EmulatorInfo): String? =
        (withStartable(emulator.id.orEmpty(), emulator) { avd, _ -> launcher.startRefusal(avd) } as? Outcome.Refused)?.reason

    /** Refused with what [action] returns, if anything. */
    private suspend fun withStartable(avdId: String, asked: EmulatorInfo?, action: (Avd, AndroidSdk) -> String?): Outcome {
        val supported = launcher.checkSupported()
        val catalog = read(null)
        val avd = catalog.avds.firstOrNull { it.id == avdId } ?: return notFound(avdId, catalog)
        if (!isAsked(avd, asked)) return replaced(asked)
        catalog.toolsRefusal(supported)?.let { return Outcome.Refused(sentence(it)) }
        val sdk = (catalog.sdk as? SdkLookup.Found)?.sdk ?: return Outcome.Refused(USER_INSTALLS_TOOLS)
        return action(avd, sdk)?.let(Outcome::Refused) ?: Outcome.Done
    }

    /** Stops [avdId], also one that was started elsewhere. Returns once it is stopping. */
    suspend fun stop(avdId: String, asked: EmulatorInfo? = null): Outcome {
        val catalog = read(null)
        val avd = catalog.avds.firstOrNull { it.id == avdId }
        if (asked != null && avd == null) return notFound(avdId, catalog)
        if (avd != null && !isAsked(avd, asked)) return replaced(asked)
        if (launcher.stop(avdId, avd?.name ?: avdId) || launcher.stateOf(avdId) is AvdState.Stopping) return Outcome.Done
        return if (avd == null) notFound(avdId, catalog) else Outcome.Refused("${avd.name} isn't running.")
    }

    /**
     * Deletes the emulator [avdId], but not its Android version. Returns once it is gone. An accepted delete carries on when
     * the caller is canceled.
     */
    suspend fun delete(avdId: String, asked: EmulatorInfo? = null): Outcome = withDeletable(avdId, asked) { avd, root ->
        launchDelete(avd, image = null, root).await().exceptionOrNull()
    }

    /** Why [delete] would refuse [emulator] now, or null, as far as that shows without trying. For before the user is asked. */
    suspend fun deleteRefusal(emulator: EmulatorInfo): String? = (
        withDeletable(emulator.id.orEmpty(), emulator) { avd, root -> withContext(io) { launcher.deleteRefusal(avd, root, reader.avdHomes) } }
            as? Outcome.Refused
        )?.reason

    /** Refused for what [action] returns, if anything. */
    private suspend fun withDeletable(avdId: String, asked: EmulatorInfo?, action: suspend (Avd, Path) -> Throwable?): Outcome {
        val catalog = read(null)
        val avd = catalog.avds.firstOrNull { it.id == avdId } ?: return notFound(avdId, catalog)
        if (!isAsked(avd, asked)) return replaced(asked)
        val root = catalog.sdk?.sdkRoot ?: return Outcome.Refused(folderRefusal(InstallFolder.None)!!)
        return action(avd, root)?.let { Outcome.Refused(avdDeleteFailure(avd, it)) } ?: Outcome.Done
    }

    private suspend fun isAsked(avd: Avd, asked: EmulatorInfo?): Boolean =
        asked == null || (avd.id == asked.id && avd.name == asked.name && withContext(io) { filesOf(avd) } == asked.files)

    private fun replaced(asked: EmulatorInfo?) = Outcome.Refused("${asked?.name} isn't the same emulator any more.")

    /** [EmulatorInfo.files]: a folder that was deleted and made again has another key, or on Windows another date. */
    private fun filesOf(avd: Avd): Any = avd.dir to runCatching {
        Files.readAttributes(avd.dir, BasicFileAttributes::class.java).let { it.fileKey() ?: it.creationTime() }
    }.getOrNull()

    /** [text], a reason from here, for one who isn't to learn where things are on this computer. */
    suspend fun withoutFolders(text: String): String {
        val known = withContext(io) { reader.folders() }
        val said = known.fold(text) { now, (folder, words) -> now.replace(folder.toString(), words) }
        // Those of the emulator's own log: the file is what matters.
        return sentence(otherPath.replace(said) { path -> path.value.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\') })
    }

    /**
     * Creates [new] in the app-wide scope, after the checks: a notice says how it went. When it downloads its version or
     * [tools] first it goes to the queue, and this returns null.
     */
    internal fun launchCreate(new: NewAvd, sdkRoot: Path, tools: List<RemotePackage>): Deferred<Result<Avd>>? {
        if (new.image.download != null || tools.isNotEmpty()) {
            downloads.add(new, sdkRoot, reader.avdHome, tools)
            return null
        }
        claim(new)
        return createClaimed(new)
    }

    /** From here on the version of [new] is in use, and its name taken. */
    private fun claim(new: NewAvd) = _work.update { it.copy(creating = it.creating + new) }

    private fun createClaimed(new: NewAvd): Deferred<Result<Avd>> {
        val result = launcher.launchCreate(new, reader.avdHome)
        return scope.async {
            try {
                result.await()
            } finally {
                // By now the AVD's own files say what it uses.
                _work.update { EmulatorWork(it.creating - new, it.ended + 1) }
            }
        }
    }

    /** Deletes [avd], and [image] when one is given, in the app-wide scope: a notice says how it went. */
    internal fun launchDelete(avd: Avd, image: SystemImage?, sdkRoot: Path): Deferred<Result<Long>> {
        // It must not start once the tools are there.
        downloads.cancelInstall(avd.id)
        val result = launcher.launchDelete(avd, image, sdkRoot, reader.avdHomes, ::isAwaited)
        return scope.async {
            try {
                result.await()
            } finally {
                _work.update { it.copy(ended = it.ended + 1) }
            }
        }
    }

    /** Deletes those of [images] that are still unused: [EmulatorLauncher.launchDeleteImages]. */
    internal fun launchDeleteImages(images: List<SystemImage>, sdkRoot: Path): Deferred<List<SystemImage>> =
        launcher.launchDeleteImages(images, sdkRoot, reader.avdHomes, ::isAwaited)

    /** A new emulator needs [image] and has no AVD yet that says so, also when it failed: it can be retried. */
    internal fun isAwaited(image: SystemImage): Boolean =
        isNeeded(image, downloads.pending.value.filter { it.avdId == null }) || work.value.creating.any { isSameVersion(it.image, image) }

    /** [EmulatorCatalogReader.read] off the calling thread. Drops the created emulators that are gone from the disk. */
    internal suspend fun read(remote: List<RemotePackage>?): EmulatorCatalog {
        // Only of these can the read say that they are gone: one created meanwhile may come too late for it.
        val created = downloads.pending.value.filter { it.avdId != null }
        val next = withContext(io) { reader.read(remote) }
        if (next.complete) created.filter { new -> next.avds.none { it.id == new.avdId } }.forEach { downloads.settled(it.key) }
        return next
    }

    /** Reads again when a new emulator was finished during the read: it could be in neither list. */
    private suspend fun look(remote: List<RemotePackage>?): Look {
        while (true) {
            val before = finished()
            val catalog = read(remote)
            val look = Look(catalog, downloads.pending.value, work.value.creating, before)
            if (finished() == before) return look
        }
    }

    /** Changes when a create or delete ends. */
    private fun finished(): Any = work.value.ended to downloads.pending.value.filter { it.avdId != null }.map { it.key }

    /** Why an agent can't create on [image], or null. */
    private fun refusal(image: SystemImage, look: Look, supported: Boolean): String? =
        look.catalog.createRefusal(image, supported, foldersOnTheWay(look.pending), accepted = null)
            ?: beingDeleted(image).takeIf { image.download == null && isBeingDeleted(image) }

    private fun isBeingDeleted(image: SystemImage) = image.dir in launcher.deletingImages.value
    private fun beingDeleted(image: SystemImage) = "${image.title} is being deleted."

    /** Nothing is known of the emulators then, their names included. */
    private fun homeProblem(catalog: EmulatorCatalog): String? =
        "Couldn't read the emulators in ${reader.avdHome}.".takeUnless { catalog.complete }

    private fun notFound(avdId: String, catalog: EmulatorCatalog) =
        Outcome.Refused(homeProblem(catalog) ?: "There is no emulator with the id ${onOneLine(avdId)}.")

    private fun refused(reason: String) = CreatePlan.Refused(sentence(reason))
}

/** A path with a folder in it. Not a web address, nor numbers such as 6/16. */
private val otherPath = Regex("""(?<![\w.~:/\\])(?:~|[A-Za-z]:)?[/\\](?:[^\s"'<>|/\\]+[/\\])+[^\s"'<>|/\\]*""")

/** The dialog and the notices put some reasons after "Couldn't create …: ". */
private fun sentence(reason: String): String = reason.replaceFirstChar { it.uppercase() }

private fun oneOf(numbers: List<Int>): String = numbers.dropLast(1).joinToString() + " or ${numbers.last()}"

private val AvdKind.word: String
    get() = when (this) {
        AvdKind.Phone -> "phone"
        AvdKind.Tablet -> "tablet"
        AvdKind.Watch -> "watch"
        AvdKind.Tv -> "TV"
    }
