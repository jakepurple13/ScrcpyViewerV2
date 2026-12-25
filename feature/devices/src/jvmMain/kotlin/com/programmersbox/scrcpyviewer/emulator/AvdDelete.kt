package com.programmersbox.scrcpyviewer.emulator

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.extension
import kotlin.io.path.name

/** Whether an AVD is the only one on its Android version. [Unknown] when any other AVD can't be read. */
enum class ImageUse { OnlyThis, Shared, Unknown }

/** Where Gradle managed devices are, inside the AVD home. [readAvds] doesn't list them. */
private const val GRADLE_MANAGED = "gradle-managed"

/** The `.ini` files of [avdHome] and its Gradle managed devices, or null when a folder can't be listed. */
private fun allInis(avdHome: Path): List<Path>? = runCatching {
    listOf(avdHome, avdHome.resolve(GRADLE_MANAGED))
        .filterNot { it.name == GRADLE_MANAGED && Files.notExists(it, LinkOption.NOFOLLOW_LINKS) }
        .flatMap { home -> Files.list(home).use { s -> s.filter { it.extension.lowercase() == "ini" }.toList() } }
}.getOrNull()

/** The folder [ini] names, or null when it can't be read. */
private fun folderOf(ini: Path): Path? = runCatching {
    parseIni(Files.readString(ini))["path"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
}.getOrNull()

private fun isSame(a: Path, b: Path): Boolean = runCatching { Files.isSameFile(a, b) }.getOrDefault(false)

/**
 * The parts of an `image.sysdir`, so that two ways of writing one folder compare equal. It can be an absolute path.
 * Case is ignored, as Windows and macOS do. Null when it can't be told which folder it is.
 */
private fun sysdirKey(sysdir: String): List<String>? {
    val parts = sysdir.replace('\\', '/').lowercase().split('/').filter { it.isNotEmpty() && it != "." }
    if (parts.isEmpty() || ".." in parts) return null
    return parts.drop(parts.lastIndexOf("system-images").coerceAtLeast(0))
}

/**
 * Whether another AVD of [avdHome], Gradle managed devices included, uses [avd]'s Android version. Reads every `.ini`
 * itself, because [readAvds] hides the AVDs it can't read.
 */
internal fun imageUse(avd: Avd, avdHome: Path): ImageUse {
    val own = avd.sysdir?.let(::sysdirKey) ?: return ImageUse.Unknown
    val others = (allInis(avdHome) ?: return ImageUse.Unknown).filterNot { isSame(it, avd.ini) }
    val used = others.map { ini ->
        runCatching {
            val config = parseIni(Files.readString(folderOf(ini)!!.resolve("config.ini")))
            // The emulator falls back to image.sysdir.2 for files the first one doesn't have.
            config.filterKeys { it.startsWith("image.sysdir.") }.values.map { sysdirKey(it)!! }.ifEmpty { null }
        }.getOrNull()
    }
    return when {
        used.any { it != null && own in it } -> ImageUse.Shared
        null in used -> ImageUse.Unknown
        else -> ImageUse.OnlyThis
    }
}

/**
 * True when deleting [folder] would take [path] with it. Follows [path] both as written and to where its links lead,
 * and compares files instead of names, so neither a link nor another spelling hides it.
 */
private fun holds(folder: Path, path: Path): Boolean {
    val spellings = listOfNotNull(path.toAbsolutePath(), runCatching { path.toRealPath() }.getOrNull())
    return spellings.any { start -> generateSequence(start) { it.parent }.any { isSame(it, folder) } }
}

/**
 * Deletes [avd]'s folder and `.ini`. Every check comes before the first deletion, and a refusal is an [AvdRefused].
 *
 * The `.ini` can name any folder, so this one must hold a `config.ini`, must hold no other AVD, and must not hold the
 * AVD home or anything in [keep]. `config.ini` and then the `.ini` go last: a delete that fails leaves the AVD listed,
 * and can be run again. That is also why an empty folder needs no `config.ini`.
 *
 * Links inside are deleted, never followed. If the folder itself is a link, the link goes and the folder it points at
 * is left empty. [delete] deletes one file or empty folder; tests make it fail.
 */
internal fun deleteAvdFiles(avd: Avd, keep: List<Path> = emptyList(), delete: (Path) -> Unit = { Files.delete(it) }) {
    val root = try {
        avd.dir.toRealPath()
    } catch (_: NoSuchFileException) {
        throw AvdRefused("it's already gone")
    }
    val avdHome = avd.ini.toAbsolutePath().parent
    // Not `keep + avdHome`: a Path is also a list of its names, and `+` could add those.
    val homes = listOf(avdHome, avdHome.resolve(GRADLE_MANAGED))
    if (root.parent == null || (homes + keep).any { holds(root, it) }) {
        throw AvdRefused("its .ini names a folder that holds more than this emulator. Nothing was deleted")
    }
    val others = allInis(avdHome).orEmpty().filterNot { isSame(it, avd.ini) }.mapNotNull(::folderOf)
    if (others.any { holds(root, it) }) throw AvdRefused("another emulator uses its folder. Nothing was deleted")
    val entries = Files.list(root).use { it.toList() }
    val config = root.resolve("config.ini")
    if (entries.isNotEmpty() && !Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS)) {
        throw AvdRefused("its folder has no config.ini. Nothing was deleted")
    }
    heldAvdLock(root)?.let { throw AvdRefused("it's running ($it is held)") }

    // Snapshots first, as in a wipe: an AVD that survives a failed delete must not load one over missing data.
    entries.filter { it.name != "config.ini" }.sortedBy { it.name != "snapshots" }.forEach { deleteEntry(it, delete) }
    if (entries.isNotEmpty()) delete(config)
    delete(if (isLink(avd.dir)) avd.dir else root)
    try {
        if (Files.exists(avd.ini, LinkOption.NOFOLLOW_LINKS)) delete(avd.ini)
    } catch (e: IOException) {
        // An .ini without its folder is not listed, so nobody could delete it again.
        runCatching { Files.createDirectory(avd.dir) }
        throw e
    }
}

