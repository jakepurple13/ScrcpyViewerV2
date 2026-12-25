package com.programmersbox.scrcpyviewer.emulator

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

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

/**
 * The folder [ini] names, or null when it has no `path=`: then it isn't an AVD's (Windows keeps a `desktop.ini` in some
 * folders). Throws when it can't be read, or names something that isn't a path.
 */
private fun folderOf(ini: Path): Path? {
    val bytes = Files.readAllBytes(ini)
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        // Windows also writes UTF-16. Enough to see whether there is a path, not to trust what it says.
        val utf16 = bytes.take(2).let { it == listOf<Byte>(-1, -2) || it == listOf<Byte>(-2, -1) }
        if ("path" in parseIni(String(bytes, if (utf16) Charsets.UTF_16 else Charsets.ISO_8859_1))) throw e
        return null
    }
    // A byte order mark would hide a path on the first line.
    val path = parseIni(text.removePrefix("\uFEFF"))["path"] ?: return null
    if (path.isBlank()) throw IOException("${ini.name} has an empty path")
    return Paths.get(path)
}

private fun isSame(a: Path, b: Path): Boolean = runCatching { Files.isSameFile(a, b) }.getOrDefault(false)

/**
 * The parts of an `image.sysdir`, so that two ways of writing one folder compare equal. It can be an absolute path.
 * Case is ignored, as Windows and macOS do. Null when it isn't a `system-images/<api>/<tag>/<abi>`.
 */
private fun sysdirKey(sysdir: String): List<String>? {
    val parts = sysdir.replace('\\', '/').lowercase().split('/').filter { it.isNotEmpty() && it != "." }
    if (".." in parts || "system-images" !in parts) return null
    return parts.drop(parts.lastIndexOf("system-images")).takeIf { it.size == 4 }
}

/** The SDK that the version folder [dir] is in. */
private fun sdkOf(dir: Path): Path? = generateSequence(dir.toAbsolutePath()) { it.parent }.elementAtOrNull(4)

/** Whether [sysdir] is [image]'s folder, as written or through a link. Null when it can't be told which folder it is. */
private fun isFolderOf(sysdir: String, image: SystemImage): Boolean? {
    val key = sysdirKey(sysdir)
    if (key != null && key == sysdirKey(image.sysdir)) return true
    val leadsThere = try {
        // An absolute one stays as it is.
        sdkOf(image.dir)?.resolve(sysdir.replace('\\', '/'))?.let { Files.isSameFile(it, image.dir) }
    } catch (_: NoSuchFileException) {
        false
    } catch (_: Exception) {
        null
    }
    return if (leadsThere == false && key == null) null else leadsThere
}

/** An AVD's [name], and each `image.sysdir` it has, as written. None when they can't be read. */
private class AvdUse(val name: String, val sysdirs: List<String>) {
    /** Null when it can't be told. */
    fun uses(image: SystemImage): Boolean? {
        val each = sysdirs.map { isFolderOf(it, image) }
        return if (true in each) true else if (each.isEmpty() || null in each) null else false
    }
}

/**
 * The `.ini` files of all [avdHomes]: one folder reached in two ways counts once. Only the first, the app's own, has to be
 * there. Null when one that is there can't be listed.
 */
private fun allInis(avdHomes: List<Path>): List<Path>? =
    avdHomes.filterIndexed { i, home -> i == 0 || !Files.notExists(home, LinkOption.NOFOLLOW_LINKS) }
        .distinctBy { home -> runCatching { home.toRealPath() }.getOrDefault(home) }
        .flatMap { allInis(it) ?: return null }

/**
 * What every AVD of [avdHomes] uses, Gradle managed devices included, but not the one of [except]. Reads every `.ini`
 * itself, because [readAvds] hides the AVDs it can't read. Null when a folder can't be listed.
 */
