package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class ReportLogTest {
    private val dir: Path = createTempDirectory("report-log-test")
    private val cache: Path = dir.resolve("cache")

    private val main = """
        ========================================================
        == dumpstate: 2026-11-30 11:42:07
        ========================================================

        ------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
        --------- beginning of main
        11-30 11:30:00.000  1000   100   100 I Old: old line
        11-30 11:41:01.000  1000  1500  1500 I ActivityManager: Start proc 18402:com.example.shop/u0a231 for activity {com.example.shop/.Main}
        11-30 11:41:02.000 u0_a231 18402 18402 D Shop: hello from shop
        11-30 11:41:02.500 18402 18403 I Shop: no uid column
        --------- beginning of system
        11-30 11:41:03.000 system   777   777 W Sys: from ps
        11-30 11:41:03.500  1000   999   999 W Ghost: unknown pid
        --------- beginning of crash
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: FATAL EXCEPTION: main
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: Process: com.example.shop, PID: 18402
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: java.lang.IllegalStateException: boom
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: ${'\t'}at com.example.shop.A.b(A.kt:1)
        ------ 0.050s was the duration of 'SYSTEM LOG' ------

        ------ EVENT LOG (logcat -b events -v threadtime -v printable -v uid -d *:v) ------
        11-30 11:41:04.000  1000  1500  1500 I am_wtf: [0,1,2]
        ------ 0.010s was the duration of 'EVENT LOG' ------

        ------ PROCESSES AND THREADS (ps -A -T -Z -O pri,nice,rtprio,sched,pcy,time) ------
        LABEL                          USER           PID   TID  PPID     VSZ    RSS WCHAN            ADDR S PRI  NI RTPRIO SCH  PCY     TIME CMD
        u:r:platform_app:s0            u0_a50         777   777   600 100 200 0 0 S 19 0 - 0 fg 00:00:01 com.example.settings:ui
        u:r:platform_app:s0            u0_a50         777   780   600 100 200 0 0 S 19 0 - 0 fg 00:00:01 Jit thread pool
        ------ 0.100s was the duration of 'PROCESSES AND THREADS' ------
    """.trimIndent() + "\n"

    private fun zip(text: String): Path =
        writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)

    private fun ReportLog.find(message: String): Int = (0 until size).first { line(it).message == message }

    @Test
    fun indexesLinesBuffersAndPackages() = runTest {
        BugReportFile.open(zip(main), cache).use { f ->
            ReportLog.build(f).use { log ->
                assertEquals(8, log.size)

                val hello = log.find("hello from shop")
                assertEquals(18402, log.pid(hello))
                assertEquals(LogLevel.Debug, log.level(hello))
                assertEquals("Shop", log.tag(hello))
                assertEquals(LogBuffer.Main, log.buffer(hello))
                assertEquals("com.example.shop", log.pkg(hello))

                val noUid = log.find("no uid column")
                assertEquals(18402, log.pid(noUid))
                assertEquals(18403, log.tid(noUid))
                assertEquals("com.example.shop", log.pkg(noUid))

                val fromPs = log.find("from ps")
                assertEquals(LogBuffer.System, log.buffer(fromPs))
                assertEquals("com.example.settings", log.pkg(fromPs))

                assertNull(log.pkg(log.find("unknown pid")))

                val crash = log.find("FATAL EXCEPTION: main")
                assertEquals(LogBuffer.Crash, log.buffer(crash))
                val entry = log.entry(crash)
                assertTrue(entry.isCrash)
                assertEquals(3, entry.trace.size)
                assertEquals(log.timeMillis(crash), entry.receivedAtMillis)

                assertEquals(LogBuffer.Events, log.buffer(log.find("[0,1,2]")))

                val zone = ZoneId.systemDefault()
                assertEquals(LocalDateTime.of(2026, 11, 30, 11, 42, 7).atZone(zone).toInstant().toEpochMilli(), log.takenAtMillis)
                assertEquals(
                    LocalDateTime.of(2026, 11, 30, 11, 41, 2).atZone(zone).toInstant().toEpochMilli(),
                    log.timeMillis(hello),
                )
                assertEquals(2, log.tags["Shop"])
                assertTrue(log.packages.containsAll(setOf("com.example.shop", "com.example.settings")))
            }
        }
    }

    @Test
    fun filterUsesReportTimeMineBufferAndSearch() = runTest {
        BugReportFile.open(zip(main), cache).use { f ->
            ReportLog.build(f).use { log ->
                suspend fun msgs(q: String, mine: String? = null, search: String = "") =
                    log.filter(LogcatQuery.parse(q, reportKeys = true), mine, search).map { log.line(it).message }

                assertEquals(8, msgs("").size)
                val recent = msgs("age:2m")
                assertEquals(7, recent.size)
                assertTrue("old line" !in recent)
                assertEquals(
                    listOf("hello from shop", "no uid column", "FATAL EXCEPTION: main"),
                    msgs("package:mine", mine = "com.example.shop"),
                )
                assertEquals(emptyList(), msgs("package:mine", mine = null))
                assertEquals(listOf("FATAL EXCEPTION: main"), msgs("buffer:crash"))
                assertEquals(listOf("FATAL EXCEPTION: main"), msgs("", search = "boom"))
                assertEquals(listOf("FATAL EXCEPTION: main"), msgs("is:crash"))
                assertEquals(listOf("hello from shop"), msgs("tag:Shop", search = "HELLO"))
            }
        }
    }

    /** A report of 300,000 synthetic lines over 50 tags, one in 1,000 saying "timeout". */
    private fun bigReport(): String {
        val sb = StringBuilder("== dumpstate: 2026-11-30 11:42:07\n\n")
        sb.append("------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------\n")
        sb.append("--------- beginning of main\n")
        for (i in 0 until 300_000) {
            val s = (i / 1000) % 60
            sb.append("11-30 11:").append("%02d:%02d".format(i / 60_000, s)).append(".000  1000 ")
                .append(1000 + i % 500).append(' ').append(1000 + i % 500).append(" I Tag").append(i % 50)
                .append(": synthetic message number ").append(i).append(if (i % 1000 == 7) " timeout" else "").append('\n')
        }
        sb.append("------ 0.050s was the duration of 'SYSTEM LOG' ------\n")
        return sb.toString()
    }

    @Test
    fun compactIndex() = runTest {
        BugReportFile.open(zip(bigReport()), cache).use { f ->
            val (log, took) = measureTimedValue { ReportLog.build(f) }
            log.use {
                println("compactIndex: built 300000 lines in $took, indexBytes=${it.indexBytes}")
                assertEquals(300_000, it.size)
                assertTrue(it.indexBytes < 16L * 1024 * 1024, "indexBytes ${it.indexBytes}")
                assertEquals("synthetic message number 299999", it.line(it.size - 1).message)
            }
        }
    }

    @Test
    fun textFilterOver300kLinesIsQuick(): Unit = runBlocking {
        BugReportFile.open(zip(bigReport()), cache).use { f ->
            ReportLog.build(f).use { log ->
                val q = LogcatQuery.parse("message:timeout", reportKeys = true)
                log.filter(q, null, "") // warm up the JIT and the page cache
                val (hits, took) = measureTimedValue { log.filter(q, null, "") }
                val (searched, searchTook) = measureTimedValue { log.filter(LogcatQuery.parse("", reportKeys = true), null, "TIMEOUT") }
                println("textFilterOver300kLinesIsQuick: message:timeout in $took, search in $searchTook")
                assertEquals(300, hits.size)
                assertEquals(hits.toList(), searched.toList())
                assertTrue(took < 3.seconds, "message:timeout took $took")
                assertTrue(searchTook < 3.seconds, "search took $searchTook")
            }
        }
    }

    @Test
    fun filterOnAClosedLogIsCancelledNotAnIoError(): Unit = runBlocking {
        BugReportFile.open(zip(bigReport()), cache).use { f ->
            val log = ReportLog.build(f)
            val q = LogcatQuery.parse("message:timeout", reportKeys = true)
            // Closed mid-filter: the filter stops as cancelled.
            val running = async(Dispatchers.Default) { log.filter(q, null, "") }
            delay(20)
            log.close()
            val e = runCatching { running.await() }.exceptionOrNull()
            assertTrue(e is CancellationException, "mid-filter close: $e")
            // Already closed: the same.
            assertFailsWith<CancellationException> { log.filter(q, null, "") }
        }
    }
}
