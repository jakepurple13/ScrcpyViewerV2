package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.installedImages
import com.programmersbox.scrcpyviewer.emulator.parseIni
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

private const val IMAGES = "system-images"

/** The program that each tool is there for. */
private val programs = mapOf(EMULATOR to "emulator", PLATFORM_TOOLS to "adb")

/** Google's other programs in a tool's folder, by names that hardly anything else has. */
private val otherPrograms = mapOf(
    EMULATOR to listOf("emulator-check", "mksdcard", "qemu-img", "crashpad_handler", "netsimd"),
    PLATFORM_TOOLS to listOf("fastboot", "etc1tool", "hprof-conv", "make_f2fs", "mke2fs", "sqlite3"),
)

private val imageFiles = listOf(
    "system.img", "vendor.img", "ramdisk.img", "userdata.img", "encryptionkey.img",
    "kernel-ranchu", "kernel-ranchu-64", "kernel-qemu",
)

/** Whether a folder where a system image goes has one in it, or a part of one. */
internal fun isImage(folder: Path): Boolean = isPackage(folder) || imageFiles.any { Files.isRegularFile(folder.resolve(it)) }

/** Where a package lies in an SDK, and what it looks like there. */
internal sealed interface PackageKind {
    /** The names from the SDK's root to the package's own folder. */
    val folder: List<String>

    /** The one folder its zip has. Null for any. */
    val topFolder: String?

    /** The files that must have content. An empty one is what a power cut can leave of a full one. */
    val neededFiles: List<String>

    /** The one of [neededFiles] that must be executable, if any. */
    val program: String?

    /** Free space to ask for, as a multiple of the zip: itself, and what it unpacks to at most. */
    val spaceFactor: Int

    /** Folders in the SDK's root that it needs beside it, even if empty. */
    val emptyFolders: List<String>

    fun folderIn(sdkRoot: Path): Path = folder.fold(sdkRoot, Path::resolve)

    /** Whether what is there works, whatever its revision. */
    fun isComplete(sdkRoot: Path): Boolean

    /** Whether [folder], which has this package's name, is Google's, even if it is incomplete. */
    fun isGoogles(folder: Path): Boolean

    /** Whether installing may move away what is there: nothing of the user's own, which would be deleted, and no link. */
    fun canReplace(sdkRoot: Path): Boolean {
        val there = folderIn(sdkRoot)
        return !exists(there) || (isPlainFolder(there) && (isEmptyFolder(there) || isGoogles(there)))
    }

    /** Whether what is there makes installing [revision] needless. */
    fun hasAtLeast(revision: Revision, sdkRoot: Path): Boolean
}

private data class ImageKind(val api: String, val tag: String, val abi: String) : PackageKind {
    override val folder = listOf(IMAGES, api, tag, abi)
    override val topFolder = null
    override val neededFiles = listOf("system.img", SOURCE_PROPERTIES)
    override val program = null
    override val spaceFactor = 3
    override val emptyFolders = emptyList<String>()

    /**
     * Whether Android Studio or the app would list it. [installedImages] also lists an image without a package.xml, which
     * old tools made, but doesn't look for an empty one.
     */
    override fun isComplete(sdkRoot: Path): Boolean {
        val dir = folderIn(sdkRoot)
        if (!neededFiles.all { hasContent(dir.resolve(it)) }) return false
        val packageXml = dir.resolve("package.xml")
        if (exists(packageXml)) return hasContent(packageXml)
        return installedImages(sdkRoot, listOf(abi)).any { it.dir.toAbsolutePath() == dir.toAbsolutePath() }
    }

    override fun isGoogles(folder: Path): Boolean = isImage(folder)

    /** Any revision will do: an image is never updated. */
    override fun hasAtLeast(revision: Revision, sdkRoot: Path): Boolean = isComplete(sdkRoot)
}

private class ToolKind(private val tool: String, os: OpenPlatform) : PackageKind {
    private val suffix = if (os == OpenPlatform.Windows) ".exe" else ""
    override val folder = listOf(tool)
    override val topFolder = tool
    override val program = programs.getValue(tool) + suffix
    override val neededFiles = listOf(program, SOURCE_PROPERTIES)
    override val spaceFactor = 4

    /**
     * Older emulators take a folder without `platforms` for no SDK at all; 37.3.9 only asks for `platform-tools`. An empty
     * one does no harm.
     */
    override val emptyFolders = listOf("platforms")

    override fun isComplete(sdkRoot: Path): Boolean = neededFiles.all { hasContent(folderIn(sdkRoot).resolve(it)) }

    /**
     * One that lost its source.properties, or never had it, is known by two of its programs. One isn't enough: a project
     * can build an "emulator" too.
     */
    override fun isGoogles(folder: Path): Boolean = isPackage(folder, tool) ||
        (otherPrograms.getValue(tool).map { it + suffix } + program).count { Files.isRegularFile(folder.resolve(it)) } >= 2

    override fun hasAtLeast(revision: Revision, sdkRoot: Path): Boolean =
        installedRevision(sdkRoot).let { it != null && it >= revision }

    fun installedRevision(sdkRoot: Path): Revision? {
        if (!isComplete(sdkRoot)) return null
        val text = runCatching { Files.readString(folderIn(sdkRoot).resolve(SOURCE_PROPERTIES)) }.getOrNull() ?: return null
        // A preview is "37.4.5 rc1".
        return parseIni(text)["Pkg.Revision"]?.substringBefore(" rc")?.let(::parseRevision)
    }
}

/** Null for a package that is neither an image nor one of the tools. */
internal fun packageKind(path: String, os: OpenPlatform): PackageKind? =
    if (path in programs) ToolKind(path, os) else imagePath(path)?.let { (api, tag, abi) -> ImageKind(api, tag, abi) }

/** Whether [tool]'s program is there, which is all it takes to start: only an install asks for its revision too. */
internal fun hasProgram(sdkRoot: Path, tool: String, os: OpenPlatform): Boolean =
    ToolKind(tool, os).let { hasContent(it.folderIn(sdkRoot).resolve(it.program)) }

/** What lies in [root], a folder laid out like an SDK, whether complete or not. */
internal fun packagesIn(root: Path, os: OpenPlatform): List<PackageKind> {
    val images = root.resolve(IMAGES)
    val found = if (!exists(images)) emptyList() else Files.walk(images, 3).use { s ->
        s.map { images.relativize(it) }.filter { it.nameCount == 3 }.toList()
    }
    return programs.keys.filter { exists(root.resolve(it)) }.map { ToolKind(it, os) } +
        found.map { ImageKind("${it.getName(0)}", "${it.getName(1)}", "${it.getName(2)}") }
}

/** The revision of [tool], [EMULATOR] or [PLATFORM_TOOLS]. Null when it is missing or incomplete, or doesn't say. */
internal fun installedRevision(sdkRoot: Path, tool: String, os: OpenPlatform = OpenPlatform.current()): Revision? =
    ToolKind(tool, os).installedRevision(sdkRoot)

/** "36", "36.1" or "36.1.9", or null for anything else. */
internal fun parseRevision(text: String): Revision? {
    val parts = text.split('.').map { it.toIntOrNull() ?: return null }
    if (parts.size > 3) return null
    return Revision(parts[0], parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
}

internal fun hasContent(file: Path): Boolean =
    runCatching { Files.isRegularFile(file) && Files.size(file) > 0 }.getOrDefault(false)

internal fun exists(path: Path): Boolean = Files.exists(path, LinkOption.NOFOLLOW_LINKS)
