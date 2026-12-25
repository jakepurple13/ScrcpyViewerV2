package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ZipModesTest {
    private val root: Path = Files.createTempDirectory("zip-modes")

    private fun zip(bytes: ByteArray): Path = Files.write(root.resolve("tools.zip"), bytes)

    private val plain = zipOf("top/" to "", "top/run" to "x", "top/data" to "x", "top/mine" to "x")
    private val marked = plain.withModes(
        "top/run" to "100755".toInt(8),
        "top/data" to "100644".toInt(8),
        "top/mine" to "100700".toInt(8),
    )

    /** The JDK's zips end with the 22-byte end record. */
    private fun ByteArray.patched(patch: ByteBuffer.(end: Int) -> Unit): ByteArray =
        copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).patch(it.size - 22) }

    @Test
    fun `the files their owner may execute are named`() {
        assertEquals(setOf("top/run", "top/mine"), executables(zip(marked)))
    }

    @Test
    fun `a zip made on Windows marks none`() {
        assertEquals(emptySet(), executables(zip(plain.withModes("top/run" to "100755".toInt(8), host = 0))))
        assertEquals(emptySet(), executables(zip(plain)))
    }

    @Test
    fun `a comment after the directory is stepped over`() {
        // It holds what looks like an end record of its own.
        val comment = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 5, 6) + ByteArray(40) { 'c'.code.toByte() }
        val commented = marked.patched { putShort(it + 20, comment.size.toShort()) } + comment
        assertEquals(setOf("top/run", "top/mine"), executables(zip(commented)))
    }

    @Test
    fun `a broken directory is refused`() {
        val broken = mapOf(
            "no end record" to "<html></html>".encodeToByteArray(),
            "empty" to ByteArray(0),
            "cut short" to marked.copyOf(marked.size - 1),
            "not an entry" to marked.patched { put(getInt(it + 16), 0) },
            "more entries than there are" to marked.patched { putShort(it + 10, 9) },
            "a directory larger than the file" to marked.patched { putInt(it + 12, 1_000_000) },
            "a name past the end" to marked.patched { putShort(getInt(it + 16) + 28, 30_000) },
        )
        for ((what, bytes) in broken) assertFailsWith<ZipException>(what) { executables(zip(bytes)) }
    }

    @Test
    fun `zip64 is refused`() {
        for (patch in listOf<ByteBuffer.(Int) -> Unit>(
            { putShort(it + 10, -1) },
            { putInt(it + 12, -1) },
            { putInt(it + 16, -1) },
        )) {
            assertFailsWith<ZipException> { executables(zip(marked.patched(patch))) }
        }
    }
}
