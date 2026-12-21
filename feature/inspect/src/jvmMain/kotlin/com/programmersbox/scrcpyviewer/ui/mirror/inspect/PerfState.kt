package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the HUD over the mirror shows. */
enum class HudMode { Compact, Graph, Off }

/** Which top corner of the mirror the HUD sits in. */
enum class HudCorner { TopRight, TopLeft }

/**
 * One reading of the app in front. [app] null: nothing in front (the home screen, or nothing resumed). [fps] and
 * [jankPct] are null before two reads of frames, or with [noFrameData]; both cover the last 2 s, so an idle app reads
 * 0 fps and no jank. [cpuPct] is null before two CPU reads, or when none of the app's processes answered. [frames] holds
 * the last [CHART_FRAMES] for the chart. [stale] after a read failed: the numbers are the last good ones.
 */
data class PerfReading(
    val app: String?,
    val fps: Int?,
    val jankPct: Double?,
    val cpuPct: Double?,
    val memMb: Int?,
    val frames: List<Frame>,
    val intervalMs: Double,
    val noFrameData: Boolean,
    val stale: Boolean = false,
)

const val CHART_FRAMES = 48
private const val TICK_MS = 500L
private const val APP_EVERY = 4
private const val MEMORY_MS = 5_000L
private const val FPS_TICKS = 4
private const val SPLIT = "@@SVWR@@"
private const val HOME_CMD = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
private const val APP_CMD = "dumpsys activity activities | grep ResumedActivity; echo $SPLIT; ps -A -o PID,NAME"

private val PACKAGE = Regex("""[A-Za-z0-9_.]+""")

/**
 * The Performance tool of one window. While on, every 500 ms it reads the app in front's new frames and CPU in one shell
 * call; every 2 s which app is in front (and its processes). Memory is read every 5 s beside that, in its own
 * coroutine: dumpsys meminfo can take a second or two, and framestats keeps only the last 120 frames.
 */
