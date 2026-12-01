package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/** One process's share of the CPU over the `dumpsys cpuinfo` window: [percent] in all, split into [user] and [kernel]. */
data class CpuProcess(val name: String, val pid: Int, val percent: Double, val user: Double, val kernel: Double)

/** Pressure stall info: the share of time (%) at least one task waited, averaged over 10, 60 and 300 seconds. */
data class Pressure(val avg10: Double, val avg60: Double, val avg300: Double)

/**
 * The report's CPU: the [load] average (1, 5 and 15 minutes), the number of [cores], the [window] the process shares
 * cover ("04:05:01 to 04:06:21"), the [top] 10 processes by share, and how long tasks stalled waiting for the [cpu],
 * [memory] and [io] (the PSI `some` line).
 */
data class CpuData(
    val load: Triple<Double, Double, Double>?,
    val cores: Int?,
    val window: String?,
    val top: List<CpuProcess>,
    val cpu: Pressure?,
    val memory: Pressure?,
    val io: Pressure?,
)

/** How many processes [CpuData.top] keeps. */
private const val TopKept = 10

private val loadLine = Regex("^Load: ([\\d.]+) / ([\\d.]+) / ([\\d.]+)")

// `CPU usage from 91395ms to 11257ms ago (2026-12-01 04:05:01.731 to 2026-12-01 04:06:21.868):`
private val windowLine = Regex("^CPU usage from .*\\(\\S+ (\\d\\d:\\d\\d:\\d\\d)\\S* to \\S+ (\\d\\d:\\d\\d:\\d\\d)\\S*\\)")

// `  4.8% 9273/com.gabb.child: 3.3% user + 1.5% kernel / faults: 7899 minor`; a name may hold `:` itself.
private val processLine = Regex("^\\s*[+-]?([\\d.]+)% (\\d+)/(.+?): ([\\d.]+)% user \\+ ([\\d.]+)% kernel")
private val pressureLine = Regex("^some avg10=([\\d.]+) avg60=([\\d.]+) avg300=([\\d.]+)")
private val cpuCountArg = Regex("(?:^|\\s)(?:maxcpus|nr_cpus)=(\\d+)")
private val processorLine = Regex("^processor\\s*:", RegexOption.MULTILINE)

// `top`'s header in CPU INFO: `800%cpu  67%user …`, 100% per core.
private val topCpuLine = Regex("^\\s*(\\d+)%cpu\\b")

/**
 * The report's CPU section. Load, window and processes come from the first `dumpsys cpuinfo` block (or `CPU INFO`
 * section) that has them; a service dumped at two priorities is read from the block with the data. Pressure comes
 * from the `PSI cpu`, `PSI memory` and `PSI io` sections. Cores come from a `…maxcpus`/`…nr_cpus` prop in [props] or
 * the kernel command line in the report's header, else the `processor` lines of `FS/proc/cpuinfo`, else the `N%cpu`
 * header of `top` in `CPU INFO`. Null when the report has no load, no process shares and no pressure.
 */
fun readCpu(file: BugReportFile, props: Map<String, String>): CpuData? {
    val cpuInfo = file.section("CPU INFO")
    val usage = (file.dumpsysAll("cpuinfo") + listOfNotNull(cpuInfo)).firstNotNullOfOrNull { usage(file, it) }
    val cpu = pressure(file, "PSI cpu")
    val memory = pressure(file, "PSI memory")
    val io = pressure(file, "PSI io")
    if (usage == null && cpu == null && memory == null && io == null) return null
    return CpuData(
        load = usage?.load,
        cores = cores(file, props, cpuInfo),
        window = usage?.window,
        top = usage?.top.orEmpty().sortedByDescending { it.percent }.take(TopKept),
        cpu = cpu,
        memory = memory,
        io = io,
    )
}

private class Usage(val load: Triple<Double, Double, Double>?, val window: String?, val top: List<CpuProcess>)

/** The load, window and process lines of [s]; null when it has neither a load nor a process. */
private fun usage(file: BugReportFile, s: Section): Usage? = file.useLines(s) { lines ->
    var load: Triple<Double, Double, Double>? = null
    var window: String? = null
    val top = mutableListOf<CpuProcess>()
    for (line in lines) {
        val l = loadLine.find(line)
        val w = if (l == null) windowLine.find(line) else null
        val p = if (l == null && w == null) processLine.find(line) else null
        when {
            l != null -> if (load == null) {
                val (a, b, c) = l.destructured
                load = Triple(a.toDouble(), b.toDouble(), c.toDouble())
            }
            w != null -> if (window == null) window = "${w.groupValues[1]} to ${w.groupValues[2]}"
            p != null -> {
                val (pct, pid, name, user, kernel) = p.destructured
                top += CpuProcess(name, pid.toInt(), pct.toDouble(), user.toDouble(), kernel.toDouble())
            }
        }
    }
    if (load == null && top.isEmpty()) null else Usage(load, window, top)
}

private fun pressure(file: BugReportFile, title: String): Pressure? {
    val s = file.sections.firstOrNull { it.title.equals(title, ignoreCase = true) } ?: return null
    return file.useLines(s) { lines ->
        lines.firstNotNullOfOrNull { pressureLine.find(it) }?.destructured?.let { (a, b, c) ->
            Pressure(a.toDouble(), b.toDouble(), c.toDouble())
        }
    }
}

private fun cores(file: BugReportFile, props: Map<String, String>, cpuInfo: Section?): Int? {
    props.entries.firstOrNull { (k, _) -> k.endsWith("maxcpus") || k.endsWith("nr_cpus") }
        ?.value?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    // The header: the text before the first section.
    val headerEnd = file.sections.minOfOrNull { it.start } ?: 0L
    if (headerEnd > 0) {
        val fromCmdline = file.useLines(Section("header", null, 0, headerEnd)) { lines ->
            lines.firstOrNull { it.startsWith("Command line: ") }
                ?.let { cpuCountArg.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        }
        if (fromCmdline != null && fromCmdline > 0) return fromCmdline
    }
    file.entryText("FS/proc/cpuinfo")?.let { text ->
        processorLine.findAll(text).count().takeIf { it > 0 }?.let { return it }
    }
    return cpuInfo?.let { s ->
        file.useLines(s) { lines -> lines.take(10).firstNotNullOfOrNull { topCpuLine.find(it) } }
            ?.groupValues?.get(1)?.toIntOrNull()?.div(100)?.takeIf { it > 0 }
    }
}
