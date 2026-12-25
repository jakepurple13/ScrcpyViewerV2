package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.folders
import com.programmersbox.scrcpyviewer.emulator.isLink
import com.programmersbox.scrcpyviewer.emulator.parseIni
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

// What tells Google's folders from the user's own: "emulator" and "tools" are also what people call their projects.

internal const val SOURCE_PROPERTIES = "source.properties"

/** What the desktop leaves in a folder that is otherwise empty. */
internal val desktopFiles = setOf(".DS_Store", "desktop.ini", "Thumbs.db")

private val localPackage = Regex("""<localPackage\b[^>]*\spath="([^"]*)"""")
private val licenseHashLine = Regex("(?m)^[0-9a-f]{40}\\s*$")

/** Whether [folder] has nothing of the user's in it. One that can't be read may have. */
internal fun isEmptyFolder(folder: Path): Boolean = runCatching {
    folder.listDirectoryEntries().all { it.name in desktopFiles && Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
}.getOrDefault(false)

/** A folder itself, not a link to one. */
internal fun isPlainFolder(path: Path): Boolean =
    runCatching { Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !isLink(path) }.getOrDefault(false)

/**
 * Whether [folder] says that it is a package of an SDK, and the one at [path] if that is given. Other programs have files
 * with these names too, so what is in them counts.
 */
internal fun isPackage(folder: Path, path: String? = null): Boolean {
    fun read(name: String) = runCatching { Files.readString(folder.resolve(name)) }.getOrNull()
    if (read(SOURCE_PROPERTIES)?.let(::parseIni)?.get("Pkg.Revision")?.isNotEmpty() == true) return true
    val says = read("package.xml")?.let(localPackage::find)?.groupValues?.get(1) ?: return false
    return path == null || says == path
}

/** Whether [folder], which lies in the folder that may be an SDK, is proof that it is one. Its name alone never is. */
internal fun isProofOfSdk(folder: Path, os: OpenPlatform): Boolean = when (folder.name) {
    EMULATOR, PLATFORM_TOOLS -> packageKind(folder.name, os)!!.isGoogles(folder)
    "tools" -> isPackage(folder)
    // Google's zip has them right in it, and `sdkmanager` puts them a folder deeper.
    "cmdline-tools" -> isPackage(folder) || folders(folder).any(::isPackage)
    "build-tools" -> folders(folder).any(::isPackage)
    "platforms" -> folders(folder).any { isPackage(it) || hasContent(it.resolve("android.jar")) }
    "system-images" -> folders(folder).flatMap(::folders).flatMap(::folders).any(::isImage)
    "licenses" -> runCatching { folder.listDirectoryEntries("*-license") }.getOrDefault(emptyList()).any { file ->
        runCatching { licenseHashLine.containsMatchIn(Files.readString(file)) }.getOrDefault(false)
    }
    // Ours, and only ever made in an SDK.
    ".scrcpy-vwr" -> Files.isDirectory(folder)
    else -> false
}
