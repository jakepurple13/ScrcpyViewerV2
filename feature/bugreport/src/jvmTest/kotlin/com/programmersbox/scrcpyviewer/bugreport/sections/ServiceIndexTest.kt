package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ServiceIndexTest {
    private val main = """
        == dumpstate: 2026-01-02 03:04:05
        ------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------
        ----------------------------------------------------------------------------
        DUMP OF SERVICE CRITICAL activity:
        critical activity text
        ----------------------------------------------------------------------------
        ------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------
        ------ DUMPSYS (/system/bin/dumpsys) ------
        ----------------------------------------------------------------------------
        DUMP OF SERVICE activity:
        normal activity text
        ----------------------------------------------------------------------------
        DUMP OF SERVICE battery:
        battery text
        ----------------------------------------------------------------------------
        ------ 0.2s was the duration of 'DUMPSYS' ------
        ------ SYSTEM LOG (logcat -v threadtime -d *:v) ------
        some system log
        ------ 0.1s was the duration of 'SYSTEM LOG' ------
        ------ KERNEL LOG (dmesg) ------
        some kernel log
        ------ 0.1s was the duration of 'KERNEL LOG' ------
    """.trimIndent() + "\n"

    /** The entries of a report whose main text is [text], plus three zip files; its temp directory is deleted. */
    private fun entries(text: String = main): List<ReportEntry> {
        val dir = createTempDirectory("service-index")
        try {
            val zip = writeFixtureZip(
                dir.resolve("r.zip"),
                "main_entry.txt" to "bugreport-main.txt",
                "bugreport-main.txt" to text,
                "dumpstate_log.txt" to "log",
                "proto/activity.proto" to "pb",
                "FS/data/anr/anr_1" to "anr stack",
            )
            val file = runBlocking { BugReportFile.open(zip, dir.resolve("cache")) }
            return try {
                readReportEntries(file)
            } finally {
                file.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun highParentGivesHighServices() {
        val e = entries(
            """
            == dumpstate: 2026-01-02 03:04:05
            ------ DUMPSYS HIGH (/system/bin/dumpsys) ------
            ----------------------------------------------------------------------------
            DUMP OF SERVICE HIGH meminfo:
            meminfo text
            ----------------------------------------------------------------------------
            ------ 0.1s was the duration of 'DUMPSYS HIGH' ------
            """.trimIndent() + "\n",
        )
        assertEquals(EntryKind.High, e.single { it.name == "meminfo" }.kind)
        assertTrue(e.none { it.name.startsWith("DUMPSYS") }, "the parent itself is not listed")
    }

    @Test
    fun duplicateTopLevelTitlesBothListed() {
        val e = entries(
            """
            == dumpstate: 2026-01-02 03:04:05
            ------ SYSTEM LOG (logcat -d) ------
            first log
            ------ 0.1s was the duration of 'SYSTEM LOG' ------
            ------ SYSTEM LOG (logcat -d) ------
            second log
            ------ 0.1s was the duration of 'SYSTEM LOG' ------
            """.trimIndent() + "\n",
        )
        val logs = e.filter { it.name == "SYSTEM LOG" }
        assertEquals(2, logs.size)
        assertTrue(logs.all { it.kind == EntryKind.Section })
        assertNotEquals(logs[0].section, logs[1].section)
    }

    @Test
    fun orphanDumpsysSectionIsASection() {
        // A `DUMPSYS x` section outside any DUMPSYS parent keeps its whole title and lists as a Section.
        val e = entries(
            """
            == dumpstate: 2026-01-02 03:04:05
            ------ DUMPSYS MEMINFO (/system/bin/dumpsys meminfo) ------
            meminfo text
            ------ 0.1s was the duration of 'DUMPSYS MEMINFO' ------
            """.trimIndent() + "\n",
        )
        val orphan = e.single { it.section != null }
        assertEquals("DUMPSYS MEMINFO", orphan.name)
        assertEquals(EntryKind.Section, orphan.kind)
    }

    @Test
    fun sectionSizeCountsBytesNotChars() {
        val text = """
            == dumpstate: 2026-01-02 03:04:05
            ------ NOTES (cat notes) ------
            naïve café ✓ 日本語
            ------ 0.1s was the duration of 'NOTES' ------
        """.trimIndent() + "\n"
        val entry = entries(text).single { it.name == "NOTES" }
        val s = assertNotNull(entry.section)
        val body = text.encodeToByteArray().copyOfRange(s.start.toInt(), s.end.toInt()).decodeToString()
        assertTrue("日本語" in body, "the section holds the multibyte line ($body)")
        assertEquals(body.encodeToByteArray().size.toLong(), entry.size)
        assertTrue(entry.size > body.length, "bytes, not chars (${entry.size} vs ${body.length})")
    }

    @Test
    fun servicesKeepTheirPriority() {
        val e = entries()
        assertEquals(listOf(EntryKind.Critical, EntryKind.Service), e.filter { it.name == "activity" }.map { it.kind })
        assertNotEquals(
            e.first { it.name == "activity" && it.kind == EntryKind.Critical }.section,
            e.first { it.name == "activity" && it.kind == EntryKind.Service }.section,
        )
        assertEquals(EntryKind.Service, e.single { it.name == "battery" }.kind)
    }

    @Test
    fun topLevelSectionsListedOnce() {
        val names = entries().filter { it.kind == EntryKind.Section }.map { it.name }
        assertTrue("SYSTEM LOG" in names && "KERNEL LOG" in names)
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.none { it.startsWith("DUMPSYS") })
    }

    @Test
    fun zipFilesListedExceptMainText() {
        val files = entries().filter { it.kind == EntryKind.File }
        assertEquals(
            setOf("dumpstate_log.txt", "proto/activity.proto", "FS/data/anr/anr_1"),
            files.map { it.name }.toSet(),
        )
        assertTrue(files.all { it.zipEntry == it.name && it.section == null })
    }

    @Test
    fun orderIsKindThenName() {
        val e = entries()
        assertEquals(e.map { it.kind }.sorted(), e.map { it.kind })
        for ((_, group) in e.groupBy { it.kind }) {
            val names = group.map { it.name }
            assertEquals(names.sortedBy { it.lowercase() }, names)
        }
    }

    @Test
    fun sizesAreBytes() {
        val e = entries()
        e.filter { it.kind == EntryKind.Section }.forEach { entry ->
            val s = entry.section!!
            assertEquals(s.end - s.start, entry.size)
        }
        assertEquals("anr stack".length.toLong(), e.first { it.name == "FS/data/anr/anr_1" }.size)
    }
}
