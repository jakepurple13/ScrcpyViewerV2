package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.AlarmWakeups
import com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryData
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryLevelPoint
import com.programmersbox.scrcpyviewer.bugreport.sections.BatteryUse
import com.programmersbox.scrcpyviewer.bugreport.sections.HeatData
import com.programmersbox.scrcpyviewer.bugreport.sections.KeptAwakeData
import com.programmersbox.scrcpyviewer.bugreport.sections.MemoryData
import com.programmersbox.scrcpyviewer.bugreport.sections.MemoryKill
import com.programmersbox.scrcpyviewer.bugreport.sections.NetworkData
import com.programmersbox.scrcpyviewer.bugreport.sections.ProcessMemory
import com.programmersbox.scrcpyviewer.bugreport.sections.StorageData
import com.programmersbox.scrcpyviewer.bugreport.sections.ThermalSensor
import com.programmersbox.scrcpyviewer.bugreport.sections.WakeLock
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppsPartialNote
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppFilter
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.appFilterTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppsScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.BatteryChartTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.BatteryScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.HeatBarTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.HeatScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.KeptAwakeScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.KernelLogScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.KernelBootTag
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import com.programmersbox.scrcpyviewer.bugreport.sections.KernelLog
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MemoryScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NetworkScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StorageScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.formatKb
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.recentEvents
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.rememberBarGrowth
import androidx.compose.runtime.State
import androidx.compose.material3.MaterialTheme
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.MemoryLogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.WithLogcatWrap
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.FilterChipCheckTag
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Battery, Memory, Kept awake, Apps, Network, Storage, Heat and Kernel log screens inside a report window at
 * 360, 520, 700 and 1000 dp, one scene per width, read off the semantics tree. Motion is off: CI runners report
 * reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportSystemSectionsSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val hour = 3_600_000L
    private val start = 1_764_489_600_000L

    private val longLock = WakeLock(
        "com.example.shop",
        "*job*/com.example.shop/androidx.work.impl.background.systemjob.SystemJobService/sync-cart-items",
        41 * 60_000L,
    )

    private val battery = BatteryData(
        history = listOf(
            BatteryLevelPoint(start, 80, charging = true),
            // The unplug reading is on battery, as readBattery gives it (charging is read before the level).
            BatteryLevelPoint(start + hour, 100, charging = false),
            BatteryLevelPoint(start + 2 * hour, 93, charging = false),
            BatteryLevelPoint(start + 4 * hour, 70, charging = false),
            BatteryLevelPoint(start + 5 * hour, 62, charging = false),
        ),
        unpluggedAtMillis = start + hour,
        use = listOf(BatteryUse("u0a231", 42.5), BatteryUse("1000", 30.0), BatteryUse("u0a12", 27.5)),
    )
    private val memory = MemoryData(
        totalKb = 3_800_000, freeKb = 1_200_000,
        top = listOf(
            ProcessMemory("system_server", 312_000),
            ProcessMemory("com.google.android.apps.nexuslauncher", 142_000),
            ProcessMemory("com.example.shop", 120_000),
        ),
        kills = listOf(MemoryKill(start + hour, "com.sec.android.app.sbrowser", 182 * 1024)),
    )
    private val keptAwake = KeptAwakeData(
        sinceUnplugMillis = 4 * hour + 42 * 60_000L,
        wakeLocks = listOf(longLock, WakeLock("com.spotify.music", "PlaybackService:wakelock:playback", 9 * 60_000L)),
        alarms = listOf(AlarmWakeups("com.example.shop", 96), AlarmWakeups("com.google.android.gms", 54)),
    )
    private val apps = listOf(
        AppInfo("com.example.shop", "4.12.0", 4120, "2026-11-30 09:02:11", 34, debuggable = true, system = false),
        AppInfo("com.google.android.gms", "24.46.33", 244633, "2026-11-26 10:00:00", 35, debuggable = false, system = true),
    )
    private val network = NetworkData(
        current = "Wi-Fi Home-5G", privateDns = "opportunistic",
        events = (0 until 80).map { "11-30 11:%02d:00".format(it % 60) to "event number $it" },
        dataUse = listOf("uid 10231" to 84_000_000L, "uid 10155" to 612_000_000L),
    )
    private val storage = StorageData(
        usedBytes = 98_200_000_000, totalBytes = 128_000_000_000,
        categories = listOf("App" to 41_600_000_000, "Photos" to 33_000_000_000, "System" to 14_100_000_000),
        largestApps = listOf("com.google.android.youtube" to 3_800_000_000, "com.example.shop" to 412_000_000),
    )
    private val heat = HeatData(
        "none",
        listOf(ThermalSensor("CPU", 41.2, 75.0), ThermalSensor("battery", 31.0, null)),
        listOf("CoolingDevice{mValue=0, mType=0, mName=thermal-cpufreq-0}"),
    )
    private val kernel = listOf(
        "<6>[ 9910.03] healthd: battery l=63 v=3912 t=30.9 h=2 st=3",
        "<3>[ 9840.77] wlan: [E] hdd_tx_timeout: TX timeout, resetting queue",
    )

    private fun scene(
        width: Int,
        body: @Composable () -> Unit,
        wrap: LogcatWrap = MemoryLogcatWrap(),
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Battery,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { WithLogcatWrap(wrap) { body() } }
                        }
                    }
                }
            }
        })
        try {
            d.frames(120)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /**
     * Every visible text of six or more characters is inside the window and not squeezed: at least 40 px wide, or, for
     * a short value that is narrower in the platform's font ("3.8 GB" is 37 px on Windows), shown whole on one line at
     * its own width.
     */
    private fun SceneDriver.assertTextsFit(w: Int, what: String) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w $what: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) &&
                    layout.getLineEnd(0, visibleEnd = true) == layout.layoutInput.text.length &&
                    b.width >= natural - 0.5f,
                "$w $what: \"$t\" not squeezed (${b.width} px, needs $natural, ${layout.lineCount} lines)",
            )
        }
    }

    @Test
    fun aLongWakeLockNameShowsInFullOnItsOwnLines() {
        val label = "${longLock.app} · ${longLock.name}"
        assertTrue(longLock.name.length > 80)
        for (w in widths) scene(w, { KeptAwakeScreen(keptAwake) }) {
            val node = text(label).singleOrNull()
            assertTrue(node != null, "$w: the full wake lock name is one text")
            val layout = node.layout()
            assertTrue(!layout.hasVisualOverflow, "$w: never cut off")
            if (w == 360) assertTrue(layout.lineCount > 1, "360: the name wraps (${layout.lineCount} lines)")
            val value = text("41 min").single()
            assertTrue(value.bounds().top >= node.bounds().bottom - 0.5f, "$w: the name sits above its bar")
            assertTrue(text("Alarms that woke the phone").isNotEmpty(), "$w: the alarms")
            assertTextsFit(w, "kept awake")
        }
    }

    @Test
    fun theBatteryChartDrawsWithChargingShaded() {
        for (w in widths) scene(w, { BatteryScreen(battery) }) {
            val chart = nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == BatteryChartTag }
            assertTrue(chart != null && chart.size.width > 0 && chart.size.height > 0, "$w: the chart draws")
            assertTrue(chart.bounds().right <= w + 0.5f, "$w: the chart inside the window")
            assertTrue(text("Charging").isNotEmpty(), "$w: the charging legend")
            assertTrue(text("Share of app battery use since unplugged").isNotEmpty(), "$w: the use caption")
            assertTrue(text("u0a231").isNotEmpty(), "$w: the top app's bar")
            assertTextsFit(w, "battery")
        }
    }

    @Test
    fun appChipsFilter() {
        for (w in widths) scene(w, { AppsScreen(apps, search = "") }) {
            assertTrue(text("All 2").isNotEmpty(), "$w: All chip")
            assertTrue(text("System 1").isNotEmpty(), "$w: System chip")
            assertTrue(text("Debuggable 1").isNotEmpty(), "$w: Debuggable chip")
            assertTrue(text("com.google.android.gms").isNotEmpty(), "$w: system app listed under All")
            val chip = text("You installed 1").singleOrNull()
            assertTrue(chip != null, "$w: You installed chip")
            val tagged = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == appFilterTag(AppFilter.User) }
            tagged.config[SemanticsActions.OnClick].action!!.invoke()
            frames(60)
            assertTrue(text("com.google.android.gms").isEmpty(), "$w: the system app is hidden")
            assertTrue(text("com.example.shop").isNotEmpty(), "$w: your app stays")
            assertTrue(text("S").isNotEmpty(), "$w: the letter tile")
            assertTextsFit(w, "app chips")
        }
    }

    @Test
    fun appChipsAreTheThemesChips() {
        // The theme's FilterChip (the one that follows Glass, Soft and Retro) marks the selected chip with its check.
        scene(1000, { AppsScreen(apps, search = "") }) {
            assertEquals(1, nodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == FilterChipCheckTag }, "one check, on All")
        }
    }

    @Test
    fun debuggableChipHidesAtZero() {
        val none = apps.map { it.copy(debuggable = false) }
        for (w in widths) scene(w, { AppsScreen(none, search = "") }) {
            assertTrue(text("All 2").isNotEmpty(), "$w: All chip")
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == appFilterTag(AppFilter.Debuggable) }, "$w: no Debuggable chip")
        }
    }

    @Test
    fun batteryTilesShow() {
        val full = battery.copy(maxTempC = 31.2, screenOnMillis = 90 * 60_000L)
        val taken = start + 5 * hour
        for (w in widths) scene(w, { BatteryScreen(full, takenAtMillis = taken) }) {
            val on = text("On battery").single().bounds()
            val drain = text("Average drain").single().bounds()
            val hot = text("Hottest").single().bounds()
            val screen = text("Screen on").single().bounds()
            assertTrue(text("4 h 0 m").isNotEmpty(), "$w: time on battery")
            assertTrue(text("31.2 °C").isNotEmpty(), "$w: hottest")
            assertTrue(text("1 h 30 m").isNotEmpty(), "$w: screen on")
            assertTrue(text("9.5 %/h").isNotEmpty(), "$w: drain")
            if (w <= 520) {
                assertEquals(on.top, drain.top, 0.5f, "$w: first row")
                assertEquals(hot.top, screen.top, 0.5f, "$w: second row")
                assertTrue(hot.top > on.top, "$w: 2 x 2")
            } else if (w == 1000) {
                // At 700 the sidebar leaves the content under 520 dp, so the tiles are still 2 x 2 there.
                assertEquals(on.top, hot.top, 0.5f, "$w: one row")
                assertEquals(on.top, screen.top, 0.5f, "$w: one row")
            }
            assertTrue(on.right <= w + 0.5f && screen.right <= w + 0.5f, "$w: inside the window")
            assertTextsFit(w, "battery tiles")
        }
    }

    @Test
    fun batteryTilesShowADashForMissingValues() {
        val bare = BatteryData(emptyList(), null, emptyList())
        for (w in widths) scene(w, { BatteryScreen(bare) }) {
            assertTrue(text("Hottest").isNotEmpty(), "$w: Hottest tile")
            assertEquals(4, text("—").size, "$w: every missing value is a dash")
        }
    }

    @Test
    fun barsStackTheirLabelOnlyWhenNarrow() {
        for (w in widths) scene(w, { MemoryScreen(memory) }) {
            val label = text("system_server").single().bounds()
            val value = text("305 MB").single().bounds()
            if (w == 360) {
                assertTrue(value.top >= label.bottom - 0.5f, "360: the label above the bar")
            } else if (w == 1000) {
                assertTrue(value.top < label.bottom && value.bottom > label.top, "1000: the label beside the bar")
            }
            assertTrue(text("Apps closed for memory").isNotEmpty(), "$w: the kills")
            assertTextsFit(w, "memory")
        }
    }

    @Test
    fun ramBarShowsLegend() {
        val withBreakdown = memory.copy(usedKb = 1_522_294, cachedKb = 1_392_872, freeOnlyKb = 52_056)
        for (w in widths) scene(w, { MemoryScreen(withBreakdown) }) {
            assertTrue(text("Used ${formatKb(1_522_294)}").isNotEmpty(), "$w: used legend")
            assertTrue(text("Cached ${formatKb(1_392_872)}").isNotEmpty(), "$w: cached legend")
            assertTrue(text("Free ${formatKb(52_056)}").isNotEmpty(), "$w: free legend")
            assertTextsFit(w, "memory ram bar")
        }
    }

    @Test
    fun ramBarHiddenWithoutBreakdown() {
        for (w in widths) scene(w, { MemoryScreen(memory) }) {
            assertTrue(text("Used ${formatKb(1_522_294)}").isEmpty(), "$w: no legend")
        }
    }

    @Test
    fun appsShowTheirBadges() {
        for (w in widths) scene(w, { AppsScreen(apps, search = "") }) {
            assertTrue(text("DEBUG").isNotEmpty(), "$w: DEBUG badge")
            assertTrue(text("SYSTEM").isNotEmpty(), "$w: SYSTEM badge")
            assertTrue(text("com.example.shop").isNotEmpty(), "$w: the package")
            assertTrue(text(AppsPartialNote).isEmpty(), "$w: no note when every flag is known")
            assertTextsFit(w, "apps")
        }
    }

    @Test
    fun appsWithoutFlagsShowANoteNotBadges() {
        // From the checkin list: debuggable unknown, system known for one app only.
        val partial = listOf(
            AppInfo("com.example.shop", null, 4120, "2026-11-30 09:02:11", null, debuggable = null, system = null),
            AppInfo("android", null, 36, null, null, debuggable = null, system = true),
        )
        for (w in widths) scene(w, { AppsScreen(partial, search = "") }) {
            assertTrue(text(AppsPartialNote).isNotEmpty(), "$w: the note")
            assertTrue(text("DEBUG").isEmpty(), "$w: no DEBUG badge")
            assertTrue(text("SYSTEM").isNotEmpty(), "$w: a known SYSTEM badge stays")
            assertTrue(text("2 packages").isNotEmpty(), "$w: no 'you installed' count")
            assertTextsFit(w, "partial apps")
        }
    }

    @Test
    fun networkShowsOnlyTheNewestFiftyEvents() {
        val shown = recentEvents(network).map { it.second }
        assertEquals((79 downTo 30).map { "event number $it" }, shown, "the newest 50, newest first")
        scene(1000, { NetworkScreen(network) }) {
            assertTrue(text("event number 79").isNotEmpty(), "the newest event first")
            assertTrue(text("Recent events (newest 50)").isNotEmpty(), "says only the newest are shown")
        }
        for (w in widths) scene(w, { NetworkScreen(network) }) { assertTextsFit(w, "network") }
    }

    @Test
    fun networkTimelineDots() {
        for (w in listOf(360, 1000)) scene(w, { NetworkScreen(network) }) {
            val time = text("11:19:00").firstOrNull()
            assertTrue(time != null, "$w: a time")
            val event = text("event number 79").single()
            for (n in listOf(time, event)) {
                val b = n.bounds()
                assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: inside the window ($b)")
            }
            assertTrue(event.bounds().left > time.bounds().right, "$w: text after the time")
        }
    }

    @Test
    fun networkDayDividersSeparateDays() {
        val two = NetworkData(
            current = null, privateDns = null,
            events = listOf(
                "11-29 23:58:00" to "alpha old day",
                "11-30 00:02:00" to "bravo new day",
                "11-30 09:00:00" to "charlie new day",
                "oddtime" to "delta unparsed",
            ),
            dataUse = emptyList(),
        )
        for (w in listOf(360, 1000)) scene(w, { NetworkScreen(two) }) {
            // Newest first: delta (unparsed), charlie (first of Nov 30), bravo, alpha (first of Nov 29).
            val nov30 = text("Nov 30").single().bounds()
            val nov29 = text("Nov 29").single().bounds()
            fun top(label: String) = text(label).single().bounds().top
            assertTrue(nov30.top > top("delta unparsed"), "$w: Nov 30 below the unparsed row")
            assertTrue(nov30.bottom <= top("charlie new day") + 1f, "$w: Nov 30 above charlie")
            assertTrue(nov29.top > top("bravo new day"), "$w: Nov 29 below bravo")
            assertTrue(nov29.bottom <= top("alpha old day") + 1f, "$w: Nov 29 above alpha")
            assertTrue(text("oddtime").isNotEmpty(), "$w: the raw time of an unparsed event")
            for (n in nodes()) {
                val b = n.bounds()
                if (n.texts().isEmpty() || b.top > 700) continue
                assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: ${n.texts()} inside the window ($b)")
            }
        }
    }

    @Test
    fun kernelWrapButton() {
        val long = "<6>[ 1.0] " + "x".repeat(400)
        val wrap = MemoryLogcatWrap()
        scene(520, { KernelLogScreen(KernelLog(listOf(long), null), search = "") }, wrap) {
            fun button() = nodes().filter { n ->
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Soft wrap") == true
            }
            assertEquals(1, button().size, "the button is in the title row")
            val title = text("Kernel log").first().bounds()
            assertTrue(button().single().bounds().top < title.bottom + 4f, "in the title row")
            val off = text(long).single().layout().lineCount
            assertEquals(1, off, "without wrap a long line stays on one line")
            wrap.toggle()
            frames(60)
            assertTrue(text(long).single().layout().lineCount > 1, "with wrap it wraps")
        }
    }

    @Test
    fun kernelErrorLineColored() {
        var error = androidx.compose.ui.graphics.Color.Unspecified
        var warn = androidx.compose.ui.graphics.Color.Unspecified
        var onSurface = androidx.compose.ui.graphics.Color.Unspecified
        val lines = listOf("<3>[ 1.0] bad", "<4>[ 2.0] hmm", "<6>[ 3.0] fine")
        scene(520, {
            error = MaterialTheme.colorScheme.error
            warn = com.programmersbox.scrcpyviewer.ui.theme.warnColor()
            onSurface = MaterialTheme.colorScheme.onSurface
            KernelLogScreen(KernelLog(lines, null), search = "")
        }) {
            assertEquals(error, text(lines[0]).single().layout().layoutInput.style.color, "priority 3 is the error color")
            assertEquals(warn, text(lines[1]).single().layout().layoutInput.style.color, "priority 4 is the warn color")
            assertEquals(onSurface, text(lines[2]).single().layout().layoutInput.style.color, "others stay plain")
        }
    }

    @Test
    fun storageHeatAndKernelLogFitEveryWidth() {
        for (w in widths) {
            scene(w, { StorageScreen(storage) }) {
                assertTrue(text("Largest apps").isNotEmpty(), "$w: largest apps")
                assertTextsFit(w, "storage")
            }
            scene(w, { HeatScreen(heat) }) {
                assertTrue(text("Throttling starts at").isNotEmpty(), "$w: the throttling column")
                assertTrue(text("Cooling devices").isNotEmpty(), "$w: the cooling devices")
                assertTextsFit(w, "heat")
            }
            scene(w, { KernelLogScreen(KernelLog(kernel, null), search = "") }) {
                assertTrue(text(kernel[1]).isNotEmpty(), "$w: a kernel line")
            }
        }
    }

    @Test
    fun heatRowsShowBars() {
        for (w in listOf(360, 520, 700, 1000)) scene(w, { HeatScreen(heat) }) {
            assertTrue(text("CPU").isNotEmpty() && text("41.2 °C").isNotEmpty(), "$w: name and value")
            val bars = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == HeatBarTag }
            assertEquals(heat.sensors.size, bars.size, "$w: one bar per sensor")
            for (b in bars) {
                val r = b.bounds()
                assertTrue(r.left >= 0f && r.right <= w + 0.5f && r.width >= 40f, "$w: bar inside the window ($r)")
            }
            // Wide, the bar sits inline beside the name; narrow, it drops under the name.
            // The sidebar has a CPU section too: the sensor's name is the rightmost "CPU".
            val name = text("CPU").maxBy { it.bounds().left }.bounds()
            val first = bars.minBy { it.bounds().top }.bounds()
            if (w >= 700) assertTrue(first.top < name.bottom, "$w: bar inline ($first, name $name)")
            if (w == 360) assertTrue(first.top >= name.bottom, "$w: bar under the name ($first, name $name)")
            assertTextsFit(w, "heat bars")
        }
    }

    @Test
    fun repeatedUidsAndPackagesRenderWithoutCrashing() {
        val twice = battery.copy(use = listOf(BatteryUse("u0a231", 40.0), BatteryUse("u0a231", 35.0), BatteryUse("1000", 25.0)))
        scene(1000, { BatteryScreen(twice) }) {
            assertEquals(2, text("u0a231").size, "both u0a231 rows")
        }
        scene(1000, { AppsScreen(apps + apps.first(), search = "") }) {
            assertEquals(2, text("com.example.shop").size, "both com.example.shop rows")
        }
    }

    @Test
    fun barsGrowInOnceOrSnapUnderReducedMotion() {
        for (reduce in listOf(false, true)) onEdt {
            var grow: State<Float>? = null
            val d = SceneDriver(ImageComposeScene(400, 200, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides reduce) { grow = rememberBarGrowth() }
            })
            try {
                d.frames(4)
                val mid = grow!!.value
                if (reduce) assertEquals(1f, mid, "reduced motion: full at once")
                else assertTrue(mid > 0f && mid < 1f, "growing: $mid")
                d.frames(120)
                assertEquals(1f, grow!!.value, "settled")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun eachScreenSaysNotInThisReportWithoutData() {
        val screens: List<Pair<String, @Composable () -> Unit>> = listOf(
            "Battery" to { BatteryScreen(null) },
            "Memory" to { MemoryScreen(null) },
            "Kept awake" to { KeptAwakeScreen(null) },
            "Apps" to { AppsScreen(null, search = "") },
            "Network" to { NetworkScreen(null) },
            "Storage" to { StorageScreen(null) },
            "Heat" to { HeatScreen(null) },
            "Kernel log" to { KernelLogScreen(null, search = "") },
        )
        for ((name, body) in screens) scene(520, body) {
            assertEquals(1, text("Not in this report").size, "$name: Not in this report")
        }
    }

    private val previous = listOf(
        "[  536.85] charger: set tick time = 300",
        "[  537.01] TZDEV ERR TEECS_OpenSession: Failed to prepare session",
        "[  599.19] <1>.(1)[333:kpoc_charger][DISP]warn:skip because display is slept",
    )

    @Test
    fun kernelBootControlOnlyWithAPreviousBoot() {
        for (w in widths) {
            scene(w, { KernelLogScreen(KernelLog(kernel, previous), search = "") }) {
                val control = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == KernelBootTag }
                assertEquals(1, control.size, "$w: the This boot / Previous boot control")
                val b = control.single().bounds()
                assertTrue(b.left >= 0f && b.right <= w + 0.5f, "$w: the control is inside the window ($b)")
                assertTrue(text(kernel[1]).isNotEmpty(), "$w: this boot first")
                assertTrue(text(previous[0]).isEmpty(), "$w: not the previous boot yet")
            }
            scene(w, { KernelLogScreen(KernelLog(kernel, null), search = "") }) {
                assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == KernelBootTag }, "$w: no control")
            }
        }
    }

    @Test
    fun previousBootTabShowsItsLines() {
        scene(1000, { KernelLogScreen(KernelLog(kernel, previous), search = "") }) {
            val tab = nodes().first { n -> n.texts().contains("Previous boot") }
            val c = tab.bounds().center
            scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
            frames(60)
            assertTrue(text(previous[0]).isNotEmpty(), "the previous boot's lines")
            assertTrue(text(kernel[1]).isEmpty(), "this boot's lines gone")
            assertTrue(text("3 lines from the boot before this one").isNotEmpty(), "the subtitle follows")
        }
    }

    private fun SceneDriver.tap(label: String) {
        val c = nodes().first { n -> n.texts().any { it.startsWith(label) } }.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(60)
    }

    @Test
    fun searchingShowsEachBootsMatchCount() {
        scene(1000, { KernelLogScreen(KernelLog(kernel, previous), search = "session") }) {
            val expectedThis = kernel.count { it.contains("session", ignoreCase = true) }
            assertTrue(text("This boot · $expectedThis").isNotEmpty(), "this boot's count (${nodes().flatMap { it.texts() }})")
            assertTrue(text("Previous boot · 1").isNotEmpty(), "the previous boot's count")
        }
        scene(1000, { KernelLogScreen(KernelLog(kernel, previous), search = "") }) {
            assertTrue(text("This boot").isNotEmpty() && text("Previous boot").isNotEmpty(), "no counts without a search")
        }
    }

    @Test
    fun eachBootKeepsItsScroll() {
        val many = List(400) { "<6>[ $it.0] line $it" }
        scene(1000, { KernelLogScreen(KernelLog(many, previous), search = "") }) {
            fun firstShown() = nodes().filter { n -> n.texts().any { it.startsWith("<6>[") } && n.bounds().bottom > 0f }
                .minBy { it.bounds().top }.texts().first()
            val box = nodes().first { n -> n.texts().contains(many[0]) }.bounds().center
            repeat(10) {
                scene.sendPointerEvent(PointerEventType.Scroll, box, scrollDelta = Offset(0f, 10f), type = PointerType.Mouse)
                frames(5)
            }
            frames(30)
            val scrolled = firstShown()
            assertTrue(scrolled != many[0], "scrolled down ($scrolled)")
            tap("Previous boot")
            assertTrue(text(previous[0]).isNotEmpty(), "the previous boot shows")
            tap("This boot")
            assertEquals(scrolled, firstShown(), "this boot is where it was left")
        }
    }

    @Test
    fun previousBootLinesColoredByLevelWords() {
        var error = androidx.compose.ui.graphics.Color.Unspecified
        var warn = androidx.compose.ui.graphics.Color.Unspecified
        var onSurface = androidx.compose.ui.graphics.Color.Unspecified
        scene(520, {
            error = MaterialTheme.colorScheme.error
            warn = com.programmersbox.scrcpyviewer.ui.theme.warnColor()
            onSurface = MaterialTheme.colorScheme.onSurface
            KernelLogScreen(KernelLog(null, previous), search = "")
        }) {
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == KernelBootTag }, "only one boot: no control")
            assertEquals(onSurface, text(previous[0]).single().layout().layoutInput.style.color, "no level word stays plain")
            assertEquals(error, text(previous[1]).single().layout().layoutInput.style.color, "ERR / Failed is an error")
            assertEquals(warn, text(previous[2]).single().layout().layoutInput.style.color, "warn: is a warning")
        }
    }
}
