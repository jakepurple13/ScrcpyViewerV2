package com.programmersbox.scrcpyviewer.repro.library

import com.programmersbox.scrcpyviewer.repro.open.MarkKind
import com.programmersbox.scrcpyviewer.traces.TraceTrash
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReproLibraryTest {
    private val dir = Files.createTempDirectory("repros")
    private val trashed = mutableListOf<Path>()
    private val trash = object : TraceTrash {
        override fun trash(path: Path): Boolean { trashed.add(path); return path.deleteIfExists() }
    }
    private val steps = """{"macro":"","times":[1000,2000,3000],"by":["you","you","you"]}"""

    private fun TestScope.library(read: (Path) -> ReproSummary = ::readReproSummary) =
        ReproLibrary(dir, this, StandardTestDispatcher(testScheduler), trash, read)

    @Test
    fun listsNewestFirstWithSummary() = runTest {
        writeTestRepro(dir.resolve("old.vwrrepro"), 1_000_000, model = "Galaxy A15 5G", note = "older")
        writeTestRepro(
            dir.resolve("new.vwrrepro"), 2_000_000, note = "checkout broke", segments = listOf("video.mp4"),
            entries = mapOf("video.mp4" to "x", "steps.json" to steps, "logcat.txt" to "1.000 I a: b", "screenshot.png" to "p"),
        )
        dir.resolve("other.txt").writeText("not a repro")
        val lib = library(); lib.refresh(); advanceUntilIdle()
        val e = lib.entries.value
        assertEquals(listOf("new.vwrrepro", "old.vwrrepro"), e.map { it.file.fileName.toString() })
        val n = e[0]
        assertEquals("Pixel 8", n.phone)
        assertEquals("checkout broke", n.note)
        assertEquals(60_000L, n.lengthMs)
        assertEquals(listOf("Video", "Steps 3", "Logcat", "Screenshot"), n.parts)
        assertTrue(n.hasScreenshot)
        assertEquals(3, n.marks.count { it.kind == MarkKind.Step })
    }

    @Test
    fun crashFlagFromLog() = runTest {
        writeTestRepro(
            dir.resolve("c.vwrrepro"), 2_000_000,
            entries = mapOf("logcat.txt" to "1999.500  100  100 E AndroidRuntime: FATAL EXCEPTION: main"),
        )
        writeTestRepro(dir.resolve("a.vwrrepro"), 1_000_000, entries = mapOf("logcat.txt" to "999.000  1  1 E ActivityManager: ANR in com.shop"))
        writeTestRepro(dir.resolve("ok.vwrrepro"), 500_000, entries = mapOf("logcat.txt" to "499.000  1  1 I x: fine"))
        val lib = library(); lib.refresh(); advanceUntilIdle()
        assertEquals(listOf(true, true, false), lib.entries.value.map { it.crash })
        assertEquals(listOf(1_999_500L), lib.entries.value[0].marks.filter { it.kind == MarkKind.Crash }.map { it.atMs })
    }

    @Test
    fun damagedFileIsListedUnreadable() = runTest {
        dir.resolve("bad.vwrrepro").writeText("not a zip")
        writeTestRepro(dir.resolve("good.vwrrepro"), 2_000_000)
        val lib = library(); lib.refresh(); advanceUntilIdle()
        val byName = lib.entries.value.associateBy { it.file.fileName.toString() }
        assertTrue(byName.getValue("bad.vwrrepro").unreadable)
        assertTrue(!byName.getValue("good.vwrrepro").unreadable)
    }

    @Test
    fun unchangedFileIsNotReadAgain() = runTest {
        writeTestRepro(dir.resolve("a.vwrrepro"), 2_000_000)
        var reads = 0
        val lib = library { reads++; readReproSummary(it) }
        lib.refresh(); advanceUntilIdle()
        lib.refresh(); advanceUntilIdle()
        assertEquals(1, reads)
        assertEquals(1, lib.entries.value.size)
    }

    @Test
    fun deleteRemovesTheRow() = runTest {
        val f = writeTestRepro(dir.resolve("a.vwrrepro"), 2_000_000)
        val lib = library(); lib.refresh(); advanceUntilIdle()
        lib.delete(f); advanceUntilIdle()
        assertEquals(listOf(f), trashed)
        assertTrue(lib.entries.value.isEmpty())
    }
}
