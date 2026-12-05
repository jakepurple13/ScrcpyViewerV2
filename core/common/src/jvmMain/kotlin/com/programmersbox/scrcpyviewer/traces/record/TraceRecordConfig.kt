package com.programmersbox.scrcpyviewer.traces.record

import kotlinx.serialization.Serializable

/** Oldest Android a phone can record a trace on (Android 9). */
const val TRACE_RECORD_MIN_SDK = 28

/** Frame timeline needs Android 12. */
private const val FRAME_TIMELINE_MIN_SDK = 31

/** "Until I stop" still ends here so a forgotten trace can't fill the phone. */
const val UNTIL_STOP_CEILING_SECONDS = 600

val TraceBufferSizesMb = listOf(32, 64, 256)

@Serializable
enum class TraceSource { Scheduling, CpuFrequency, AppTracing, FrameTimeline, Logcat, MemoryCounters, BatteryCounters, PowerRails, JavaHeapDump, NativeHeap }

@Serializable
enum class TracePreset(val label: String, val sources: Set<TraceSource>) {
    General(
        "General",
        setOf(TraceSource.Scheduling, TraceSource.CpuFrequency, TraceSource.AppTracing, TraceSource.Logcat, TraceSource.MemoryCounters),
    ),
    AppStartup(
        "App startup",
        setOf(
            TraceSource.Scheduling, TraceSource.CpuFrequency, TraceSource.AppTracing, TraceSource.FrameTimeline,
            TraceSource.Logcat, TraceSource.MemoryCounters,
        ),
    ),
    Scrolling(
        "Scrolling and frames",
        setOf(TraceSource.Scheduling, TraceSource.CpuFrequency, TraceSource.AppTracing, TraceSource.FrameTimeline, TraceSource.Logcat),
    ),
    Battery(
        "Battery and power",
        setOf(TraceSource.Scheduling, TraceSource.CpuFrequency, TraceSource.BatteryCounters, TraceSource.PowerRails, TraceSource.Logcat),
    ),
    Memory(
        "Memory",
        setOf(TraceSource.Scheduling, TraceSource.MemoryCounters, TraceSource.Logcat, TraceSource.JavaHeapDump),
    ),
    Custom("Custom", emptySet()),
}

@Serializable
enum class TraceLength(val label: String, val seconds: Int?) {
    S5("5 s", 5), S10("10 s", 10), S30("30 s", 30), M1("1 min", 60), UntilStop("Until I stop", null),
}

@Serializable
data class TraceRecordOptions(
    val preset: TracePreset = TracePreset.Scrolling,
    val sources: Set<TraceSource> = preset.sources,
    val app: String? = null,
    val coldStart: Boolean = false,
    val length: TraceLength = TraceLength.S10,
    val bufferMb: Int = 64,
)

/** Ticks or unticks [source] by hand, which makes the preset Custom. */
fun TraceRecordOptions.toggle(source: TraceSource): TraceRecordOptions =
    copy(preset = TracePreset.Custom, sources = if (source in sources) sources - source else sources + source)

/** Why [this] can't be recorded on a phone running [sdk], or null when it can. */
fun TraceSource.unavailableReason(sdk: Int): String? =
    if (this == TraceSource.FrameTimeline && sdk < FRAME_TIMELINE_MIN_SDK) "Needs Android 12 or newer" else null

private val PackageName = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*")

private val AtraceCategories = listOf("gfx", "view", "input", "am", "wm", "dalvik", "binder_driver", "sched", "freq")

