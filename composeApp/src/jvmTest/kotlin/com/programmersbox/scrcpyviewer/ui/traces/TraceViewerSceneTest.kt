package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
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
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadFailedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineCanvasTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineShownWindow
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.UpdateTitle
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.traces.tabs.NoDataCard
import com.programmersbox.scrcpyviewer.ui.traces.tabs.tabScene
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/**
 * A processor answering the Overview and Trace info queries for a 1 s trace (see [FakeTimelineSource]). Its sources
 * light every tab: scheduling, frames, logcat, memory and battery counters (both the source check and the Power tab's).
 */
private class FakeFactsQueries : TraceQueries {
    override val version: String = "v59.1"
    private fun rows(vararg body: List<Any?>) = QueryRows(listOf("a", "b", "c", "d"), body.toList())
    private val none = QueryRows(listOf("x"), emptyList())

    override suspend fun query(sql: String): QueryRows = when {
        "count(*)" in sql && "actual_frame_timeline_slice" in sql -> rows(listOf(120L, 7L))
        "actual_frame_timeline_slice" in sql && "ORDER BY dur DESC" in sql -> rows(listOf(500 * MS, 48 * MS))
        "s.depth = 0" in sql -> rows(listOf(200 * MS, 90 * MS, "inflate", "com.example"))
        "android_startup_opinionated_breakdown" in sql -> rows(listOf("Bind application", 200 * MS), listOf("Activity start", 120 * MS))
        "android_startups" in sql -> rows(listOf(1L, "com.example", 420 * MS, "cold"))
        "SELECT 1 FROM sched_slice" in sql -> rows(listOf(1L))
        "SELECT 1 FROM actual_frame_timeline_slice" in sql -> rows(listOf(1L))
        "SELECT 1 FROM android_logs" in sql -> rows(listOf(1L))
        "SELECT 1 FROM process_counter_track" in sql -> rows(listOf(1L))
        "SELECT 1 FROM counter_track WHERE name" in sql && "batt." in sql -> rows(listOf(1L))
        "FROM metadata" in sql -> rows(
            listOf("android_device_manufacturer", "Samsung", null),
            listOf("android_build_fingerprint", "samsung/a15/a15:16", null),
            listOf("android_sdk_version", null, 36L),
            listOf("trace_config_pbtxt", "buffers { size_kb: 65536 }", null),
        )
        "FROM stats" in sql -> rows(listOf("traced_buf_chunks_discarded", 3L, "data_loss"))
        "trace_bounds" in sql -> rows(listOf(0L, 1_000 * MS))
        else -> none
    }

    override fun close() = Unit
}

private class FakeHandle(initial: TraceLoad) : TraceHandle {
    override val key: TraceKey = TraceKey.File(Path.of("/tmp/a15.perfetto-trace"))
    override val state = MutableStateFlow(initial)
    var keeps = 0
    var releases = 0
    override fun keepInstalled() {
        keeps++
    }

    override fun release() {
        releases++
    }
}

