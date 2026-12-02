package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineCompactHeaderTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineLaneHeight
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelinePinnedTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineListTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelinePlotPad
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineStripTag
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Timeline section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching
 * window size), read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TimelineSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val zone = ZoneId.systemDefault()
    private fun at(h: Int, m: Int): LocalDateTime = LocalDateTime.of(2026, 12, 1, h, m)
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    private val crash = CrashEvent(
        CrashType.Crash, at(3, 30), "com.example.shop", "IllegalStateException: not attached", emptyList(),
        CrashSource.MainText(0),
    )

    /** One hour, 03:00 to 04:00; the middle third (03:20 to 03:40) holds Low memory, the crash and Battery 80%. */
    private val data = TimelineData(
        events = listOf(
            TimelineEvent(ms(at(3, 0)), TimelineLane.Screen, "Screen on", ""),
            TimelineEvent(ms(at(3, 15)), TimelineLane.AppsEnded, "com.example.notes", "Killed (empty #17)"),
            TimelineEvent(ms(at(3, 25)), TimelineLane.Warnings, "Low memory", "12 processes running", hot = true),
            TimelineEvent(ms(at(3, 30)), TimelineLane.Crashes, crash.pkg, crash.message, hot = true, crash = crash),
            TimelineEvent(ms(at(3, 35)), TimelineLane.Battery, "Battery 80%", "On battery"),
            TimelineEvent(ms(at(3, 45)), TimelineLane.Screen, "Screen off", ""),
            TimelineEvent(ms(at(4, 0)), TimelineLane.Report, "Report taken", ""),
        ),
        startMillis = ms(at(3, 0)),
        endMillis = ms(at(4, 0)),
        before = emptyList(),
    )

    private fun scene(
        width: Int,
        data: TimelineData? = this.data,
        height: Int = 700,
        onOpenCrash: (CrashEvent) -> Unit = {},
        reduceMotion: Boolean = true,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Timeline,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { TimelineScreen(data, "", onOpenCrash) }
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
    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.allTexts(): List<String> = texts() + children.flatMap { it.allTexts() }
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.strip() = nodes().singleOrNull { it.tag() == TimelineStripTag }
    private fun SceneDriver.list() = nodes().single { it.tag() == TimelineListTag }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** The clickable node (a row or a chip) whose texts include one starting with [prefix]. */
    private fun SceneDriver.clickable(prefix: String) =
        nodes().filter { SemanticsActions.OnClick in it.config && it.allTexts().any { t -> t.startsWith(prefix) } }

    private fun SceneDriver.click(prefix: String) {
        clickable(prefix).last().config[SemanticsActions.OnClick].action!!.invoke()
        frames(60)
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    /** The plot's x for [millis]: the strip node is the plot, inset by [TimelinePlotPad] on each side. */
    private fun SceneDriver.xOf(millis: Long): Float {
        val b = assertNotNull(strip()).bounds()
        val pad = TimelinePlotPad.value
        return b.left + pad + (b.width - 2 * pad) * (millis - data.startMillis) / (data.endMillis - data.startMillis)
    }

    /** The y of [lane]'s centre; every lane of [data] has events, so they are all shown, in order. */
    private fun SceneDriver.yOf(lane: TimelineLane): Float =
        assertNotNull(strip()).bounds().top + TimelineLaneHeight.value * (lane.ordinal + 0.5f)

    /** Rows in the list, by their title, top to bottom. */
    private fun SceneDriver.rowTitles(): List<String> {
        val listBounds = list().bounds()
        val titles = data.events.map { it.title }.toSet()
        return nodes().filter { n -> n.texts().any { it in titles } && n.bounds().top >= listBounds.top }
            .sortedBy { it.bounds().top }.map { it.texts().first() }
    }

    @Test
    fun stripAndListAt360To1000() {
        for (w in widths) scene(w) {
            val strip = assertNotNull(strip(), "$w: the strip").bounds()
            assertTrue(strip.left >= -0.5f && strip.right <= w + 0.5f, "$w: the strip inside the window ($strip)")
            assertTrue(strip.width >= 200f, "$w: the plot keeps 200 dp (${strip.width})")
            assertEquals("Report taken", rowTitles().firstOrNull(), "$w: the newest event first")
            assertTrue(text("7 of 7 events").isNotEmpty(), "$w: the list header")
            assertTextsFit(w)
        }
    }

    /** [data] with many events, so the list scrolls. */
    private val long = data.copy(
        events = (data.events + (1..60).map {
            TimelineEvent(ms(at(3, 0)) + it * 30_000L, TimelineLane.Battery, "Extra $it", "")
        }).sortedBy { it.atMillis },
    )

    private fun SceneDriver.scrollListBy(px: Float) {
        list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, px)
        frames(30)
    }

    @Test
    fun stripStaysPinnedWhileListScrolls() {
        for (w in widths) scene(w, data = long) {
            assertTrue(text("Report taken").isNotEmpty(), "$w: first row to start")
            scrollListBy(600f)
            val first = assertNotNull(strip(), "$w: the strip after a scroll").bounds()
            scrollListBy(1500f)
            val strip = assertNotNull(strip(), "$w: the strip far down").bounds()
            assertTrue(kotlin.math.abs(strip.top - first.top) <= 1f, "$w: same top (${strip.top} vs ${first.top})")
            assertTrue(strip.top >= 0f && strip.bottom <= 700f, "$w: the strip inside the window ($strip)")
            assertTrue(text("Report taken").isEmpty(), "$w: the first row scrolled out of view")
        }
    }

    @Test
    fun shortWindowKeepsThreeRowsVisible() {
        scene(360, height = 400, data = long) {
            scrollListBy(1500f)
            val strip = assertNotNull(strip()).bounds()
            val rows = nodes().filter { n ->
                n.texts().any { it.startsWith("Extra ") } && n.bounds().top >= strip.bottom && n.bounds().bottom <= 400f
            }
            assertTrue(rows.size >= 3, "at least 3 rows below the pinned block (${rows.size}, strip $strip)")
        }
    }

    private fun SceneDriver.compact() = nodes().singleOrNull { it.tag() == TimelineCompactHeaderTag }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun SceneDriver.key(key: Key) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            scene.sendKeyEvent(KeyEvent(key = key, type = type))
            frame()
        }
    }

    /** Events from before the log: two crashes. */
    private val before = listOf(
        TimelineEvent(ms(LocalDateTime.of(2026, 11, 29, 10, 0)), TimelineLane.Crashes, "com.example.old", ""),
        TimelineEvent(ms(LocalDateTime.of(2026, 11, 29, 11, 0)), TimelineLane.Crashes, "com.example.old", ""),
    )
    private val noteLine = "Crashes & ANRs: 2 com.example.old at Nov 29 11:00"

    @Test
    fun compactLineAppearsOnceScrolled() {
        for (w in widths) scene(w, data = long.copy(before = before)) {
            assertTrue(compact() == null, "$w: no compact line at the top")
            scrollListBy(1500f)
            val line = assertNotNull(compact(), "$w: the compact line once scrolled").bounds()
            assertTrue(line.left >= -0.5f && line.right <= w + 0.5f && line.top >= 0f, "$w: inside the window ($line)")
            assertEquals(28f, line.height, 0.5f, "$w: 28 dp tall")
            val strip = assertNotNull(strip()).bounds()
            assertTrue(line.bottom <= strip.top + 0.5f, "$w: above the strip ($line, $strip)")
            assertTrue(text("Timeline").any { it.bounds().top >= line.top - 0.5f && it.bounds().bottom <= line.bottom + 0.5f }, "$w: the title")
            assertTrue(text("Dec 1 03:00 – 04:00").isNotEmpty(), "$w: the range")
            assertTrue(text("Before the log · 2").isNotEmpty(), "$w: the pill")
            assertTextsFit(w)
        }
    }

    @Test
    fun compactLineHidesAtTop() {
        scene(520, data = long) {
            scrollListBy(1500f)
            assertNotNull(compact(), "shown once scrolled")
            scrollListBy(-5000f)
            assertTrue(compact() == null, "gone at the top")
            assertTrue(text("Timeline").isNotEmpty(), "the full title back")
        }
    }

    @Test
    fun beforePillOpensNote() {
        scene(700, data = long.copy(before = before)) {
            scrollListBy(1500f)
            assertTrue(text(noteLine).isEmpty(), "the note scrolled away")
            click("Before the log · 2")
            assertTrue(text(noteLine).isNotEmpty(), "the popup shows the note")
            assertTrue(text("Before the log starts").isNotEmpty(), "with its heading")
            key(Key.Escape)
            frames(30)
            assertTrue(text(noteLine).isEmpty(), "Esc closes it")
        }
        scene(700, data = long) {
            scrollListBy(1500f)
            assertNotNull(compact(), "the compact line")
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Before the log") } }, "no pill without before events")
        }
    }

    @Test
    fun compactLineAnimatesWithMotion() {
        scene(700, data = long, reduceMotion = false) {
            list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, 1500f)
            val heights = List(10) { frame(); compact()?.bounds()?.height ?: 0f }
            assertTrue(heights.any { it > 0f && it < 28f }, "height strictly between 0 and 28 mid-animation ($heights)")
            frames(60)
            assertEquals(28f, assertNotNull(compact()).bounds().height, 0.5f, "settled")
            list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, -5000f)
            frames(60)
            assertTrue(compact() == null, "closed at the top")
        }
    }

    @Test
    fun laneLabelsBecomeDotsUnder520() {
        scene(360) { assertTrue(text("App processes ended").none { it.bounds().width > 0f }, "no lane labels at 360") }
        for (w in listOf(520, 1000)) scene(w) {
            val strip = assertNotNull(strip()).bounds()
            val label = text("App processes ended").singleOrNull { it.bounds().right <= strip.left + 0.5f }
            assertNotNull(label, "$w: the lane label beside the plot")
        }
    }

    @Test
    fun laneChipHidesItsEvents() {
        scene(1000) {
            assertTrue(text("Screen on").isNotEmpty(), "Screen on to start")
            click("Screen 2")
            assertTrue(text("Screen on").isEmpty(), "Screen rows hidden")
            assertTrue(text("5 of 7 events").isNotEmpty(), "the header counts them out")
            click("Screen 2")
            assertTrue(text("Screen on").isNotEmpty(), "Screen rows back")
        }
    }

    private fun SceneDriver.dragMiddleThird() {
        val b = assertNotNull(strip()).bounds()
        val pad = TimelinePlotPad.value
        val inner = b.width - 2 * pad
        drag(b.left + pad + inner / 3f, b.left + pad + inner * 2f / 3f, y = b.top + TimelineLaneHeight.value * 0.5f)
    }

    private fun SceneDriver.assertMiddleThirdSelected(w: Int) {
        assertTrue(text("3 of 7 events").isNotEmpty(), "$w: header (${nodes().flatMap { it.texts() }.filter { "events" in it }})")
        assertTrue(text("Clear range").isNotEmpty(), "$w: Clear range shown")
        // Newest first; a narrow window may show only the first of them without scrolling.
        val rows = rowTitles()
        assertTrue(rows.size >= 2, "$w: rows shown ($rows)")
        assertEquals(listOf("Battery 80%", crash.pkg, "Low memory").take(rows.size), rows, "$w: only rows inside the range")
    }

    @Test
    fun dragSelectsRangeAndFiltersList() {
        scene(1000) {
            assertTrue(text("Clear range").isEmpty(), "no Clear range before a drag")
            dragMiddleThird()
            assertMiddleThirdSelected(1000)
            click("Clear range")
            assertTrue(text("7 of 7 events").isNotEmpty(), "every event again")
            assertTrue(text("Clear range").isEmpty(), "Clear range gone")
        }
    }

    @Test
    fun dragWithMotionFadesRowsAndSettles() {
        scene(1000, reduceMotion = false) {
            dragMiddleThird()
            frames(60)
            assertMiddleThirdSelected(1000)
            assertTrue(text("Screen on").isEmpty(), "rows outside the range faded out")
        }
    }

    @Test
    fun dragAt360MapsToTimes() {
        scene(360) {
            dragMiddleThird()
            assertMiddleThirdSelected(360)
        }
    }

    @Test
    fun hoverDotHighlightsRow() {
        scene(1000) {
            fun highlighted() = nodes().filter {
                it.config.getOrNull(SemanticsProperties.Selected) == true && crash.pkg in it.allTexts()
            }
            assertTrue(highlighted().isEmpty(), "no row lit before hovering")
            val dot = Offset(xOf(data.events[3].atMillis), yOf(TimelineLane.Crashes))
            scene.sendPointerEvent(PointerEventType.Move, dot, type = PointerType.Mouse)
            frames(30)
            assertEquals(1, highlighted().size, "the crash row lit")
            scene.sendPointerEvent(PointerEventType.Move, Offset(dot.x, 690f), type = PointerType.Mouse)
            frames(30)
            assertTrue(highlighted().isEmpty(), "unlit when the pointer leaves the dot")
        }
    }

    /** [data] plus a Battery reading each minute, so "Reading 10" starts off screen with a dozen rows under it. */
    private val readings = data.copy(
        events = (data.events + (1..59).map { TimelineEvent(ms(at(3, 0)) + it * 60_000L, TimelineLane.Battery, "Reading $it", "") })
            .sortedBy { it.atMillis },
    )

    private fun SceneDriver.clickAt(at: Offset) {
        scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary)
        frame()
        scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
    }

    /** The "Reading 10" dot (03:10, outside the middle third, with about a dozen rows under its row). */
    private fun SceneDriver.targetDot() = Offset(xOf(ms(at(3, 10))), yOf(TimelineLane.Battery))

    /** The "Reading 10" title's top, minus the pinned block's bottom; null while the row is off screen. */
    private fun SceneDriver.targetBelowPin(): Float? {
        val pinned = nodes().single { it.tag() == TimelinePinnedTag }.bounds()
        val row = text("Reading 10").firstOrNull()?.bounds() ?: return null
        return row.top - pinned.bottom
    }

    private fun SceneDriver.targetLit() = nodes().any {
        it.config.getOrNull(SemanticsProperties.Selected) == true && "Reading 10" in it.allTexts()
    }

    @Test
    fun clickingADotScrollsToItsRow() {
        for (w in widths) scene(w, data = readings) {
            assertEquals(null, targetBelowPin(), "$w: Reading 10 starts off screen")
            clickAt(targetDot())
            frames(30)
            val gap = assertNotNull(targetBelowPin(), "$w: Reading 10 scrolled into view")
            assertTrue(gap in 0f..12f, "$w: Reading 10 just under the pinned block ($gap px)")
            assertTrue(targetLit(), "$w: the row lit")
            // Off the strip and the list, so hover lights nothing.
            scene.sendPointerEvent(PointerEventType.Move, Offset(2f, 2f), type = PointerType.Mouse)
            frames(90)
            assertTrue(!targetLit(), "$w: unlit after a second")
            assertTrue(text("Clear range").isEmpty(), "$w: a click is not a range")
        }
    }

    @Test
    fun clickingADotWithMotionGlidesThenSettles() {
        scene(1000, data = readings, reduceMotion = false) {
            val before = list().bounds()
            clickAt(targetDot())
            frames(3)
            assertTrue(targetBelowPin() == null || targetBelowPin()!! > 20f, "mid-scroll, not there yet")
            frames(90)
            val gap = assertNotNull(targetBelowPin(), "settled on Reading 10")
            assertTrue(gap in 0f..12f, "settled just under the pinned block ($gap px, list $before)")
        }
    }

    @Test
    fun clickingADotOutsideTheRangeClearsIt() {
        scene(1000, data = readings) {
            dragMiddleThird()
            assertTrue(text("Clear range").isNotEmpty(), "a range is selected")
            clickAt(targetDot())
            frames(30)
            assertTrue(text("Clear range").isEmpty(), "the range cleared")
            val gap = assertNotNull(targetBelowPin(), "Reading 10 scrolled into view")
            assertTrue(gap in 0f..12f, "Reading 10 just under the pinned block ($gap px)")
        }
    }

    @Test
    fun crashRowOpensCrashes() {
        var opened: CrashEvent? = null
        scene(1000, onOpenCrash = { opened = it }) {
            click(crash.pkg)
        }
        assertEquals(crash, opened)
    }

    @Test
    fun beforeNoteShown() {
        val tombstone = TimelineEvent(
            ms(LocalDateTime.of(2026, 11, 30, 6, 46)), TimelineLane.Warnings, "SYSTEM_TOMBSTONE_PROTO", "",
        )
        val crashes = (1..6).map { i ->
            TimelineEvent(ms(LocalDateTime.of(2026, 11, 29, 10, i)), TimelineLane.Crashes, "com.example.app$i", "")
        } + TimelineEvent(ms(LocalDateTime.of(2026, 11, 29, 11, 0)), TimelineLane.Crashes, "com.example.app1", "")
        val tombstones = List(32) { tombstone.copy(atMillis = tombstone.atMillis - it * 60_000L) }
        for (w in widths) scene(w, data.copy(before = (crashes + tombstones).sortedBy { it.atMillis })) {
            val lines = listOf(
                "Before the log starts",
                "Crashes & ANRs: 2 com.example.app1 at Nov 29 11:00, 1 com.example.app2 at Nov 29 10:02, " +
                    "1 com.example.app3 at Nov 29 10:03, 1 com.example.app4 at Nov 29 10:04, 2 more",
                "System warnings: 32 SYSTEM_TOMBSTONE_PROTO at Nov 30 06:46",
            )
            for (line in lines) {
                assertTrue(
                    text(line).isNotEmpty(),
                    "$w: \"$line\" (${nodes().flatMap { it.texts() }.filter { "Before" in it || ": " in it }})",
                )
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun rowsShowTheDateWhenTheSpanCrossesMidnight() {
        val evening = ms(LocalDateTime.of(2026, 11, 30, 18, 43, 0))
        val night = TimelineData(
            listOf(
                TimelineEvent(evening, TimelineLane.Screen, "Screen on", ""),
                TimelineEvent(ms(LocalDateTime.of(2026, 12, 1, 3, 42, 1)), TimelineLane.Screen, "Screen off", ""),
                TimelineEvent(ms(LocalDateTime.of(2026, 12, 1, 4, 6, 31)), TimelineLane.Report, "Report taken", ""),
            ),
            evening, ms(LocalDateTime.of(2026, 12, 1, 4, 6, 31)), emptyList(),
        )
        for (w in widths) scene(w, night) {
            for (t in listOf("Nov 30 18:43:00", "Dec 1 03:42:01", "Dec 1 04:06:31")) {
                assertTrue(text(t).isNotEmpty(), "$w: \"$t\" on its row")
            }
            assertTextsFit(w)
        }
        // One day: only the clock.
        scene(700) {
            assertTrue(text("03:15:00").isNotEmpty(), "the clock time alone")
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Dec 1 03:15") } }, "no date")
        }
    }

    @Test
    fun noEventsSaysNothingHasATime() {
        val none = TimelineData(emptyList(), 0L, 0L, emptyList())
        for (w in widths) scene(w, none) {
            assertTrue(text("Nothing in this report has a time.").isNotEmpty(), "$w: the line")
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Only the report time") } }, "$w: not the report-time line")
            assertTrue(strip() == null, "$w: no strip")
        }
    }

    @Test
    fun aLoneOtherEventStillGetsAStrip() {
        val boot = TimelineData(
            listOf(TimelineEvent(ms(at(3, 0)), TimelineLane.Report, "Phone started", "")),
            ms(at(3, 0)), ms(at(3, 0)), emptyList(),
        )
        scene(700, boot) {
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Only the report time") } })
            assertTrue(text("Phone started").isNotEmpty())
        }
    }

    @Test
    fun emptyTimelineExplains() {
        val only = TimelineData(
            listOf(TimelineEvent(ms(at(4, 0)), TimelineLane.Report, "Report taken", "")),
            ms(at(4, 0)), ms(at(4, 0)), emptyList(),
        )
        for (w in widths) scene(w, only) {
            assertTrue(
                nodes().any { n -> n.texts().any { it.startsWith("Only the report time is known") } },
                "$w: the explanation",
            )
            assertTrue(strip() == null, "$w: no empty strip")
            assertTextsFit(w)
        }
    }

    @Test
    fun missingTimelineSaysNotInReport() {
        scene(700, data = null) { assertTrue(text("Not in this report").isNotEmpty()) }
    }
}
