package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class BugReportFileTest {
    private val dir: Path = createTempDirectory("bugreport-test")
    private val cache: Path = dir.resolve("cache")

    private fun validZip(name: String = "report.zip"): Path = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "bugreport-x.txt",
        "version.txt" to "2.0",
        "bugreport-x.txt" to bugReportFixture("main-small.txt"),
    )

    @Test
    fun opensFixtureAndFindsSections() = runTest {
        BugReportFile.open(validZip(), cache).use { f ->
            assertEquals(LocalDateTime.of(2026, 11, 30, 11, 42, 7), f.header.takenAt)
            val props = f.section("SYSTEM PROPERTIES")!!
            assertEquals("getprop", props.command)
            assertNotNull(f.dumpsys("batterystats"))
            assertEquals("[ro.product.model]: [SM-A156U1]", f.lines(props).first())
        }
    }

    @Test
    fun dumpsysSplitsOnDumpOfService() = runTest {
        BugReportFile.open(validZip(), cache).use { f ->
            val text = f.text(f.dumpsys("meminfo")!!)
            assertContains(text, "Total PSS by process")
            assertFalse("DUMP OF SERVICE" in text)
        }
    }

    @Test
    fun rejectsZipWithoutMainEntry() = runTest {
        val zip = writeFixtureZip(dir.resolve("bad.zip"), "foo.txt" to "hi")
        assertFailsWith<NotABugReport> { BugReportFile.open(zip, cache) }
    }

    @Test
    fun rejectsTruncatedZip() = runTest {
        val cut = dir.resolve("cut.zip")
        cut.writeBytes(validZip().readBytes().copyOf(200))
        assertFailsWith<NotABugReport> { BugReportFile.open(cut, cache) }
    }

    @Test
    fun rejectsPlainTextFile() = runTest {
        val txt = dir.resolve("report.txt")
        txt.writeText("hello")
        assertFailsWith<NotABugReport> { BugReportFile.open(txt, cache) }
    }
}