private fun avdUses(avdHomes: List<Path>, except: Path? = null): List<AvdUse>? =
    allInis(avdHomes)?.filterNot { except != null && isSame(it, except) }?.mapNotNull { ini ->
        val id = ini.nameWithoutExtension
        runCatching {
            val folder = folderOf(ini) ?: return@mapNotNull null
            val config = parseIni(Files.readString(folder.resolve("config.ini")))
            // The emulator falls back to image.sysdir.2 for files the first one doesn't have.
            val sysdirs = config.filterKeys { it.startsWith("image.sysdir.") }.values.toList()
            AvdUse(config["avd.ini.displayname"]?.takeIf { it.isNotBlank() } ?: id, sysdirs)
        }.getOrDefault(AvdUse(id, emptyList()))
    }

/** Whether an AVD of [avdHomes] other than [avd], Gradle managed devices included, uses [image]. */
internal fun imageUse(avd: Avd, image: SystemImage, avdHomes: List<Path>): ImageUse {
    val used = (avdUses(avdHomes, except = avd.ini) ?: return ImageUse.Unknown).map { it.uses(image) }
    return when {
        true in used -> ImageUse.Shared
        null in used -> ImageUse.Unknown
        else -> ImageUse.OnlyThis
    }
}

/**
 * The names of the AVDs of [avdHomes] on [image], Gradle managed devices included, as [userNames] has them. Null when it
 * can't be told of any AVD, whatever the others use: that one could be on it too.
 */
internal fun imageUsers(image: SystemImage, avdHomes: List<Path>): List<String>? {
    val uses = (avdUses(avdHomes) ?: return null).map { it.name to it.uses(image) }
    if (uses.any { (_, used) -> used == null }) return null
    return userNames(uses.filter { (_, used) -> used == true }.map { (name, _) -> name })
}

/** [names] sorted like the emulators' rows, each once. */
internal fun userNames(names: List<String>): List<String> = names.distinct().sortedWith(byName({ it }, { it }))

/**
 * True when deleting [folder] would take [path] with it. Follows [path] both as written and to where its links lead,
 * and compares files instead of names, so neither a link nor another spelling hides it.
 */
private fun holds(folder: Path, path: Path): Boolean {
    val spellings = listOfNotNull(path.toAbsolutePath(), runCatching { path.toRealPath() }.getOrNull())
    return spellings.any { start -> generateSequence(start) { it.parent }.any { isSame(it, folder) } }
}

private fun list(dir: Path): List<Path> = Files.list(dir).use { it.toList() }

/** The folders of the other AVDs beside [avd]. An [AvdRefused] when one of them can't be told. */
private fun otherFolders(avd: Avd, avdHome: Path): List<Path> {
    val inis = allInis(avdHome) ?: throw AvdRefused("couldn't check the other emulators. Nothing was deleted")
    return inis.filterNot { isSame(it, avd.ini) }.mapNotNull { ini ->
        try {
            folderOf(ini)
        } catch (_: Exception) {
            throw AvdRefused("couldn't read ${ini.name}. Nothing was deleted")
        }
    }
}

/** Whether [avd]'s `.ini` still names the folder it did when [avd] was read. A missing one names no other folder. */
private fun stillNamesItsFolder(avd: Avd): Boolean = try {
    folderOf(avd.ini)?.let { isSame(it, avd.dir) } == true
} catch (_: NoSuchFileException) {
    true
} catch (_: Exception) {
    false
}

/**
 * The real path of [avd]'s folder when it can be deleted, or an [AvdRefused]. The `.ini` can name any folder, so this
 * one must still be the one it names, must hold a `config.ini` (unless it is empty: see [deleteAvdFiles]), must hold no
 * other AVD, and must not hold the AVD home or anything in [keep].
 */
