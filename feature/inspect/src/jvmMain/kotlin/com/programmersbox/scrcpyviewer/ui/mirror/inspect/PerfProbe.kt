package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val SPLIT = "@@SVWR@@"
private const val DISPLAY_CMD = "dumpsys display"
private const val HOME_CMD = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
private const val APP_CMD = "dumpsys activity activities | grep ResumedActivity; echo $SPLIT; ps -A -o PID,NAME"
private val PACKAGE = Regex("""[A-Za-z0-9_.]+""")

/** The app in front and its processes. */
data class Front(val pkg: String, val pids: List<Int>)

/** One read of [Front]'s frames after a vsync mark, with the phone's CPU jiffies and each of its processes'. */
data class Sample(val batch: FrameBatch, val totalJiffies: Long?, val pidJiffies: Map<Int, Long>)

/**
 * The phone reads behind the Performance tool and `performance_stats`, through [shell] (`adb shell <cmd>`): which app is
 * in front, its frames and CPU in one call, and its memory.
 */
class PerfProbe(private val shell: suspend (String) -> String) {
    private var home: String? = null
    private var displayMs: Double? = null
    private var displayRead = false

    /** The resumed app and its processes; null on the home screen, with nothing resumed, or for an odd package name. */
    suspend fun front(): Front? {
        // Asked again while it is unknown: a failed or odd answer ("No activity found") is no launcher, and a launcher
        // not known yet would be measured as an app.
        if (home.isNullOrEmpty()) home = homePackage()
        val parts = shell(APP_CMD).split(SPLIT)
        val pkg = parseResumedPackage(parts[0])?.takeIf { it != home && PACKAGE.matches(it) } ?: return null
        return Front(pkg, parsePids(parts.getOrElse(1) { "" }, pkg))
    }

    /** [front]'s frames after [afterVsyncNs] and the CPU counters, in one shell call. */
    suspend fun sample(front: Front, afterVsyncNs: Long): Sample {
        // With no pids, no cat at all: a bare cat would wait on the shell's stdin, which adb never closes.
        val stats = if (front.pids.isEmpty()) "" else "; cat ${front.pids.joinToString(" ") { "/proc/$it/stat" }} 2>/dev/null"
        val parts = shell("dumpsys gfxinfo ${front.pkg} framestats; echo $SPLIT; head -n 1 /proc/stat$stats").split(SPLIT)
        val lines = parts.getOrElse(1) { "" }.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val total = lines.firstOrNull { it.startsWith("cpu") }?.let(::parseTotalJiffies)
        val pids = lines.filter { !it.startsWith("cpu") }.mapNotNull { line ->
            val pid = line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
            parsePidJiffies(line)?.let { pid to it }
        }.toMap()
        var batch = parseFramestats(parts[0], afterVsyncNs)
        // Android 10 and 11 print no interval: a 90 or 120 Hz phone must not be judged against 60 Hz.
        if (!batch.measured) displayIntervalMs()?.let { batch = parseFramestats(parts[0], afterVsyncNs, it) }
        return Sample(batch, total, pids)
    }

    /** The launcher's package, or "" when the lookup failed or its answer isn't a component. */
    private suspend fun homePackage(): String {
        val answer = try {
            shell(HOME_CMD)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ""
        }
        val component = answer.trim().lines().lastOrNull().orEmpty()
        val pkg = component.substringBefore('/')
        return if ('/' in component && PACKAGE.matches(pkg)) pkg else ""
    }

    /** The display's frame interval from `dumpsys display`, read once; null when it can't be read. */
    private suspend fun displayIntervalMs(): Double? {
        if (!displayRead) {
            displayRead = true
            displayMs = try {
                parseRefreshIntervalMs(shell(DISPLAY_CMD))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        return displayMs
    }

    /** [pkg]'s total PSS in MB, or null when meminfo lists no process. */
    suspend fun pssMb(pkg: String): Int? = parsePssKb(shell("dumpsys meminfo $pkg"))?.let { (it / 1024).toInt() }
}

/**
 * The app's share of the whole phone between two samples (100% = every core busy), over the processes in both: one
 * that died or started doesn't count. Null when either has no total, time didn't move, or no process answered.
 */
fun cpuShare(before: Sample, after: Sample): Double? {
    val t0 = before.totalJiffies ?: return null
    val t1 = after.totalJiffies ?: return null
    if (t1 <= t0 || after.pidJiffies.isEmpty()) return null
    val used = after.pidJiffies.filterKeys { it in before.pidJiffies }.entries
        .sumOf { (pid, j) -> (j - before.pidJiffies.getValue(pid)).coerceAtLeast(0) }
    return (used * 100.0 / (t1 - t0)).coerceIn(0.0, 100.0)
}

/** A measurement that couldn't be made: nothing in front, or the app changed. */
class PerfException(message: String) : Exception(message)

/** The app in front over a timed window: `performance_stats`'s answer. */
data class PerfWindow(
    val app: String,
    val seconds: Int,
    val frames: Int,
    val fps: Double?,
    val jankPct: Double?,
    val worstFrameMs: Double?,
    val intervalMs: Double,
    val cpuPct: Double?,
    val pssMb: Int?,
    val noFrameData: Boolean,
)

private const val FRONT_EVERY = 4

/**
 * Measures the app in front for [seconds]: a first sample sets the frame mark and CPU baseline, then every [tickMs] the
 * new frames are collected (framestats keeps only the last 120), and every 4th tick the app in front is checked again.
 * Throws [PerfException] when nothing is in front or the app changes.
 */
suspend fun measurePerformance(probe: PerfProbe, seconds: Int, clock: () -> Long, tickMs: Long = 500): PerfWindow {
    val front = probe.front() ?: throw PerfException("Nothing to measure: no app is in front (the home screen or a locked phone)")
    var current = front
    val first = probe.sample(current, 0)
    val start = clock()
    var mark = first.batch.frames.lastOrNull()?.vsyncNs ?: 0L
    val frames = ArrayList<Frame>()
    var last = first
    var tick = 0
    while (clock() - start < seconds * 1000L) {
        delay(tickMs)
        tick++
        if (tick % FRONT_EVERY == 0) {
            val now = probe.front()
            if (now?.pkg != front.pkg) throw PerfException("The app in front changed during the measurement (${front.pkg} → ${now?.pkg ?: "nothing"})")
            current = now
        }
        last = probe.sample(current, mark)
        frames += last.batch.frames
        last.batch.frames.lastOrNull()?.let { mark = it.vsyncNs }
    }
    // The periodic check can miss the window's last seconds (or a short window entirely): check once more.
    val end = probe.front()
    if (end?.pkg != front.pkg) throw PerfException("The app in front changed during the measurement (${front.pkg} → ${end?.pkg ?: "nothing"})")
    val elapsed = (clock() - start).coerceAtLeast(1)
    val noFrameData = last.batch.totalRendered == 0
    return PerfWindow(
        app = front.pkg,
        seconds = seconds,
        frames = frames.size,
        fps = if (noFrameData) null else frames.size * 1000.0 / elapsed,
        jankPct = if (noFrameData) null else if (frames.isEmpty()) 0.0 else frames.count { it.janky } * 100.0 / frames.size,
        worstFrameMs = frames.maxOfOrNull { it.ms },
        intervalMs = last.batch.intervalMs,
        cpuPct = cpuShare(first, last),
        pssMb = probe.pssMb(front.pkg),
        noFrameData = noFrameData,
    )
}
