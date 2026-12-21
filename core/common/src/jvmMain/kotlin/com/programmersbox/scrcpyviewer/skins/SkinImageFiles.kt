package com.programmersbox.scrcpyviewer.skins

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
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

    private fun headerSize(file: Path): Pair<Long, Long>? =
        Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { ch ->
            val head = readAt(ch, 0, 24) ?: return@use null
            pngSize(head) ?: jpegSize(ch)
        }

    /** [count] bytes of [ch] from [pos], or null when the file ends first. Only ever small reads. */
    private fun readAt(ch: SeekableByteChannel, pos: Long, count: Int): ByteArray? {
        ch.position(pos)
        val buf = ByteBuffer.allocate(count)
        while (buf.hasRemaining()) if (ch.read(buf) < 0) break
        return if (buf.hasRemaining()) buf.array().copyOf(buf.position()).takeIf { it.size == count } else buf.array()
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int): Long = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

    /** Width and height from a PNG's IHDR, or null when [b] isn't a PNG that long. */
    private fun pngSize(b: ByteArray): Pair<Long, Long>? {
        if (b.size < 24 || !PNG_SIGNATURE.indices.all { b[it] == PNG_SIGNATURE[it] }) return null
        return u32(b, 16) to u32(b, 20)
    }

    /**
     * Width and height from the first SOF segment of a JPEG, or null (not a JPEG, truncated, or no SOF before the scan).
     * Walks the segments by their lengths, seeking past each body, so a camera's large EXIF or ICC blocks cost nothing.
     */
    private fun jpegSize(ch: SeekableByteChannel): Pair<Long, Long>? {
        val size = ch.size()
        val soi = readAt(ch, 0, 2) ?: return null
        if (soi[0] != 0xFF.toByte() || soi[1] != 0xD8.toByte()) return null
        var pos = 2L
        while (pos + 2 <= size) {
            val marker = readAt(ch, pos, 2) ?: return null
            if (marker[0] != 0xFF.toByte()) return null
            val m = marker[1].toInt() and 0xFF
            if (m == 0xFF) { pos++; continue }
            pos += 2
            if (m == 0x01 || m in 0xD0..0xD8) continue
            // End of image, or the scan: no frame header came first.
            if (m == 0xD9 || m == 0xDA) return null
            val head = readAt(ch, pos, if (m in SOF_MARKERS) 7 else 2) ?: return null
            val len = u16(head, 0)
            if (m in SOF_MARKERS) return u16(head, 5).toLong() to u16(head, 3).toLong()
            if (len < 2) return null
            pos += len
        }
        return null
    }

    /** The newest mtime in millis among [files] that can be read; 0 when none can (a file may vanish mid-scan). */
    fun stamp(files: List<Path>): Long = files.mapNotNull { f ->
        runCatching { Files.getLastModifiedTime(f, LinkOption.NOFOLLOW_LINKS).toMillis() }.getOrNull()
    }.maxOrNull() ?: 0L

    private const val NOT_IMAGE = "not a PNG or JPEG image"
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val SOF_MARKERS = setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)
}

/** The `@2x` sibling of [file] (`a.png` → `a@2x.png`). It may not exist. */
fun SkinImageFiles.hiDpi(file: Path): Path =
    file.resolveSibling("${file.nameWithoutExtension}@2x.${file.extension}".let { if (file.extension.isEmpty()) file.name + "@2x" else it })
