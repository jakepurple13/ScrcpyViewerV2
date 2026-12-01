package com.programmersbox.scrcpyviewer.bugreport

import kotlinx.coroutines.test.runTest
import java.io.FilterInputStream
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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
            assertEquals("[ro.product.model]: [SM-A156U1]", f.linesOf(props).first())
        }
    }

    @Test
    fun dumpsysSplitsOnDumpOfService() = runTest {
        BugReportFile.open(validZip(), cache).use { f ->
            val text = f.textOf(f.dumpsys("meminfo")!!)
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

    private fun zipOf(main: String, name: String = "odd.zip", vararg extra: Pair<String, String>): Path = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "m.txt",
        "m.txt" to main,
        *extra,
    )

    @Test
    fun parentDumpsysComesBeforeChildren() = runTest {
        BugReportFile.open(validZip(), cache).use { f ->
            assertEquals("DUMPSYS", f.section("DUMPSYS")!!.title)
            assertEquals(f.sections.sortedBy { it.start }, f.sections)
        }
    }

    // Android 11+ splits DUMPSYS by priority and names the priority in the service line (real Samsung, Android 16).
    @Test
    fun dumpsysSplitByPriority() = runTest {
        val dashes = "-".repeat(79)
        val main = "== dumpstate: 2026-11-30 14:02:49\n\n" +
            "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" +
            "$dashes\nDUMP OF SERVICE CRITICAL activity:\nshort activity\n" +
            "--------- 0.1s was the duration of dumpsys activity, ending at: 2026-11-30 14:02:50\n" +
            "------ 2.2s was the duration of 'DUMPSYS CRITICAL' ------\n" +
            "------ DUMPSYS HIGH (/system/bin/dumpsys) ------\n" +
            "$dashes\nDUMP OF SERVICE HIGH meminfo:\nTotal PSS by process:\n" +
            "------ 24.8s was the duration of 'DUMPSYS HIGH' ------\n" +
            "------ DUMPSYS NORMAL (/system/bin/dumpsys) ------\n" +
            "$dashes\nDUMP OF SERVICE activity:\nfull activity\n" + "activity line\n".repeat(20) +
            "--------- 1.2s was the duration of dumpsys activity, ending at: 2026-11-30 14:03:40\n" +
            "$dashes\nDUMP OF SERVICE batterystats:\nbattery body\n" +
            "------ 100.6s was the duration of 'DUMPSYS NORMAL' ------\n"
        BugReportFile.open(zipOf(main), cache).use { f ->
            assertEquals(listOf("Total PSS by process:"), f.linesOf(f.dumpsys("meminfo")!!).toList())
            assertEquals(listOf("battery body"), f.linesOf(f.dumpsys("batterystats")!!).toList())
            // A service in two priorities: the longer (full) dump wins.
            assertEquals("full activity", f.linesOf(f.dumpsys("activity")!!).first())
            assertNotNull(f.section("DUMPSYS NORMAL"))
            // Every block, CRITICAL first.
            assertEquals(listOf("short activity", "full activity"), f.dumpsysAll("activity").map { f.linesOf(it).first() })
            assertEquals(listOf("battery body"), f.dumpsysAll("batterystats").map { f.linesOf(it).first() })
            assertEquals(emptyList(), f.dumpsysAll("wifi"))
        }
    }

    @Test
    fun multiByteCrlfAndUnclosedSection() = runTest {
        val head = "== dumpstate: 2026-11-30 11:42:07\r\nBuild: B1\r\n\r\n"
        val open = "------ FIRST (cmd) ------\r\n"
        val body = "caf\u00e9 21\u00b0C \uD83D\uDE00\r\nsecond\r\n"
        val close = "------ 0.1s was the duration of 'FIRST' ------\r\n"
        val tail = "------ LAST (x) ------\r\nlast line\r\n"
        val main = head + open + body + close + tail
        BugReportFile.open(zipOf(main), cache).use { f ->
            val first = f.section("FIRST")!!
            assertEquals((head + open).toByteArray().size.toLong(), first.start)
            assertEquals((head + open + body).toByteArray().size.toLong(), first.end)
            assertEquals(listOf("caf\u00e9 21\u00b0C \uD83D\uDE00", "second"), f.linesOf(first).toList())
            assertEquals("B1", f.header.build)
            val last = f.section("LAST")!!
            assertEquals(main.toByteArray().size.toLong(), last.end)
            assertEquals(listOf("last line"), f.linesOf(last).toList())
        }
    }

    @Test
    fun offsetLinesMatchIndexBytes() = runTest {
        val head = "== dumpstate: 2026-11-30 11:42:07\r\n"
        val open = "------ FIRST (cmd) ------\r\n"
        val l1 = "caf\u00e9 \uD83D\uDE00\r\n"
        val l2 = "second\r\n"
        val l3 = "third"
        val main = head + open + l1 + l2 + l3 + "\n" + "------ 0.1s was the duration of 'FIRST' ------\r\n"
        BugReportFile.open(zipOf(main), cache).use { f ->
            val first = f.section("FIRST")!!
            val got = f.useOffsetLines(first) { it.toList() }
            val base = (head + open).toByteArray().size.toLong()
            assertEquals(
                listOf(
                    OffsetLine(base, "caf\u00e9 \uD83D\uDE00"),
                    OffsetLine(base + l1.toByteArray().size, "second"),
                    OffsetLine(base + (l1 + l2).toByteArray().size, "third"),
                ),
                got,
            )
        }
    }

    @Test
    fun useLinesClosesStreamOnEarlyExit() = runTest {
        BugReportFile.open(validZip(), cache).use { f ->
            val props = f.section("SYSTEM PROPERTIES")!!
            assertEquals("[ro.product.model]: [SM-A156U1]", f.useLines(props) { it.first() })
            assertEquals(2, f.useLines(props) { it.take(2).toList() }.size)
            var opened = 0
            var closed = 0
            val real = f.openMain
            f.openMain = {
                opened++
                object : FilterInputStream(real()) {
                    override fun close() {
                        closed++
                        super.close()
                    }
                }
            }
            f.useLines(props) { it.first() }
            f.useLines(props) { it.take(1).toList() }
            assertEquals(2, opened)
            assertEquals(2, closed)
            assertFailsWith<IllegalStateException> { f.useLines(props) { error("boom") } }
            assertEquals(3, closed)
        }
    }

    @Test
    fun headerOnlyFileHasNoSections() = runTest {
        BugReportFile.open(zipOf("== dumpstate: 2026-11-30 11:42:07\nBuild: B1\n"), cache).use { f ->
            assertEquals(emptyList(), f.sections)
            assertEquals("B1", f.header.build)
            assertEquals(LocalDateTime.of(2026, 11, 30, 11, 42, 7), f.header.takenAt)
        }
    }

    @Test
    fun headerFieldsStopAfterFirstSection() = runTest {
        val main = "Build: A\n------ S (c) ------\nx\n------ 0s was the duration of 'S' ------\nBuild: B\n"
        BugReportFile.open(zipOf(main), cache).use { f -> assertEquals("A", f.header.build) }
    }

    @Test
    fun itemsEntryTextAndExtract() = runTest {
        val zip = zipOf("x\n", "items.zip", "anr/trace.txt" to "ANR body")
        BugReportFile.open(zip, cache).use { f ->
            assertEquals(setOf("main_entry.txt", "m.txt", "anr/trace.txt"), f.items.map { it.name }.toSet())
            assertEquals(8L, f.items.first { it.name == "anr/trace.txt" }.size)
            assertEquals("ANR body", f.entryText("anr/trace.txt"))
            assertEquals(null, f.entryText("nope.txt"))
            val out = BugReportFile.extractOnce(f.zipPath, "anr/trace.txt", dir.resolve("out"))
            assertEquals("ANR body", out.readText())
            assertEquals(dir.resolve("out").resolve("anr").resolve("trace.txt"), out)
        }
    }

    @Test
    fun entryHeadReadsAtMostMaxBytes() = runTest {
        val zip = zipOf("x\n", "head.zip", "big.txt" to "a".repeat(10_000), "small.bin" to "p\u0000b")
        BugReportFile.open(zip, cache).use { f ->
            assertEquals(8192, f.entryHead("big.txt")?.size)
            assertEquals(4, f.entryHead("big.txt", max = 4)?.size)
            assertEquals(listOf<Byte>(0x70, 0x00, 0x62), f.entryHead("small.bin")?.toList())
            assertEquals(null, f.entryHead("nope.txt"))
        }
    }

    @Test
    fun entriesWithTheSameNameExtractApart() = runTest {
        val zip = zipOf("x\n", "same.zip", "FS/a/x.txt" to "from a", "FS/b/x.txt" to "from b", "../../evil.txt" to "kept inside")
        val other = dir.resolve("extracted-once")
        val a = BugReportFile.extractOnce(zip, "FS/a/x.txt", other)
        val b = BugReportFile.extractOnce(zip, "FS/b/x.txt", other)
        assertEquals("from a", a.readText())
        assertEquals("from b", b.readText())
        assertEquals("from a", BugReportFile.extractOnce(zip, "FS/a/x.txt", other).readText(), "a second open reuses its own file")
        val evil = BugReportFile.extractOnce(zip, "../../evil.txt", other)
        assertTrue(evil.normalize().startsWith(other.toAbsolutePath().normalize()), "stays inside: $evil")
        assertEquals("kept inside", evil.readText())
    }

    @Test
    fun changedZipGetsFreshCache() = runTest {
        val zip = zipOf("------ S (c) ------\none\n", "change.zip")
        BugReportFile.open(zip, cache).use { f -> assertEquals(listOf("one"), f.linesOf(f.section("S")!!).toList()) }
        zipOf("------ S (c) ------\ntwo\n", "change.zip")
        zip.setLastModifiedTime(FileTime.fromMillis(zip.getLastModifiedTime().toMillis() + 10_000))
        BugReportFile.open(zip, cache).use { f -> assertEquals(listOf("two"), f.linesOf(f.section("S")!!).toList()) }
    }

    @Test
    fun resavedZipWithTheSameModifiedTimeGetsFreshCache() = runTest {
        val zip = zipOf("------ S (c) ------\none\n", "same-time.zip")
        val time = zip.getLastModifiedTime()
        BugReportFile.open(zip, cache).use { f -> assertEquals(listOf("one"), f.linesOf(f.section("S")!!).toList()) }
        // A different report saved under the same name within one modified-time tick: only its size differs.
        zipOf("------ S (c) ------\nlonger line two\n", "same-time.zip")
        zip.setLastModifiedTime(time)
        BugReportFile.open(zip, cache).use { f ->
            assertEquals(listOf("longer line two"), f.linesOf(f.section("S")!!).toList())
        }
    }
}
