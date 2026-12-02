package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.bugreport.sections.decodeTombstone
import com.programmersbox.scrcpyviewer.bugreport.sections.buildTimeline
import com.programmersbox.scrcpyviewer.bugreport.sections.readApps
import com.programmersbox.scrcpyviewer.bugreport.sections.readAppOps
import com.programmersbox.scrcpyviewer.bugreport.sections.readAppPermissions
import com.programmersbox.scrcpyviewer.bugreport.sections.readDropbox
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.readRunning
import com.programmersbox.scrcpyviewer.bugreport.sections.readCpu
import com.programmersbox.scrcpyviewer.bugreport.sections.readGraphics
import com.programmersbox.scrcpyviewer.bugreport.sections.readPower
import com.programmersbox.scrcpyviewer.bugreport.sections.readRadios
import com.programmersbox.scrcpyviewer.bugreport.sections.readSetup
import com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason
import com.programmersbox.scrcpyviewer.bugreport.sections.readTraces
import com.programmersbox.scrcpyviewer.bugreport.sections.readBattery
import com.programmersbox.scrcpyviewer.bugreport.sections.readCrashes
import com.programmersbox.scrcpyviewer.bugreport.sections.readHeat
import com.programmersbox.scrcpyviewer.bugreport.sections.readKeptAwake
import com.programmersbox.scrcpyviewer.bugreport.sections.readKernelLog
import com.programmersbox.scrcpyviewer.bugreport.sections.readKernelLogs
import com.programmersbox.scrcpyviewer.bugreport.sections.FileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.ProtoNode
import com.programmersbox.scrcpyviewer.bugreport.sections.isTreeEntry
import com.programmersbox.scrcpyviewer.bugreport.sections.readFileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.readMemory
import com.programmersbox.scrcpyviewer.bugreport.sections.readNetwork
import com.programmersbox.scrcpyviewer.bugreport.sections.readOverview
import com.programmersbox.scrcpyviewer.bugreport.sections.readProperties
import com.programmersbox.scrcpyviewer.bugreport.sections.readStorage
import com.programmersbox.scrcpyviewer.bugreport.sections.readUidNames
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.bluetoothFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.cellFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.dozeText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.setupFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.wifiFacts
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assume.assumeTrue
import kotlin.test.Test

// What a shown fact must never hold: a MAC, an e-mail or an IPv4 address.
private val probeMac = Regex("([0-9a-f]{2}:){5}[0-9a-f]{2}", RegexOption.IGNORE_CASE)
private val probeEmail = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
private val probeIpv4 = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")

