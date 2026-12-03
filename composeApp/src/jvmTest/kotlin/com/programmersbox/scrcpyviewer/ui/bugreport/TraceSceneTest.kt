package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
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
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NextTimeHeading
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NextTimeSteps
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.NoBrowserText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenedText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PortBusyText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StartingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimedOutNote
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceStatusTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSub
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.WaitingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.noTraceBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.noTraceTitle
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Trace section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching window
 * size), read off the semantics tree. Motion is off unless a test turns it on: CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val systrace = TraceFile("FS/data/misc/perfetto-traces/bugreport/systrace.pftrace", "systrace.pftrace", 48_200_000)
    private val older = TraceFile("FS/data/misc/perfetto-traces/old.perfetto-trace", "old.perfetto-trace", 3_100_000)
    private val traces = TraceData(listOf(systrace, older), null)
    private val reveal = revealLabel(OpenPlatform.current())
    private val url = "https://ui.perfetto.dev/#!/?url=http://127.0.0.1:9001/systrace.pftrace&referrer=scrcpy_vwr"

    private class Calls {
        var open = mutableListOf<TraceFile>()
        var reveal = mutableListOf<TraceFile>()
        var revealPath = mutableListOf<Path>()
        var site = 0
        var health = 0
    }

    private fun scene(
        width: Int,
        data: TraceData?,
        state: MutableState<PerfettoOpen> = mutableStateOf(PerfettoOpen.Idle()),
        reduce: Boolean = true,
        calls: Calls = Calls(),
        onOpen: (TraceFile) -> Unit = {},
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Trace,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) {
                                TraceScreen(
                                    data, state.value,
                                    onOpen = { calls.open += it; onOpen(it) },
                                    onReveal = { calls.reveal += it },
                                    onRevealPath = { calls.revealPath.add(it) },
                                    onOpenSite = { calls.site++ },
                                    onOpenHealth = { calls.health++ },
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
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The section's own nodes: right of the sidebar, from the sub line's left edge on (sidebar names collide). */
    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == TraceSub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }

    /** The clickable node around the [index]th [label] text. */
    private fun SceneDriver.button(label: String, index: Int = 0): SemanticsNode {
        val target = text(label)[index].bounds()
        return content().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
    }

    /** Clicks the button as a pointer would: a disabled one ignores it (its semantics action would still run). */
    private fun SceneDriver.click(label: String, index: Int = 0) {
        val node = button(label, index)
        if (SemanticsProperties.Disabled in node.config) return
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    private fun SceneDriver.statusHeight(): Float =
        nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == TraceStatusTag }?.size?.height?.toFloat() ?: 0f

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

    private fun SceneDriver.assertInside(label: String, w: Int) {
        val b = text(label).first().bounds()
        assertTrue(b.left >= -0.5f && b.right <= w + 0.5f && b.top >= 0f && b.bottom <= 700.5f, "$w: \"$label\" inside ($b)")
    }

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
        val calls = Calls()
        scene(700, TraceData(emptyList(), NoTraceReason.SaveFailed), calls = calls) {
            click("See Report health")
            frames(2)
        }
        assertEquals(1, calls.health)
    }

    @Test
    fun traceCardsAt360To1000() {
        for (w in widths) scene(w, traces) {
            for (label in listOf("systrace.pftrace", "48 MB", systrace.entry, "old.perfetto-trace", "3 MB")) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertEquals(2, text("Open in Perfetto UI").size, "$w: one Open per trace")
            assertEquals(2, text(reveal).size, "$w: one $reveal per trace")
            assertInside("Open in Perfetto UI", w)
            assertTextsFit(w)
            val open = button("Open in Perfetto UI").bounds()
            val show = button(reveal).bounds()
            when {
                w < 520 -> assertTrue(show.top >= open.bottom && show.width == open.width, "$w: buttons stacked, full width")
                // At 520 they wrap when the row is too narrow for both, each at its own width.
                w == 520 -> assertTrue(show.left >= open.right || show.top >= open.bottom, "$w: buttons side by side or wrapped")
                else -> assertTrue(show.left >= open.right && show.top < open.bottom, "$w: buttons side by side")
            }
        }
    }

    @Test
    fun openAndRevealCallBackWithTheirTrace() {
        val calls = Calls()
        scene(1000, traces, calls = calls) {
            click("Open in Perfetto UI", 1)
            click(reveal, 0)
            frames(2)
        }
        assertEquals(listOf(older), calls.open)
        assertEquals(listOf(systrace), calls.reveal)
    }

    @Test
    fun aDoubleClickOpensOnce() {
        val calls = Calls()
        val state = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        // As the view model does: Starting at once, so the button is off for the second click.
        scene(700, traces, state, calls = calls, onOpen = { state.value = PerfettoOpen.Starting }) {
            click("Open in Perfetto UI")
            frames(1)
            click("Open in Perfetto UI")
            frames(2)
        }
        assertEquals(1, calls.open.size)
    }

    @Test
    fun opensAgainAfterEachOpen() {
        val calls = Calls()
        val state = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        scene(700, traces, state, calls = calls, onOpen = { state.value = PerfettoOpen.Starting }) {
            repeat(3) {
                click("Open in Perfetto UI")
                frames(1)
                state.value = PerfettoOpen.Opened
                frames(2)
            }
        }
        assertEquals(listOf(systrace, systrace, systrace), calls.open)
    }

    @Test
    fun opensTheOtherTraceAfterOpeningOneTwice() {
        val calls = Calls()
        val state = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        scene(1000, traces, state, calls = calls, onOpen = { state.value = PerfettoOpen.Starting }) {
            for (i in listOf(0, 0, 1)) {
                click("Open in Perfetto UI", i)
                frames(1)
                state.value = PerfettoOpen.Opened
                frames(2)
            }
        }
        assertEquals(listOf(systrace, systrace, older), calls.open)
    }

    @Test
    fun openIsOffWhileBusy() {
        for (busy in listOf(PerfettoOpen.Starting, PerfettoOpen.Waiting(url), PerfettoOpen.NoBrowser(url))) {
            val calls = Calls()
            scene(700, traces, mutableStateOf(busy), calls = calls) {
                click("Open in Perfetto UI")
                frames(2)
            }
            assertEquals(0, calls.open.size, "$busy: no second server")
        }
    }

    @Test
    fun eachStateShowsItsText() {
        val cases = listOf(
            PerfettoOpen.Idle(TimedOutNote) to listOf(TimedOutNote),
            PerfettoOpen.Starting to listOf(StartingText),
            // The link to open by hand, in case the browser never showed it.
            PerfettoOpen.Waiting(url) to listOf(WaitingText, url, "Copy"),
            PerfettoOpen.Opened to listOf(OpenedText),
            PerfettoOpen.PortBusy(Path.of("/tmp/systrace.pftrace")) to listOf(PortBusyText, "Open ui.perfetto.dev"),
            PerfettoOpen.NoBrowser(url) to listOf(NoBrowserText, url, "Copy"),
            PerfettoOpen.Failed("Couldn't open port 9001") to listOf("Couldn't open port 9001"),
        )
        for ((state, labels) in cases) for (w in listOf(360, 1000)) scene(w, traces, mutableStateOf(state)) {
            for (label in labels) assertTrue(text(label).isNotEmpty(), "$w $state: \"$label\" shown")
            assertTextsFit(w)
        }
        // No status line while idle without a note.
        scene(700, traces) { assertEquals(0f, statusHeight()) }
    }

    @Test
    fun portBusyButtonsRevealAndOpenTheSite() {
        val calls = Calls()
        scene(700, traces, mutableStateOf(PerfettoOpen.PortBusy(Path.of("/tmp/systrace.pftrace"))), calls = calls) {
            // The card's own button first, the status line's second.
            assertEquals(2, text(reveal).filter { it.bounds().top < text("old.perfetto-trace").single().bounds().top }.size)
            click(reveal, 1)
            click("Open ui.perfetto.dev")
            frames(2)
        }
        assertEquals(listOf(Path.of("/tmp/systrace.pftrace")), calls.revealPath, "the copied-out file, not a new copy")
        assertEquals(listOf<TraceFile>(), calls.reveal)
        assertEquals(1, calls.site)
    }

    @Test
    fun statusLineSlidesIn() {
        val state = mutableStateOf<PerfettoOpen>(PerfettoOpen.Idle())
        scene(1000, traces, state, reduce = false) {
            assertEquals(0f, statusHeight())
            state.value = PerfettoOpen.Waiting(url)
            frames(4)
            val mid = statusHeight()
            frames(120)
            val settled = statusHeight()
            assertTrue(settled > 0f, "shown ($settled)")
            assertTrue(mid > 0f && mid < settled, "strictly between while sliding in (0, $mid, $settled)")
            assertTrue(text(WaitingText).isNotEmpty())
        }
    }
}
