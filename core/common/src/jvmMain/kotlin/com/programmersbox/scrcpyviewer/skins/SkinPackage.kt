package com.programmersbox.scrcpyviewer.skins

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * `.vwrskin`: a zip with `skin.json` at its root and pictures under `images/`. A package comes from anyone, so
 * [unpack] trusts nothing in it: names are checked, sizes are counted while reading (never taken from the header),
 * and only regular files are ever written, each one inside the folder it was given.
 */
object SkinPackage {
    const val EXTENSION = "vwrskin"
    const val MAX_IMAGES = 128
    const val MAX_ENTRIES = 4 * MAX_IMAGES
    const val MAX_TOTAL = 32L * 1024 * 1024

    private const val SKIN_JSON = "skin.json"
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg")
    private val DRIVE = Regex("^[A-Za-z]:")

    /**
     * Unpacks `skin.json` and the pictures under `images/` of [zip] into the existing folder [into]. Anything else is
     * skipped and named in the returned notes. A failure carries its reason as the message and may leave files in
     * [into]: the caller deletes the folder.
     */
    fun unpack(zip: Path, into: Path): Result<List<String>> = try {
        Result.success(unpackChecked(zip, into))
    } catch (e: PackageError) {
        Result.failure(e)
    } catch (e: IOException) {
        Result.failure(PackageError("Could not read the package: ${e.message}"))
    } catch (e: RuntimeException) {
        Result.failure(PackageError("Could not read the package: ${e.message}"))
    }

    private class PackageError(message: String) : Exception(message)

    private fun unpackChecked(zip: Path, into: Path): List<String> {
        val root = into.toAbsolutePath().normalize()
        val notes = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var images = 0
        var entries = 0
        var total = 0L
        val wrapper = topFolder(zip)
        ZipInputStream(Files.newInputStream(zip)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                if (++entries > MAX_ENTRIES) throw PackageError("The package has more than $MAX_ENTRIES files.")
                val original = entry.name.replace('\\', '/')
                if (isOutside(original, root)) throw PackageError("The package has a file outside the skin: ${entry.name}")
                if (entry.isDirectory || original.endsWith("/")) {
                    // A directory entry can still carry data; inflating it counts like any other entry.
                    total += copyLimited(stream, OutputStream.nullOutputStream(), Long.MAX_VALUE, "", MAX_TOTAL - total)
                    continue
                }
                val name = if (wrapper != null && original.startsWith(wrapper)) original.removePrefix(wrapper) else original
                if (name != original && isOutside(name, root)) throw PackageError("The package has a file outside the skin: ${entry.name}")
                val limit = when {
                    name == SKIN_JSON -> SkinParser.MAX_BYTES.toLong() to "1 MB"
                    isImage(name) -> {
                        if (++images > MAX_IMAGES) throw PackageError("The package has more than $MAX_IMAGES images.")
                        SkinImageFiles.MAX_BYTES to "8 MB"
                    }
                    else -> {
                        notes += "Skipped $name"
                        // Skipping still inflates the entry, so it is counted like any other.
                        total += copyLimited(stream, OutputStream.nullOutputStream(), Long.MAX_VALUE, "", MAX_TOTAL - total)
                        continue
                    }
                }
                if (!seen.add(name.lowercase())) throw PackageError("The package lists $name twice.")
                val target = root.resolve(name).normalize()
                Files.createDirectories(target.parent)
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                    total += copyLimited(stream, out, limit.first, "${name.substringAfterLast('/')} is larger than ${limit.second}.", MAX_TOTAL - total)
                }
            }
        }
        return notes
    }

    /**
     * The `top/` prefix to strip when the package has no `skin.json` at its root and every file sits under that one
     * folder (what Finder's Compress makes). [charset] decodes the entry names. `__MACOSX/` and `.DS_Store` don't count. Reads names, and drains each entry to find the next, so it stops at the package's size limit.
     */
    internal fun topFolder(zip: Path, charset: Charset = Charsets.UTF_8, onDrained: (Long) -> Unit = {}): String? {
        var folder: String? = null
        var count = 0
        var drained = 0L
        val buffer = ByteArray(16 * 1024)
        try {
            ZipInputStream(Files.newInputStream(zip), charset).use { stream ->
                while (true) {
                    val entry = stream.nextEntry ?: break
                    // The real pass reports the limit; stop counting here.
                    if (++count > MAX_ENTRIES) return null
                    // Moving to the next entry inflates this one, so count it here and give up past the budget.
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        drained += n
                        if (drained > MAX_TOTAL) return null
                    }
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory || name.endsWith("/")) continue
                    if (name == SKIN_JSON) return null
                    if (name.startsWith("__MACOSX/") || name.substringAfterLast('/') == ".DS_Store") continue
                    val first = name.substringBefore('/', "")
                    if (first.isEmpty()) return null
                    if (folder != null && folder != first) return null
                    folder = first
                }
            }
        } finally {
            onDrained(drained)
        }
        // A lone `images/` is a package missing its skin.json, not a wrapper: not unwrapping keeps the limit errors in their order.
        return folder?.takeIf { it != "images" }?.let { "$it/" }
    }

    /** Copies at most [max] bytes (and [totalLeft] of the package's budget); more is a failure, however big the header said the entry was. */
    private fun copyLimited(input: InputStream, out: OutputStream, max: Long, tooBig: String, totalLeft: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return count
            count += n
            if (count > max) throw PackageError(tooBig)
            if (count > totalLeft) throw PackageError("The package is larger than 32 MB.")
            out.write(buffer, 0, n)
        }
    }

    private fun isImage(name: String): Boolean =
        name.startsWith("images/") && name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

    /** True for a name that is absolute, has a drive, a `..` part, or would land outside [root]. */
    private fun isOutside(name: String, root: Path): Boolean {
        if (name.isEmpty() || name.startsWith("/") || DRIVE.containsMatchIn(name) || '\u0000' in name) return true
        if (name.split('/').any { it == ".." }) return true
        return !root.resolve(name).normalize().startsWith(root)
    }

    /**
     * Writes a package at [target]: [skinJson] as `skin.json` and each of [images] (entry name under `images/` to the
     * file) beside it. The zip is built beside [target] and moved over it, so a failure leaves no half package.
     */
    fun pack(skinJson: String, images: Map<String, Path>, target: Path): Result<Unit> = runCatching {
        val tmp = target.resolveSibling(target.fileName.toString() + ".tmp")
        try {
            ZipOutputStream(Files.newOutputStream(tmp)).use { zip ->
                zip.putNextEntry(ZipEntry(SKIN_JSON))
                zip.write(skinJson.toByteArray())
                zip.closeEntry()
                for ((name, file) in images) {
                    require(isImage(name) && !isOutside(name, Path.of("/skin"))) { "Bad image name $name" }
                    require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) { "Image $name is missing." }
                    zip.putNextEntry(ZipEntry(name))
                    Files.copy(file, zip)
                    zip.closeEntry()
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