/**
 * Runs every section reader over a real bug report and prints a summary with timings. Local only: skipped unless
 * `-PrealReport=PATH` (system property `scrcpyviewer.realReport`) names a report zip. A real report is personal data,
 * so the summary prints counts and shapes, never names, addresses or ids. The main text is extracted to
 * `java.io.tmpdir/scrcpyvwr-real-report-probe` and deleted after the run; `-PrealReportKeep` keeps it for format
 * checks (delete it yourself then).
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
    fun `every reader runs over the real report`() {
        val zip = zip
        assumeTrue("no -PrealReport", zip != null)
        val cache = Path.of(System.getProperty("java.io.tmpdir"), "scrcpyvwr-real-report-probe")
        try {
            runBlocking { probe(zip!!, cache) }
        } finally {
            // The extracted text is personal data: gone after the run unless -PrealReportKeep asks to keep it.
            if (keep) say("kept the extracted text in $cache") else cache.toFile().deleteRecursively()
        }
    }

    private val keep = System.getProperty("scrcpyviewer.realReportKeep") != null

    // Every `.pb` tombstone decodes like its text twin, and no tombstone shows twice in the crash list.
    private fun probeProtoTombstones(f: BugReportFile, crashes: List<CrashEvent>) {
        val tombs = crashes.mapNotNull { (it.source as? CrashSource.ZipEntry)?.name?.takeIf { n -> "/tombstones/" in n } }
        val duplicates = tombs.groupingBy { it.removeSuffix(".pb") }.eachCount().count { it.value > 1 }
        say("${tombs.size} tombstones listed (${tombs.count { it.endsWith(".pb") }} from .pb), $duplicates shown twice")
        val fallback = LocalDateTime.of(2000, 1, 1, 0, 0)
        val protos = f.items.map { it.name }.filter { it.startsWith("FS/data/tombstones/tombstone_") && it.endsWith(".pb") }
        val decoded = timed("decode .pb") { protos.map { it to f.entryBytes(it)?.let { b -> decodeTombstone(it, b, fallback) } } }
        val byName = crashes.associateBy { (it.source as? CrashSource.ZipEntry)?.name }
        var same = 0
        for ((name, pb) in decoded) {
            val text = byName[name.removeSuffix(".pb")] ?: continue
            if (pb != null && pb.message == text.message && pb.pkg == text.pkg && pb.at == text.at &&
                pb.trace.firstOrNull() == text.trace.firstOrNull()
            ) same++
        }
        say("${protos.size} .pb: ${decoded.count { it.second != null }} decoded, $same match their text twin")
    }

    private suspend fun probe(zip: Path, cache: Path) {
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
            say(
                "kernel=${overview.kernel} baseband=${overview.baseband} bootloader=${overview.bootloader} " +
                    "carrier=${overview.carrier} boot=${overview.verifiedBoot} reason=${overview.bootReason} " +
                    "chip=${overview.chip} display=${overview.display} fingerprint=${overview.fingerprint != null}",
            )
            val crashes = timed("crashes") { readCrashes(f, year) }
            say("${crashes.size} crashes: ${crashes.groupingBy { it.type }.eachCount()}")
            probeProtoTombstones(f, crashes)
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
                        "${a.size} apps: system ${a.count { it.system == true }} (unknown ${a.count { it.system == null }}), debuggable ${a.count { it.debuggable == true }} (unknown ${a.count { it.debuggable == null }}), " +
                            "with version ${a.count { it.versionName != null }}, target ${a.count { it.targetSdk != null }}, " +
                            "updated ${a.count { it.lastUpdate != null }}"
                    } ?: "null",
                )
                // An app page's lazy reads, for the first user app: counts only.
                apps?.firstOrNull { it.system == false }?.let { a ->
                    val perms = timed("app permissions") { readAppPermissions(f, a.pkg) }
                    val ops = timed("app ops") { readAppOps(f, a.pkg) }
                    say("first user app: ${perms.size} permissions (${perms.count { it.granted }} granted), ${ops.size} app ops ${ops.groupingBy { it.mode }.eachCount()}")
                }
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
                val windows = timed("windows") { readVisibleWindows(f) }
                fun ViewNode.count(): Int = 1 + children.sumOf { it.count() }
                fun ViewNode.depth(): Int = 1 + (children.maxOfOrNull { it.depth() } ?: 0)
                say(
                    "${windows.size} windows: decoded ${windows.count { it.root != null }}, empty ${windows.count { it.error == "Empty window dump" }}, " +
                        "views ${windows.sumOf { it.root?.count() ?: 0 }}, deepest ${windows.maxOfOrNull { it.root?.depth() ?: 0 }}",
                )
                for (w in windows) {
                    if (w.error == "Empty window dump") continue
                    val root = w.root
                    check(root != null) { "A window failed to decode: ${w.error}" }
                    check(root.className.isNotBlank()) { "A window root has no class name" }
                }
                val cpu = timed("cpu") { readCpu(f, readProperties(f)) }
                say(
                    "cpu: load=${cpu?.load} cores=${cpu?.cores} window=${cpu?.window} top=${cpu?.top?.size} " +
                        "psi=${cpu?.cpu?.avg10}/${cpu?.memory?.avg10}/${cpu?.io?.avg10}",
                )
                check(cpu?.load != null && cpu.top.isNotEmpty()) { "No CPU load or processes" }
                val gfx = timed("graphics") { readGraphics(f) }
                val worst = gfx?.apps?.filter { it.frames >= 30 }?.maxByOrNull { it.percent }
                say(
                    "graphics: apps=${gfx?.apps?.size} worst=${worst?.pkg} ${worst?.janky}/${worst?.frames} " +
                        "(${worst?.percent}%) displays=${gfx?.displays}",
                )
                check(gfx != null && gfx.apps.isNotEmpty() && gfx.displays.isNotEmpty()) { "No janky frames or displays" }
                val power = timed("power") { readPower(f) }
                say(
                    "power: charger=${power?.charger} max=${power?.maxCurrentMa}mA/${power?.maxVoltageMv}mV " +
                        "voltage=${power?.voltageMv} health=${power?.health} tech=${power?.technology} temp=${power?.tempC} " +
                        "level=${power?.level} awake=${power?.awake} doze=${power?.deepIdle}/${power?.lightIdle} " +
                        "dozeEnabled=${power?.deepEnabled}/${power?.lightEnabled} " +
                        "dozeText=${power?.let { dozeText(it.deepIdle, it.lightIdle, it.deepEnabled, it.lightEnabled) }} " +
                        "locks=${power?.wakeLocksHeld} jobs=${power?.jobs} wake=${power?.wakeSources?.take(3)}",
                )
                check(power?.charger != null && power.awake != null && power.deepIdle != null && power.jobs != null) {
                    "No charger, wakefulness, Doze state or jobs"
                }
                val radios = timed("radios") { readRadios(f, f.header) }
                // Private details (network and device names, addresses) are only said to be there, never printed.
                say(
                    "radios: wifi=${radios?.wifi?.let { "ssid=${it.ssid != null} ${it.rssi} ${it.standard} ${it.linkMbps}/${it.txMbps}/${it.rxMbps} ${it.state} " +
                        "bssid=${it.bssid != null} mac=${it.mac != null} ip=${it.ip != null}" }} " +
                        "cell=${radios?.cell} header=${f.header.network} " +
                        "bt=${radios?.bluetooth?.let { "${it.on} name=${it.name != null} bonded=${it.bonded.size}" }}",
                )
                check(radios?.wifi?.rssi != null && radios.bluetooth?.name != null && radios.cell?.voiceState != null) {
                    "No Wi-Fi signal, Bluetooth name or cellular service state"
                }
                val trace = timed("trace") { readTraces(f) }
                say("traces: ${trace.traces.size} reason=${trace.reason}")
                // Known reports: the NUU save failed, the Galaxy A15 ran the step but kept nothing.
                val zipName = zip.fileName.toString()
                if ("X6P_S" in zipName) check(trace.reason == NoTraceReason.SaveFailed) { "NUU: ${trace.reason}" }
                if (zipName.startsWith("dumpstate-2026-11-30-17-28-24")) {
                    check(trace.reason == NoTraceReason.NothingRecorded) { "A15: ${trace.reason}" }
                }
                val setup = timed("setup") { readSetup(f) }
                // Account types only: the parser never reads account names.
                say(
                    "setup: users=${setup?.users} accounts=${setup?.accountTypes} owner=${setup?.deviceOwner} " +
                        "profileOwners=${setup?.profileOwners} admins=${setup?.admins} launchers=${setup?.launchers} " +
                        "keyboards=${setup?.keyboards?.size} settings=${setup?.changedSettings?.take(5)}",
                )
                check(setup != null && setup.users.isNotEmpty() && setup.accountTypes.isNotEmpty() && setup.keyboards.isNotEmpty()) {
                    "No users, account types or keyboards"
                }
                // What Radios and Device setup show by default holds no address, e-mail or private name.
                val shown = radios.wifi?.let { wifiFacts(it, show = false) }.orEmpty().map { it.value } +
                    radios.cell?.let(::cellFacts).orEmpty().map { it.value } +
                    radios.bluetooth?.let { bluetoothFacts(it, show = false) }.orEmpty().map { it.value } +
                    setupFacts(setup).flatMap { listOf(it.value) + it.list }
                val privateNames = listOfNotNull(radios.wifi?.ssid, radios.bluetooth?.name) + radios.bluetooth?.bonded.orEmpty()
                val leaks = shown.count { v ->
                    probeMac.containsMatchIn(v) || probeEmail.containsMatchIn(v) || probeIpv4.containsMatchIn(v) ||
                        privateNames.any { it in v }
                }
                say("private: ${shown.size} default facts, $leaks with an address, e-mail or private name")
                check(leaks == 0) { "$leaks default Radios or Device setup facts show a private detail" }
                val running = timed("running") { readRunning(f) }
                say(
                    "running: focused=${running?.focusedPackage != null} activity=${running?.activity != null} " +
                        "resumed=${running?.resumed} task=${running?.taskId != null} notifications=${running?.notifications}",
                )
                check(running?.focusedPackage != null) { "No focused package" }
                check((running.notifications ?: 0) > 0) { "No notifications counted" }
                val zone = reportZone()
                val taken = f.header.takenAt?.atZone(zone)?.toInstant()?.toEpochMilli()
                val timeline = timed("timeline") {
                    buildTimeline(l, crashes, memory?.kills.orEmpty(), battery?.history.orEmpty(), readDropbox(f, zone), taken, zone)
                }
                val dupes = timeline.events.filter { it.lane == TimelineLane.AppsEnded }
                    .groupBy { it.title }.values.sumOf { es ->
                        es.sortedBy { it.atMillis }.zipWithNext().count { (a, b) -> b.atMillis - a.atMillis <= 2_000 }
                    }
                say(
                    "timeline: ${timeline.events.size} events ${timeline.events.groupingBy { it.lane }.eachCount()}, " +
                        "before ${timeline.before.size} ${timeline.before.groupingBy { it.lane }.eachCount()}, " +
                        "ended within 2 s of the same process $dupes",
                )
                check(timeline.before.none { it.lane == TimelineLane.Battery }) { "Battery points before the start" }
                val summary = timed("crash summary") { readCrashSummary(f, zone) }
                val exits = summary.exits
                say(
                    "exit info: ${exits?.exits?.size} exits ${exits?.byReason?.take(8)}, " +
                        "dropbox ${summary.dropbox.size} tags ${summary.dropbox.take(5).map { it.tag to it.count }}",
                )
                check(exits != null && exits.exits.isNotEmpty()) { "No exit info" }
                if ("X6P_S" in zipName) {
                    check(exits.byReason.toMap()["Not responding"] == 2) { "NUU ANR exits: ${exits.byReason}" }
                }
                val kernel = timed("kernel log") { readKernelLog(f) }
                say(kernel?.let { "${(it.end - it.start) / 1024} KB" } ?: "null")
                val boots = timed("kernel logs") { readKernelLogs(f) }
                say("this boot ${boots?.thisBoot?.size} lines, previous boot ${boots?.previousBoot?.size} lines")
                for (item in f.items.filter { isTreeEntry(it.name) }) {
                    val tree = timed("tree ${item.name.substringAfterLast('/')}") { readFileTree(f, item.name) }
                    fun count(n: List<ProtoNode>): Int = n.sumOf { 1 + count(it.children) }
                    say(
                        when (tree) {
                            is FileTree.Proto -> "${item.size} bytes: ${tree.fields.size} top fields, ${count(tree.fields)} nodes"
                            is FileTree.Windows -> "${tree.windows.size} windows"
                            FileTree.Empty -> "empty"
                            is FileTree.Failed -> "failed: ${tree.reason}"
                        },
                    )
                }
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