/**
 * The shared trace viewer at 360, 520, 700 and 1000 dp (one scene per width), read off the semantics tree. Motion is
 * off unless a test turns it on: CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceViewerSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 900
    private val source = FakeTimelineSource()
    private val queries = FakeFactsQueries()
    private val loaded = LoadedTrace(
        queries, TraceTimeline(queries::query), source.bounds, source.cpuList, source.trackList, hasJank = true,
        TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
    )
    private val header = TraceHeader("Galaxy A15 · Default", "Samsung · Android 16 · 1.0 s · 38.4 MB · today")

    private class Calls {
        val log = mutableListOf<String>()
    }

    private fun scene(
        width: Int,
        handle: FakeHandle = FakeHandle(TraceLoad.Ready(loaded)),
        tool: FakeTraceTool = FakeTraceTool(initial = ToolState.NotDownloaded),
        reduce: Boolean = true,
        calls: Calls = Calls(),
        newWindow: Boolean = true,
        boxWidth: androidx.compose.runtime.MutableState<Int>? = null,
        snackbar: SnackbarHostState? = null,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(
                    LocalReduceMotion provides reduce, LocalWindowInfo provides info, LocalSnackbarHostState provides snackbar,
                ) {
                    Surface {
                        Box(Modifier.width((boxWidth?.value ?: width).dp).height(height.dp)) {
                            TraceViewer(
                                handle = handle, header = header, tool = tool,
                                onOpenInPerfetto = { calls.log += "perfetto" }, perfetto = PerfettoOpen.Idle(),
                                menu = TraceViewerMenu(
                                    onReveal = { calls.log += "reveal" }, onShare = { calls.log += "share" },
                                    onCopyPath = { calls.log += "copy" }, onClose = { calls.log += "close" },
                                ),
                                onOpenInNewWindow = if (newWindow) ({ calls.log += "window" }) else null,
                            )
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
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
    private fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)

    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.described(label: String) = nodes().filter { label in it.described() }
    private fun SceneDriver.tagged(tag: String) = nodes().filter { it.tag() == tag }

    private fun SceneDriver.click(label: String) {
        val target = (text(label) + described(label)).first().bounds()
        val node = nodes().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    private val tabLabels = TraceTab.entries.map { it.label }.toSet()

    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > height || b.bottom < 0) continue
            // The tab row scrolls sideways: a tab's label may sit past the edge.
            if (t !in tabLabels) assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    private fun SceneDriver.assertInside(label: String, w: Int) {
        val b = (text(label) + described(label)).first().bounds()
        assertTrue(b.left >= -0.5f && b.right <= w + 0.5f && b.top >= 0f && b.bottom <= height + 0.5f, "$w: \"$label\" inside ($b)")
    }

    /** The tab content's offset from the switcher's left edge, or null while it isn't placed. */
    private fun SceneDriver.contentOffset(tab: TraceTab): Float? {
        val box = tagged(TraceViewerContentTag).singleOrNull()?.bounds() ?: return null
        val page = tagged(traceTabTag(tab)).singleOrNull()?.bounds() ?: return null
        return page.left - box.left
    }

    @Test
    fun readyShowsOverviewTabsAndHeader() {
        for (w in widths) scene(w) {
            assertTrue(text(header.name).isNotEmpty(), "$w: name")
            assertTrue(text(header.meta).isNotEmpty(), "$w: meta")
            for (tab in TraceTab.entries) assertTrue(text(tab.label).isNotEmpty(), "$w: tab ${tab.label}")
            assertTrue(tagged(traceTabTag(TraceTab.Overview)).isNotEmpty(), "$w: Overview open first")
            assertTrue(text(WhatStandsOutTitle).isNotEmpty(), "$w: stand-outs heading")
            assertTrue(text("7 of 120").isNotEmpty(), "$w: janky frames value")
            assertTrue(text(standOutTitle(com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind.ColdStart)).isNotEmpty(), "$w: cold start card")
            assertTrue(text("Bind application").isNotEmpty(), "$w: startup phase bar")
            assertTrue(text(sourceLabel(com.programmersbox.scrcpyviewer.bugreport.trace.DataSource.Scheduling)).isNotEmpty(), "$w: present source")
            assertTrue(text(sourceLabel(com.programmersbox.scrcpyviewer.bugreport.trace.DataSource.JavaHeap)).isNotEmpty(), "$w: missing source")
            assertInside(OpenInPerfettoText, w)
            assertInside(TraceMenuText, w)
            assertTextsFit(w)
        }
    }

    @Test
    fun overviewCardsStackUnder520() {
        fun SceneDriver.lefts() = listOf(
            standOutTitle(com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind.JankyFrames),
            standOutTitle(com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind.LongestMainThreadBlock),
        ).map { text(it).first().bounds().left }
        scene(360) { lefts().let { assertEquals(it[0], it[1], "one column at 360") } }
        scene(1000) { lefts().let { assertTrue(it[1] > it[0], "side by side at 1000: $it") } }
    }

    @Test
    fun traceInfoShowsFactsAndConfig() {
        for (w in widths) scene(w) {
            click(TraceTab.Info.label)
            frames(60)
            assertTrue(tagged(traceTabTag(TraceTab.Info)).isNotEmpty(), "$w: Info open")
            assertTrue(text("Samsung").isNotEmpty(), "$w: device")
            assertTrue(text("samsung/a15/a15:16").isNotEmpty(), "$w: build")
            assertTrue(text("buffers { size_kb: 65536 }").isNotEmpty(), "$w: config")
            assertTrue(text("Copy").isNotEmpty(), "$w: copy config")
            assertTextsFit(w)
        }
    }

    @Test
    fun tabSwitchSlidesThenSettles() {
        scene(1000, reduce = false) {
            click(TraceTab.Info.label)
            val offsets = mutableListOf<Float>()
            repeat(60) {
                frame()
                contentOffset(TraceTab.Info)?.let { offsets += it }
            }
            // The new tab enters from the right (later in tab order): strictly between its start offset and 0.
            val slide = 36f
            assertTrue(offsets.any { it > 0.5f && it < slide - 0.5f }, "mid-slide: $offsets")
            assertEquals(0f, offsets.last(), 0.5f, "settles: $offsets")
        }
    }

    @Test
    fun reduceMotionFades() {
        scene(1000, reduce = true) {
            click(TraceTab.Info.label)
            val offsets = mutableListOf<Float>()
            repeat(30) {
                frame()
                contentOffset(TraceTab.Info)?.let { offsets += it }
            }
            assertTrue(offsets.isNotEmpty(), "Info shown")
            assertTrue(offsets.all { abs(it) <= 0.5f }, "no slide under reduce motion: $offsets")
        }
    }

    /** Review Focus 1: a file that isn't a trace ends in the processor's message, not an endless read. */
    @Test
    fun failedShowsMessage() {
        val message = "Failed to parse trace: unknown format"
        for (w in widths) scene(w, handle = FakeHandle(TraceLoad.Failed(message))) {
            assertTrue(text(ReadFailedTitle).isNotEmpty(), "$w: error title")
            assertTrue(text(message).isNotEmpty(), "$w: message")
            assertTrue(text(TraceTab.Overview.label).isEmpty(), "$w: no tabs")
            assertTextsFit(w)
        }
    }

    @Test
    fun readingShowsBytes() {
        for (w in widths) scene(w, handle = FakeHandle(TraceLoad.Reading(12_000_000))) {
            assertTrue(text(ReadTitle).isNotEmpty(), "$w: reading title")
            assertTrue(nodes().any { n -> n.texts().any { "12.0" in it && "MB" in it } }, "$w: bytes read")
            assertTextsFit(w)
        }
    }

    @Test
    fun waitingShowsToolCard() {
        for (w in widths) scene(w, handle = FakeHandle(TraceLoad.WaitingForTool)) {
            assertTrue(text(AskTitle).isNotEmpty(), "$w: ask card")
            assertInside("Download and open", w)
            assertTextsFit(w)
        }
        val tool = FakeTraceTool(initial = ToolState.NotDownloaded)
        scene(1000, handle = FakeHandle(TraceLoad.WaitingForTool), tool = tool) {
            click("Download and open")
            frames(10)
            assertEquals(1, tool.downloads, "the app-wide download")
        }
    }

    @Test
    fun cancelShowsCanceledSnackbar() {
        val tool = FakeTraceTool(initial = ToolState.NotDownloaded)
        val snackbar = SnackbarHostState()
        scene(1000, handle = FakeHandle(TraceLoad.WaitingForTool), tool = tool, snackbar = snackbar) {
            click("Download and open")
            frames(10)
            assertTrue(text("Cancel").isNotEmpty(), "the download card offers Cancel")
            click("Cancel")
            frames(10)
            assertEquals(1, tool.cancels)
            assertEquals(DownloadCanceledText, snackbar.currentSnackbarData?.visuals?.message)
            assertTrue(text(AskTitle).isNotEmpty(), "asks again")
        }
    }

    /** RF5: two views wait on one tool; Cancel in one toasts only there, and the other goes back to asking. */
    @Test
    fun cancelToastsOnlyInThatView() = onEdt {
        val tool = FakeTraceTool(initial = ToolState.NotDownloaded)
        val first = SnackbarHostState()
        val second = SnackbarHostState()
        val w = 1000
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(w, height)
        }
        @androidx.compose.runtime.Composable
        fun view(snackbar: SnackbarHostState) {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
                Box(Modifier.width(w.dp).height((height / 2).dp)) {
                    TraceViewer(
                        handle = FakeHandle(TraceLoad.WaitingForTool), header = header, tool = tool,
                        onOpenInPerfetto = {}, perfetto = PerfettoOpen.Idle(),
                        menu = TraceViewerMenu(onReveal = null, onShare = null, onCopyPath = null, onClose = {}),
                    )
                }
            }
        }
        val d = SceneDriver(ImageComposeScene(w, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        androidx.compose.foundation.layout.Column {
                            view(first)
                            view(second)
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            // The top view starts the download; the bottom one follows it, started elsewhere (no Cancel there).
            d.click("Download and open")
            d.frames(10)
            assertEquals(1, tool.downloads)
            assertEquals(1, d.text("Cancel").size, "only the view that started it can cancel")
            d.click("Cancel")
            d.frames(10)
            assertEquals(DownloadCanceledText, first.currentSnackbarData?.visuals?.message, "the toast in the view that canceled")
            assertEquals(null, second.currentSnackbarData, "no toast in the other view")
            assertEquals(2, d.text(AskTitle).size, "both views ask again")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun updateAvailableKeepsInstalled() {
        val build = FakeTraceTool().build!!
        val old = ToolState.Ready(Path.of("/tools/v58.0/trace_processor_shell"), "v58.0", 1L)
        val handle = FakeHandle(TraceLoad.WaitingForTool)
        scene(1000, handle = handle, tool = FakeTraceTool(initial = ToolState.UpdateAvailable(old, build))) {
            assertTrue(text(UpdateTitle).isNotEmpty(), "update card")
            click("Open with v58.0")
            frames(5)
            assertEquals(1, handle.keeps)
        }
    }

    @Test
    fun standOutJumpsToTimeline() {
        scene(1000) {
            click(standOutTitle(com.programmersbox.scrcpyviewer.bugreport.trace.StandOutKind.JankyFrames))
            frames(90)
            assertTrue(tagged(traceTabTag(TraceTab.Timeline)).isNotEmpty(), "Timeline open")
            val shown = tagged(TimelineCanvasTag).single().config[TimelineShownWindow]
            assertEquals(250.0 * MS, shown.first, MS.toDouble(), "starts 250 ms before")
            assertEquals(750.0 * MS, shown.second, MS.toDouble(), "ends 250 ms after")
        }
    }

    @Test
    fun noOpenInNewWindowWhenNull() {
        scene(1000, newWindow = false) {
            assertTrue(text(OpenInNewWindowText).isEmpty() && described(OpenInNewWindowText).isEmpty())
        }
        val calls = Calls()
        scene(1000, calls = calls) {
            click(OpenInNewWindowText)
            frames(5)
            assertEquals(listOf("window"), calls.log)
        }
    }

    @Test
    fun narrowHeaderDropsLabels() {
        scene(360) {
            assertTrue(text(OpenInPerfettoText).isEmpty(), "no label at 360")
            assertTrue(described(OpenInPerfettoText).isNotEmpty(), "described at 360")
            assertTrue(described(OpenInNewWindowText).isNotEmpty(), "described at 360")
            assertInside(OpenInPerfettoText, 360)
            assertInside(OpenInNewWindowText, 360)
            assertTextsFit(360)
        }
        scene(1000) {
            assertTrue(text(OpenInPerfettoText).isNotEmpty(), "label at 1000")
            assertTrue(text(OpenInNewWindowText).isNotEmpty(), "label at 1000")
        }
    }

    /** Dragging the width without a label flip: the header buttons land in the same frame, no glide behind it. */
    @Test
    fun headerFollowsADragAtOnce() {
        val box = androidx.compose.runtime.mutableStateOf(900)
        scene(1000, reduce = false, boxWidth = box) {
            frames(30)
            for (w in listOf(860, 800, 740, 680, 640)) {
                box.value = w
                frame()
                val now = (text(OpenInPerfettoText) + described(OpenInPerfettoText)).first().bounds()
                frames(60)
                val settled = (text(OpenInPerfettoText) + described(OpenInPerfettoText)).first().bounds()
                assertEquals(settled.left, now.left, 0.5f, "$w: in place the same frame")
                assertEquals(settled.width, now.width, 0.5f, "$w: its own width the same frame")
            }
        }
    }

    /** The labels drop at one width: the bar's width glides there (its buttons move strictly between, then settle). */
    @Test
    fun headerLabelFlipGlides() {
        val box = androidx.compose.runtime.mutableStateOf(1000)
        scene(1000, reduce = false, boxWidth = box) {
            frames(30)
            fun perfettoLeft() = (text(OpenInPerfettoText) + described(OpenInPerfettoText)).first().bounds().left
            box.value = 560
            frame()
            val lefts = mutableListOf<Float>()
            repeat(90) {
                frame()
                lefts += perfettoLeft()
            }
            val end = lefts.last()
            frames(60)
            assertEquals(end, perfettoLeft(), 0.5f, "settled")
            val first = lefts.first()
            assertTrue(lefts.any { kotlin.math.abs(it - first) > 1f && kotlin.math.abs(it - end) > 1f }, "glides between: $lefts")
        }
    }

    /** The cards go to one column: the parts under them glide down, each at its own size (not a shared glide's). */
    @Test
    fun overviewFlipGlidesEachPartAtItsOwnSize() {
        val box = androidx.compose.runtime.mutableStateOf(1000)
        scene(1000, reduce = false, boxWidth = box) {
            frames(30)
            fun heading() = text(DataSourcesTitle).single().bounds()
            val before = heading()
            box.value = 360
            val tops = mutableListOf<Float>()
            repeat(90) {
                frame()
                val b = heading()
                assertEquals(before.height, b.height, 0.5f, "the heading keeps its own height mid-glide")
                tops += b.top
            }
            val after = tops.last()
            assertTrue(after > before.top + 50f, "one column pushes the heading down: ${before.top} -> $after")
            assertTrue(tops.any { it > before.top + 0.5f && it < after - 0.5f }, "glides between: $tops")
        }
    }

    private fun SceneDriver.tabDimmed(tab: TraceTab): Boolean? =
        nodes().single { n -> n.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Tab && tab.label in n.texts() + n.children.flatMap { it.texts() } }
            .config.getOrNull(TraceTabDimmed)

    @Test
    fun tabWithoutSourcesIsDimmed() {
        // The fake trace's sources: Overview, Timeline and Trace info need none, so every tab is lit.
        scene(1000) {
            for (tab in TraceTab.entries) assertEquals(false, tabDimmed(tab), "${tab.label} lit")
        }
        // A tab none of whose sources the trace has: dimmed, and it still opens.
        var selected by androidx.compose.runtime.mutableStateOf(TraceTab.Overview)
        for (w in widths) {
            selected = TraceTab.Overview
            tabScene(w, content = { TraceTabRow(selected, onSelect = { selected = it }, dimmed = setOf(TraceTab.Info)) }) {
                assertEquals(true, tabDimmed(TraceTab.Info), "$w: Trace info dimmed")
                assertEquals(false, tabDimmed(TraceTab.Overview), "$w: Overview lit")
                click(TraceTab.Info.label)
                frames(10)
                assertEquals(TraceTab.Info, selected, "$w: a dimmed tab still opens")
                assertEquals(true, tabDimmed(TraceTab.Info), "$w: and stays dimmed")
            }
        }
    }

    @Test
    fun recordAgainShownOnlyWithCallback() {
        val missing = "Frame timeline"
        val records = "The Scrolling and frames and App startup presets record it"
        val button = "Record again with Frame timeline"
        for (w in widths) {
            val asked = mutableListOf<TraceSource>()
            tabScene(w, content = { NoDataCard(missing, records, TraceSource.FrameTimeline, onRecordAgain = { asked += it }) }) {
                assertTrue(text("Frame timeline isn't in this trace.").isNotEmpty(), "$w: what is missing")
                assertTrue(text("$records.").isNotEmpty(), "$w: what records it")
                assertInside(button, w)
                click(button)
                frames(5)
                assertEquals(listOf(TraceSource.FrameTimeline), asked, "$w: asks for that source")
                assertTextsFit(w)
            }
            // No phone connected: no callback, no button; the card still says what is missing.
            tabScene(w, content = { NoDataCard(missing, records, TraceSource.FrameTimeline, onRecordAgain = null) }) {
                assertTrue(text("Frame timeline isn't in this trace.").isNotEmpty(), "$w: what is missing")
                assertTrue(text(button).isEmpty(), "$w: no button without a phone")
            }
        }
    }

    @Test
    fun menuCallsItsActions() {
        val calls = Calls()
        scene(700, calls = calls) {
            click(TraceMenuText)
            frames(10)
            click(CloseTraceText)
            frames(10)
            assertEquals(listOf("close"), calls.log)
        }
    }
}
