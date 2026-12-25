package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.exists
import com.programmersbox.scrcpyviewer.emulator.packages.installedRevision
import com.programmersbox.scrcpyviewer.emulator.packages.packageKind
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Any one of these folders makes a folder an SDK. */
private val sdkFolders = setOf(
    "platform-tools", "platforms", "build-tools", "system-images", "cmdline-tools", "tools", "emulator", "licenses",
    ".scrcpy-vwr",
)

/** What the desktop leaves in a folder that is otherwise empty. */
private val desktopFiles = setOf(".DS_Store", "desktop.ini", "Thumbs.db")

/** Where emulator downloads can go. A wrong folder is named as the user chose it. */
sealed interface InstallFolder {
    /** An SDK, an empty folder, or one still to be made. */
    data class Ready(val root: Path) : InstallFolder

    /** It has other things in it, such as a Documents folder chosen by mistake. */
    data class NotAnSdk(val root: Path) : InstallFolder

    data class ReadOnly(val root: Path) : InstallFolder

    /** There is no folder to speak of. */
    data object None : InstallFolder
}

/** The SDK's folder, or the one an install would make. Null when there is none. */
internal val SdkLookup.sdkRoot: Path?
    get() = when (this) {
        is SdkLookup.Found -> sdk.root
        is SdkLookup.NoEmulator -> root
        is SdkLookup.NotFound -> root
    }

/** Looks only: nothing is written before the user asks for a download. */
internal fun installFolder(sdk: SdkLookup): InstallFolder {
    val root = sdk.sdkRoot ?: return InstallFolder.None
    // A broken link is there too, and nothing can be made through it.
    val nearest = generateSequence(root.toAbsolutePath()) { it.parent }.firstOrNull(::exists)
    if (nearest == null || !Files.isDirectory(nearest)) return InstallFolder.ReadOnly(root)
    if (nearest != root.toAbsolutePath()) {
        return if (Files.isWritable(nearest)) InstallFolder.Ready(root) else InstallFolder.ReadOnly(root)
    }
    return try {
        // A linked SDK is written where it really is.
        val real = root.toRealPath()
        val entries = real.listDirectoryEntries()
        val isSdk = entries.any { it.name in sdkFolders && Files.isDirectory(it) }
        when {
            !isSdk && entries.any { it.name !in desktopFiles } -> InstallFolder.NotAnSdk(root)
            !Files.isWritable(real) -> InstallFolder.ReadOnly(root)
            else -> InstallFolder.Ready(real)
        }
    } catch (_: IOException) {
        InstallFolder.ReadOnly(root)
    }
}

/**
 * The tools to download before an emulator can run in [sdkRoot], platform-tools first. A tool is wanted when it is missing,
 * and the emulator also when it is older than [needed], the chosen image's minimum: never just for being old. Null when
 * [remote], Google's list, has none that would do for a wanted one.
 */
internal fun missingTools(
    sdkRoot: Path,
    remote: List<RemotePackage>,
    needed: Revision?,
    os: OpenPlatform = OpenPlatform.current(),
): List<RemotePackage>? {
    fun isMissing(tool: String) = !packageKind(tool, os)!!.isComplete(sdkRoot)
    // One that doesn't say its revision can't be trusted to be new enough.
    fun isTooOld() = needed != null && installedRevision(sdkRoot, EMULATOR, os).let { it == null || it < needed }

    val wanted = listOfNotNull(
        PLATFORM_TOOLS.takeIf(::isMissing),
        EMULATOR.takeIf { isMissing(it) || isTooOld() },
    )
    return wanted.map { tool ->
        remote.firstOrNull { it.path == tool && (tool != EMULATOR || needed == null || it.revision >= needed) } ?: return null
    }
}
