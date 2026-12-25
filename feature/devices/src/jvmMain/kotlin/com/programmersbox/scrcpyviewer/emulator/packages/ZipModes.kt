package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.util.zip.ZipException

private const val END_SIGNATURE = 0x06054b50
private const val END_BYTES = 22
private const val ENTRY_SIGNATURE = 0x02014b50
private const val ENTRY_BYTES = 46

/** The end record is followed by a comment of at most this. */
private const val MAX_COMMENT_BYTES = 0xFFFF

/** "Version made by" says whose file attributes an entry holds. */
private const val UNIX_HOST = 3
private const val OWNER_EXECUTE_BIT = 0b001_000_000

/**
 * The names of the entries of [zip] whose Unix mode lets the owner execute them. `java.util.zip` doesn't give modes,
 * and the JDK's zip file system, which does, is not in the packaged app. So they are read from the central directory.
 * Zip64, which nothing under 4 GB needs, is refused like a broken directory, with a [ZipException].
 */
internal fun executables(zip: Path): Set<String> = FileChannel.open(zip).use { channel ->
    val length = channel.size()
    val kept = minOf(length, (END_BYTES + MAX_COMMENT_BYTES).toLong())
    val tail = channel.read(length - kept, kept)
    // From the back, and the comment must reach exactly to the end: it may hold the signature too.
    val end = (tail.capacity() - END_BYTES downTo 0).firstOrNull {
        tail.getInt(it) == END_SIGNATURE && it + END_BYTES + tail.unsignedShort(it + 20) == tail.capacity()
    } ?: throw ZipException("No end of the zip directory")
    val count = tail.unsignedShort(end + 10)
    val size = tail.unsignedInt(end + 12)
    if (count == 0xFFFF || size == 0xFFFFFFFFL || tail.unsignedInt(end + 16) == 0xFFFFFFFFL) {
        throw ZipException("Zip64 is not supported")
    }
    // The directory ends where the end record starts.
    val start = length - tail.capacity() + end - size
    if (start < 0 || size > Int.MAX_VALUE) throw ZipException("Impossible zip directory")
    programs(channel.read(start, size), count)
}

private fun programs(directory: ByteBuffer, count: Int): Set<String> {
    val names = mutableSetOf<String>()
    var at = 0
    repeat(count) {
        if (at + ENTRY_BYTES > directory.capacity() || directory.getInt(at) != ENTRY_SIGNATURE) {
            throw ZipException("Broken zip directory")
        }
        val nameLength = directory.unsignedShort(at + 28)
        val next = at + ENTRY_BYTES + nameLength + directory.unsignedShort(at + 30) + directory.unsignedShort(at + 32)
        if (next > directory.capacity()) throw ZipException("Broken zip directory")
        val host = directory.get(at + 5).toInt()
        val mode = directory.getInt(at + 38) ushr 16
        if (host == UNIX_HOST && mode and OWNER_EXECUTE_BIT != 0) {
            names += String(directory.array(), at + ENTRY_BYTES, nameLength, Charsets.UTF_8)
        }
        at = next
    }
    return names
}

/** [size] bytes from [from], as the little-endian numbers a zip holds. */
private fun FileChannel.read(from: Long, size: Long): ByteBuffer {
    val buffer = ByteBuffer.allocate(size.toInt()).order(ByteOrder.LITTLE_ENDIAN)
    while (buffer.hasRemaining()) {
        if (read(buffer, from + buffer.position()) == -1) throw ZipException("The zip ends early")
    }
    return buffer
}

private fun ByteBuffer.unsignedShort(at: Int): Int = getShort(at).toInt() and 0xFFFF

private fun ByteBuffer.unsignedInt(at: Int): Long = getInt(at).toLong() and 0xFFFFFFFFL
