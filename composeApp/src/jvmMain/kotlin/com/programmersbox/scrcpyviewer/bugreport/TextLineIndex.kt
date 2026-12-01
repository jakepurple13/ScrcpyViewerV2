package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile
import java.nio.file.Path
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream

/**
 * A text file read by line number without loading it: one pass at [build] keeps the byte offset where each line
 * starts (a `LongArray`, 8 bytes a line: 8 MB for a million lines), and [line] reads a line from disk by offset.
 * Lines split on `\n`; a trailing `\r` is dropped; text decodes as UTF-8. Line numbers here start at 0.
 *
 * Reads go through one [RandomAccessFile], opened on the first read and shared under a lock, so any thread can read.
 * [close] closes it; reading after that throws.
 */
class TextLineIndex private constructor(
    private val file: Path,
    private val starts: LongArray,
    private val size: Long,
    /** The longest line's length in bytes, its line break included: how wide the text can get. */
    val maxLineBytes: Int,
) : AutoCloseable {
    private val lock = Any()
    private var raf: RandomAccessFile? = null
    private var closed = false

    /** Lines in the file: at least 1 (an empty file is one empty line); a final line break adds no empty line. */
    val lineCount: Int get() = starts.size

    /** Where line [n] starts, in bytes. */
    fun offsetOf(n: Int): Long = starts[n]

    private fun endOf(n: Int): Long = if (n + 1 < starts.size) starts[n + 1] else size

    // The last few BLOCK_BYTES blocks read, least recently used first: neighbouring lines (a scroll, a fling) share a
    // disk read. Guarded by lock.
    private val blocks = object : LinkedHashMap<Long, ByteArray>(CACHE_BLOCKS * 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > CACHE_BLOCKS
    }

    /** Reads from disk so far (a test hook: lines served from the block cache read nothing). */
    @Volatile
    internal var diskReads = 0
        private set

    /** Bytes the block cache holds now. */
    internal fun cachedBytes(): Long = synchronized(lock) { blocks.values.sumOf { it.size.toLong() } }

    /** Bytes [from] until [from] + [into].size, through the block cache. Call under [lock]. */
    private fun readCached(from: Long, into: ByteArray) {
        var at = from
        var filled = 0
        while (filled < into.size) {
            val id = at / BLOCK_BYTES
            val block = blocks[id] ?: readBlock(id).also { blocks[id] = it }
            val inBlock = (at - id * BLOCK_BYTES).toInt()
            val n = minOf(into.size - filled, block.size - inBlock)
            if (n <= 0) throw java.io.EOFException("Line past the end of ${file.fileName}")
            System.arraycopy(block, inBlock, into, filled, n)
            filled += n
            at += n
        }
    }

    private fun readBlock(id: Long): ByteArray {
        val r = raf ?: RandomAccessFile(file.toFile(), "r").also { raf = it }
        val start = id * BLOCK_BYTES
        val bytes = ByteArray(minOf(BLOCK_BYTES.toLong(), size - start).coerceAtLeast(0).toInt())
        r.seek(start)
        r.readFully(bytes)
        diskReads++
        return bytes
    }

    /** Line [n] without its line break; one longer than [MAX_LINE_BYTES] is cut there (on a character) and ends in " …". */
    fun line(n: Int): String {
        if (n !in 0 until lineCount) throw IndexOutOfBoundsException("Line $n of $lineCount")
        val start = starts[n]
        val length = endOf(n) - start
        val cut = length > MAX_LINE_BYTES
        // A cut line reads one byte more, to see whether the cut splits a character.
        val bytes = ByteArray(if (cut) MAX_LINE_BYTES + 1 else length.toInt())
        synchronized(lock) {
            check(!closed) { "The index is closed" }
            readCached(start, bytes)
        }
        if (cut) {
            // Back up over UTF-8 continuation bytes (10xxxxxx) so the cut falls between characters.
            var end = MAX_LINE_BYTES
            while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
            return String(bytes, 0, end, Charsets.UTF_8) + " …"
        }
        var end = bytes.size
        if (end > 0 && bytes[end - 1] == NL) end--
        if (end > 0 && bytes[end - 1] == CR) end--
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    /** The line holding byte [byteOffset] (its line break counts as its own); outside the file, the first or last line. */
    fun lineAt(byteOffset: Long): Int {
        var lo = 0
        var hi = starts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= byteOffset) lo = mid else hi = mid - 1
        }
        return lo
    }

    /**
     * Every line containing [needle], ignoring case, in order. Reads the whole file once off the calling thread,
     * telling [onProgress] (0 to 1) as it goes; cancellable. Only the first [MAX_FIND_LINE_BYTES] of a line are
     * searched. An empty [needle] matches nothing.
     */
    suspend fun find(needle: String, onProgress: (Float) -> Unit): IntArray = withContext(Dispatchers.IO) {
        if (needle.isEmpty()) return@withContext IntArray(0)
        val ascii = needle.all { it.code < 0x80 }
        val lowered = needle.lowercase().toByteArray(Charsets.US_ASCII)
        var found = IntArray(64)
        var count = 0
        var buf = ByteArray(4096)
        var lastReported = -1
        file.inputStream().buffered(256 * 1024).use { input ->
            for (n in 0 until lineCount) {
                val length = (endOf(n) - starts[n]).toInt().coerceAtLeast(0)
                val searched = minOf(length, MAX_FIND_LINE_BYTES)
                if (searched > buf.size) buf = ByteArray(maxOf(searched, buf.size * 2).coerceAtMost(MAX_FIND_LINE_BYTES))
                input.readNBytes(buf, 0, searched)
                if (searched < length) input.skipNBytes((length - searched).toLong())
                val hit = if (ascii) containsAscii(buf, searched, lowered) else String(buf, 0, searched, Charsets.UTF_8).contains(needle, ignoreCase = true)
                if (hit) {
                    if (count == found.size) found = found.copyOf(count * 2)
                    found[count++] = n
                }
                if (n and 0x3FFF == 0) {
                    ensureActive()
                    val percent = (starts[n] * 100 / size.coerceAtLeast(1)).toInt()
                    if (percent != lastReported) {
                        lastReported = percent
                        onProgress(percent / 100f)
                    }
                }
            }
        }
        onProgress(1f)
        found.copyOf(count)
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            raf?.close()
            raf = null
            blocks.clear()
        }
    }

    companion object {
        /** A line longer than this many bytes is cut when shown. */
        const val MAX_LINE_BYTES = 4096

        /** Lines are read from disk in blocks this big... */
        const val BLOCK_BYTES = 64 * 1024

        /** ...and the last this many blocks are kept (512 KB). */
        const val CACHE_BLOCKS = 8

        /** Find looks at this many bytes of each line. */
        const val MAX_FIND_LINE_BYTES = 1 shl 20

        private const val NL = '\n'.code.toByte()
        private const val CR = '\r'.code.toByte()

        /**
         * Indexes [file] in one pass through a 64 KB buffer, off the calling thread, telling [onProgress] (0 to 1) as it
         * goes. Cancellable; nothing stays open whether it finishes or not (the file is opened for reading on the
         * first [line]).
         */
        suspend fun build(file: Path, onProgress: (Float) -> Unit = {}): TextLineIndex = withContext(Dispatchers.IO) {
            val size = file.fileSize()
            var starts = LongArray(1024)
            var count = 1 // starts[0] = 0: line 0 starts at the beginning
            var maxLine = 0L
            var lineStart = 0L
            var offset = 0L
            var lastReported = -1
            val buf = ByteArray(64 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    for (i in 0 until n) {
                        if (buf[i] != NL) continue
                        val next = offset + i + 1
                        maxLine = maxOf(maxLine, next - lineStart)
                        lineStart = next
                        // A final line break starts no new line.
                        if (next < size) {
                            if (count == starts.size) starts = starts.copyOf(count * 2)
                            starts[count++] = next
                        }
                    }
                    offset += n
                    ensureActive()
                    val percent = (offset * 100 / size.coerceAtLeast(1)).toInt()
                    if (percent != lastReported) {
                        lastReported = percent
                        onProgress(percent / 100f)
                    }
                }
            }
            maxLine = maxOf(maxLine, offset - lineStart)
            if (lastReported != 100) onProgress(1f)
            TextLineIndex(file, starts.copyOf(count), offset, maxLine.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }

        /** Whether the first [length] bytes of [hay] contain [needle] (lower-case ASCII), ignoring ASCII case. */
        private fun containsAscii(hay: ByteArray, length: Int, needle: ByteArray): Boolean {
            val last = length - needle.size
            val first = needle[0]
            var i = 0
            while (i <= last) {
                if (lower(hay[i]) == first) {
                    var k = 1
                    while (k < needle.size && lower(hay[i + k]) == needle[k]) k++
                    if (k == needle.size) return true
                }
                i++
            }
            return false
        }

        private fun lower(b: Byte): Byte = if (b in 'A'.code.toByte()..'Z'.code.toByte()) (b + 32).toByte() else b
    }
}