/** Perfetto text config for [options] on a phone running [sdk]. Sources the phone can't record are left out. */
fun buildTraceConfig(options: TraceRecordOptions, sdk: Int): String {
    val on = options.sources.filter { it.unavailableReason(sdk) == null }.toSet()
    fun has(s: TraceSource) = s in on
    val app = options.app?.takeIf { it.isNotBlank() }
    require(app == null || PackageName.matches(app)) { "Not an Android package name: $app" }
    val durationMs = (options.length.seconds ?: UNTIL_STOP_CEILING_SECONDS) * 1000
    val sb = StringBuilder()
    sb.append("buffers {\n  size_kb: ${options.bufferMb * 1024}\n  fill_policy: RING_BUFFER\n}\n")
    sb.append("buffers {\n  size_kb: 4096\n  fill_policy: RING_BUFFER\n}\n")

    // Memory counters also record ART's GC slices (atrace "dalvik") for the Memory tab's GC table. Battery counters
    // also record wakelocks for the Power tab: kernel wakeup sources (ftrace) and batterystats' (atrace "power").
    val ftrace = has(TraceSource.Scheduling) || has(TraceSource.CpuFrequency) || has(TraceSource.AppTracing) ||
        has(TraceSource.MemoryCounters) || has(TraceSource.BatteryCounters)
    if (ftrace) {
        sb.append("data_sources {\n  config {\n    name: \"linux.ftrace\"\n    target_buffer: 0\n    ftrace_config {\n")
        if (has(TraceSource.Scheduling)) {
            sb.append("      ftrace_events: \"sched/sched_switch\"\n      ftrace_events: \"sched/sched_waking\"\n")
        }
        if (has(TraceSource.CpuFrequency)) {
            sb.append("      ftrace_events: \"power/cpu_frequency\"\n      ftrace_events: \"power/cpu_idle\"\n")
        }
        if (has(TraceSource.BatteryCounters)) {
            sb.append("      ftrace_events: \"power/wakeup_source_activate\"\n      ftrace_events: \"power/wakeup_source_deactivate\"\n")
        }
        // Each category once: app tracing's list holds "dalvik", which memory counters add alone; battery adds "power".
        val categories = buildList {
            if (has(TraceSource.AppTracing)) addAll(AtraceCategories)
            if (has(TraceSource.MemoryCounters)) add("dalvik")
            if (has(TraceSource.BatteryCounters)) add("power")
        }.distinct()
        for (c in categories) sb.append("      atrace_categories: \"$c\"\n")
        // App tracing follows the chosen app; GC slices and wakelocks alone come from every app.
        if (has(TraceSource.AppTracing)) {
            sb.append("      atrace_apps: \"${app ?: "*"}\"\n")
        } else if (categories.isNotEmpty()) {
            sb.append("      atrace_apps: \"*\"\n")
        }
        sb.append("    }\n  }\n}\n")
    }
    if (has(TraceSource.FrameTimeline)) {
        sb.append("data_sources {\n  config {\n    name: \"android.surfaceflinger.frametimeline\"\n    target_buffer: 0\n  }\n}\n")
    }
    if (has(TraceSource.Logcat)) {
        sb.append("data_sources {\n  config {\n    name: \"android.log\"\n    target_buffer: 1\n  }\n}\n")
    }
    if (has(TraceSource.MemoryCounters)) {
        sb.append("data_sources {\n  config {\n    name: \"linux.process_stats\"\n    target_buffer: 1\n    process_stats_config {\n      proc_stats_poll_ms: 1000\n    }\n  }\n}\n")
        sb.append("data_sources {\n  config {\n    name: \"linux.sys_stats\"\n    target_buffer: 1\n    sys_stats_config {\n      meminfo_period_ms: 1000\n      meminfo_counters: MEMINFO_MEM_FREE\n      meminfo_counters: MEMINFO_MEM_AVAILABLE\n      meminfo_counters: MEMINFO_CACHED\n      meminfo_counters: MEMINFO_SWAP_FREE\n    }\n  }\n}\n")
    }
    if (has(TraceSource.BatteryCounters) || has(TraceSource.PowerRails)) {
        sb.append("data_sources {\n  config {\n    name: \"android.power\"\n    target_buffer: 1\n    android_power_config {\n      battery_poll_ms: 1000\n")
        if (has(TraceSource.BatteryCounters)) {
            sb.append("      battery_counters: BATTERY_COUNTER_CAPACITY_PERCENT\n      battery_counters: BATTERY_COUNTER_CURRENT\n")
        }
        if (has(TraceSource.PowerRails)) sb.append("      collect_power_rails: true\n")
        sb.append("    }\n  }\n}\n")
    }
    if (has(TraceSource.BatteryCounters)) {
        // App wakelocks with their owners, for the Power tab (newer Android; perfetto skips it where it's unknown).
        sb.append("data_sources {\n  config {\n    name: \"android.app_wakelocks\"\n    target_buffer: 1\n  }\n}\n")
    }
    if (app != null && has(TraceSource.JavaHeapDump)) {
        sb.append("data_sources {\n  config {\n    name: \"android.java_hprof\"\n    target_buffer: 0\n    java_hprof_config {\n      process_cmdline: \"$app\"\n    }\n  }\n}\n")
    }
    if (app != null && has(TraceSource.NativeHeap)) {
        sb.append("data_sources {\n  config {\n    name: \"android.heapprofd\"\n    target_buffer: 0\n    heapprofd_config {\n      sampling_interval_bytes: 4096\n      process_cmdline: \"$app\"\n      all_heaps: true\n    }\n  }\n}\n")
    }
    // The CPUs' frequency tables, once at the start: the processor's cpu.cluster_id, which the CPU tab groups by.
    sb.append("data_sources {\n  config {\n    name: \"linux.system_info\"\n    target_buffer: 1\n  }\n}\n")
    sb.append("duration_ms: $durationMs\n")
    return sb.toString()
}

/** Viewer tab names that get data from [sources]. Overview and Trace info are always fed. */
fun tabsFedBy(sources: Set<TraceSource>): Set<String> {
    val tabs = mutableSetOf("Overview", "Trace info")
    fun has(s: TraceSource) = s in sources
    if (sources.isNotEmpty()) tabs += "SQL"
    if (has(TraceSource.Scheduling) || has(TraceSource.AppTracing) || has(TraceSource.FrameTimeline)) tabs += "Timeline"
    if (has(TraceSource.FrameTimeline)) tabs += "Frames"
    if (has(TraceSource.Scheduling) || has(TraceSource.CpuFrequency)) tabs += "CPU"
    if (has(TraceSource.MemoryCounters) || has(TraceSource.JavaHeapDump) || has(TraceSource.NativeHeap)) tabs += "Memory"
    if (has(TraceSource.BatteryCounters) || has(TraceSource.PowerRails)) tabs += "Power"
    if (has(TraceSource.Scheduling) || has(TraceSource.MemoryCounters)) tabs += "Processes"
    if (has(TraceSource.Logcat)) tabs += "Logcat"
    if (has(TraceSource.AppTracing)) tabs += "Binder"
    if (has(TraceSource.AppTracing)) tabs += "Slices"
    return tabs
}