internal fun checkedAvdFolder(avd: Avd, keep: List<Path>): Path {
    val root = try {
        avd.dir.toRealPath()
    } catch (_: NoSuchFileException) {
        throw AvdRefused("it's already gone")
    }
    if (!stillNamesItsFolder(avd)) throw AvdRefused("it changed on disk. Nothing was deleted")
    val avdHome = avd.ini.toAbsolutePath().parent
    // Not `keep + avdHome`: a Path is also a list of its names, and `+` could add those.
    val homes = listOf(avdHome, avdHome.resolve(GRADLE_MANAGED))
    if (root.parent == null || (homes + keep).any { holds(root, it) }) {
        throw AvdRefused("its .ini names a folder that holds more than this emulator. Nothing was deleted")
    }
    if (otherFolders(avd, avdHome).any { holds(root, it) }) {
        throw AvdRefused("another emulator uses its folder. Nothing was deleted")
    }
    if (!Files.isRegularFile(root.resolve("config.ini"), LinkOption.NOFOLLOW_LINKS) && list(root).isNotEmpty()) {
        throw AvdRefused("its folder has no config.ini. Nothing was deleted")
    }
    heldAvdLock(root)?.let { throw AvdRefused("it's running ($it is held)") }
    return root
}

/**
 * Deletes [avd]'s folder and `.ini`, once [checkedAvdFolder] has passed.
 *
 * `config.ini` and then the `.ini` go last, and `config.ini` is put back if the folder won't go: a delete that fails
 * leaves the AVD listed, and can be run again. If the app dies in between, the folder is empty, which is why an empty
 * one needs no `config.ini`.
 *
 * Links inside are deleted, never followed. If the folder itself is a link, the link goes and the folder it points at
 * is left empty. [delete] deletes one file or empty folder; tests make it fail.
 */
internal fun deleteAvdFiles(avd: Avd, keep: List<Path> = emptyList(), delete: (Path) -> Unit = { Files.delete(it) }) {
    val root = checkedAvdFolder(avd, keep)
    val config = root.resolve("config.ini")
    // Snapshots first, as in a wipe: an AVD that survives a failed delete must not load one over missing data.
    list(root).filter { it != config }.sortedBy { it.name != "snapshots" }.forEach { deleteEntry(it, delete) }
    requireNothingBut(config, root)
    if (Files.exists(config, LinkOption.NOFOLLOW_LINKS)) {
        // Without its text an empty one still marks the folder as an AVD's.
        val text = runCatching { Files.readAllBytes(config) }.getOrDefault(ByteArray(0))
        delete(config)
        try {
            deleteEmptyFolder(avd.dir, root, delete)
        } catch (e: Exception) {
            runCatching { Files.write(config, text, StandardOpenOption.CREATE_NEW) }
            throw e
        }
    } else {
        deleteEmptyFolder(avd.dir, root, delete)
    }
    try {
        if (Files.exists(avd.ini, LinkOption.NOFOLLOW_LINKS)) delete(avd.ini)
    } catch (e: IOException) {
        // An .ini without its folder is not listed, so nobody could delete it again.
        runCatching { Files.createDirectory(avd.dir) }
        throw e
    }
}

/** Throws when [root] holds anything but [config]: something wrote to it during the delete. */
private fun requireNothingBut(config: Path, root: Path) {
    val left = list(root).firstOrNull { it != config } ?: return
    throw IOException("${left.name} appeared in its folder during the delete. Try again")
}

/** Deletes [dir], or only the link when it is one. A link goes even from a full folder, so [root] is looked at first. */
private fun deleteEmptyFolder(dir: Path, root: Path, delete: (Path) -> Unit) {
    if (isLink(dir)) {
        requireNothingBut(root.resolve("config.ini"), root)
        delete(dir)
    } else {
        delete(root)
    }
}

/** The real path of [dir] when it is a `system-images/<api>/<tag>/<abi>` folder of [sdkRoot], with no link after the SDK. */
internal fun imageFolder(dir: Path, sdkRoot: Path): Path? {
    val parts = dir.toAbsolutePath().toList().takeLast(4)
    val above = sdkOf(dir) ?: return null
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
    val target = imageFolder(image.dir, sdkRoot)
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
