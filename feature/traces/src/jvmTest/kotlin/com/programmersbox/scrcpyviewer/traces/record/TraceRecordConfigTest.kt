package com.programmersbox.scrcpyviewer.traces.record

import org.junit.Assume.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TraceRecordConfigTest {
    private val s = TraceSource.entries.associateBy { it.name }

    @Test
    fun presetsMatchSpec() {
        val sched = TraceSource.Scheduling
        val cpu = TraceSource.CpuFrequency
        val app = TraceSource.AppTracing
        val log = TraceSource.Logcat
        val mem = TraceSource.MemoryCounters
        val frames = TraceSource.FrameTimeline
        assertEquals(setOf(sched, cpu, app, log, mem), TracePreset.General.sources)
        assertEquals(setOf(sched, cpu, app, frames, log, mem), TracePreset.AppStartup.sources)
        assertEquals(setOf(sched, cpu, app, frames, log), TracePreset.Scrolling.sources)
        assertEquals(
            setOf(sched, cpu, TraceSource.BatteryCounters, TraceSource.PowerRails, log),
            TracePreset.Battery.sources,
        )
        assertEquals(setOf(sched, mem, log, TraceSource.JavaHeapDump), TracePreset.Memory.sources)
        assertEquals(TracePreset.Scrolling, TraceRecordOptions().preset)
        assertEquals(10, TraceRecordOptions().length.seconds)
        assertEquals(64, TraceRecordOptions().bufferMb)
        assertEquals(10, s.size)
    }

    @Test
    fun toggleSwitchesToCustom() {
        val o = TraceRecordOptions().toggle(TraceSource.Logcat)
        assertEquals(TracePreset.Custom, o.preset)
        assertFalse(TraceSource.Logcat in o.sources)
        val back = o.toggle(TraceSource.Logcat)
        assertTrue(TraceSource.Logcat in back.sources)
        assertEquals(TracePreset.Custom, back.preset)
    }

    @Test
    fun configHasDurationAndBuffer() {
        val c = buildTraceConfig(TraceRecordOptions(length = TraceLength.S10, bufferMb = 64), 34)
        assertTrue("duration_ms: 10000" in c)
        assertTrue("size_kb: 65536" in c)
        assertTrue("duration_ms: 600000" in buildTraceConfig(TraceRecordOptions(length = TraceLength.UntilStop), 34))
        assertEquals(600, UNTIL_STOP_CEILING_SECONDS)
        assertEquals(listOf(32, 64, 256), TraceBufferSizesMb)
        assertEquals(listOf(5, 10, 30, 60, null), TraceLength.entries.map { it.seconds })
    }

    @Test
    fun appTracingCategories() {
        val none = buildTraceConfig(TraceRecordOptions(), 34)
        for (cat in listOf("gfx", "view", "input", "am", "wm", "dalvik", "binder_driver", "sched", "freq")) {
            assertTrue("atrace_categories: \"$cat\"" in none, cat)
        }
        assertTrue("atrace_apps: \"*\"" in none)
        assertTrue("atrace_apps: \"com.x\"" in buildTraceConfig(TraceRecordOptions(app = "com.x"), 34))
    }

    /**
     * Memory counters add ART's GC slices (atrace "dalvik", every app) without the rest of app tracing; with app tracing
     * on too, "dalvik" and atrace_apps appear once.
     */
    @Test
    fun memoryCountersRecordGcSlices() {
        val memory = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Memory), 34)
        assertTrue("atrace_categories: \"dalvik\"" in memory)
        assertTrue("atrace_apps: \"*\"" in memory)
        assertFalse("atrace_categories: \"gfx\"" in memory, "not all of app tracing")
        val alone = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Custom, sources = setOf(TraceSource.MemoryCounters)), 34)
        assertTrue("name: \"linux.ftrace\"" in alone && "atrace_categories: \"dalvik\"" in alone, "the ftrace block for it alone")
        assertFalse("sched/sched_switch" in alone)
        for (preset in listOf(TracePreset.General, TracePreset.AppStartup)) {
            val c = buildTraceConfig(TraceRecordOptions(preset = preset, app = "com.x"), 34)
            assertEquals(1, Regex("atrace_categories: \"dalvik\"").findAll(c).count(), "$preset: dalvik once")
            assertEquals(1, Regex("atrace_apps: ").findAll(c).count(), "$preset: one atrace_apps")
        }
        assertFalse("dalvik" in buildTraceConfig(TraceRecordOptions(preset = TracePreset.Battery), 34))
    }

    /**
     * Battery counters add wakelocks: kernel wakeup sources (ftrace), batterystats' (atrace "power", every app) and the
     * app wakelocks data source. With app tracing for one app and memory counters too, every category, event and
     * atrace_apps appears once.
     */
    @Test
    fun batteryCountersRecordWakelocks() {
        val battery = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Battery), 34)
        for (s in listOf(
            "ftrace_events: \"power/wakeup_source_activate\"", "ftrace_events: \"power/wakeup_source_deactivate\"",
            "atrace_categories: \"power\"", "atrace_apps: \"*\"", "name: \"android.app_wakelocks\"",
        )) {
            assertTrue(s in battery, s)
        }
        assertFalse("atrace_categories: \"gfx\"" in battery, "not all of app tracing")
        val alone = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Custom, sources = setOf(TraceSource.BatteryCounters)), 34)
        assertTrue("name: \"linux.ftrace\"" in alone && "power/wakeup_source_activate" in alone, "the ftrace block for it alone")
        assertFalse("sched/sched_switch" in alone)
        val rails = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Custom, sources = setOf(TraceSource.PowerRails)), 34)
        assertFalse("wakeup_source" in rails || "android.app_wakelocks" in rails || "linux.ftrace" in rails, "rails alone record no wakelocks")
        val all = buildTraceConfig(
            TraceRecordOptions(preset = TracePreset.Custom, sources = TraceSource.entries.toSet(), app = "com.x"), 34,
        )
        for (s in listOf("atrace_categories: \"dalvik\"", "atrace_categories: \"power\"", "power/wakeup_source_activate", "atrace_apps: ",
            "name: \"android.app_wakelocks\"", "name: \"linux.ftrace\"")) {
            assertEquals(1, Regex(Regex.escape(s)).findAll(all).count(), "$s once")
        }
        assertTrue("atrace_apps: \"com.x\"" in all, "app tracing keeps its app")
        assertFalse("android.app_wakelocks" in buildTraceConfig(TraceRecordOptions(), 34), "Scrolling records none")
    }

    @Test
    fun frameTimelineDroppedUnderSdk31() {
        val o = TraceRecordOptions()
        assertFalse("android.surfaceflinger.frametimeline" in buildTraceConfig(o, 30))
        assertTrue("android.surfaceflinger.frametimeline" in buildTraceConfig(o, 31))
        assertNotNull(TraceSource.FrameTimeline.unavailableReason(30))
        assertEquals(null, TraceSource.FrameTimeline.unavailableReason(31))
        assertEquals(null, TraceSource.Logcat.unavailableReason(28))
    }

    @Test
    fun heapSourcesTargetTheApp() {
        val o = TraceRecordOptions(preset = TracePreset.Custom, sources = setOf(TraceSource.JavaHeapDump, TraceSource.NativeHeap))
        val with = buildTraceConfig(o.copy(app = "com.x"), 34)
        assertTrue("android.java_hprof" in with)
        assertTrue("process_cmdline: \"com.x\"" in with)
        assertTrue("android.heapprofd" in with)
        val without = buildTraceConfig(o, 34)
        assertFalse("android.java_hprof" in without)
        assertFalse("android.heapprofd" in without)
    }

    @Test
    fun sourcesMapToDataSources() {
        val all = buildTraceConfig(TraceRecordOptions(preset = TracePreset.Custom, sources = TraceSource.entries.toSet(), app = "com.x"), 34)
        for (name in listOf("sched/sched_switch", "sched/sched_waking", "power/cpu_frequency", "power/cpu_idle", "linux.process_stats",
            "proc_stats_poll_ms: 1000", "linux.sys_stats", "android.log", "android.power", "collect_power_rails: true",
            "meminfo_counters: MEMINFO_MEM_FREE", "meminfo_counters: MEMINFO_MEM_AVAILABLE", "meminfo_counters: MEMINFO_CACHED",
            "meminfo_counters: MEMINFO_SWAP_FREE")) {
            assertTrue(name in all, name)
        }
        // Heap dumps are large: they go to buffer 0 (the chosen size), never the 4 MB one.
        for (ds in listOf("android.java_hprof", "android.heapprofd")) {
            assertTrue("name: \"$ds\"\n    target_buffer: 0" in all, ds)
        }
        assertTrue("android.power" !in buildTraceConfig(TraceRecordOptions(), 34))
    }

    /** Every preset records the CPU info, so the CPU tab can group cores by the trace's own clusters. */
    @Test
    fun everyPresetRecordsSystemInfo() {
        for (preset in TracePreset.entries) {
            for (sdk in listOf(28, 31, 34)) {
                val cfg = buildTraceConfig(TraceRecordOptions(preset = preset), sdk)
                assertTrue("name: \"linux.system_info\"\n    target_buffer: 1" in cfg, "$preset on $sdk")
            }
        }
    }

    @Test
    fun appMustBeAPackageName() {
        for (bad in listOf("com.x\"\n}", "a b", "com.x;rm", "")) {
            if (bad.isBlank()) {
                buildTraceConfig(TraceRecordOptions(app = bad), 34) // blank means no app
            } else {
                assertFailsWith<IllegalArgumentException>(bad) { buildTraceConfig(TraceRecordOptions(app = bad), 34) }
            }
        }
        buildTraceConfig(TraceRecordOptions(app = "com.android.settings_2"), 34)
    }

    @Test
    fun tabsFedBy() {
        assertEquals(setOf("Overview", "Trace info"), tabsFedBy(emptySet()))
        val t = tabsFedBy(TracePreset.Scrolling.sources)
        assertTrue(setOf("Overview", "Trace info", "Timeline", "Frames", "CPU", "Processes", "Logcat", "Slices", "SQL").all { it in t })
        assertFalse("Power" in t)
        assertTrue("Power" in tabsFedBy(setOf(TraceSource.BatteryCounters)))
        assertTrue("Memory" in tabsFedBy(setOf(TraceSource.MemoryCounters)))
    }

    /**
     * Local only: needs `-PtraceProcessor` (like TraceFactsRealTest) and an attached phone (ANDROID_SERIAL, else the first).
     * trace_processor_shell has no config check, so each preset's config is piped to `perfetto --txt -c -` on the phone for a
     * second; a parse error exits non-zero.
     */
    @Test
    fun configParsesWithRealPerfetto() {
        assumeTrue("no -PtraceProcessor", System.getProperty("scrcpyviewer.traceProcessor") != null)
        val devices = run(listOf("adb", "devices")).lines().drop(1).filter { it.endsWith("\tdevice") }.map { it.substringBefore('\t') }
        assumeTrue("no phone attached", devices.isNotEmpty())
        val serial = System.getenv("ANDROID_SERIAL")?.takeIf { it in devices } ?: devices.first()
        val sdk = run(listOf("adb", "-s", serial, "shell", "getprop", "ro.build.version.sdk")).trim().toInt()
        // Heap sources need an app: any installed package is enough for perfetto to accept the config.
        val app = "com.android.settings"
        val cases = TracePreset.entries.filter { it != TracePreset.Custom }.map { it.name to TraceRecordOptions(preset = it) } +
            ("HeapSources" to TraceRecordOptions(
                preset = TracePreset.Custom,
                sources = setOf(TraceSource.Logcat, TraceSource.JavaHeapDump, TraceSource.NativeHeap),
                app = app,
            ))
        for ((name, options) in cases) {
            val cfg = buildTraceConfig(options.copy(length = TraceLength.S5), sdk).replace("duration_ms: 5000", "duration_ms: 1000")
            val tmp = File.createTempFile("cfg", ".pbtx").apply { writeText(cfg); deleteOnExit() }
            val out = "/data/misc/perfetto-traces/scrcpy-vwr-test.perfetto-trace"
            val pbtx = "/data/local/tmp/scrcpy-vwr-test.pbtx"
            try {
                val push = run(listOf("adb", "-s", serial, "shell", "cat > $pbtx"), stdin = tmp)
                val r = run(listOf("adb", "-s", serial, "shell", "cat $pbtx | perfetto --txt -c - -o $out; echo EXIT=$?; ls -l $out"))
                println("REALPERFETTO $name: ${r.trim().replace('\n', ' ')}")
                assertTrue("EXIT=0" in r, "$name: $push $r")
            } finally {
                run(listOf("adb", "-s", serial, "shell", "rm -f $out $pbtx"))
            }
        }
    }

    private fun run(cmd: List<String>, stdin: File? = null): String {
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        if (stdin != null) pb.redirectInput(stdin)
        val p = pb.start()
        val watchdog = Thread {
            if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroyForcibly()
        }.apply { isDaemon = true; start() }
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        watchdog.interrupt()
        return text
    }
}
