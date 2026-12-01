package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TimelineTest {
    private val dir: Path = createTempDirectory("timeline-test")
    private val cache: Path = dir.resolve("cache")
    private val zone = reportZone()

    private val eventLog = """
        11-30 18:47:55.772  1000  1202 10623 I am_kill : [0,448,com.life360.android.safetymapd:service,985,empty for 4402s]
        11-30 18:47:55.900  1000  1202 10624 I am_proc_died: [0,448,com.life360.android.safetymapd:service,985,19]
        12-01 03:53:45.546  1000  1202  4154 I am_proc_died: [0,3099,com.gabb.services,250,8]
        12-01 03:42:01.000  1000  1202  4154 I screen_toggled: 1
        12-01 03:49:47.000  1000  1202  4154 I screen_toggled: 0
        12-01 03:10:01.000  1000  1202  4154 I am_crash: [0,3200,com.example.shop,952745540,java.lang.IllegalStateException,boom,A.kt,1,0]
        12-01 03:20:00.000  1000  1202  4154 I am_kill : [0,11728,com.example,975,empty #17,60152]
        12-01 03:21:00.000  1000  1202  4154 I am_anr  : [0,4000,com.example.slow,952745540,Input dispatching timed out]
        12-01 03:22:00.000  1000  1202  4154 I am_low_memory: 12
        12-01 03:00:00.000  1000  1202  4154 I boot_progress_start: 12345
    """.trimIndent()

    private val dropbox = """
        Drop box contents: 3 entries
        Max entries: 1000

        Searching for:
        2026-11-30 06:46:35 SYSTEM_TOMBSTONE_PROTO (compressed data, 96554 bytes)
            /data/system/dropbox/SYSTEM_TOMBSTONE_PROTO@1764503195000.dat.gz
        2026-12-01 03:06:33 system_server_wtf (text, 945 bytes)
            Process: system_server
        2026-12-01 03:33:18 system_app_strictmode (text, 120 bytes)
        2026-12-01 03:40:00 watchdog (text, 10 bytes)
        2026-12-01 03:41:00 SYSTEM_BOOT (text, 50 bytes)
        2026-12-01 03:43:00 SYSTEM_TOMBSTONE (text, 70 bytes)
    """.trimIndent()

    private val report = "== dumpstate: 2026-12-01 04:06:31\n\n" +
        "------ EVENT LOG (logcat -b events -v threadtime -v printable -v uid -d *:v) ------\n" +
        "--------- beginning of events\n" + eventLog + "\n" +
        "------ 0.010s was the duration of 'EVENT LOG' ------\n" +
        "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
        "DUMP OF SERVICE dropbox:\n" + dropbox + "\n" +
        "------ 0.5s was the duration of 'DUMPSYS' ------\n"

    private fun zip(): Path = writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to report)

    private fun at(month: Int, day: Int, h: Int, m: Int, s: Int, ms: Int = 0): LocalDateTime =
        LocalDateTime.of(2026, month, day, h, m, s, ms * 1_000_000)

    private fun millis(month: Int, day: Int, h: Int, m: Int, s: Int, ms: Int = 0): Long =
        at(month, day, h, m, s, ms).atZone(zone).toInstant().toEpochMilli()

    private val taken = millis(12, 1, 4, 6, 31)

    private fun crash(pkg: String, at: LocalDateTime) =
        CrashEvent(CrashType.Crash, at, pkg, "IllegalStateException: boom", emptyList(), CrashSource.MainText(0))

    private fun timeline(
        crashes: List<CrashEvent> = emptyList(),
        kills: List<MemoryKill> = emptyList(),
        battery: List<BatteryLevelPoint> = emptyList(),
        withLog: Boolean = true,
    ): TimelineData = runBlocking {
        BugReportFile.open(zip(), cache).use { f ->
            val drop = readDropbox(f, zone)
            if (withLog) {
                ReportLog.build(f).use { log -> buildTimeline(log, crashes, kills, battery, drop, taken, zone) }
            } else {
                buildTimeline(null, crashes, kills, battery, drop, taken, zone)
            }
        }
    }

    private fun TimelineData.lane(lane: TimelineLane) = events.filter { it.lane == lane }

    @Test
    fun killAndDeathMergeIntoOneEvent() {
        val ended = timeline().lane(TimelineLane.AppsEnded).filter { it.title == "com.life360.android.safetymapd:service" }
        assertEquals(1, ended.size)
        assertEquals(millis(11, 30, 18, 47, 55, 772), ended.single().atMillis)
        assertEquals("Cached app trimmed (empty for 4402s)", ended.single().detail)
    }

    @Test
    fun deathWithoutKillKeepsItsReason() {
        val e = timeline().lane(TimelineLane.AppsEnded).single { it.title == "com.gabb.services" }
        assertEquals(millis(12, 1, 3, 53, 45, 546), e.atMillis)
        assertEquals("Process ended", e.detail)
    }

    @Test
    fun screenToggles() {
        val screen = timeline().lane(TimelineLane.Screen)
        assertEquals(
            listOf("Screen on" to millis(12, 1, 3, 42, 1), "Screen off" to millis(12, 1, 3, 49, 47)),
            screen.map { it.title to it.atMillis },
        )
    }

    @Test
    fun warningsSkipStrictMode() {
        val t = timeline()
        val warnings = t.lane(TimelineLane.Warnings)
        val wtf = warnings.single { it.title == "system_server_wtf" }
        assertEquals(millis(12, 1, 3, 6, 33), wtf.atMillis)
        assertEquals("text, 945 bytes", wtf.detail)
        assertTrue((t.events + t.before).none { "strictmode" in it.title })
    }

    @Test
    fun eventsBeforeLogStartGoToBefore() {
        val t = timeline()
        val tomb = t.before.single { it.title == "SYSTEM_TOMBSTONE_PROTO" }
        assertEquals(TimelineLane.Warnings, tomb.lane)
        assertEquals(false, tomb.hot)
        assertTrue(t.events.none { it.title == "SYSTEM_TOMBSTONE_PROTO" })
        assertEquals(millis(11, 30, 18, 47, 55, 772), t.startMillis)
        assertTrue(t.events.all { it.atMillis >= t.startMillis })
        assertEquals(t.events.sortedBy { it.atMillis }, t.events)
    }

    @Test
    fun reportTimeIsLastEvent() {
        val t = timeline()
        val last = t.events.last()
        assertEquals(TimelineLane.Report, last.lane)
        assertEquals("Report taken", last.title)
        assertEquals(taken, last.atMillis)
        assertEquals(taken, t.endMillis)
    }

    @Test
    fun crashesAreHotAndCarryTheirEvent() {
        val c = crash("com.example.other", at(12, 1, 3, 10, 0))
        val e = timeline(crashes = listOf(c)).lane(TimelineLane.Crashes).single { it.crash != null }
        assertEquals(millis(12, 1, 3, 10, 0), e.atMillis)
        assertTrue(e.hot)
        assertEquals(c, e.crash)
        assertEquals("com.example.other", e.title)
    }

    @Test
    fun amCrashIsSkippedWhenACrashCoversIt() {
        val alone = timeline().lane(TimelineLane.Crashes).filter { it.title != "com.example.slow" }
        assertEquals(listOf("com.example.shop"), alone.map { it.title })
        assertTrue(alone.single().hot)

        val c = crash("com.example.shop", at(12, 1, 3, 10, 0))
        val covered = timeline(crashes = listOf(c)).lane(TimelineLane.Crashes).filter { it.title != "com.example.slow" }
        assertEquals(listOf(c), covered.map { it.crash })
    }

    @Test
    fun noLogStillHasCrashesAndReport() {
        val c = crash("com.example.other", at(12, 1, 3, 10, 0))
        val kill = MemoryKill(millis(12, 1, 2, 0, 0), "com.example.big", 204_800)
        val level = BatteryLevelPoint(millis(12, 1, 1, 0, 0), 80, false)
        val t = timeline(crashes = listOf(c), kills = listOf(kill), battery = listOf(level), withLog = false)
        assertTrue(t.lane(TimelineLane.Screen).isEmpty())
        assertEquals(c, t.lane(TimelineLane.Crashes).single().crash)
        val ended = t.lane(TimelineLane.AppsEnded).single()
        assertEquals("com.example.big", ended.title)
        assertEquals("Low memory kill · freed 200 MB", ended.detail)
        assertEquals("Report taken", t.lane(TimelineLane.Report).single().title)
        // Earliest of crashes, kills and report: the kill. The older tombstone goes to before; the older battery
        // point becomes the starting level.
        assertEquals(millis(12, 1, 2, 0, 0), t.startMillis)
        assertEquals(listOf("SYSTEM_TOMBSTONE_PROTO"), t.before.map { it.title })
        val battery = assertNotNull(t.lane(TimelineLane.Battery).singleOrNull())
        assertEquals(t.startMillis, battery.atMillis)
        assertEquals("Battery 80%", battery.title)
    }

    @Test
    fun noLogNoCrashesStartsAtReportTime() {
        val t = timeline(withLog = false)
        assertEquals(taken, t.startMillis)
        assertEquals(
            setOf("SYSTEM_TOMBSTONE_PROTO", "system_server_wtf", "watchdog", "SYSTEM_BOOT", "SYSTEM_TOMBSTONE"),
            t.before.map { it.title }.toSet(),
        )
        assertEquals(listOf("Report taken"), t.events.map { it.title })
    }

    @Test
    fun batteryBeforeTheLogStartsBecomesTheStartingLevel() {
        val logStart = millis(11, 30, 18, 47, 55, 772)
        val day = 86_400_000L
        // Twelve days of history before the log, then one change inside it.
        val history = (12 downTo 1).map { BatteryLevelPoint(logStart - it * day, 100 - it, it % 2 == 0) } +
            BatteryLevelPoint(logStart + 60_000L, 50, false)
        val t = timeline(battery = history)
        assertTrue(t.before.none { it.lane == TimelineLane.Battery }, "no battery in before (${t.before})")
        val battery = t.lane(TimelineLane.Battery)
        assertEquals(
            listOf(logStart to "Battery 99%", logStart + 60_000L to "Battery 50%"),
            battery.map { it.atMillis to it.title },
        )
        assertEquals(t.startMillis, battery.first().atMillis)
        assertEquals("On battery", battery.first().detail)
    }

    @Test
    fun memoryKillWithAnAmKillIsOneEvent() {
        // ActivityManager's "Killing" line has no freed size and the same time as the am_kill.
        val kill = MemoryKill(millis(11, 30, 18, 47, 55, 772), "com.life360.android.safetymapd:service", null)
        val ended = timeline(kills = listOf(kill)).lane(TimelineLane.AppsEnded)
            .filter { it.title == "com.life360.android.safetymapd:service" }
        assertEquals(listOf("Cached app trimmed (empty for 4402s)"), ended.map { it.detail })
    }

    @Test
    fun lmkdKillAddsFreedToTheLaterDeath() {
        val kill = MemoryKill(millis(12, 1, 3, 53, 44, 900), "com.gabb.services", 51_200)
        val ended = timeline(kills = listOf(kill)).lane(TimelineLane.AppsEnded).filter { it.title == "com.gabb.services" }
        assertEquals(listOf("Process ended · freed 50 MB"), ended.map { it.detail })
        assertEquals(millis(12, 1, 3, 53, 45, 546), ended.single().atMillis)
    }

    @Test
    fun memoryKillFarFromADeathStays() {
        val kill = MemoryKill(millis(12, 1, 3, 50, 0), "com.gabb.services", null)
        val ended = timeline(kills = listOf(kill)).lane(TimelineLane.AppsEnded).filter { it.title == "com.gabb.services" }
        assertEquals(listOf("Low memory kill", "Process ended"), ended.map { it.detail })
    }

    @Test
    fun androidTwelveAmKillDropsTheRss() {
        val e = timeline().lane(TimelineLane.AppsEnded).single { it.title == "com.example" }
        assertEquals(millis(12, 1, 3, 20, 0), e.atMillis)
        assertEquals("Cached app trimmed (empty #17)", e.detail)
    }

    @Test
    fun anrLowMemoryAndBootEvents() {
        val t = timeline()
        val anr = t.lane(TimelineLane.Crashes).single { it.title == "com.example.slow" }
        assertEquals("App not responding (Input dispatching timed out)", anr.detail)
        assertTrue(anr.hot)
        val low = t.lane(TimelineLane.Warnings).single { it.title == "Low memory" }
        assertEquals("12 processes running", low.detail)
        assertTrue(low.hot)
        val boot = t.lane(TimelineLane.Report).single { it.title == "Phone started" }
        assertEquals(millis(12, 1, 3, 0, 0), boot.atMillis)
        assertEquals(false, boot.hot)
    }

    @Test
    fun warningHotFlags() {
        val w = timeline().let { it.events + it.before }.filter { it.lane == TimelineLane.Warnings }.associateBy { it.title }
        assertEquals(true, w.getValue("system_server_wtf").hot)
        assertEquals(true, w.getValue("watchdog").hot)
        assertEquals(false, w.getValue("SYSTEM_BOOT").hot)
        assertEquals(false, w.getValue("SYSTEM_TOMBSTONE").hot)
        assertEquals(false, w.getValue("SYSTEM_TOMBSTONE_PROTO").hot)
    }

    @Test
    fun batteryKeepsOnlyLevelChanges() {
        val base = millis(12, 1, 0, 0, 0)
        val history = listOf(74, 74, 73, 73, 72).mapIndexed { i, l -> BatteryLevelPoint(base + i * 60_000L, l, false) }
        val battery = timeline(battery = history).let { it.before + it.events }.filter { it.lane == TimelineLane.Battery }
        assertEquals(listOf(base, base + 120_000L, base + 240_000L), battery.map { it.atMillis })
    }

    @Test
    fun dropboxParsesTimesAndTags() = runTest {
        BugReportFile.open(zip(), cache).use { f ->
            assertEquals(
                listOf(
                    DropboxEntry(millis(11, 30, 6, 46, 35), "SYSTEM_TOMBSTONE_PROTO", "compressed data, 96554 bytes"),
                    DropboxEntry(millis(12, 1, 3, 6, 33), "system_server_wtf", "text, 945 bytes"),
                    DropboxEntry(millis(12, 1, 3, 33, 18), "system_app_strictmode", "text, 120 bytes"),
                    DropboxEntry(millis(12, 1, 3, 40, 0), "watchdog", "text, 10 bytes"),
                    DropboxEntry(millis(12, 1, 3, 41, 0), "SYSTEM_BOOT", "text, 50 bytes"),
                    DropboxEntry(millis(12, 1, 3, 43, 0), "SYSTEM_TOMBSTONE", "text, 70 bytes"),
                ),
                readDropbox(f, zone),
            )
        }
    }
}
