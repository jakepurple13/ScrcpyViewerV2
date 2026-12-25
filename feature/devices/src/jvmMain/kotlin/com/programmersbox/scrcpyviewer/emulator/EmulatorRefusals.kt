package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.licenseHash
import com.programmersbox.scrcpyviewer.emulator.packages.title
import com.programmersbox.scrcpyviewer.ui.devices.emulators.needsNewerEmulator
import com.programmersbox.scrcpyviewer.ui.devices.emulators.spaceProblem
import java.nio.file.Path

// Why an emulator can't be created or started. The Devices screen and AI agents go by the same checks.

internal const val NOT_SUPPORTED = "Google has no Android Emulator for this computer."
internal const val NO_LIST = "couldn't load the list of downloads. Check your connection."
internal const val SDK_CHANGED = "the SDK folder changed."

/** For an agent: only the user can install or update Google's tools. */
internal const val USER_INSTALLS_TOOLS =
    "The user has to create an emulator in Scrcpy Vwr once, so that it can install the Android Emulator."

/** Why nothing can be installed in [folder], or null. A read-only one does when nothing is [downloaded]. */
internal fun folderRefusal(folder: InstallFolder?, downloaded: Boolean = true): String? = when (folder) {
    is InstallFolder.Ready -> null
    is InstallFolder.NotAnSdk -> "${folder.root} isn't an Android SDK."
    is InstallFolder.ReadOnly -> "Scrcpy Vwr can't write to ${folder.root}.".takeIf { downloaded }
    InstallFolder.None, null -> "No folder for the Android SDK."
}

/** Why Google's tools can't be installed, or null. [supported]: Google has an emulator for this computer. */
internal fun EmulatorCatalog.installRefusal(supported: Boolean): String? =
    folderRefusal(installFolder) ?: NOT_SUPPORTED.takeUnless { supported }

/** Why an agent can't use the tools that are there, or null. */
internal fun EmulatorCatalog.toolsRefusal(supported: Boolean): String? =
    if (tools.needed?.isEmpty() == true) null else installRefusal(supported) ?: USER_INSTALLS_TOOLS

/** The license of the first of [packages] that still has to be accepted, and isn't in [accepted]. */
internal fun EmulatorCatalog.licenseToAccept(packages: List<RemotePackage>, accepted: Set<License>): License? =
    packages.map { it.license }.firstOrNull { license ->
        license.id in licensesToAccept &&
            accepted.none { it.id == license.id && licenseHash(it.text) == licenseHash(license.text) }
    }

internal fun notAccepted(license: License): String = "the ${license.title} isn't accepted."

/**
 * Why no emulator can be created on [image], or null. [downloading] are the folders of the versions on their way, and
 * [accepted] the licenses that the user ticked. That is null for an agent, which can't accept any, nor have the tools
 * installed or updated: it is told what the user has to do.
 */
internal fun EmulatorCatalog.createRefusal(
    image: SystemImage,
    supported: Boolean,
    downloading: Set<Path>,
    accepted: Set<License>?,
): String? {
    val sdk = sdk ?: return "No Android SDK found."
    val tools = tools.forImage(image)
    val downloads = image.download != null || tools?.isEmpty() != true
    // Nothing is written in the SDK for an emulator that downloads nothing.
    folderRefusal(installFolder, downloads)?.let { return it }
    if (!supported && tools?.isEmpty() != true) return NOT_SUPPORTED
    // Its version is in, or goes to, a folder of the SDK it was chosen from.
    if (sdk.sdkRoot?.let(image.dir::startsWith) != true) return SDK_CHANGED
    val needed = needsNewerEmulator(image, emulatorVersion, this.tools)
    if (accepted == null && (needed != null || tools?.isEmpty() != true)) return USER_INSTALLS_TOOLS
    if (needed != null) return "Needs emulator ${needed.label}."
    if (tools == null) return NO_LIST
    spaceProblem(image, freeSpace, image.isIn(downloading), tools)?.let { return it }
    val license = licenseToAccept(listOfNotNull(image.download) + tools, accepted.orEmpty()) ?: return null
    if (accepted != null) return notAccepted(license)
    return "Google's license for ${image.title} isn't accepted yet. " +
        "The user has to create an emulator with it in Scrcpy Vwr once."
}
