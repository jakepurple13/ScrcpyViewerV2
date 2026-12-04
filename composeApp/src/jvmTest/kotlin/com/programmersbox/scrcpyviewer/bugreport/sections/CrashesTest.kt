package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CrashesTest {
    private val dir: Path = createTempDirectory("crashes-test")
    private val cache: Path = dir.resolve("cache")

    private val main = """
        ========================================================
        == dumpstate: 2026-11-30 11:50:00
        ========================================================

        ------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
        --------- beginning of main
        11-30 11:00:00.000 10231 100 100 I Foo: not a crash
        --------- beginning of crash
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: FATAL EXCEPTION: main
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: Process: com.example.shop, PID: 18244
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: java.lang.IllegalStateException: Fragment CartFragment not attached to a context.
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: 	at com.example.shop.CartFragment.onResume(CartFragment.kt:141)
        11-30 11:38:02.114 10231 18244 18244 E AndroidRuntime: 	at android.app.Activity.performResume(Activity.java:1)
        ------ 0.050s was the duration of 'SYSTEM LOG' ------
    """.trimIndent() + "\n"

    private val anr = """
        ----- pid 18244 at 2026-11-30 11:40:15.412 -----
        Cmd line: com.example.shop
        Subject: Input dispatching timed out (Waiting because no window has focus)

        "main" prio=5 tid=1 Blocked
          at com.example.shop.Db.query(Db.kt:9)

        "other" prio=5 tid=2 Native
    """.trimIndent()

    private val tomb = """
        *** *** ***
        Timestamp: 2026-11-30 11:41:02.123456789+0000
        pid: 777, tid: 777, name: shop  >>> com.example.shop <<<
        signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0
        backtrace:
            #00 pc 000000000001 /lib/libfoo.so (crash+4)
    """.trimIndent()

    private fun zip(mainText: String, vararg extra: Pair<String, String>): Path = writeFixtureZip(
        dir.resolve("r.zip"),
        "main_entry.txt" to "m.txt",
        "m.txt" to mainText,
        *extra,
    )

    private fun offsetOf(text: String, needle: String): Long =
        text.substring(0, text.indexOf(needle)).toByteArray().size.toLong()

    @Test
    fun readsCrashFromCrashBuffer() = runTest {
        BugReportFile.open(zip(main), cache).use { f ->
            val list = readCrashes(f, 2026)
            assertEquals(1, list.size)
            val c = list.single()
            assertEquals(CrashType.Crash, c.type)
            assertEquals("com.example.shop", c.pkg)
            assertEquals("IllegalStateException: Fragment CartFragment not attached to a context.", c.message)
            assertTrue(c.trace.any { it.contains("CartFragment.kt:141") })
            assertEquals(LocalDateTime.of(2026, 11, 30, 11, 38, 2, 114_000_000), c.at)
            assertEquals(CrashSource.MainText(offsetOf(main, "11-30 11:38:02.114")), c.source)
        }
    }

    @Test
    fun offsetCountsBytesNotChars() = runTest {
        val text = main.replace("not a crash", "café ☃ not a crash")
        BugReportFile.open(zip(text), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(offsetOf(text, "11-30 11:38:02.114"), assertIs<CrashSource.MainText>(c.source).byteOffset)
        }
    }

    @Test
    fun crlfOffsetsAreExact() = runTest {
        val text = main.replace("\n", "\r\n")
        BugReportFile.open(zip(text), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(offsetOf(text, "11-30 11:38:02.114"), assertIs<CrashSource.MainText>(c.source).byteOffset)
            assertEquals("com.example.shop", c.pkg)
        }
    }

    @Test
    fun namedUidAndMissingProcessLine() = runTest {
        val text = main.replace("10231 18244", "system 18244").lines()
            .filterNot { "Process:" in it }.joinToString("\n")
        BugReportFile.open(zip(text), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals("com.example.shop", c.pkg)
            assertEquals(offsetOf(text, "11-30 11:38:02.114"), assertIs<CrashSource.MainText>(c.source).byteOffset)
        }
    }

    @Test
    fun aDecemberCrashInAJanuaryReportIsFromTheYearBefore() = runTest {
        val text = main.replace("2026-11-30 11:50:00", "2027-01-02 09:00:00").replace("11-30 11:38:02.114", "12-31 23:58:02.114")
        BugReportFile.open(zip(text), cache).use { f ->
            val c = readCrashes(f, 2027).single()
            assertEquals(LocalDateTime.of(2026, 12, 31, 23, 58, 2, 114_000_000), c.at)
        }
    }

    @Test
    fun readsAnrAndTombstonesNewestFirst() = runTest {
        val entries = arrayOf(
            "FS/data/anr/anr_2026-11-30-11-40-15-412" to anr,
            "FS/data/tombstones/tombstone_03" to tomb,
            "FS/data/tombstones/tombstone_03.pb" to "binary",
        )
        BugReportFile.open(zip(main, *entries), cache).use { f ->
            val list = readCrashes(f, 2026)
            assertEquals(listOf(CrashType.Native, CrashType.Anr, CrashType.Crash), list.map { it.type })
            val a = list[1]
            assertEquals("com.example.shop", a.pkg)
            assertTrue(a.message.startsWith("Input dispatching timed out"))
            assertEquals(CrashSource.ZipEntry("FS/data/anr/anr_2026-11-30-11-40-15-412"), a.source)
            assertEquals(2, a.trace.size)
            val n = list[0]
            assertEquals("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0", n.message)
            assertEquals("com.example.shop", n.pkg)
            assertEquals(1, n.trace.size)
        }
    }

    @Test
    fun emptyWhenNoCrashes() = runTest {
        val quiet = bugReportFixture("main-small.txt").lines().filterNot { "AndroidRuntime" in it }.joinToString("\n")
        BugReportFile.open(zip(quiet), cache).use { f ->
            assertEquals(emptyList(), readCrashes(f, 2026))
        }
    }

    @Test
    fun ownLine() {
        assertTrue(isOwnLine("\tat com.example.shop.CartFragment.onResume(CartFragment.kt:141)", "com.example.shop"))
        assertFalse(isOwnLine("\tat com.example.shopper.X.y(X.kt:1)", "com.example.shop"))
        assertFalse(isOwnLine("\tat android.app.Activity.performResume(Activity.java:1)", "com.example.shop"))
    }

    @Test
    fun aTombstoneWithoutATimestampIsMarkedUntimed() = runTest {
        val untimed = tomb.lines().filterNot { it.startsWith("Timestamp:") }.joinToString("\n")
        val entries = arrayOf("FS/data/tombstones/tombstone_03" to tomb, "FS/data/tombstones/tombstone_04" to untimed)
        BugReportFile.open(zip(main, *entries), cache).use { f ->
            val natives = readCrashes(f, 2026).filter { it.type == CrashType.Native }
            assertEquals(listOf(true, false), natives.sortedBy { (it.source as CrashSource.ZipEntry).name }.map { it.timed })
        }
    }
}
