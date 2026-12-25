package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.isAccepted
import com.programmersbox.scrcpyviewer.emulator.packages.offeredImages
import com.programmersbox.scrcpyviewer.emulator.packages.packageKind
import com.programmersbox.scrcpyviewer.emulator.packages.parseRevision
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorTools
import java.nio.file.Files
import java.nio.file.Path

/** What the disk says about emulators: the SDK, its AVDs and Android versions, and what can be downloaded into it. */
internal data class EmulatorCatalog(
    /** Null until the first read finishes. */
    val sdk: SdkLookup? = null,
    val avds: List<Avd> = emptyList(),
    /** The installed versions that run on this computer, newest first. */
    val images: List<SystemImage> = emptyList(),
    /** By AVD id, its image when no other AVD uses it and it can be deleted. */
    val deletableImages: Map<String, SystemImage> = emptyMap(),
    /** [images] and the versions that can be downloaded, newest first. */
    val offers: List<SystemImage> = emptyList(),
    val freeSpace: Long? = null,
    val emulatorVersion: Revision? = null,
    /** By license id, those still to accept for a download of [offers] or [tools]. */
    val licensesToAccept: Map<String, License> = emptyMap(),
    val installFolder: InstallFolder? = null,
    val tools: EmulatorTools = EmulatorTools(),
    /** [offers] were made with Google's lists. */
    val withRemote: Boolean = false,
    /** [avds] are all there are: the folder they are in could be read. */
    val complete: Boolean = false,
    /** By [SystemImage.sysdir], the names of the emulators on each of [images], as far as they could be read. */
    val users: Map<String, List<String>> = emptyMap(),
    /** Those of [images] that can be deleted once they have no users. None when an AVD can't be read: it could use any. */
    val deletableVersions: Set<SystemImage> = emptySet(),
)

