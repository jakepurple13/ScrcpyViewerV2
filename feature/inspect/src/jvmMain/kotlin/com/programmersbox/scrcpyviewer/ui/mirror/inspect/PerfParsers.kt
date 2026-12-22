package com.programmersbox.scrcpyviewer.ui.mirror.inspect

/** One frame of the app: its vsync (ns, the key for "new since"), how long it took, and whether it missed its interval. */
data class Frame(val vsyncNs: Long, val ms: Double, val janky: Boolean)

/**
 * The frames of one `dumpsys gfxinfo <pkg> framestats` read, the frame interval, and "Total frames rendered".
 * [measured] is false when no row held an interval (Android 10 and 11) and [intervalMs] is a guess.
 */
data class FrameBatch(val frames: List<Frame>, val intervalMs: Double, val totalRendered: Int?, val measured: Boolean = true)

private const val DEFAULT_INTERVAL_MS = 16.67
private const val ONE_SECOND_NS = 1_000_000_000L
private val TOTAL_RENDERED = Regex("""Total frames rendered:\s*(\d+)""")

/**
 * The frames in `dumpsys gfxinfo <pkg> framestats` drawn after [afterVsyncNs], oldest first. A frame takes from
 * HandleInputStart to FrameCompleted (Android's own jank count leaves out the wait before HandleInputStart). The interval
 * comes from FrameInterval or FrameStartTime, whichever holds a value under a second: API 31 swaps their header names.
 */
fun parseFramestats(text: String, afterVsyncNs: Long, fallbackIntervalMs: Double? = null): FrameBatch {
    val lines = text.lines()
    val byVsync = sortedMapOf<Long, Pair<Double, Double?>>() // vsync -> ms, interval
    // From every row, old ones too: a read with no new frames still knows the display's interval.
    var lastInterval: Double? = null
    var i = 0
    while (i < lines.size) {
        val head = lines[i].trim()
        i++
        if (!head.startsWith("Flags,")) continue
        val cols = head.split(',').map { it.trim() }
        fun col(name: String) = cols.indexOf(name).takeIf { it >= 0 }
        val flags = col("Flags") ?: continue
        val vsync = col("IntendedVsync") ?: continue
        val start = col("HandleInputStart") ?: continue
        val done = col("FrameCompleted") ?: continue
        val intervalCols = listOfNotNull(col("FrameInterval"), col("FrameStartTime"))
        while (i < lines.size && lines[i].firstOrNull()?.isDigit() == true) {
            val v = lines[i].split(',').map { it.trim().toLongOrNull() }
            i++
            if (v.getOrNull(flags) != 0L) continue
            val vs = v.getOrNull(vsync) ?: continue
            val s = v.getOrNull(start) ?: continue
            val d = v.getOrNull(done) ?: continue
            val interval = intervalCols.mapNotNull { v.getOrNull(it) }.firstOrNull { it in 1 until ONE_SECOND_NS }?.let { it / 1e6 }
            if (interval != null) lastInterval = interval
            if (vs <= afterVsyncNs || d <= s) continue
            byVsync[vs] = (d - s) / 1e6 to interval
        }
    }
    val intervalMs = lastInterval ?: fallbackIntervalMs ?: DEFAULT_INTERVAL_MS
    val frames = byVsync.map { (vs, f) -> Frame(vs, f.first, f.first > (f.second ?: intervalMs)) }
    val total = TOTAL_RENDERED.find(text)?.groupValues?.get(1)?.toIntOrNull()
    return FrameBatch(frames, intervalMs, total, measured = lastInterval != null)
}

private val DISPLAY_MODE = Regex("""\{id=(\d+),[^}]*?fps=(\d+(?:\.\d+)?)""")
private val ACTIVE_MODE = Regex("""(?:\bmodeId |mActiveModeId=|activeModeId=)(\d+)""")

/**
 * The display's frame interval in ms from `dumpsys display`: the active mode's fps (`modeId 2` and
 * `supportedModes [{id=2, ..., fps=90.0}]`, as Android 10 and 11 print them), or the only mode listed. Null when the
 * dump names no usable mode. Framestats has no interval of its own before Android 12.
 */
fun parseRefreshIntervalMs(dump: String): Double? {
    val modes = DISPLAY_MODE.findAll(dump).associate { it.groupValues[1] to it.groupValues[2].toDouble() }
    val active = ACTIVE_MODE.find(dump)?.groupValues?.get(1)
    val fps = (if (active != null) modes[active] else modes.values.singleOrNull()) ?: return null
    return if (fps > 0) 1000.0 / fps else null
}

private val RESUMED = Regex("""ResumedActivity: ActivityRecord\{\S+ u\d+ ([^/\s]+)/""")

/** The resumed activity's package in `dumpsys activity activities`, or null when nothing is resumed. */
fun parseResumedPackage(text: String): String? = RESUMED.find(text)?.groupValues?.get(1)

/** The pids of [pkg]'s processes (its own and its ":name" ones) in `ps -A -o PID,NAME`. */
fun parsePids(psOut: String, pkg: String): List<Int> = psOut.lines().mapNotNull { line ->
    val parts = line.trim().split(Regex("""\s+"""))
    val pid = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
    val name = parts.getOrNull(1) ?: return@mapNotNull null
    pid.takeIf { name == pkg || name.startsWith("$pkg:") }
}

/** Every CPU jiffy so far: the sum of the numbers on /proc/stat's `cpu` line. */
fun parseTotalJiffies(procStatCpuLine: String): Long =
    procStatCpuLine.trim().removePrefix("cpu").trim().split(Regex("""\s+""")).sumOf { it.toLongOrNull() ?: 0L }

/** A process's CPU jiffies (utime + stime) from its /proc/<pid>/stat line; counted after the last ")" of its name. */
fun parsePidJiffies(statLine: String): Long? {
    val close = statLine.lastIndexOf(')').takeIf { it >= 0 } ?: return null
    val f = statLine.substring(close + 1).trim().split(Regex("""\s+"""))
    // After the name: state is field 3, so utime (14) and stime (15) are the 12th and 13th.
    val utime = f.getOrNull(11)?.toLongOrNull() ?: return null
    val stime = f.getOrNull(12)?.toLongOrNull() ?: return null
    return utime + stime
}

private val TOTAL_PSS = Regex("""TOTAL PSS:\s+(\d+)""")
private val TOTAL_ROW = Regex("""(?m)^\s*TOTAL\s+(\d+)""")

/** The total PSS (KB) of every process in `dumpsys meminfo <pkg>`, or null when it lists none. */
fun parsePssKb(meminfo: String): Long? {
    val blocks = meminfo.split("** MEMINFO in pid").let { if (it.size > 1) it.drop(1) else it }
    val each = blocks.mapNotNull { b ->
        (TOTAL_PSS.find(b) ?: TOTAL_ROW.find(b))?.groupValues?.get(1)?.toLongOrNull()
    }
    return if (each.isEmpty()) null else each.sum()
}
