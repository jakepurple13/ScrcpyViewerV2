package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/** One app process's frames since its stats were reset: [frames] rendered, [janky] of them late, [percent] janky. */
data class AppJank(val pkg: String, val pid: Int, val frames: Long, val janky: Long, val percent: Double)

/** A display: its [name], its size in pixels and the distinct [refreshRates] (Hz) its modes support, lowest first. */
data class DisplayInfo(val name: String, val width: Int, val height: Int, val refreshRates: List<Double>)

/** The report's graphics: janky frames per app process (report order) and the displays. */
data class GraphicsData(val apps: List<AppJank>, val displays: List<DisplayInfo>)

// `** Graphics info for pid 3331 [com.sec.android.app.launcher] **`
private val pidLine = Regex("^\\*\\* Graphics info for pid (\\d+) \\[(.+)] \\*\\*")
private val framesLine = Regex("^Total frames rendered: (\\d+)")

// `Janky frames: 15 (12.30%)`; not `Janky frames (legacy): …`.
private val jankyLine = Regex("^Janky frames: (\\d+) \\(([\\d.]+)%\\)")

// `DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 720 x 1560, …`
private val displayLine = Regex("DisplayDeviceInfo\\{\"(.*?)\": uniqueId=\".*?\", (\\d+) x (\\d+),")
private val fps = Regex("\\bfps=([\\d.]+)")

/**
 * The report's Graphics section. Janky frames come from every `dumpsys gfxinfo` block (CRITICAL first): per
 * `** Graphics info for pid … **` header, the first `Total frames rendered` and `Janky frames` after it (an app's
 * stats may repeat per window below); a pid already read, or one without stats, adds nothing. Displays come from the
 * first `dumpsys display` block with a `DisplayDeviceInfo{…}` line: name, size and the `fps=` of its supported modes.
 * Null when the report has neither.
 */
fun readGraphics(file: BugReportFile): GraphicsData? {
    val apps = LinkedHashMap<Int, AppJank>()
    for (s in file.dumpsysAll("gfxinfo")) {
        for (a in jank(file, s)) apps.putIfAbsent(a.pid, a)
    }
    val displays = file.dumpsysAll("display").firstNotNullOfOrNull { s -> displays(file, s).ifEmpty { null } }.orEmpty()
    if (apps.isEmpty() && displays.isEmpty()) return null
    return GraphicsData(apps.values.toList(), displays)
}

/** Each pid's first stats pair in [s]. */
private fun jank(file: BugReportFile, s: Section): List<AppJank> = file.useLines(s) { lines ->
    val out = mutableListOf<AppJank>()
    var pid: Int? = null
    var pkg = ""
    var frames: Long? = null
    for (line in lines) {
        val p = pidLine.find(line)
        if (p != null) {
            pid = p.groupValues[1].toInt()
            pkg = p.groupValues[2]
            frames = null
            continue
        }
        val id = pid ?: continue
        if (frames == null) {
            frames = framesLine.find(line)?.groupValues?.get(1)?.toLongOrNull()
            continue
        }
        val j = jankyLine.find(line) ?: continue
        out += AppJank(pkg, id, frames, j.groupValues[1].toLong(), j.groupValues[2].toDouble())
        // Later pairs under this pid are its windows' own stats.
        pid = null
    }
    out
}

/** The displays in [s], each once. */
private fun displays(file: BugReportFile, s: Section): List<DisplayInfo> = file.useLines(s) { lines ->
    lines.mapNotNull { line ->
        val m = displayLine.find(line) ?: return@mapNotNull null
        val modes = line.substringAfter("supportedModes [", "")
            .substringBefore(", colorMode ")
        val rates = fps.findAll(modes).mapNotNull { it.groupValues[1].toDoubleOrNull() }.distinct().sorted().toList()
        DisplayInfo(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].toInt(), rates)
    }.distinct().toList()
}