/** Reads an [EmulatorCatalog]. Blocks while it does. */
internal class EmulatorCatalogReader(
    private val settings: AppSettings,
    environment: EmulatorEnvironment,
    private val downloads: EmulatorDownloads,
    private val os: OpenPlatform,
    /** What is left on the disk of a folder. */
    private val freeSpace: (Path) -> Long,
    /** [hostAbis] of this computer. */
    private val abis: List<String>,
) {
    private val env = environment.env
    private val home = environment.home

    /** Every folder that AVDs can be in, [avdHome] first. */
    val avdHomes: List<Path> get() = avdHomes(env, home)

    /** Where the app's AVDs are. */
    val avdHome: Path get() = avdHomes.first()

    /**
     * Only looks: a folder that isn't there, or isn't an SDK, just has nothing in it. [remote] are Google's lists, or null
     * when they aren't loaded.
     */
    fun read(remote: List<RemotePackage>?): EmulatorCatalog {
        val sdk = findSdk(settings.settings.value.androidSdkPath, env, home, os)
        val folder = installFolder(sdk, os)
        val root = sdk.sdkRoot
        if (root != null && Files.isDirectory(root)) downloads.deleteLeftovers(root)
        val avdHomes = avdHomes
        val avdHome = avdHomes.first()
        val listed = readAvdsOrNull(avdHome)
        val avds = listed.orEmpty()
        val images = root?.let { installedImages(it, abis) }.orEmpty()
        val deletable = avds.mapNotNull { avd ->
            images.firstOrNull { it.sysdir == avd.sysdir }
                // The launcher would refuse any other folder, such as one behind a link.
                ?.takeIf { imageFolder(it.dir, root!!) != null }
                ?.takeIf { imageUse(avd, it, avdHomes) == ImageUse.OnlyThis }
                ?.let { avd.id to it }
        }
        // After the AVDs, so that one made in between is only missing as a row.
        val users = images.associateWith { imageUsers(it, avdHomes) }
        // Nothing is installed in a folder with other things in it or one that can't be written, so nothing is offered.
        val offered = root?.takeIf { folder is InstallFolder.Ready }
            ?.let { offeredImages(remote.orEmpty(), images, it, abis) }.orEmpty()
            // Nor one for a folder that the user has other files in.
            .filter { packageKind(it.download!!.path, os)!!.canReplace(root!!) }
        fun missing(minimum: Revision?) = root?.let { missingTools(it, remote.orEmpty(), minimum, os) }
        val tools = EmulatorTools(
            needed = missing(null),
            byMinimum = offered.mapNotNull { it.download?.minEmulator }.distinct().associateWith(::missing),
            emulatorInstalled = sdk is SdkLookup.Found,
            emulatorUpdatable = root != null && packageKind(EMULATOR, os)!!.canReplace(root),
        )
        val toolPackages = tools.needed.orEmpty() + tools.byMinimum.values.flatMap { it.orEmpty() }
        val unaccepted = (offered.mapNotNull { it.download } + toolPackages).map { it.license }.distinct()
            .filterNot { license -> root != null && isAccepted(license, root) }
        return EmulatorCatalog(
            sdk, avds, images, deletable.toMap(),
            offers = (images + offered).sortedWith(compareByDescending<SystemImage> { it.api }.thenBy { it.sysdir }),
            freeSpace = listOfNotNull(root?.let(::freeOn), freeOn(avdHome)).minOrNull(),
            emulatorVersion = (sdk as? SdkLookup.Found)?.sdk?.emulatorVersion?.let(::parseRevision),
            licensesToAccept = unaccepted.associateBy { it.id },
            installFolder = folder,
            tools = tools,
            withRemote = remote != null,
            complete = listed != null,
            users = users.entries.associate { (image, names) ->
                image.sysdir to (names ?: avds.filter { it.sysdir == image.sysdir }.map { it.name })
            },
            deletableVersions = images.takeIf { folder is InstallFolder.Ready && null !in users.values }.orEmpty()
                .filterTo(mutableSetOf()) { imageFolder(it.dir, root!!) != null },
        )
    }

    /** The folders that reasons name, with words for each. Those inside another come first. */
    fun folders(): List<Pair<Path, String>> = listOfNotNull(
        avdHome to "their folder",
        findSdk(settings.settings.value.androidSdkPath, env, home, os).sdkRoot?.let { it to "the SDK folder" },
        home to "~",
    ).filter { (folder, _) -> folder.nameCount > 0 }.sortedByDescending { (folder, _) -> folder.nameCount }

    /** What is free where [dir] is, or will be: on the disk of the nearest folder that exists. */
    private fun freeOn(dir: Path): Long? {
        val there = generateSequence(dir.toAbsolutePath()) { it.parent }.firstOrNull { Files.isDirectory(it) } ?: return null
        return runCatching { freeSpace(there) }.getOrNull()
    }
}

/** Case is ignored, as Windows and macOS do: one name comes from Google's list, the other from the disk. */
internal fun isSameVersion(a: SystemImage, b: SystemImage): Boolean = a.sysdir.equals(b.sysdir, ignoreCase = true)

/** Whether one of [pending] is for [image]. */
internal fun isNeeded(image: SystemImage, pending: List<PendingEmulator>): Boolean = pending.any { isSameVersion(it.new.image, image) }

/** The folders of the versions that [pending] emulators are getting. A failed one gets nothing until it is retried. */
internal fun foldersOnTheWay(pending: List<PendingEmulator>): Set<Path> =
    pending.filter { it.state !is PendingState.Failed && it.new.image.download != null }.mapTo(mutableSetOf()) { it.new.image.dir }

/** Whether it is one of the [downloading] folders. An installed one never is. */
internal fun SystemImage.isIn(downloading: Set<Path>): Boolean = download != null && dir in downloading

/**
 * The names of those of [pending] whose files are being written. A read can find these before the queue says that they
 * are created: until then they are pending only.
 */
internal fun namesBeingCreated(pending: List<PendingEmulator>): List<String> =
    pending.filter { it.avdId == null && it.state == PendingState.Creating }.map { it.new.name }
