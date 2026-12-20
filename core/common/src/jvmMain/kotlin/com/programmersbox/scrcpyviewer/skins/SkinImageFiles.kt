package com.programmersbox.scrcpyviewer.skins

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

/** What a skin's image files must be: PNG or JPEG, at most [MAX_BYTES] and [MAX_PX] on a side. */
object SkinImageFiles {
    const val MAX_PX = 4096
    const val MAX_BYTES = 8L * 1024 * 1024

    /**
     * Why [file] can't be drawn, or null when it is fine. Reads the file's header only (never decodes the pixels), so
     * a skins scan stays cheap.
     */
    fun check(file: Path): String? {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return "missing"
        try {
            if (Files.size(file) > MAX_BYTES) return "larger than 8 MB"
            ImageIO.createImageInputStream(file.toFile()).use { stream ->
                if (stream == null) return NOT_IMAGE
                val readers = ImageIO.getImageReaders(stream)
                while (readers.hasNext()) {
                    val reader = readers.next()
                    try {
                        if (reader.formatName.lowercase() !in FORMATS) continue
                        reader.setInput(stream, true, true)
                        if (reader.getWidth(0) > MAX_PX || reader.getHeight(0) > MAX_PX) {
                            return "larger than $MAX_PX × $MAX_PX px"
                        }
                        return null
                    } catch (e: IOException) {
                        return NOT_IMAGE
                    } catch (e: RuntimeException) {
                        return NOT_IMAGE
                    } finally {
                        reader.dispose()
                    }
                }
                return NOT_IMAGE
            }
        } catch (e: IOException) {
            return NOT_IMAGE
        }
    }

    /** The newest mtime in millis among [files] that can be read; 0 when none can (a file may vanish mid-scan). */
    fun stamp(files: List<Path>): Long = files.mapNotNull { f ->
        runCatching { Files.getLastModifiedTime(f, LinkOption.NOFOLLOW_LINKS).toMillis() }.getOrNull()
    }.maxOrNull() ?: 0L

    private const val NOT_IMAGE = "not a PNG or JPEG image"
    private val FORMATS = setOf("png", "jpeg", "jpg")
}

/** The `@2x` sibling of [file] (`a.png` → `a@2x.png`). It may not exist. */
fun SkinImageFiles.hiDpi(file: Path): Path =
    file.resolveSibling("${file.nameWithoutExtension}@2x.${file.extension}".let { if (file.extension.isEmpty()) file.name + "@2x" else it })
