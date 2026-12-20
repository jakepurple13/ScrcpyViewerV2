package com.programmersbox.scrcpyviewer.skins

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

/** What a skin's image files must be: PNG or JPEG, at most [MAX_BYTES] and [MAX_PX] on a side. */
object SkinImageFiles {
    const val MAX_PX = 4096
    const val MAX_BYTES = 8L * 1024 * 1024

    /** Pixels one skin's images may hold in all, `@2x` siblings counted. */
    const val MAX_SKIN_PIXELS = 64L * 1024 * 1024

    /**
     * Why [file] can't be drawn, or null when it is fine. Reads the header bytes only (never decodes the pixels, and
     * never touches ImageIO or AWT: a scan runs before the window toolkit starts), so a skins scan stays cheap.
     */
    fun check(file: Path): String? {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return "missing"
        try {
            if (Files.size(file) > MAX_BYTES) return "larger than 8 MB"
            val (w, h) = headerSize(file) ?: return NOT_IMAGE
            if (w > MAX_PX || h > MAX_PX) return "larger than $MAX_PX × $MAX_PX px"
            return null
        } catch (e: IOException) {
            return NOT_IMAGE
        }
    }

    /** Width and height from [file]'s header, or null when it isn't a readable PNG or JPEG. Pixels are never decoded. */
    fun size(file: Path): Pair<Long, Long>? = try {
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) headerSize(file) else null
    } catch (e: IOException) {
        null
    }

    private fun headerSize(file: Path): Pair<Long, Long>? {
        val head = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(HEADER_BYTES) }
        return pngSize(head) ?: jpegSize(head)
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int): Long = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

    /** Width and height from a PNG's IHDR, or null when [b] isn't a PNG that long. */
    private fun pngSize(b: ByteArray): Pair<Long, Long>? {
        if (b.size < 24 || !PNG_SIGNATURE.indices.all { b[it] == PNG_SIGNATURE[it] }) return null
        return u32(b, 16) to u32(b, 20)
    }

    /** Width and height from the first SOF segment of a JPEG, or null (not a JPEG, truncated, or SOF past [HEADER_BYTES]). */
    private fun jpegSize(b: ByteArray): Pair<Long, Long>? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        var i = 2
        while (i + 1 < b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xFF) { i++; continue }
            i += 2
            if (m == 0x01 || m in 0xD0..0xD9) continue
            if (i + 2 > b.size) return null
            val len = u16(b, i)
            if (m in SOF_MARKERS) {
                if (i + 7 > b.size) return null
                return u16(b, i + 5).toLong() to u16(b, i + 3).toLong()
            }
            if (len < 2) return null
            i += len
        }
        return null
    }

    /** The newest mtime in millis among [files] that can be read; 0 when none can (a file may vanish mid-scan). */
    fun stamp(files: List<Path>): Long = files.mapNotNull { f ->
        runCatching { Files.getLastModifiedTime(f, LinkOption.NOFOLLOW_LINKS).toMillis() }.getOrNull()
    }.maxOrNull() ?: 0L

    private const val NOT_IMAGE = "not a PNG or JPEG image"
    private const val HEADER_BYTES = 64 * 1024
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val SOF_MARKERS = setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)
}

/** The `@2x` sibling of [file] (`a.png` → `a@2x.png`). It may not exist. */
fun SkinImageFiles.hiDpi(file: Path): Path =
    file.resolveSibling("${file.nameWithoutExtension}@2x.${file.extension}".let { if (file.extension.isEmpty()) file.name + "@2x" else it })
