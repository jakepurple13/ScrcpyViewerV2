package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace
import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceHandle
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceQueries
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NextTimeHeading
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NextTimeSteps
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NoBrowserText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenHereText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PortBusyText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadFailedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportTraceSection
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSub
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.WaitingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.cardStatusTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.noTraceBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.noTraceTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.reportTraceViewerTag
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.traces.CloseTraceText
import com.programmersbox.scrcpyviewer.ui.traces.OpenInNewWindowText
import com.programmersbox.scrcpyviewer.ui.traces.OpenPerfettoSiteText
import com.programmersbox.scrcpyviewer.ui.traces.TraceMenuText
import com.programmersbox.scrcpyviewer.ui.traces.TraceTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val MS = 1_000_000L

/** A report trace's handle driven by hand: its key is [trace]'s entry in a report zip. */
internal class FakeReportHandle(trace: TraceFile, initial: TraceLoad) : TraceHandle {
    override val key: TraceKey = TraceKey.InReport(Path.of("/tmp/bugreport.zip"), trace.entry)
    override val state = MutableStateFlow(initial)
    override fun keepInstalled() = Unit
    override fun release() = Unit
}

/** A view's own wait on [tool], for a section hosted without a `ReportTrace`. */
@androidx.compose.runtime.Composable
internal fun rememberTestWait(tool: com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool): com.programmersbox.scrcpyviewer.ui.traces.ToolWait {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    return androidx.compose.runtime.remember(tool) { com.programmersbox.scrcpyviewer.ui.traces.ToolWait(tool, scope) }
}

/** A processor that knows the trace's length and nothing else: every tab but Overview has no data. */
private class EmptyQueries : TraceQueries {
    override val version: String = "v59.1"
    override suspend fun query(sql: String): QueryRows = when {
        "trace_bounds" in sql -> QueryRows(listOf("start_ts", "end_ts"), listOf(listOf(0L, 1_000 * MS)))
        else -> QueryRows(listOf("x"), emptyList())
    }

    override fun close() = Unit
}

/** A 1 s trace read by [EmptyQueries], its timeline from [FakeTimelineSource]. */
internal fun emptyLoadedTrace(): LoadedTrace {
    val source = FakeTimelineSource()
    val queries: TraceQueries = EmptyQueries()
    return LoadedTrace(
        queries, TraceTimeline(queries::query), source.bounds, source.cpuList, source.trackList, hasJank = false,
        TraceSummary(1_000 * MS, 2, 3, 2), "v59.1",
    )
}

