package com.programmersbox.scrcpyviewer.skins.winamp

import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import com.programmersbox.scrcpyviewer.skins.SkinPackage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream

/** What [WinampZip.read] found: the files it knows, by lowercase base name, and the names of the others it lists only. */
class WinampFiles(
    val known: Map<String, ByteArray>,
    val player: Set<String>,
    val fonts: Set<String>,
    val other: Set<String>,
)

/**
 * Reads a classic Winamp skin (`.wsz` or `.zip`) into memory. The zip is untrusted: sizes are counted while inflating,
 * only the lowercased base name of an entry matters, and nothing is written to disk.
 */
object WinampZip {
    val KNOWN = setOf("main.bmp", "gen.bmp", "genex.bmp", "pledit.bmp", "pledit.txt")
    val PLAYER = setOf(
        "cbuttons.bmp", "playpaus.bmp", "posbar.bmp", "volume.bmp", "balance.bmp", "shufrep.bmp", "monoster.bmp",
        "titlebar.bmp", "eqmain.bmp", "eq_ex.bmp", "eqmain_ex.bmp", "video.bmp", "mb.bmp", "avs.bmp",
    )
    val FONTS = setOf("numbers.bmp", "nums_ex.bmp", "text.bmp")
    val OTHER = setOf("viscolor.txt", "region.txt")

    /** Old tools wrote names in CP437 or the system charset; only ASCII names are matched, so read every byte as one char. */
    private val NAMES = Charsets.ISO_8859_1

    private class ZipError(message: String) : Exception(message)

    private class Scan(val files: WinampFiles, val hasSkinJson: Boolean)

    /**
     * One scan that answers both questions: null when the zip is not a Winamp skin (a root `skin.json`, after the
     * one-top-folder rule, or none of [KNOWN]), else what it holds. Fails with a readable message when the zip breaks a
     * limit of [SkinPackage] or can't be read.
     */
    fun inspect(source: Path): Result<WinampFiles?> = scan(source).map { scan ->
        scan.files.takeIf { !scan.hasSkinJson && it.known.isNotEmpty() }
    }

    /** Like [inspect], for a file already known to be a Winamp skin (a `.wsz`): whatever it holds is read. */
    fun read(source: Path): Result<WinampFiles> = scan(source).map { it.files }

    private fun scan(source: Path): Result<Scan> = try {
        Result.success(scanChecked(source))
    } catch (e: ZipError) {
        Result.failure(e)
    } catch (e: IOException) {
        Result.failure(ZipError("Could not read the skin: ${e.message}"))
    } catch (e: RuntimeException) {
        Result.failure(ZipError("Could not read the skin: ${e.message}"))
    }

    private fun scanChecked(source: Path): Scan {
        val wrapper = SkinPackage.topFolder(source, NAMES)
        val known = linkedMapOf<String, ByteArray>()
        val player = linkedSetOf<String>()
        val fonts = linkedSetOf<String>()
        val other = linkedSetOf<String>()
        var skinJson = false
        var entries = 0
        var total = 0L
        ZipInputStream(Files.newInputStream(source), NAMES).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                if (++entries > SkinPackage.MAX_ENTRIES) throw ZipError("The skin has more than ${SkinPackage.MAX_ENTRIES} files.")
                val path = entry.name.replace('\\', '/')
                val left = SkinPackage.MAX_TOTAL - total
                val base = path.substringAfterLast('/').lowercase()
                val ignored = path.startsWith("__MACOSX/") || base == ".ds_store"
                val name = if (wrapper != null && path.startsWith(wrapper)) path.removePrefix(wrapper) else path
                // A known file counts only at the root or in the one top folder, not at any depth.
                if (entry.isDirectory || path.endsWith("/") || ignored || base !in KNOWN || '/' in name) {
                    // Every entry is inflated to be skipped, so every entry counts against the budget.
                    total += drain(stream, left)
                    if (!entry.isDirectory && !path.endsWith("/") && !ignored) {
                        when {
                            name == "skin.json" -> skinJson = true
                            base in PLAYER -> player += base
                            base in FONTS -> fonts += base
                            base in OTHER -> other += base
                        }
                    }
                    continue
                }
                val bytes = read(stream, SkinImageFiles.MAX_BYTES, "$base is larger than 8 MB.", left)
                total += bytes.size
                known.putIfAbsent(base, bytes)
            }
        }
        return Scan(WinampFiles(known, player, fonts, other), skinJson)
    }

    private fun drain(input: InputStream, totalLeft: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return count
            count += n
            if (count > totalLeft) throw ZipError("The skin is larger than 32 MB.")
        }
    }

    private fun read(input: InputStream, max: Long, tooBig: String, totalLeft: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            count += n
            if (count > max) throw ZipError(tooBig)
            if (count > totalLeft) throw ZipError("The skin is larger than 32 MB.")
            out.write(buffer, 0, n)
        }
    }
}
