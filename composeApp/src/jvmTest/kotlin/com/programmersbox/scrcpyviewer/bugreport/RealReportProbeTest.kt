package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.readApps
import com.programmersbox.scrcpyviewer.bugreport.sections.readBattery
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readHeat
import com.programmersbox.scrcpyviewer.bugreport.sections.readKeptAwake
import com.programmersbox.scrcpyviewer.bugreport.sections.readKernelLog
import com.programmersbox.scrcpyviewer.bugreport.sections.readMemory
import com.programmersbox.scrcpyviewer.bugreport.sections.readNetwork
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import com.programmersbox.scrcpyviewer.bugreport.sections.readStorage
import com.programmersbox.scrcpyviewer.bugreport.sections.readUidNames
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.Test

/**
 * Runs every section reader over a real bug report and prints a summary with timings. Local only: skipped unless
 * `-PrealReport=PATH` (system property `scrcpyviewer.realReport`) names a report zip. A real report is personal data,
 * so the summary prints counts and shapes, never names, addresses or ids. The extracted main text stays in
 * `java.io.tmpdir/scrcpyvwr-real-report-probe` for format checks; delete it when done.
 */
class RealReportProbeTest {
    private val zip: Path? = System.getProperty("scrcpyviewer.realReport")?.let(Path::of)?.takeIf(Files::exists)

    private inline fun <T> timed(label: String, block: () -> T): T {
        val start = System.nanoTime()
        val value = block()
        println("[probe] %-14s %6d ms".format(label, (System.nanoTime() - start) / 1_000_000))
        return value
    }

    private fun say(text: String) = println("[probe]   $text")

    private val rawUid = Regex("^(u\\d+[a-z]?\\d*|uid \\d+|\\d+)$")

    @Test
    fun `every reader runs over the real report`() = runBlocking<Unit> {
        val zip = zip ?: return@runBlocking println("[probe] skipped: no -PrealReport")
        val cache = Path.of(System.getProperty("java.io.tmpdir"), "scrcpyvwr-real-report-probe")
        say("cache $cache")
        val first = timed("open (extract)") { BugReportFile.open(zip, cache) }
        first.close()
        val file = timed("open (index)") { BugReportFile.open(zip, cache) }
        file.use { f ->
            say("${f.sections.size} sections, ${f.items.size} zip entries, main ${Files.size(f.mainPath) / 1_048_576} MB")
            val year = f.header.takenAt?.year ?: LocalDate.now().year
            val props = timed("properties") { readProperties(f) }
            say("${props.size} properties")
            val overview = timed("overview") { readOverview(f, props) }
            say(
                "name set=${overview.deviceName != "Android device"} software=${overview.software} sdk=${overview.sdk} " +
                    "patch=${overview.securityPatch != null} uptime=${overview.uptime != null} " +
                    "battery=${overview.batteryLevel != null}/${overview.batteryTempC != null}",
            )
            val crashes = timed("crashes") { readCrashes(f, year) }
            say("${crashes.size} crashes: ${crashes.groupingBy { it.type }.eachCount()}")
            val log = timed("log build") { ReportLog.build(f) }
            log.use { l ->
                say("${l.size} log entries")
                val names = timed("uid names") { readUidNames(f) }
                val battery = timed("battery") { readBattery(f, names) }
                say(
                    battery?.let { b ->
                        "history ${b.history.size} pts, unplugged=${b.unpluggedAtMillis != null}, use ${b.use.size} " +
                            "(raw ids ${b.use.count { rawUid.matches(it.name) }}, top % ${b.use.take(3).map { "%.1f".format(it.percent) }})"
                    } ?: "null",
                )
                val memory = timed("memory") { readMemory(f, l) }
                say(
                    memory?.let { m ->
                        "total=${m.totalKb} free=${m.freeKb} top ${m.top.size}, kills ${m.kills.size} " +
                            "(freed known ${m.kills.count { it.freedKb != null }})"
                    } ?: "null",
                )
                val awake = timed("kept awake") { readKeptAwake(f, names) }
                say(awake?.let { a -> "since=${a.sinceUnplugMillis} locks ${a.wakeLocks.size} (raw ids ${a.wakeLocks.count { rawUid.matches(it.app) }}) alarms ${a.alarms.size}" } ?: "null")
                val apps = timed("apps") { readApps(f) }
                say(
                    apps?.let { a ->
                        "${a.size} apps: system ${a.count { it.system }}, debuggable ${a.count { it.debuggable }}, " +
                            "with version ${a.count { it.versionName != null }}, target ${a.count { it.targetSdk != null }}, " +
                            "updated ${a.count { it.lastUpdate != null }}"
                    } ?: "null",
                )
                val net = timed("network") { readNetwork(f, names) }
                say(
                    net?.let { n ->
                        "current=${n.current?.substringBefore(' ')} (${n.current?.length ?: 0} chars) dns=${n.privateDns} " +
                            "events ${n.events.size} (first ${n.events.firstOrNull()?.first}, last ${n.events.lastOrNull()?.first}), " +
                            "use ${n.dataUse.size} (raw ids ${n.dataUse.count { rawUid.matches(it.first) }})"
                    } ?: "null",
                )
                val storage = timed("storage") { readStorage(f) }
                say(
                    storage?.let { s ->
                        "used=${s.usedBytes} total=${s.totalBytes} categories ${s.categories.map { it.first }} largest ${s.largestApps.size}"
                    } ?: "null",
                )
                val heat = timed("heat") { readHeat(f) }
                say(heat?.let { h -> "status=${h.status} sensors ${h.sensors.size} (with limit ${h.sensors.count { it.throttleAt != null }}) history ${h.history.size}" } ?: "null")
                val kernel = timed("kernel log") { readKernelLog(f) }
                say(kernel?.let { "${(it.end - it.start) / 1024} KB" } ?: "null")
                val counts = timed("search") { searchCounts(f, l, "wifi", crashes).toList() }
                say(counts.joinToString { "${it.first.name}=${it.second}" })
                val index = timed("text index") { TextLineIndex.build(f.mainPath) }
                index.use {
                    say("${it.lineCount} lines")
                    // Everything parsed above stays reachable, as an open report window holds it.
                    val held = listOf(props, crashes, names, battery, memory, awake, apps, net, storage, heat)
                    System.gc()
                    val rt = Runtime.getRuntime()
                    println("[probe] heap used after all: ${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} MB (max ${rt.maxMemory() / 1_048_576} MB)")
                    say("${held.count { it != null }} results held")
                }
            }
        }
    }
}