class PerfState internal constructor(
    private val scope: CoroutineScope,
    private val shell: suspend (String) -> String,
    private val clock: () -> Long,
) {
    private val _reading = MutableStateFlow<PerfReading?>(null)
    val reading: StateFlow<PerfReading?> = _reading.asStateFlow()

    /** Starts Compact each time the tool is turned on. */
    val hud = MutableStateFlow(HudMode.Compact)
    val corner = MutableStateFlow(HudCorner.TopRight)

    private var loop: Job? = null

    internal fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch { Reader().run() }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        _reading.value = null
        hud.value = HudMode.Compact
        corner.value = HudCorner.TopRight
    }

    /** Sets the reading by hand, for scene tests in this and other modules. */
    fun setReadingForTest(r: PerfReading?) {
        _reading.value = r
    }

    /** One run of the loop: what it has seen so far of the app in front. */
    private inner class Reader {
        private var home: String? = null
        private var app: String? = null
        private var pids = emptyList<Int>()
        private var tick = 0
        private var lastVsync = 0L
        private var framesSeen = false
        private val frames = ArrayDeque<Frame>()
        private val counts = ArrayDeque<Window>()
        private var lastTickAt = 0L
        private var lastTotal: Long? = null
        private var lastPid: Map<Int, Long> = emptyMap()
        @Volatile private var memMb: Int? = null

        /** Bumped on each app change, so a memory read that started before it is dropped. */
        @Volatile private var appGen = 0
        private var intervalMs = 16.67

        suspend fun run() = coroutineScope {
            launch { readMemory() }
            while (true) {
                try {
                    if (tick % APP_EVERY == 0) readApp()
                    val pkg = app
                    _reading.value = if (pkg == null) {
                        PerfReading(null, null, null, null, null, emptyList(), intervalMs, noFrameData = false)
                    } else {
                        readFramesAndCpu(pkg)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _reading.value = _reading.value?.copy(stale = true)
                        ?: app?.let { PerfReading(it, null, null, null, null, emptyList(), intervalMs, noFrameData = false, stale = true) }
                }
                tick++
                delay(TICK_MS)
            }
        }

        /** The app's memory now, then every 5 s, and at once after an app change. */
        private suspend fun readMemory() {
            var readGen = -1
            var nextAt = 0L
            while (true) {
                val pkg = app
                val gen = appGen
                if (pkg != null && (gen != readGen || clock() >= nextAt)) {
                    readGen = gen
                    nextAt = clock() + MEMORY_MS
                    try {
                        val mb = parsePssKb(shell("dumpsys meminfo $pkg"))?.let { (it / 1024).toInt() }
                        if (appGen == gen && mb != null) memMb = mb
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The next read tries again; the frames loop marks the reading stale if the phone is gone.
                    }
                }
                delay(TICK_MS)
            }
        }

        private suspend fun readApp() {
            if (home == null) home = runCatching { shell(HOME_CMD).trim().lines().last().substringBefore('/') }.getOrDefault("")
            val parts = shell(APP_CMD).split(SPLIT)
            val front = parseResumedPackage(parts[0])?.takeIf { it != home && PACKAGE.matches(it) }
            pids = front?.let { parsePids(parts.getOrElse(1) { "" }, it) }.orEmpty()
            if (front != app) {
                app = front
                lastVsync = 0
                framesSeen = false
                frames.clear()
                counts.clear()
                lastTotal = null
                lastPid = emptyMap()
                memMb = null
                appGen++
            }
        }

        private suspend fun readFramesAndCpu(pkg: String): PerfReading {
            // With no pids, no cat at all: a bare cat would wait on the shell's stdin, which adb never closes.
            val stats = if (pids.isEmpty()) "" else "; cat ${pids.joinToString(" ") { "/proc/$it/stat" }} 2>/dev/null"
            val parts = shell("dumpsys gfxinfo $pkg framestats; echo $SPLIT; head -n 1 /proc/stat$stats").split(SPLIT)
            val now = clock()
            val batch = parseFramestats(parts[0], lastVsync)
            intervalMs = batch.intervalMs
            batch.frames.lastOrNull()?.let { lastVsync = it.vsyncNs }
            frames.addAll(batch.frames)
            while (frames.size > CHART_FRAMES) frames.removeFirst()
            // The first read after a reset only sets the mark: its frames are history, not this half second.
            if (framesSeen) {
                counts.addLast(Window(batch.frames.size, batch.frames.count { it.janky }, now - lastTickAt))
                while (counts.size > FPS_TICKS) counts.removeFirst()
            }
            framesSeen = true
            lastTickAt = now
            val noFrameData = batch.totalRendered == 0
            val elapsed = counts.sumOf { it.ms }
            val drawn = counts.sumOf { it.frames }
            val known = !noFrameData && counts.isNotEmpty() && elapsed > 0
            val fps = if (known) Math.round(drawn * 1000.0 / elapsed).toInt() else null
            // Over the same 2 s as fps: an app that stopped drawing has no jank, whatever the chart still shows.
            val jank = if (!known) null else if (drawn == 0) 0.0 else counts.sumOf { it.janky } * 100.0 / drawn
            return PerfReading(pkg, fps, jank, cpu(parts.getOrElse(1) { "" }), memMb, frames.toList(), intervalMs, noFrameData)
        }

        /** The app's share of the whole phone since the last read, from /proc/stat and its processes' stat lines. */
        private fun cpu(text: String): Double? {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val total = lines.firstOrNull { it.startsWith("cpu") }?.let(::parseTotalJiffies) ?: return null
            val now = lines.filter { !it.startsWith("cpu") }.mapNotNull { line ->
                val pid = line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
                parsePidJiffies(line)?.let { pid to it }
            }.toMap()
            val before = lastTotal
            val beforePid = lastPid
            lastTotal = total
            lastPid = now
            if (before == null || total <= before || now.isEmpty()) return null
            // Only processes seen both times: one that died or started doesn't count for this half second.
            val used = now.filterKeys { it in beforePid }.entries.sumOf { (pid, j) -> (j - beforePid.getValue(pid)).coerceAtLeast(0) }
            return (used * 100.0 / (total - before)).coerceIn(0.0, 100.0)
        }
    }

    /** One tick's share of the fps window: new frames, how many of them were janky, and the time since the last tick. */
    private class Window(val frames: Int, val janky: Int, val ms: Long)
}
