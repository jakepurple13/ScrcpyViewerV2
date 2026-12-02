package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ExitInfoTest {
    private val dir: Path = createTempDirectory("exitinfo-test")
    private val zone = reportZone()
    private var reads = 0

    /** [services] in the plain DUMPSYS section; [critical], when given, in a DUMPSYS CRITICAL section after it. */
    private fun <T> read(services: String, critical: String? = null, block: (BugReportFile) -> T): T {
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n" +
            (critical?.let {
                "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + it +
                    "------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------\n"
            } ?: "")
        val zip = writeFixtureZip(dir.resolve("r${reads++}.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var out: T? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { out = block(it) } }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    /** An Android 12 record: one field per line. */
    private fun record(n: Int, time: String, pid: Int, process: String, reason: String, sub: String? = null, desc: String? = null, pss: String = "0.00") =
        "        ApplicationExitInfo #$n:\n" +
            "          timestamp=$time\n" +
            "          pid=$pid\n" +
            "          realUid=10454\n" +
            "          user=0\n" +
            "          process=$process\n" +
            "          reason=$reason\n" +
            (sub?.let { "          subreason=$it\n" } ?: "") +
            "          status=0\n" +
            "          importance=400\n" +
            "          pss=$pss\n" +
            "          rss=334MB\n" +
            "          description=${desc ?: "null"}\n" +
            "          state=empty\n" +
            "          trace=null\n"

    private fun activity(body: String, critical: Boolean = false) =
        "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE ${if (critical) "CRITICAL " else ""}activity:\n" +
            "ACTIVITY MANAGER PENDING INTENTS (dumpsys activity intents)\n  * none\n" +
            "-------------------------------------------------------------------------------\n" +
            "ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)\n" +
            "Last Timestamp of Persistence Into Persistent Storage: 2026-12-01 03:54:10.049\n" +
            body +
            "-------------------------------------------------------------------------------\n" +
            "ACTIVITY MANAGER SERVICES (dumpsys activity services)\n" +
            "        ApplicationExitInfo #0:\n          reason=6 (ANR)\n"

    private val nuuShaped = activity(
        "  package: com.programmersbox.animeworld\n" +
            "    Historical Process Exit for uid=10454\n" +
            record(0, "2026-11-30 17:22:47.580", 32319, "com.programmersbox.animeworld", "13 (OTHER KILLS BY SYSTEM)", "4 (TRIM EMPTY)", "empty for 2070s", "251MB") +
            record(1, "2026-11-30 08:48:53.733", 10992, "com.programmersbox.animeworld", "6 (ANR)") +
            record(2, "2026-11-30 08:40:00.000", 10990, "com.programmersbox.animeworld", "0 (UNKNOWN)") +
            "  package: com.android.settings\n" +
            "    Historical Process Exit for uid=1000\n" +
            record(0, "2026-11-30 09:00:00.000", 2000, "system", "4 (APP CRASH(EXCEPTION))") +
            record(1, "2026-11-30 09:10:00.000", 2001, "com.android.settings", "3 (LOW_MEMORY)") +
            "  package: android\n" +
            "    Historical Process Exit for uid=1000\n" +
            // The shared uid's exit again, listed under its other package: counts once.
            record(0, "2026-11-30 09:00:00.000", 2000, "system", "4 (APP CRASH(EXCEPTION))") +
            record(1, "2026-11-30 10:00:00.000", 2002, "com.android.phone", "9 (EXCESSIVE RESOURCE USAGE)") +
            record(2, "2026-11-30 11:00:00.000", 2003, "com.android.phone", "13 (OTHER KILLS BY SYSTEM)", "3 (TOO MANY EMPTY PROCS)") +
            "System server and oomAdj runtimes (ms) in recent battery sessions (most recent first):\n" +
            "        ApplicationExitInfo #9:\n          reason=6 (ANR)\n",
    )

    @Test
    fun countsEachReasonOnceAcrossPackages() {
        val s = assertNotNull(read(nuuShaped) { readExitInfo(it, zone) })
        assertEquals(7, s.exits.size)
        assertEquals(
            listOf(
                "Trimmed by the system" to 2, "Crashed" to 1, "Excessive resource usage" to 1, "Low memory" to 1,
                "Not responding" to 1, "Other" to 1,
            ),
            s.byReason,
        )
        assertEquals(listOf("com.programmersbox.animeworld", "com.android.settings", "android"), s.exits.map { it.pkg }.distinct())
        // The system crash listed under both packages of uid 1000 is kept under the first and names the other.
        assertEquals(listOf(listOf("android")), s.exits.filter { it.sharedWith.isNotEmpty() }.map { it.sharedWith })
        assertEquals("com.android.settings", s.exits.single { it.sharedWith.isNotEmpty() }.pkg)
    }

    @Test
    fun readsEachRecordsFields() {
        val first = read(nuuShaped) { readExitInfo(it, zone) }!!.exits.first()
        assertEquals("com.programmersbox.animeworld", first.process)
        assertEquals(LocalDateTime.of(2026, 11, 30, 17, 22, 47, 580_000_000).atZone(zone).toInstant().toEpochMilli(), first.atMillis)
        assertEquals("Trimmed by the system", first.reason)
        assertEquals("TRIM EMPTY", first.subreason)
        assertEquals("empty for 2070s", first.description)
        assertEquals(251L * 1024, first.pssKb)
        val anr = read(nuuShaped) { readExitInfo(it, zone) }!!.exits[1]
        assertNull(anr.subreason)
        assertNull(anr.description)
        assertNull(anr.pssKb)
    }

    @Test
    fun readsSeveralFieldsPerLine() {
        // Android 14+ writes a record's fields on three lines.
        val a15 = activity(
            "  package: com.google.android.apps.restore\n" +
                "    Historical Process Exit for uid=10236\n" +
                "        ApplicationExitInfo #0:\n" +
                "          timestamp=2026-11-30 07:39:02.181 pid=23356 realUid=10236 packageUid=10236 definingUid=10236 user=0\n" +
                "          process=com.google.android.apps.restore reason=13 (OTHER KILLS BY SYSTEM) subreason=3 (TOO MANY EMPTY PROCS) status=0\n" +
                "          importance=400 pss=1.5GB rss=41MB description=too many empty state=empty trace=null\n",
        )
        val e = read(a15) { readExitInfo(it, zone) }!!.exits.single()
        assertEquals("com.google.android.apps.restore", e.process)
        assertEquals("Trimmed by the system", e.reason)
        assertEquals("TOO MANY EMPTY PROCS", e.subreason)
        assertEquals("too many empty", e.description)
        assertEquals((1.5 * 1024 * 1024).toLong(), e.pssKb)
        assertEquals(LocalDateTime.of(2026, 11, 30, 7, 39, 2, 181_000_000).atZone(zone).toInstant().toEpochMilli(), e.atMillis)
    }

    @Test
    fun theLastBlockWithExitInfoWins() {
        val older = activity(
            "  package: a\n" + record(0, "2026-11-30 01:00:00.000", 1, "a", "6 (ANR)") +
                record(1, "2026-11-30 01:00:01.000", 2, "a", "6 (ANR)"),
            critical = true,
        )
        val newer = activity("  package: a\n" + record(0, "2026-11-30 02:00:00.000", 3, "a", "1 (EXIT_SELF)"))
        val s = read(newer, critical = older) { readExitInfo(it, zone) }!!
        assertEquals(listOf("Exited itself" to 1), s.byReason)
        // A later block without exit info doesn't hide an earlier one's.
        val none = "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE CRITICAL activity:\nACTIVITY MANAGER PENDING INTENTS (dumpsys activity intents)\n"
        assertEquals(listOf("Exited itself" to 1), read(newer, critical = none) { readExitInfo(it, zone) }!!.byReason)
    }

    @Test
    fun recordsWithoutPidOrTimeEachCount() {
        val bare = "        ApplicationExitInfo #0:\n          process=a\n          reason=6 (ANR)\n"
        val s = read(activity("  package: a\n" + bare + bare.replace("#0", "#1"))) { readExitInfo(it, zone) }!!
        assertEquals(listOf("Not responding" to 2), s.byReason)
    }

    @Test
    fun noExitInfoIsNull() {
        assertNull(read("DUMP OF SERVICE activity:\nACTIVITY MANAGER PENDING INTENTS\n") { readExitInfo(it, zone) })
        assertNull(read("DUMP OF SERVICE battery:\n  level: 50\n") { readExitInfo(it, zone) })
    }

    @Test
    fun reasonLabels() {
        assertEquals("Other", exitReasonLabel("0 (UNKNOWN)"))
        assertEquals("Exited itself", exitReasonLabel("1 (EXIT_SELF)"))
        assertEquals("Killed by a signal", exitReasonLabel("2 (SIGNALED)"))
        assertEquals("Low memory", exitReasonLabel("3 (LOW_MEMORY)"))
        assertEquals("Native crash", exitReasonLabel("5 (APP CRASH(NATIVE))"))
        assertEquals("Not responding", exitReasonLabel("6 (ANR)"))
        assertEquals("Stopped by the user", exitReasonLabel("10 (USER REQUESTED)"))
        assertEquals("Trimmed by the system", exitReasonLabel("13 (OTHER KILLS BY SYSTEM)"))
        assertEquals("Package updated", exitReasonLabel("16 (PACKAGE UPDATED)"))
        assertEquals("Freezer binder transaction", exitReasonLabel("20 (FREEZER BINDER TRANSACTION)"))
        assertEquals("Excessive resource usage", exitReasonLabel("9 (EXCESSIVE RESOURCE USAGE)"))
        assertEquals("Dependency died", exitReasonLabel("DEPENDENCY_DIED"))
    }

    @Test
    fun dropboxCountsByTagWithTheNewestTime() {
        val tags = dropboxTags(
            listOf(
                DropboxEntry(100, "system_server_wtf", ""),
                DropboxEntry(300, "system_server_wtf", ""),
                DropboxEntry(200, "SYSTEM_BOOT", ""),
                DropboxEntry(250, "system_server_wtf", ""),
            ),
        )
        assertEquals(listOf(DropboxTag("system_server_wtf", 3, 300), DropboxTag("SYSTEM_BOOT", 1, 200)), tags)
    }
}
