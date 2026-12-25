package com.programmersbox.scrcpyviewer.emulator.packages

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Fixed: with the clock's, a zip made twice can differ, and so can its SHA-1. */
private val ZIP_TIME = LocalDateTime.of(2026, 1, 1, 0, 0)

/** A zip of [entries], in order, the same bytes every time. A name that ends with a slash is a folder. */
internal fun zipOf(vararg entries: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, text) in entries) {
            zip.putNextEntry(ZipEntry(name).apply { timeLocal = ZIP_TIME })
            zip.write(text.encodeToByteArray())
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

/**
 * This zip, with Unix [modes] for those names in its directory, as made on [host] (3 is Unix, 0 is Windows). The JDK
 * can't write modes. The zip must have no comment.
 */
internal fun ByteArray.withModes(vararg modes: Pair<String, Int>, host: Int = 3): ByteArray {
    val zip = ByteBuffer.wrap(copyOf()).order(ByteOrder.LITTLE_ENDIAN)
    val wanted = modes.toMap()
    var at = zip.getInt(size - 6)
    repeat(zip.getShort(size - 12).toInt()) {
        val nameLength = zip.getShort(at + 28).toInt()
        wanted[String(zip.array(), at + 46, nameLength)]?.let { mode ->
            zip.put(at + 5, host.toByte())
            zip.putInt(at + 38, mode shl 16)
        }
        at += 46 + nameLength + zip.getShort(at + 30) + zip.getShort(at + 32)
    }
    return zip.array()
}

/** This zip, with its directory saying that the first entry unpacks to [size] bytes. */
internal fun ByteArray.listingFirstSize(size: Int): ByteArray {
    val directory = (0..this.size - 4).first {
        this[it] == 'P'.code.toByte() && this[it + 1] == 'K'.code.toByte() && this[it + 2] == 1.toByte() && this[it + 3] == 2.toByte()
    }
    return copyOf().also { for (i in 0..3) it[directory + 24 + i] = (size shr (8 * i)).toByte() }
}
