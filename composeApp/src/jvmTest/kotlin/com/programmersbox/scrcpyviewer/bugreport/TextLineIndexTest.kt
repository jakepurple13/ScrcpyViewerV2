package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Modifier
import java.nio.file.Path
import kotlin.io.path.bufferedWriter
import kotlin.io.path.createTempDirectory
import kotlin.io.path.fileSize
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TextLineIndexTest {
    private val dir: Path = createTempDirectory("text-line-index")

    @AfterTest
    fun tearDown() {
        dir.toFile().deleteRecursively()
    }

    private val fixture = """
        == dumpstate: 2026-11-30 11:42:07
        ------ SYSTEM LOG (logcat -d) ------
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: FATAL EXCEPTION: main
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: Process: com.example.shop, PID: 18402
        Grüße aus München
        ------ 0.050s was the duration of 'SYSTEM LOG' ------
    """.trimIndent() + "\n"

    private fun file(text: String, name: String = "main.txt"): Path = dir.resolve(name).also { it.writeText(text) }

    @Test
    fun countsAndReadsLines() = runBlocking<Unit> {
        TextLineIndex.build(file(fixture)).use { index ->
            assertEquals(6, index.lineCount, "a final newline adds no empty line")
            assertEquals("== dumpstate: 2026-11-30 11:42:07", index.line(0))
            assertEquals("Grüße aus München", index.line(4))
            assertEquals("------ 0.050s was the duration of 'SYSTEM LOG' ------", index.line(5))
            assertFailsWith<IndexOutOfBoundsException> { index.line(6) }
        }
    }

    @Test
    fun crlfAndAMissingFinalNewline() = runBlocking<Unit> {
        TextLineIndex.build(file("one\r\ntwo\r\n\r\nlast")).use { index ->
            assertEquals(4, index.lineCount)
            assertEquals(listOf("one", "two", "", "last"), (0 until 4).map(index::line))
        }
        TextLineIndex.build(file("", "empty.txt")).use { index ->
            assertEquals(1, index.lineCount, "an empty file shows one empty line")
            assertEquals("", index.line(0))
        }
    }

    @Test
    fun lineAtMapsAByteOffsetIntoItsLine() = runBlocking<Unit> {
        val f = file(fixture)
        TextLineIndex.build(f).use { index ->
            val crash = fixture.toByteArray().let { bytes -> String(bytes).indexOf("11-30 11:41:05.000").toLong() }
            assertEquals(2, index.lineAt(crash))
            assertEquals(2, index.lineAt(crash + 10), "inside the line")
            assertEquals(1, index.lineAt(crash - 1), "the newline ending line 1 is line 1's")
            assertEquals(0, index.lineAt(0))
            assertEquals(0, index.lineAt(-5))
            assertEquals(5, index.lineAt(f.fileSize() + 100), "past the end: the last line")
        }
    }

    @Test
    fun findReturnsEveryMatchingLineIgnoringCase() = runBlocking<Unit> {
        TextLineIndex.build(file(fixture)).use { index ->
            val progress = mutableListOf<Float>()
            assertContentEquals(intArrayOf(2, 3), index.find("androidruntime") { progress += it })
            assertEquals(1f, progress.last())
            assertContentEquals(intArrayOf(1, 5), index.find("SYSTEM log") {})
            assertContentEquals(intArrayOf(4), index.find("aus MÜN") {}, "non-ASCII, other case")
            assertContentEquals(intArrayOf(4), index.find("münchen") {}, "a non-ASCII needle")
            assertContentEquals(intArrayOf(), index.find("nowhere") {})
            assertContentEquals(intArrayOf(), index.find("") {})
        }
    }

    @Test
    fun aVeryLongLineIsCutForShowing() = runBlocking<Unit> {
        val long = "x".repeat(TextLineIndex.MAX_LINE_BYTES + 500)
        TextLineIndex.build(file("short\n$long\nend\n")).use { index ->
            assertEquals(3, index.lineCount)
            assertTrue(index.line(1).endsWith(" …"))
            assertEquals(TextLineIndex.MAX_LINE_BYTES + 2, index.line(1).length)
            assertEquals("end", index.line(2))
            assertEquals(TextLineIndex.MAX_LINE_BYTES + 500 + 1, index.maxLineBytes)
        }
    }

    @Test
    fun consecutiveLinesShareBlockReads() = runBlocking<Unit> {
        val f = dir.resolve("blocks.txt")
        f.bufferedWriter().use { w -> repeat(5_000) { w.write("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line $it\n") } }
        TextLineIndex.build(f).use { index ->
            repeat(1_000) { assertEquals("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line $it", index.line(it)) }
            assertTrue(index.diskReads < 10, "1,000 lines in ${index.diskReads} reads")
            // Read again: from the cache.
            val before = index.diskReads
            repeat(1_000) { index.line(it) }
            assertEquals(before, index.diskReads)
            // A line across a block boundary reads whole.
            val across = (0 until index.lineCount).first { index.offsetOf(it) / TextLineIndex.BLOCK_BYTES != (index.offsetOf(it) + 60) / TextLineIndex.BLOCK_BYTES }
            assertEquals("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line $across", index.line(across))
        }
    }

    @Test
    fun aCutLineEndsOnACharacterBoundary() = runBlocking<Unit> {
        // One ASCII byte, then two-byte characters: the cut at MAX_LINE_BYTES falls inside one.
        val long = "a" + "é".repeat(TextLineIndex.MAX_LINE_BYTES)
        TextLineIndex.build(file("$long\n")).use { index ->
            val shown = index.line(0)
            assertTrue(shown.endsWith(" …"))
            assertTrue('\uFFFD' !in shown, "no broken character")
            assertEquals("a" + "é".repeat((TextLineIndex.MAX_LINE_BYTES - 1) / 2) + " …", shown)
        }
    }

    @Test
    fun readingAfterCloseFails() = runBlocking<Unit> {
        val index = TextLineIndex.build(file(fixture))
        assertEquals("== dumpstate: 2026-11-30 11:42:07", index.line(0))
        index.close()
        assertFailsWith<IllegalStateException> { index.line(1) }
    }

    @Test
    fun buildingStopsWhenCancelled() = runBlocking<Unit> {
        val big = dir.resolve("big.txt")
        big.bufferedWriter().use { w -> repeat(400_000) { w.write("line $it of a file being indexed\n") } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var built: TextLineIndex? = null
        val job = scope.launch { built = TextLineIndex.build(big) { } }
        job.cancelAndJoin()
        scope.cancel()
        assertEquals(null, built)
    }

    /** The 184 MB reports in the wild hold millions of lines: the index keeps one offset per line and nothing else. */
    @Test
    fun aMillionLinesKeepOnlyTheOffsetArray() = runBlocking<Unit> {
        val big = dir.resolve("million.txt")
        big.bufferedWriter().use { w ->
            repeat(1_000_000) { w.write("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line number $it\n") }
        }
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val started = System.nanoTime()
        val progress = mutableListOf<Float>()
        val index = TextLineIndex.build(big) { progress += it }
        val millis = (System.nanoTime() - started) / 1_000_000
        System.gc()
        val after = rt.totalMemory() - rt.freeMemory()
        index.use {
            println("TextLineIndex: 1,000,000 lines (${big.fileSize() / 1_000_000} MB) in $millis ms, retained ≈ ${(after - before) / 1_000_000} MB")
            assertEquals(1_000_000, index.lineCount)
            assertEquals("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line number 999999", index.line(999_999))
            assertEquals(500_000, index.lineAt(index.offsetOf(500_000) + 3))
            assertTrue(progress.isNotEmpty() && progress.zipWithNext().all { (a, b) -> b >= a } && progress.last() == 1f, "progress climbs to 1")
            // Fields: the only array is the trimmed offset array, one Long per line; no collections or strings.
            val fields = generateSequence<Class<*>>(TextLineIndex::class.java) { it.superclass }
                .flatMap { it.declaredFields.asSequence() }.filterNot { Modifier.isStatic(it.modifiers) }.toList()
            for (f in fields) {
                f.isAccessible = true
                // The read cache is bounded (a few 64 KB blocks), whatever the file's size.
                if (f.name == "blocks") {
                    assertTrue(index.cachedBytes() <= TextLineIndex.CACHE_BLOCKS * TextLineIndex.BLOCK_BYTES, "cache bounded")
                    continue
                }
                val value = f.get(index)
                assertTrue(value !is Collection<*> && value !is Map<*, *> && value !is String && value !is Array<*>, "field ${f.name} holds ${value?.javaClass}")
                if (value != null && value.javaClass.isArray) {
                    assertTrue(value is LongArray && value.size == 1_000_000, "field ${f.name}: ${value.javaClass} of ${java.lang.reflect.Array.getLength(value)}")
                }
            }
            assertTrue(fields.count { it.type == LongArray::class.java } == 1, "one offset array")
        }
    }

    @Test
    fun invalidUtf8StillReads() = runBlocking<Unit> {
        val f = dir.resolve("bad.txt")
        f.writeBytes(byteArrayOf('a'.code.toByte(), 0xC3.toByte(), '\n'.code.toByte(), 'b'.code.toByte()))
        TextLineIndex.build(f).use { index ->
            assertEquals(2, index.lineCount)
            assertEquals("b", index.line(1))
        }
    }
}