/**
 * The Trace section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching window
 * size), read off the semantics tree: one card per trace, the shared viewer under the held one. Motion is off unless a
 * test turns it on: CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportTraceSectionSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 700
    private val systrace = TraceFile("FS/data/misc/perfetto-traces/bugreport/systrace.pftrace", "systrace.pftrace", 48_200_000)
    private val older = TraceFile("FS/data/misc/perfetto-traces/old.perfetto-trace", "old.perfetto-trace", 3_100_000)
    private val traces = TraceData(listOf(systrace, older), null)
    private val reveal = revealLabel(OpenPlatform.current())
    private val url = "https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/systrace.pftrace&referrer=scrcpy_vwr"

    /** What the section asked for; a pick holds the trace (as `ReportTrace.show` does) in [load]. */
    private class Host(val load: () -> TraceLoad) {
        val selected = mutableStateOf<TraceFile?>(null)
        val handle = mutableStateOf<TraceHandle?>(null)
        val perfettoTrace = mutableStateOf<TraceFile?>(null)
        val log = mutableListOf<String>()
        var health = 0

        fun hold(t: TraceFile) {
            selected.value = t
            handle.value = FakeReportHandle(t, load())
        }
    }

    private fun scene(
        width: Int,
        data: TraceData?,
        held: TraceFile? = null,
        load: () -> TraceLoad = { TraceLoad.WaitingForTool },
        perfetto: MutableState<PerfettoOpen> = mutableStateOf(PerfettoOpen.Idle()),
        reduce: Boolean = true,
        host: Host = Host(load),
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        held?.let(host::hold)
        val tool = FakeTraceTool(initial = ToolState.NotDownloaded)
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice, fileName = "bugreport.zip", selected = ReportSection.Trace,
                                onSelect = {}, badges = emptyMap(), counts = emptyMap(), search = "", onSearch = {},
                                onEnter = {}, menu = emptyList(),
                            ) {
                                ReportTraceSection(
                                    data, host.selected.value, host.handle.value, tool, rememberTestWait(tool),
                                    perfetto.value, host.perfettoTrace.value,
                                    onPick = { host.log += "pick:${it.name}"; host.hold(it) },
                                    onOpenInPerfetto = { host.log += "perfetto:${it.name}"; host.perfettoTrace.value = it },
                                    onOpenInNewWindow = { host.log += "window:${it.name}" },
                                    onReveal = { host.log += "reveal:${it.name}" },
                                    onShare = { host.log += "share:${it.name}" },
                                    onCloseTrace = {
                                        host.log += "close"
                                        host.selected.value = null
                                        host.handle.value = null
                                    },
                                    onRetry = { host.log += "retry" },
                                    onReload = { host.log += "reload" },
                                    onOpenHealth = { host.health++ },
                                )
                            }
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
    private fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The section's own nodes: right of the sidebar, from the sub line's left edge on (sidebar names collide). */
    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == TraceSub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.described(label: String) = content().filter { label in it.described() }

    /** Clicks the [index]th button labelled or described [label], as a pointer would (a disabled one ignores it). */
    private fun SceneDriver.click(label: String, index: Int = 0) {
        val target = (text(label) + described(label)).sortedBy { it.bounds().top }[index].bounds()
        val node = nodes().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
        if (SemanticsProperties.Disabled in node.config) return
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** The viewer's height under [trace]'s card; 0 when it isn't there. */
    private fun SceneDriver.viewerHeight(trace: TraceFile): Float =
        nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == reportTraceViewerTag(trace) }?.size?.height?.toFloat() ?: 0f

    private fun SceneDriver.viewer(trace: TraceFile): Rect =
        nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == reportTraceViewerTag(trace) }.bounds()

    /** The top of [trace]'s card name (above the viewer's header, which repeats it). */
    private fun SceneDriver.cardTop(trace: TraceFile): Float = text(trace.name).minOf { it.bounds().top }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > height || b.bottom < 0 || b.width <= 0f) continue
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

    /** One [label] (a text, or an icon's description) is inside the window. */
    private fun SceneDriver.assertInside(label: String, w: Int) {
        val all = (text(label) + described(label)).map { it.bounds() }
        assertTrue(
            all.any { b -> b.left >= -0.5f && b.right <= w + 0.5f && b.top >= 0f && b.bottom <= height + 0.5f },
            "$w: \"$label\" inside ($all)",
        )
    }

    // Kept from the old Trace section.

    @Test
    fun noTraceCardForEachReasonAt360To1000() {
        for (reason in NoTraceReason.entries) for (w in widths) scene(w, TraceData(emptyList(), reason)) {
            for (label in listOf(noTraceTitle(reason), noTraceBody(reason), NextTimeHeading) + NextTimeSteps) {
                assertTrue(text(label).isNotEmpty(), "$w $reason: \"$label\" shown")
            }
            val primary = if (reason == NoTraceReason.SaveFailed) "See Report health" else noTraceTitle(reason)
            assertInside(primary, w)
            assertEquals(reason == NoTraceReason.SaveFailed, text("See Report health").isNotEmpty(), "$w $reason: health link")
            assertTrue(text("Open in Perfetto UI").isEmpty(), "$w $reason: nothing to open")
            assertTextsFit(w)
        }
    }

    @Test
    fun noTracesWithoutAReasonReadAsNotCollected() {
        scene(700, TraceData(emptyList(), null)) {
            assertTrue(text(noTraceTitle(NoTraceReason.NotCollected)).isNotEmpty(), "not-collected card shown")
            assertTrue(text("Open in Perfetto UI").isEmpty(), "no empty trace list")
        }
    }

    @Test
    fun seeReportHealthGoesToHealth() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(700, TraceData(emptyList(), NoTraceReason.SaveFailed), host = host) {
            click("See Report health")
            frames(2)
        }
        assertEquals(1, host.health)
    }

    @Test
    fun notInThisReportWithoutData() {
        scene(700, null) {
            assertTrue(nodes().any { "Not in this report" in it.texts() })
        }
    }

    // The shared viewer under a card.

    @Test
    fun oneTraceOpensUnderItsCard() {
        for (w in widths) scene(w, traces, held = systrace) {
            val viewer = viewer(systrace)
            val buttons = text(reveal).minBy { it.bounds().top }.bounds()
            assertTrue(viewer.top >= buttons.bottom, "$w: under the held card's buttons ($viewer, $buttons)")
            assertTrue(viewer.height >= 360f, "$w: at least 360 tall (${viewer.height})")
            assertTrue(cardTop(older) >= viewer.bottom, "$w: the next card below the viewer")
            assertEquals(0f, viewerHeight(older), "$w: one trace open")
            assertTrue(text(AskTitle).isNotEmpty(), "$w: the tool card asks first")
            // Its header: the name again, and "<size> · <entry>".
            assertTrue(text("48 MB · ${systrace.entry}").isNotEmpty(), "$w: header meta")
            // Open here only on the other card.
            val here = text(OpenHereText)
            assertEquals(1, here.size, "$w: Open here hidden on the open card")
            assertTrue(here.single().bounds().top > viewer.bottom, "$w: Open here on the other card")
        }
    }

    @Test
    fun cardsAt360NoShortText() {
        scene(360, traces, held = systrace) {
            assertInside("Download and open", 360)
            assertInside("Open in Perfetto UI", 360)
            assertTextsFit(360)
        }
        scene(360, traces) {
            assertInside(OpenHereText, 360)
            assertTextsFit(360)
        }
    }

    @Test
    fun openHereOnAnotherCardMovesTheViewer() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, host = host) {
            click(OpenHereText)
            frames(120)
            assertEquals(listOf("pick:old.perfetto-trace"), host.log)
            assertEquals(0f, viewerHeight(systrace), "the old viewer closed")
            assertTrue(viewerHeight(older) >= 360f, "the new one open")
            assertTrue(viewer(older).top > cardTop(older))
            // The first card offers Open here again.
            val here = text(OpenHereText)
            assertEquals(1, here.size)
            assertTrue(here.single().bounds().top < cardTop(older))
        }
    }

    @Test
    fun cardSwitchGlidesThenSettles() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, reduce = false, host = host) {
            val full = viewerHeight(systrace)
            assertTrue(full >= 360f)
            click(OpenHereText)
            frames(4)
            val closing = viewerHeight(systrace)
            val opening = viewerHeight(older)
            assertTrue(closing > 0f && closing < full, "the old viewer strictly between while closing (0, $closing, $full)")
            assertTrue(opening > 0f && opening < full, "the new viewer strictly between while opening (0, $opening, $full)")
            frames(120)
            assertEquals(0f, viewerHeight(systrace), "closed")
            assertEquals(full, viewerHeight(older), 1f, "open at full height")
        }
    }

    @Test
    fun snapsUnderReduceMotion() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, reduce = true, host = host) {
            val full = viewerHeight(systrace)
            click(OpenHereText)
            frames(3)
            // A fade: the new viewer is at its height at once, the old one gone.
            assertEquals(0f, viewerHeight(systrace), "the old viewer gone at once")
            assertEquals(full, viewerHeight(older), 1f, "no grow under reduce motion")
            val top = cardTop(older)
            frames(120)
            assertEquals(0f, viewerHeight(systrace))
            assertEquals(top, cardTop(older), 1f, "scrolled into place in one step")
        }
    }

    @Test
    fun openHereScrollsTheViewerToTheTop() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(700, traces, held = systrace, reduce = false, host = host) {
            // The open viewer fills the section: its top is where the next one's should land.
            val top = viewer(systrace).top
            val start = cardTop(older)
            click(OpenHereText)
            frames(6)
            val mid = cardTop(older)
            frames(150)
            val end = cardTop(older)
            assertTrue(end < start, "scrolled up to the card ($start, $end)")
            assertTrue(mid < start && mid > end, "strictly between while scrolling ($start, $mid, $end)")
            val viewer = viewer(older)
            assertEquals(top, viewer.top, 1f, "the viewer at the top of the section")
            assertTrue(viewer.bottom <= height + 0.5f, "the whole viewer in view ($viewer)")
        }
    }

    @Test
    fun comingBackToTraceShowsTheOpenViewerAtTheTop() {
        // The trace is held already (open before leaving the section): its viewer fills the section.
        var settled = 0f
        scene(700, traces, held = older, reduce = false) {
            settled = cardTop(older)
            assertTrue(viewer(older).bottom <= height + 0.5f, "the whole viewer in view")
            assertTrue(text(TraceSub).single().bounds().bottom < settled, "the title scrolled away above the card")
        }
        // In one step, even with motion on: the second frame already shows it there.
        onEdt {
            val host = Host { TraceLoad.WaitingForTool }.also { it.hold(older) }
            val tool = FakeTraceTool()
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(700, height)
            }
            val d = SceneDriver(ImageComposeScene(700, height, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(700.dp).height(height.dp)) {
                                ReportWindowContent(
                                    source = ReportSource.FromDevice, fileName = "bugreport.zip", selected = ReportSection.Trace,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(), search = "", onSearch = {},
                                    onEnter = {}, menu = emptyList(),
                                ) {
                                    ReportTraceSection(
                                        traces, host.selected.value, host.handle.value, tool, rememberTestWait(tool), PerfettoOpen.Idle(), null,
                                        onPick = {}, onOpenInPerfetto = {}, onOpenInNewWindow = {}, onReveal = {}, onShare = null,
                                        onCloseTrace = {}, onRetry = {}, onReload = {}, onOpenHealth = {},
                                    )
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.frames(3)
                assertEquals(settled, d.cardTop(older), 1f, "at the top without a glide")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun openInNewWindowPassesTheTrace() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = older, host = host) {
            click(OpenInNewWindowText)
            frames(2)
        }
        assertEquals(listOf("window:old.perfetto-trace"), host.log)
    }

    @Test
    fun noRecordAgainInTheReport() {
        scene(1000, traces, held = systrace, load = { TraceLoad.Ready(emptyLoadedTrace()) }) {
            click(TraceTab.Frames.label)
            frames(60)
            assertTrue(content().any { n -> n.texts().any { it.endsWith("isn't in this trace.") } }, "the no-data card shows")
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Record again") } }, "no Record again in a report")
        }
    }

    @Test
    fun closeTraceShowsOpenHere() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, host = host) {
            click(TraceMenuText)
            frames(10)
            val close = nodes().first { CloseTraceText in it.texts() }.bounds()
            nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(close.center) }
                .minBy { it.bounds().width * it.bounds().height }
                .config[SemanticsActions.OnClick].action?.invoke()
            frames(120)
            assertEquals(listOf("close"), host.log)
            assertEquals(0f, viewerHeight(systrace), "the viewer collapsed")
            assertEquals(2, text(OpenHereText).size, "every card offers Open here")
        }
    }

    @Test
    fun menuHasShowInFinderAndShareButNoCopyPath() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, host = host) {
            click(TraceMenuText)
            frames(10)
            val items = nodes().flatMap { it.texts() }
            assertTrue("Share…" in items, "Share…")
            assertTrue("Copy path" !in items, "no Copy path")
            assertTrue(CloseTraceText in items)
        }
    }

    @Test
    fun openHereHoldsAgain() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, host = host) {
            assertEquals(0f, viewerHeight(systrace))
            assertEquals(2, text(OpenHereText).size)
            click(OpenHereText, 0)
            frames(120)
            assertEquals(listOf("pick:systrace.pftrace"), host.log)
            assertTrue(viewerHeight(systrace) >= 360f, "open again")
            assertEquals(1, text(OpenHereText).size)
        }
    }

    /** RF4: an entry that isn't a readable trace ends in Failed with the processor's message and Try again. */
    @Test
    fun unreadableTraceShowsFailedWithRetry() {
        val message = "Failed to parse trace: unknown format"
        val host = Host { TraceLoad.Failed(message) }
        for (w in widths) scene(w, traces, held = systrace, host = if (w == 1000) host else Host { TraceLoad.Failed(message) }) {
            assertTrue(text(ReadFailedTitle).isNotEmpty(), "$w: error title")
            assertTrue(text(message).isNotEmpty(), "$w: the processor's message")
            assertInside("Try again", w)
            assertTextsFit(w)
            if (w == 1000) {
                click("Try again")
                frames(2)
            }
        }
        assertEquals(listOf("retry"), host.log)
    }

    @Test
    fun perfettoStatusShowsUnderHeader() {
        val perfetto = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        val host = Host { TraceLoad.WaitingForTool }.also { it.perfettoTrace.value = systrace }
        scene(1000, traces, held = systrace, perfetto = perfetto, host = host) {
            assertTrue(text(WaitingText).isEmpty())
            perfetto.value = PerfettoOpen.Waiting(url)
            frames(60)
            val status = text(WaitingText).single().bounds()
            val header = text("48 MB · ${systrace.entry}").single().bounds()
            assertTrue(status.top >= header.bottom, "under the header ($status, $header)")
            assertTrue(status.bottom <= text(AskTitle).single().bounds().top, "above the tool card")
            assertTrue(text(url).isNotEmpty(), "the link to open by hand")
            assertTrue(cardStatus(systrace) == null, "not repeated under the card")
        }
    }

    /** The status line under [trace]'s card, or null when it isn't there. */
    private fun SceneDriver.cardStatus(trace: TraceFile): Rect? =
        nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == cardStatusTag(trace) }?.bounds()
            ?.takeIf { it.height > 0f }

    @Test
    fun noBrowserWithNoViewerOpenShowsTheLinkUnderTheCard() {
        val perfetto = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, perfetto = perfetto, host = host) {
            assertTrue(viewerHeight(systrace) == 0f && viewerHeight(older) == 0f, "no viewer open")
            click("Open in Perfetto UI", 1)
            perfetto.value = PerfettoOpen.NoBrowser(url)
            frames(60)
            assertEquals("perfetto:${older.name}", host.log.single())
            val status = assertNotNull(cardStatus(older), "a status line under the second card")
            assertTrue(status.top > cardTop(older), "under that card's name")
            assertTrue(status.bottom <= height + 0.5f, "in view ($status)")
            val note = text(NoBrowserText).single().bounds()
            val link = text(url).single().bounds()
            assertTrue(status.contains(note.center) && status.contains(link.center), "the note and the link in it")
            assertTrue(cardStatus(systrace) == null, "nothing under the first card")
        }
    }

    @Test
    fun statusForTheSecondCardShowsUnderItNotInTheOpenViewer() {
        val perfetto = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, perfetto = perfetto, host = host) {
            host.perfettoTrace.value = older
            perfetto.value = PerfettoOpen.Waiting(url)
            frames(60)
            val viewer = viewer(systrace)
            val status = text(WaitingText).single().bounds()
            assertTrue(status.top >= viewer.bottom, "below the open viewer, not in its header ($status, $viewer)")
            assertTrue(status.top > cardTop(older), "under the second card's name")
            val card = assertNotNull(cardStatus(older))
            assertTrue(card.contains(status.center), "inside the second card's status line")
        }
    }

    @Test
    fun portBusyOffersTheSiteAndRevealWhereverItShows() {
        val path = Path.of("/tmp/bugreport/systrace.pftrace")
        // Under the open viewer's header, for its own trace.
        val own = Host { TraceLoad.WaitingForTool }.also { it.perfettoTrace.value = systrace }
        scene(1000, traces, held = systrace, perfetto = mutableStateOf(PerfettoOpen.PortBusy(path)), host = own) {
            val busy = text(PortBusyText).single().bounds()
            val site = text(OpenPerfettoSiteText).single().bounds()
            assertTrue(site.top >= busy.bottom - 0.5f, "the site button under the note")
            assertTrue(text(reveal).any { it.bounds().top >= busy.bottom - 0.5f && it.bounds().bottom <= viewer(systrace).bottom }, "a reveal button beside it")
        }
        // Under the card, with no viewer open.
        val card = Host { TraceLoad.WaitingForTool }.also { it.perfettoTrace.value = older }
        scene(1000, traces, perfetto = mutableStateOf(PerfettoOpen.PortBusy(path)), host = card) {
            val status = assertNotNull(cardStatus(older))
            assertTrue(status.contains(text(OpenPerfettoSiteText).single().bounds().center), "the site button in the card's status")
            assertTrue(text(reveal).any { status.contains(it.bounds().center) }, "a reveal button in the card's status")
        }
    }

    @Test
    fun aWheelTickStopsTheGlide() = onEdt {
        val scroll = androidx.compose.foundation.ScrollState(0)
        val d = SceneDriver(ImageComposeScene(400, 400, Density(1f)) {
            Box(Modifier.width(400.dp).height(400.dp).verticalScroll(scroll)) {
                Box(Modifier.width(400.dp).height(5000.dp))
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                com.programmersbox.scrcpyviewer.ui.bugreport.sections.followIntoView(scroll, instant = false) { 3000f }
            }
        })
        try {
            d.frames(4)
            val gliding = scroll.value
            assertTrue(gliding in 1 until 3000, "mid-glide ($gliding)")
            // One wheel tick back up: a one-step scroll, never in progress at a frame.
            scroll.dispatchRawDelta(-200f)
            val nudged = scroll.value
            d.frames(90)
            assertEquals(nudged, scroll.value, "left where the user put it, not pulled back toward the card")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun cardStatusSlidesInThenSettles() {
        val perfetto = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        val host = Host { TraceLoad.WaitingForTool }.also { it.perfettoTrace.value = systrace }
        scene(1000, traces, perfetto = perfetto, reduce = false, host = host) {
            val before = cardTop(older)
            perfetto.value = PerfettoOpen.NoBrowser(url)
            frames(4)
            val mid = cardTop(older)
            frames(90)
            val after = cardTop(older)
            assertTrue(after > before + 20f, "the next card moved down for the status ($before, $after)")
            assertTrue(mid > before && mid < after, "strictly between while it slides ($before, $mid, $after)")
            frames(10)
            assertEquals(after, cardTop(older), "settled")
        }
    }

    @Test
    fun perfettoButtonsAreOffWhileBusy() {
        val host = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, perfetto = mutableStateOf(PerfettoOpen.Starting), host = host) {
            click("Open in Perfetto UI", 0)
            click("Open in Perfetto UI", 1)
            frames(2)
        }
        assertEquals(emptyList<String>(), host.log)
        val idle = Host { TraceLoad.WaitingForTool }
        scene(1000, traces, held = systrace, host = idle) {
            click(reveal, 1)
            frames(2)
        }
        assertTrue(idle.log.single().startsWith("reveal:"), "${idle.log}")
    }

    /** The carry from Task 3: the viewer uses the window's own wait, so Cancel stops the sidebar ring at once. */
    @Test
    fun cancelInTheViewerClearsTheRingAtOnce() {
        val dir = createTempDirectory("report-trace-scene")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tool = FakeTraceTool().apply { cancelDone = CompletableDeferred() }
        val zip = dir.resolve("r.zip").also { it.writeText("zip") }
        val sessions = TraceSessions(tool, scope, FakeStarter().start) { }
        val report = ReportTrace(zip, sessions, tool, { _ -> dir.resolve("t.pftrace").also { it.writeText("t") } }, scope)
        try {
            report.showFirst(traces)
            onEdt {
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(1000, height)
                }
                val d = SceneDriver(ImageComposeScene(1000, height, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                            Surface {
                                Box(Modifier.width(1000.dp).height(height.dp)) {
                                    val selected by report.selected.collectAsState()
                                    val handle by report.handle.collectAsState()
                                    ReportWindowContent(
                                        source = ReportSource.FromDevice, fileName = "bugreport.zip", selected = ReportSection.Trace,
                                        onSelect = {}, badges = emptyMap(), counts = emptyMap(), search = "", onSearch = {},
                                        onEnter = {}, menu = emptyList(),
                                    ) {
                                        ReportTraceSection(
                                            traces, selected, handle, tool, report.wait, PerfettoOpen.Idle(), null,
                                            onPick = report::show, onOpenInPerfetto = {}, onOpenInNewWindow = {}, onReveal = {},
                                            onShare = null, onCloseTrace = report::closeTrace, onRetry = report::retry,
                                            onReload = report::reload, onOpenHealth = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                })
                try {
                    d.frames(60)
                    d.click("Download and open")
                    d.until("the ring shows") { report.downloadRing.value != null && "Cancel" in d.nodes().flatMap { it.texts() } }
                    d.click("Cancel")
                    d.until("no ring at once after Cancel") { report.downloadRing.value == null }
                    assertIs<ToolState.Downloading>(tool.state.value, "the tool still stops")
                } finally {
                    d.scene.close()
                }
            }
        } finally {
            tool.cancelDone?.complete(Unit)
            report.close()
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }

    private fun SceneDriver.until(what: String, test: () -> Boolean) {
        repeat(300) {
            frames(1)
            if (test()) return
            Thread.sleep(5)
        }
        throw AssertionError(what)
    }
}
