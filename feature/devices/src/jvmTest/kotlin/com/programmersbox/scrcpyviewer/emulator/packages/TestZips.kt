package com.programmersbox.scrcpyviewer.emulator.packages

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A zip of [entries], in order. A name that ends with a slash is a folder. */
internal fun zipOf(vararg entries: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, text) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.encodeToByteArray())
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

/** This zip, with its directory saying that the first entry unpacks to [size] bytes. */
internal fun ByteArray.listingFirstSize(size: Int): ByteArray {
    val directory = (0..this.size - 4).first {
        this[it] == 'P'.code.toByte() && this[it + 1] == 'K'.code.toByte() && this[it + 2] == 1.toByte() && this[it + 3] == 2.toByte()
    }
    return copyOf().also { for (i in 0..3) it[directory + 24 + i] = (size shr (8 * i)).toByte() }
}