/** The real path of [dir] when it is a `system-images/<api>/<tag>/<abi>` folder of [sdkRoot], with no link after the SDK. */
private fun imageFolder(dir: Path, sdkRoot: Path): Path? {
    val parts = dir.toList().takeLast(4)
    val above = generateSequence(dir) { it.parent }.elementAtOrNull(4) ?: return null
    if (parts.first().name != "system-images" || !isSame(above, sdkRoot)) return null
    return runCatching {
        // Built again from the SDK's real path: it is only its own real path when no part of it is a link or "..".
        val folder = parts.fold(sdkRoot.toRealPath()) { path, part -> path.resolve(part) }
        folder.takeIf { it.toRealPath() == it && Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
    }.getOrNull()
}

/**
 * Deletes [image] from [sdkRoot], and the version and tag folders it leaves empty. Only a folder at exactly
 * `system-images/<api>/<tag>/<abi>`, with no link on the way there from the SDK, and holding nothing of [keep]; anything
 * else is an [AvdRefused] before the first deletion. [delete] deletes one file or empty folder; tests make it fail.
 */
internal fun deleteSystemImage(
    image: SystemImage,
    sdkRoot: Path,
    keep: List<Path> = emptyList(),
    delete: (Path) -> Unit = { Files.delete(it) },
) {
    val target = imageFolder(image.dir.toAbsolutePath(), sdkRoot)
    if (target == null || keep.any { holds(target, it) }) throw AvdRefused("it isn't an Android version of this SDK")
    // These go first, so a delete that fails halfway leaves nothing that we or Android Studio take for installed.
    listOf("package.xml", "source.properties").map(target::resolve)
        .filter { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }
        .forEach { deleteEntry(it, delete) }
    deleteTree(target, delete)
    // The version's other images keep these: a folder that isn't empty can't be deleted.
    runCatching {
        Files.delete(target.parent)
        Files.delete(target.parent.parent)
    }
}
