package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGrouping
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGroupingTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashChipTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.dayLabel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverviewFactsTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportInfo
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.overviewCardTag
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.ZipItem
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.FilesScreen
import com.programmersbox.scrcpyviewer.bugreport.sections.FileTree
import com.programmersbox.scrcpyviewer.bugreport.sections.decodeProtoTree
import com.programmersbox.scrcpyviewer.bugreport.sections.protoTree
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CouldNotReadFile
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenAsTree
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CloseTreeLabel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ProtoSchemaCaption
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MissingPartsTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NotInReport
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverviewScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PropertiesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.exceptionHead
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.propertyKeyText
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Overview, Crashes, Properties and Files screens inside a report window at 360, 520, 700 and 1000 dp, one scene
 * per width, read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportSectionsSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private val overview = Overview(
        deviceName = "Galaxy A15 5G", model = "SM-A156U1", software = "Android 14 · One UI 6.1",
        build = "UP1A.231005.007.A156U1UES3BXH1", securityPatch = "2024-08-01", uptime = "up 3 days",
        batteryLevel = 82, batteryTempC = 31.5, sdk = 34,
    )

    private val crashes = listOf(
        CrashEvent(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38, 2), "com.example.shop",
            "IllegalStateException: Fragment CartFragment not attached to a context.",
            listOf("java.lang.IllegalStateException: Fragment CartFragment not attached", "\tat com.example.shop.CartFragment.onResume(CartFragment.kt:141)"),
            CrashSource.MainText(120),
        ),
        CrashEvent(
            CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 40, 15), "com.example.shop",
            "Input dispatching timed out", listOf("\"main\" prio=5 tid=1 Blocked"), CrashSource.ZipEntry("FS/data/anr/anr_1"),
        ),
    )

    private val info = ReportInfo(LocalDateTime.of(2026, 11, 30, 14, 20), "bugreport-a15.zip", 12_400_000)

    private var sceneHeight = 700

    private fun scene(width: Int, section: ReportSection, body: @Composable () -> Unit, block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, sceneHeight, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(sceneHeight.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = section,
                                onSelect = {},
                                badges = mapOf(ReportSection.Crashes to SectionBadge.Count(2, alert = true)),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { body() }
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
    private fun SemanticsNode.inside(width: Int) = bounds().let {
        it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f && it.top >= -0.5f && it.bottom <= sceneHeight + 0.5f
    }

    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.textContaining(part: String) = nodes().filter { n -> n.texts().any { part in it } }
    private fun SceneDriver.tagged(tag: String) = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun SceneDriver.click(node: SemanticsNode) {
        val c = node.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(40)
    }

    @Composable
    private fun OverviewUnderTest(
        o: Overview = overview,
        onGo: (ReportSection) -> Unit = {},
        onCrashes: (CrashType) -> Unit = {},
        missing: Int = 0,
        onOpenHealth: () -> Unit = {},
    ) = OverviewScreen(
        o, info, crashes, memoryKills = 3, memoryLoading = false, missing = missing,
        onGo = onGo, onCrashes = onCrashes, onOpenHealth = onOpenHealth,
    )

    private val longFingerprint = "NUU/X6P_S/S6003LA:12/SP1A.210812.016/1722569137:userdebug/release-keys"

    private val fullOverview = overview.copy(
        fingerprint = longFingerprint, kernel = "4.19.191", baseband = "MOLY.LR12A.R3.MP.V218.3.P16", bootloader = null,
        carrier = "Verizon Wireless", verifiedBoot = "Green · locked", bootReason = "reboot",
        display = "720 × 1560 · 60 Hz", chip = "mt6761 · 8 cores",
    )

    @Test
    fun overviewBuildAndDeviceFactsAtEveryWidth() {
        sceneHeight = 2400
        for (w in widths) scene(w, ReportSection.Overview, { OverviewUnderTest(fullOverview) }) {
            val fingerprint = text(longFingerprint)
            assertTrue(fingerprint.size == 1 && fingerprint[0].inside(w), "$w: the fingerprint inside the window")
            val software = tagged(overviewCardTag("Software")).single().bounds()
            assertTrue(software.contains(fingerprint[0].bounds().center), "$w: the fingerprint is on the Software card")
            for (value in listOf("4.19.191", "MOLY.LR12A.R3.MP.V218.3.P16", "Green · locked", "mt6761 · 8 cores", "720 × 1560 · 60 Hz", "Verizon Wireless", "reboot")) {
                val n = text(value)
                assertTrue(n.isNotEmpty() && n.all { it.inside(w) && it.size.width >= 40 }, "$w: \"$value\" shown, not squeezed")
            }
            // Labels are short words: "not squeezed" means on one line, as tall as the one-word "SDK" label.
            val oneLine = text("SDK").single().size.height
            for (label in listOf("Fingerprint", "Kernel", "Baseband", "Bootloader", "Verified boot", "Chip", "Display", "Carrier", "Last boot reason")) {
                val n = text(label)
                assertTrue(n.isNotEmpty() && n.all { it.inside(w) && it.size.height <= oneLine }, "$w: \"$label\" shown on one line")
            }
            for (title in listOf("Device", "This report")) {
                val card = tagged(overviewCardTag(title)).single().bounds()
                val row = if (title == "Device") "Chip" else "Last boot reason"
                assertTrue(text(row).any { card.contains(it.bounds().center) }, "$w: \"$row\" is on the $title card")
            }
        }
        // At 360 the fingerprint wraps over more than one line instead of running out of its card.
        scene(360, ReportSection.Overview, { OverviewUnderTest(fullOverview) }) {
            val line = text("Kernel").single().size.height
            assertTrue(text(longFingerprint).single().size.height > line * 1.5f, "360: the fingerprint wraps")
        }
    }

    @Test
    fun missingPillOpensReportHealth() {
        sceneHeight = 2400
        for (w in widths) {
            var opened = 0
            scene(w, ReportSection.Overview, { OverviewUnderTest(missing = 5, onOpenHealth = { opened++ }) }) {
                val pill = tagged(MissingPartsTag)
                assertTrue(pill.size == 1 && pill[0].inside(w), "$w: the pill inside the window")
                assertTrue(text("5 parts missing").all { it.inside(w) && it.size.width >= 40 }, "$w: \"5 parts missing\"")
                assertTrue(text("5 parts missing").isNotEmpty(), "$w: the count shows")
                val found = text("Apps closed for memory").first().bounds()
                assertTrue(pill[0].bounds().top >= found.bottom, "$w: the pill sits under the found cards")
                click(pill[0])
                assertEquals(1, opened, "$w: the pill opens Report health")
            }
        }
        scene(700, ReportSection.Overview, { OverviewUnderTest(missing = 0) }) {
            assertTrue(tagged(MissingPartsTag).isEmpty(), "no pill when nothing is missing")
            assertTrue(textContaining("missing").isEmpty(), "no missing text")
        }
    }

    @Test
    fun overviewCardsAreInsideTheWindow() {
        // Tall enough that the cards stacked in one column at 360 all show without scrolling.
        sceneHeight = 1600
        for (w in widths) scene(w, ReportSection.Overview, { OverviewUnderTest() }) {
            for (label in listOf("App crash", "App not responding", "Native crashes", "Apps closed for memory")) {
                val n = text(label)
                assertTrue(n.isNotEmpty() && n.all { it.inside(w) }, "$w: \"$label\" card inside the window")
            }
            assertTrue(text("Galaxy A15 5G").any { it.inside(w) }, "$w: the device name")
            for (label in listOf("App crash", "Apps closed for memory")) {
                assertTrue(text(label).all { it.size.width >= 40 }, "$w: \"$label\" not squeezed")
            }
        }
    }

    @Test
    fun overviewShowsFourCards() {
        sceneHeight = 1600
        for (w in widths) scene(w, ReportSection.Overview, { OverviewUnderTest() }) {
            for (title in listOf("Device", "Software", "Battery", "This report")) {
                val card = tagged(overviewCardTag(title))
                assertTrue(card.size == 1 && card[0].inside(w), "$w: the \"$title\" card inside the window")
                val heading = text(title).filter { card[0].bounds().contains(it.bounds().center) }
                assertTrue(heading.isNotEmpty() && heading.all { it.size.width >= 40 }, "$w: \"$title\" shown, not squeezed")
            }
            assertTrue(text("SM-A156U1").any { it.inside(w) }, "$w: the model")
            assertTrue(text("Nov 30, 14:20").any { it.inside(w) }, "$w: when the report was taken")
            assertTrue(text("bugreport-a15.zip").any { it.inside(w) }, "$w: the zip's name")
            assertTrue(text("12 MB").any { it.inside(w) }, "$w: the zip's size")
        }
    }

    @Test
    fun overviewCardsOneColumnAt360() {
        sceneHeight = 1600
        scene(360, ReportSection.Overview, { OverviewUnderTest() }) {
            val device = tagged(overviewCardTag("Device")).single().bounds()
            val software = tagged(overviewCardTag("Software")).single().bounds()
            assertTrue(software.top >= device.bottom, "360: Software under Device: $device, $software")
        }
        scene(1000, ReportSection.Overview, { OverviewUnderTest() }) {
            val device = tagged(overviewCardTag("Device")).single().bounds()
            val software = tagged(overviewCardTag("Software")).single().bounds()
            assertEquals(device.top, software.top, 0.5f, "1000: side by side")
            assertTrue(software.left >= device.right, "1000: Software right of Device: $device, $software")
        }
    }

    @Test
    fun patchChipShowsAge() {
        scene(520, ReportSection.Overview, { OverviewUnderTest(overview.copy(securityPatch = "2026-04-01")) }) {
            assertTrue(text("7 months old").isNotEmpty(), "the patch's age")
        }
        scene(520, ReportSection.Overview, { OverviewUnderTest(overview.copy(securityPatch = null)) }) {
            assertTrue(textContaining("old").isEmpty() && text("This month").isEmpty(), "no chip without a patch")
        }
    }

    @Test
    fun aMissingFactShowsNotInReport() {
        val bare = overview.copy(model = null, software = null, build = null, securityPatch = null, uptime = null, batteryLevel = null, batteryTempC = null, sdk = null)
        sceneHeight = 1600
        scene(360, ReportSection.Overview, { OverviewUnderTest(bare) }) {
            for (title in listOf("Device", "Software", "Battery")) {
                assertTrue(tagged(overviewCardTag(title)).single().inside(360), "\"$title\" card stays")
            }
            assertTrue(text(NotInReport).size >= 3, "each empty card says so")
        }
    }

    @Test
    fun crashCardOpensFilteredCrashes() {
        sceneHeight = 1600 // the found cards sit under the fact cards
        var filtered: CrashType? = null
        var went: ReportSection? = null
        scene(1000, ReportSection.Overview, { OverviewUnderTest(onGo = { went = it }, onCrashes = { filtered = it }) }) {
            click(text("App crash").first())
            assertEquals(CrashType.Crash, filtered)
            click(text("App not responding").first())
            assertEquals(CrashType.Anr, filtered)
            assertEquals(null, went, "crash cards open Crashes through the filter")
        }
    }

    @Test
    fun theFactsGridHeightGlidesWhenItsColumnsChange() = onEdt {
        var width by mutableStateOf(700)
        val d = SceneDriver(ImageComposeScene(1000, 1200, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false) {
                    Surface {
                        Box(Modifier.width(width.dp).height(1200.dp)) {
                            OverviewUnderTest()
                        }
                    }
                }
            }
        })
        try {
            fun height() = d.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == OverviewFactsTag }.size.height
            d.frames(60)
            val old = height() // 2 columns: 2 rows
            width = 400 // 1 column: 4 rows
            d.frames(4)
            val mid = height()
            d.frames(120)
            val settled = height()
            assertTrue(settled > old, "more rows at 1 column: $old -> $settled")
            assertTrue(mid in (old + 1) until settled, "mid-flip the height is between: $old < $mid < $settled")
            d.frames(10)
            assertEquals(settled, height(), "settled")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun overviewCardsJumpToTheirSection() {
        sceneHeight = 1600 // the found cards sit under the fact cards
        var went: ReportSection? = null
        scene(1000, ReportSection.Overview, { OverviewUnderTest(onGo = { went = it }) }) {
            click(text("Apps closed for memory").first())
            assertEquals(ReportSection.Memory, went)
        }
    }

    /** Crashes with its filter and grouping held here, as the window's view model holds them. */
    @Composable
    private fun CrashesUnderTest(
        list: List<CrashEvent>,
        filter: CrashType? = null,
        grouping: CrashGrouping = CrashGrouping.Time,
        search: String = "",
    ) {
        var f by remember { mutableStateOf(filter) }
        var g by remember { mutableStateOf(grouping) }
        CrashesScreen(
            list, search, f, { f = it }, g, { g = it },
            onCopy = {}, onShowInLogcat = {}, onOpen = {},
        )
    }

    private fun event(
        type: CrashType,
        at: LocalDateTime,
        pkg: String = "com.example.shop",
        message: String = "IllegalStateException: Fragment CartFragment not attached to a context.",
        trace: List<String> = listOf("java.lang.IllegalStateException: Fragment CartFragment not attached", "\tat com.example.shop.CartFragment.onResume(CartFragment.kt:141)"),
    ) = CrashEvent(type, at, pkg, message, trace, CrashSource.MainText(0))

    @Test
    fun crashChipsShowCounts() {
        val mixed = (1..3).map { event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 10, it), message = "IllegalStateException: shop $it") } +
            event(CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 0), pkg = "com.example.maps", message = "Input dispatching timed out", trace = emptyList())
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(mixed) }) {
            assertTrue(text("All 4").any { it.inside(w) }, "$w: All with its count")
            assertTrue(tagged(crashChipTag(CrashType.Native)).isEmpty(), "$w: no Native chip without native crashes")
            val crash = tagged(crashChipTag(CrashType.Crash)).single()
            val anr = tagged(crashChipTag(CrashType.Anr)).single()
            assertTrue(crash.inside(w) && anr.inside(w), "$w: the type chips inside the window")
            if (w >= 520) {
                assertTrue(text("Crash 3").isNotEmpty() && text("ANR 1").isNotEmpty(), "$w: type chips with words")
            } else {
                assertTrue(text("Crash 3").isEmpty() && text("ANR 1").isEmpty(), "$w: no words under 520")
                assertTrue(text("3").isNotEmpty() && text("1").isNotEmpty(), "$w: the counts stay")
            }
            val grouping = tagged(CrashGroupingTag)
            assertTrue(grouping.isNotEmpty() && grouping.all { it.inside(w) }, "$w: the grouping control inside the window")
            click(anr)
            assertTrue(textContaining("shop 1").isEmpty(), "$w: the ANR chip hides crashes")
            assertTrue(textContaining("Input dispatching timed out").isNotEmpty(), "$w: the ANR stays")
        }
    }

    @Test
    fun crashFilterHidesOtherTypes() {
        val list = listOf(
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38)),
            event(CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 40), pkg = "com.example.maps", message = "Input dispatching timed out", trace = emptyList()),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(list, filter = CrashType.Anr) }) {
            assertTrue(text("com.example.maps").any { it.inside(w) }, "$w: the ANR card shows")
            assertTrue(text("com.example.shop").isEmpty(), "$w: the crash card hides")
        }
    }

    @Test
    fun noCrashesKeepsMessage() {
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(emptyList()) }) {
            assertTrue(text("No crashes, ANRs or native crashes in this report.").any { it.inside(w) }, "$w: the empty message")
        }
    }

    @Test
    fun dayLabelReadsWeekdayMonthDay() {
        assertEquals("Mon, Nov 30", dayLabel(LocalDateTime.of(2026, 11, 30, 9, 0)))
    }

    @Test
    fun byTimeShowsDayHeaders() {
        val list = listOf(
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 29, 22, 0), message = "IllegalStateException: older"),
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 8, 0), message = "IllegalStateException: newer"),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(list) }) {
            val today = text("Mon, Nov 30").single()
            val yesterday = text("Sun, Nov 29").single()
            val newer = textContaining("newer").single()
            val older = textContaining("older").single()
            assertTrue(today.bounds().top < newer.bounds().top, "$w: Nov 30 heads its crash")
            assertTrue(newer.bounds().top < yesterday.bounds().top, "$w: newest day first")
            assertTrue(yesterday.bounds().top < older.bounds().top, "$w: Nov 29 heads its crash")
        }
    }

    @Test
    fun byAppGroupsUnderHeader() {
        val list = listOf(
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38), message = "IllegalStateException: shop newer"),
            event(CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 40), pkg = "com.example.maps", message = "Input dispatching timed out", trace = emptyList()),
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 29, 9, 0), message = "IllegalStateException: shop older"),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(list, grouping = CrashGrouping.App) }) {
            val maps = text("com.example.maps").single()
            val shop = text("com.example.shop").single()
            val anr = textContaining("Input dispatching").single()
            val newer = textContaining("shop newer").single()
            val older = textContaining("shop older").single()
            assertTrue(maps.bounds().top < anr.bounds().top && anr.bounds().top < shop.bounds().top, "$w: the newest app first, its card under it")
            assertTrue(shop.bounds().top < newer.bounds().top && newer.bounds().top < older.bounds().top, "$w: the app's cards under it, newest first")
            assertTrue(text("2 crash").isNotEmpty() && text("1 ANR").isNotEmpty(), "$w: the headers count by type")
            assertTrue(listOf(maps, shop, anr, newer, older).all { it.inside(w) }, "$w: headers and cards inside the window")
        }
    }

    @Test
    fun byAppHeaderHighlightsTheSearch() {
        val list = listOf(
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38)),
            event(CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 40), pkg = "com.example.maps", message = "Input dispatching timed out", trace = emptyList()),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(list, grouping = CrashGrouping.App, search = "maps") }) {
            val header = text("com.example.maps").single().config[SemanticsProperties.Text].single()
            val hits = header.spanStyles.filter { it.item.background != Color.Unspecified }
            assertEquals(listOf(12 to 16), hits.map { it.start to it.end }, "$w: the match in the package is highlighted")
        }
    }

    @Test
    fun bareExceptionNameIsTheHead() {
        assertEquals("NullPointerException", exceptionHead("NullPointerException"))
        assertEquals("java.lang.NullPointerException", exceptionHead("java.lang.NullPointerException"))
        assertEquals("IllegalStateException", exceptionHead("IllegalStateException: not attached"))
        assertEquals(null, exceptionHead("Input dispatching timed out"))
        assertEquals(null, exceptionHead(""))
    }

    @Test
    fun expandedTraceShowsBlocks() {
        val e = event(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38),
            message = "RuntimeException: Unable to start activity",
            trace = listOf(
                "Process: com.example.shop, PID: 8812",
                "java.lang.RuntimeException: Unable to start activity",
                "\tat android.app.ActivityThread.a(ActivityThread.java:1)",
                "\tat android.app.ActivityThread.b(ActivityThread.java:2)",
                "\tat android.os.Handler.dispatch(Handler.java:3)",
                "Caused by: java.lang.NullPointerException: Attempt to invoke",
                "\tat com.example.shop.Cart.parse(Cart.kt:41)",
            ),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(listOf(e)) }) {
            click(textContaining("Unable to start activity").first())
            assertTrue(text("Exception").any { it.inside(w) }, "$w: the Exception block")
            assertTrue(text("Caused by").any { it.inside(w) }, "$w: the Caused by block")
            assertTrue(textContaining("Cart.kt:41").any { it.inside(w) }, "$w: the own frame shows")
            assertTrue(textContaining("Handler.java:3").isEmpty(), "$w: framework frames folded")
            val fold = text("3 framework frames").single()
            assertTrue(fold.inside(w), "$w: the fold row inside the window")
            click(fold)
            assertTrue(textContaining("Handler.java:3").any { it.inside(w) }, "$w: the fold opens")
        }
    }

    @Test
    fun aSearchMatchOpensItsFold() {
        val e = event(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38),
            trace = listOf(
                "java.lang.IllegalStateException: no",
                "\tat android.app.A.a(A.java:1)",
                "\tat android.app.B.b(B.java:2)",
                "\tat android.os.Handler.dispatch(Handler.java:3)",
            ),
        )
        scene(1000, ReportSection.Crashes, { CrashesUnderTest(listOf(e), search = "Handler.dispatch") }) {
            click(textContaining("not attached").first())
            assertTrue(textContaining("Handler.java:3").isNotEmpty(), "the matching run is open")
        }
    }

    @Test
    fun repeatsStaySeparate() {
        val list = listOf(
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38)),
            event(CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 39)),
        )
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(list) }) {
            assertEquals(2, textContaining("not attached to a context").size, "$w: one card per crash")
        }
    }

    @Test
    fun aCrashCardExpandsToShowItsTrace() {
        for (w in widths) scene(w, ReportSection.Crashes, { CrashesUnderTest(crashes) }) {
            assertTrue(textContaining("CartFragment.kt:141").isEmpty(), "$w: collapsed at first")
            val header = textContaining("not attached to a context").first()
            assertTrue(header.inside(w), "$w: the message inside the window")
            click(header)
            val trace = textContaining("CartFragment.kt:141")
            assertTrue(trace.isNotEmpty() && trace.all { it.inside(w) }, "$w: the trace shows")
            assertTrue(text("Open in raw text").any { it.inside(w) }, "$w: the open action stays")
        }
    }

    private val groupedProps = mapOf(
        "ro.build.version.sdk" to "34", "ro.build.id" to "UP1A", "ro.build.type" to "user",
        "persist.sys.timezone" to "Europe/Paris", "persist.sys.language" to "en", "persist.sys.locale" to "en-US",
    )

    @Test
    fun propertiesHideRowsWithoutAMatch() {
        for (w in widths) {
            scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "", onCopy = { _, _ -> }) }) {
                assertTrue(textContaining("ro.build.id").isNotEmpty(), "$w: open group rows show without a search")
            }
            scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "sdk", onCopy = { _, _ -> }) }) {
                assertTrue(textContaining("ro.build.version.sdk").any { it.inside(w) }, "$w: the match shows")
                assertTrue(textContaining("ro.build.id").isEmpty(), "$w: the id row hides")
                assertTrue(textContaining("persist.sys.timezone").isEmpty(), "$w: the timezone row hides")
            }
        }
    }

    @Test
    fun groupsCollapseAndOpen() {
        for (w in widths) scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "", onCopy = { _, _ -> }) }) {
            assertTrue(textContaining("persist.sys.timezone").isEmpty(), "$w: persist.sys rows hidden at first")
            click(text("persist.sys.*").first())
            assertTrue(textContaining("persist.sys.timezone").any { it.inside(w) }, "$w: the header opens the group")
            click(text("persist.sys.*").first())
            assertTrue(textContaining("persist.sys.timezone").isEmpty(), "$w: and closes it again")
        }
    }

    @Test
    fun groupHeaderShowsPrefixStar() {
        for (w in widths) scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "", onCopy = { _, _ -> }) }) {
            assertTrue(text("ro.build.*").any { it.inside(w) }, "$w: the ro.build header")
            assertTrue(text("persist.sys.*").any { it.inside(w) }, "$w: the persist.sys header")
        }
    }

    @Test
    fun keyPrefixIsDimmedBeforeTheMatch() {
        val dim = Color(0x80123456)
        val match = Color(0xFFFFEE00)
        val t = propertyKeyText("ro.build.version.sdk", "ro.build", "build.v", match, dim)
        assertEquals("ro.build.version.sdk", t.text)
        val dims = t.spanStyles.filter { it.item.color == dim }
        assertEquals(listOf(0 to 9), dims.map { it.start to it.end }, "\"ro.build.\" dimmed")
        val hits = t.spanStyles.filter { it.item.background == match }
        assertEquals(listOf(3 to 10), hits.map { it.start to it.end }, "the match")
        assertTrue(t.spanStyles.indexOf(dims.single()) < t.spanStyles.indexOf(hits.single()), "dim goes under the highlight")
        // The Other group has no prefix to dim.
        assertTrue(propertyKeyText("ro.build.id", null, "", match, dim).spanStyles.isEmpty(), "Other: plain")
    }

    @Test
    fun searchOpensMatchingGroups() {
        for (w in widths) {
            scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "timezone", onCopy = { _, _ -> }) }) {
                assertTrue(textContaining("Europe/Paris").any { it.inside(w) }, "$w: the closed group opens for a match")
            }
        }
    }

    @Test
    fun copyButtonOnHover() {
        for (w in widths) {
            val copied = mutableListOf<Pair<String, String>>()
            scene(w, ReportSection.Properties, { PropertiesScreen(groupedProps, search = "", onCopy = { k, v -> copied += k to v }) }) {
                fun copyButtons() = nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Copy value") == true }
                assertTrue(copyButtons().isEmpty(), "$w: no copy button until hover")
                val row = textContaining("ro.build.id").first()
                scene.sendPointerEvent(PointerEventType.Move, row.bounds().center, type = PointerType.Mouse)
                frames(40)
                val b = copyButtons()
                assertEquals(1, b.size, "$w: one copy button on the hovered row")
                assertTrue(b.single().inside(w), "$w: the button is inside the window")
                click(b.single())
                assertEquals(listOf("ro.build.id" to "UP1A"), copied, "$w: copies the row")
            }
        }
    }

    @Test
    fun filesOfferOpenForTextAndRevealForOthers() {
        val items = listOf(ZipItem("bugreport-x.txt", 12_000_000), ZipItem("FS/data/misc/trace.pb", 2048))
        for (w in widths) scene(w, ReportSection.Files, {
            FilesScreen(items, search = "", revealLabel = "Show in Finder", onOpen = {}, onReveal = {}, treeFor = { FileTree.Empty })
        }) {
            assertTrue(text("Open").any { it.inside(w) }, "$w: Open on the text file")
            val reveal = nodes().filter { n ->
                (n.texts().contains("Show in Finder") ||
                    n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Show in Finder") == true) && n.inside(w)
            }
            assertTrue(reveal.isNotEmpty(), "$w: Show in Finder on the other file")
            assertTrue(textContaining("bugreport-x.txt").all { it.size.width >= 40 }, "$w: the name not squeezed")
        }
    }

    // Field 1 "hello"; field 2 a message of field 1 = 7 and field 2 "inner".
    private val protoBytes = byteArrayOf(0x0A, 0x05) + "hello".toByteArray() + byteArrayOf(0x12, 0x09, 0x08, 0x07, 0x12, 0x05) + "inner".toByteArray()

    private fun SceneDriver.labelled(label: String) = nodes().filter { n ->
        n.texts().contains(label) || n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    }

    @Test
    fun filesOfferOpenAsTreeForProtoDumpsAndWindows() {
        val items = listOf(
            ZipItem("bugreport-x.txt", 12_000_000), ZipItem("proto/activity.proto", 4096),
            ZipItem("visible_windows.zip", 2048), ZipItem("FS/data/misc/trace.pb", 2048),
        )
        for (w in widths) scene(w, ReportSection.Files, {
            FilesScreen(items, search = "", revealLabel = "Show in Finder", onOpen = {}, onReveal = {}, treeFor = { FileTree.Empty })
        }) {
            assertEquals(2, labelled(OpenAsTree).count { it.inside(w) }, "$w: Open as tree on the proto dump and the windows")
            assertEquals(1, labelled("Show in Finder").count { it.inside(w) }, "$w: Show in Finder only on the .pb")
        }
    }

    @Test
    fun aProtoDumpOpensAsATreeAtEveryWidth() {
        val items = listOf(ZipItem("proto/activity.proto", 4096), ZipItem("proto/bad.proto", 3))
        for (w in widths) {
            val asked = mutableListOf<String>()
            scene(w, ReportSection.Files, {
                FilesScreen(items, search = "", revealLabel = "Show in Finder", onOpen = {}, onReveal = {}, treeFor = { name ->
                    asked += name
                    if (name.endsWith("bad.proto")) protoTree(byteArrayOf(0x0A, 0x7F)) else FileTree.Proto(decodeProtoTree(protoBytes))
                })
            }) {
                assertTrue(labelled(CloseTreeLabel).isEmpty() && labelled("Back to list").isEmpty(), "$w: the list alone")
                click(labelled(OpenAsTree).first { it.inside(w) })
                assertEquals(listOf("proto/activity.proto"), asked, "$w: asks for the file once")
                val hello = text("\"hello\"").single()
                assertTrue(hello.inside(w), "$w: the first field's value is inside the window")
                assertTrue(text(ProtoSchemaCaption).single().inside(w), "$w: the schema caption")
                assertTrue(text("field 2").single().inside(w), "$w: the message row")
                assertTrue(text("\"inner\"").isEmpty(), "$w: a message starts closed")
                if (w < 840) {
                    assertTrue(labelled("Back to list").any { it.inside(w) }, "$w: pushed over the list, with Back")
                    assertTrue(labelled(CloseTreeLabel).isEmpty(), "$w: Back closes it, no close button")
                } else {
                    assertTrue(labelled(CloseTreeLabel).any { it.inside(w) }, "$w: beside the list, with a close button")
                }
                click(text("field 2").single())
                assertTrue(text("\"inner\"").single().inside(w), "$w: the open message shows its fields")
                assertTextsSqueezedNone(w)
                click(labelled(if (w < 840) "Back to list" else CloseTreeLabel).first { it.inside(w) })
                frames(60)
                assertTrue(text("\"hello\"").isEmpty(), "$w: closed, the tree is gone")
                click(labelled(OpenAsTree).last { it.inside(w) })
                assertTrue(text(CouldNotReadFile).single().inside(w), "$w: a corrupt file says it can't be read")
            }
        }
    }

    @Test
    fun filesFillTheWidthUntilATreeOpens() {
        val items = listOf(ZipItem("proto/activity.proto", 4096), ZipItem("proto/power.proto", 4096))
        fun SceneDriver.treeButtonRight() = labelled(OpenAsTree).filter { it.inside(1000) }.maxOf { it.bounds().right }
        scene(1000, ReportSection.Files, {
            FilesScreen(items, search = "", revealLabel = "Show in Finder", onOpen = {}, onReveal = {}, treeFor = { FileTree.Proto(decodeProtoTree(protoBytes)) })
        }) {
            frames(30)
            val full = treeButtonRight()
            assertTrue(full > 800f, "no tree open: the list spans the section ($full)")
            assertTrue(text("\"hello\"").isEmpty(), "no tree beside it")
            click(labelled(OpenAsTree).first { it.inside(1000) })
            frames(60)
            assertTrue(text("\"hello\"").single().inside(1000), "the tree opens")
            val narrowed = treeButtonRight()
            assertTrue(narrowed < 600f, "two panes: the list narrows beside the tree ($narrowed)")
            assertTrue(labelled("Back to list").isEmpty(), "two panes: no Back")
            click(labelled(CloseTreeLabel).first { it.inside(1000) })
            frames(60)
            assertTrue(text("\"hello\"").isEmpty(), "closed")
            assertEquals(full, treeButtonRight(), 0.5f, "the list spans the section again")
            // Open again: the tree comes back beside the list.
            click(labelled(OpenAsTree).last { it.inside(1000) })
            frames(60)
            assertTrue(text("\"hello\"").single().inside(1000), "opens again")
        }
    }

    /** No visible text of six or more characters squeezed: at least 40 px wide, or shown whole on one line. */
    private fun SceneDriver.assertTextsSqueezedNone(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            if (t.length < 6 || !n.inside(w) || n.size.width >= 40) continue
            val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
            val layout = out.singleOrNull()
            assertTrue(
                layout != null && layout.lineCount == 1 && !layout.isLineEllipsized(0) &&
                    n.size.width >= layout.multiParagraph.intrinsics.maxIntrinsicWidth - 0.5f,
                "$w: \"$t\" squeezed to ${n.size.width} px",
            )
        }
    }
}
