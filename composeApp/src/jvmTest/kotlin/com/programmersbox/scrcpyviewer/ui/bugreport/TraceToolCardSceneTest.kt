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
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceData
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CheckTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CheckingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DownloadBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DownloadTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.FromPerfettoFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.InAppTraceUi
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.JoinedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MismatchBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MismatchTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenHereText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadFailedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadyTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StaysHereFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineSlotText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardActions
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolSteps
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSub
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceToolCardTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.UnsupportedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.UpdateTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.checkBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.diskFullBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.readyBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.updateBody
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The built-in trace card under a trace's card, in a report window at 360, 520, 700 and 1000 dp (one scene per
 * width), read off the semantics tree. Motion is off unless a test turns it on: CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceToolCardSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 1400
    private val systrace = TraceFile("FS/data/misc/perfetto-traces/bugreport/systrace.pftrace", "systrace.pftrace", 38_400_000)
    private val traces = TraceData(listOf(systrace), null)
    private val bytes = 14_376_168L

    private class Calls {
        val log = mutableListOf<String>()
    }

    private fun actions(calls: Calls) = ToolCardActions(
        onDownload = { calls.log += "download" },
        onCancel = { calls.log += "cancel" },
        onBack = { calls.log += "back" },
        onOpenInPerfetto = { calls.log += "perfetto" },
        onKeepInstalled = { calls.log += "keep" },
        onRetryRead = { calls.log += "retry" },
    )

    private fun scene(
        width: Int,
        card: MutableState<ToolCardView?>,
        reduce: Boolean = true,
        calls: Calls = Calls(),
        progress: Map<ReportSection, Float> = emptyMap(),
        perfetto: PerfettoOpen = PerfettoOpen.Idle(),
        viewHeight: Int = height,
        scrollPending: MutableState<Boolean>? = null,
        onScrolled: () -> Unit = {},
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val height = viewHeight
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
                                onEnter = {}, menu = emptyList(), progress = progress,
                            ) {
                                TraceScreen(
                                    traces, perfetto, onOpen = {}, onReveal = {}, onRevealPath = {},
                                    onOpenSite = {}, onOpenHealth = {},
                                    inApp = InAppTraceUi(
                                        systrace, card.value, { calls.log += "here:${it.name}" }, actions(calls),
                                        scrollPending = scrollPending?.value ?: true, onScrolled = onScrolled,
                                    ),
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

    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == TraceSub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }

    private fun SceneDriver.click(label: String) {
        val target = text(label).first().bounds()
        val node = content().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    private fun SceneDriver.cardHeight(): Float =
        nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == TraceToolCardTag }?.size?.height?.toFloat() ?: 0f

    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > height || b.bottom < 0) continue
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
        assertTrue(b.left >= -0.5f && b.right <= w + 0.5f && b.top >= 0f && b.bottom <= height + 0.5f, "$w: \"$label\" inside ($b)")
    }

    private val summary = TraceSummary(10_200_000_000, 8, 1906, 214)

    /** Each state, its copy, and its primary action (null: none). */
    private val cases: List<Triple<ToolCardView, List<String>, String?>> = listOf(
        Triple(ToolCardView.Checking, listOf(CheckingText), null),
        Triple(
            ToolCardView.Ask(bytes, "macOS arm64"),
            listOf(AskTitle, AskBody, "14.4 MB", "macOS arm64", FromPerfettoFact, StaysHereFact, "Open in Perfetto UI instead"),
            "Download and open",
        ),
        Triple(ToolCardView.Update("v58.0", "v59.1", bytes), listOf(UpdateTitle, updateBody("v58.0", "v59.1", bytes), "Open with v58.0"), "Update and open"),
        Triple(
            ToolCardView.Downloading(6_000_000, bytes, 4_200_000, joined = false),
            listOf(DownloadTitle, DownloadBody, "6.0 of 14.4 MB", "4.2 MB/s · about 2 s left") + ToolSteps,
            "Cancel",
        ),
        Triple(ToolCardView.Downloading(6_000_000, bytes, 4_200_000, joined = true), listOf(JoinedTitle, "6.0 of 14.4 MB"), null),
        Triple(ToolCardView.Verifying("v59.1"), listOf(CheckTitle, checkBody("v59.1")) + ToolSteps, null),
        Triple(ToolCardView.Reading(12_000_000, 38_400_000), listOf(ReadTitle, "12.0 of 38.4 MB", "Open in Perfetto UI instead") + ToolSteps, null),
        Triple(
            ToolCardView.Ready("v59.1", summary, downloadedHere = true),
            listOf(ReadyTitle, readyBody("v59.1", true), TimelineSlotText, "10.2 s recorded", "8 CPUs", "214 processes", "1,906 threads"),
            "Open in Perfetto UI",
        ),
        Triple(ToolCardView.DownloadFailed(ToolFailure.Offline, bytes), listOf(OfflineTitle, OfflineBody, "Open in Perfetto UI", "Back"), "Try again"),
        Triple(ToolCardView.DownloadFailed(ToolFailure.ChecksumMismatch, bytes), listOf(MismatchTitle, MismatchBody), "Try again"),
        Triple(ToolCardView.DownloadFailed(ToolFailure.DiskFull, bytes), listOf(diskFullBody(bytes)), "Try again"),
        Triple(ToolCardView.DownloadFailed(ToolFailure.Unsupported, 0), listOf(UnsupportedTitle), "Open in Perfetto UI"),
        Triple(ToolCardView.ReadFailed("trace processor stopped (exit code 1)"), listOf(ReadFailedTitle, "trace processor stopped (exit code 1)"), "Try again"),
    )

    @Test
    fun eachStateShowsItsCopyAt360To1000() {
        for ((view, labels, primary) in cases) for (w in widths) scene(w, mutableStateOf(view)) {
            for (label in labels) assertTrue(text(label).isNotEmpty(), "$w $view: \"$label\" shown")
            if (primary != null) assertInside(primary, w)
            assertInside(OpenHereText, w)
            assertTextsFit(w)
        }
    }

    @Test
    fun noCardUntilOpenHere() {
        scene(700, mutableStateOf(null)) {
            assertEquals(0f, cardHeight())
            assertTrue(text(OpenHereText).isNotEmpty())
            assertTrue(text("Open in Perfetto UI").isNotEmpty(), "Open in Perfetto UI stays")
        }
    }

    @Test
    fun buttonsCallTheirActions() {
        val calls = Calls()
        val card = mutableStateOf<ToolCardView?>(ToolCardView.Ask(bytes, "macOS arm64"))
        scene(1000, card, calls = calls) {
            click(OpenHereText)
            click("Download and open")
            click("Open in Perfetto UI instead")
            card.value = ToolCardView.Downloading(1, bytes, 0, joined = false)
            frames(60)
            click("Cancel")
            card.value = ToolCardView.DownloadFailed(ToolFailure.Offline, bytes)
            frames(60)
            click("Try again")
            click("Back")
            card.value = ToolCardView.Update("v58.0", "v59.1", bytes)
            frames(60)
            click("Update and open")
            click("Open with v58.0")
            card.value = ToolCardView.ReadFailed("boom")
            frames(60)
            click("Try again")
        }
        assertEquals(
            listOf("here:systrace.pftrace", "download", "perfetto", "cancel", "download", "back", "download", "keep", "retry"),
            calls.log,
        )
    }

    @Test
    fun theCardsPerfettoButtonsAreOffWhileAServerIsBusy() {
        val calls = Calls()
        scene(1000, mutableStateOf(ToolCardView.Ask(bytes, "macOS arm64")), calls = calls, perfetto = PerfettoOpen.Starting) {
            val label = "Open in Perfetto UI instead"
            val target = text(label).first().bounds()
            val node = content().filter {
                it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
            }.minBy { it.bounds().width * it.bounds().height }
            assertTrue(SemanticsProperties.Disabled in node.config, "off while busy")
        }
    }

    @Test
    fun theCardScrollsIntoViewInOneStepUnderReduceMotion() {
        val card = mutableStateOf<ToolCardView?>(null)
        val pending = mutableStateOf(false)
        var scrolled = 0
        scene(360, card, reduce = true, viewHeight = 700, scrollPending = pending, onScrolled = { scrolled++; pending.value = false }) {
            card.value = ToolCardView.Ask(bytes, "macOS arm64")
            pending.value = true
            // Two frames to lay it out, then one step: no scroll animation.
            frames(5)
            // The title has scrolled away, so look the button up in the whole tree.
            val b = nodes().first { "Download and open" in it.texts() }.bounds()
            assertTrue(b.bottom <= 700.5f && b.top >= 0f, "in view at once ($b)")
            assertEquals(1, scrolled)
        }
    }

    @Test
    fun comingBackToTraceDoesNotScrollAgain() {
        // The card is open and was scrolled to before: a fresh composition (back from another section) stays at the top.
        scene(360, mutableStateOf(ToolCardView.Ask(bytes, "macOS arm64")), viewHeight = 700, scrollPending = mutableStateOf(false)) {
            assertTrue(text(TraceSub).isNotEmpty() && text(TraceSub).first().bounds().top >= 0f, "list at the top")
            val b = text("Download and open").first().bounds()
            assertTrue(b.bottom > 700f, "the card's button stays below the fold ($b)")
        }
    }

    @Test
    fun aJoinedDownloadHasNoCancel() {
        scene(700, mutableStateOf(ToolCardView.Downloading(1, bytes, 0, joined = true))) {
            assertTrue(text(JoinedTitle).isNotEmpty())
            assertTrue(text("Cancel").isEmpty(), "only the window that started it cancels")
        }
    }

    @Test
    fun cardHeightGlidesBetweenStates() {
        val card = mutableStateOf<ToolCardView?>(ToolCardView.Ask(bytes, "macOS arm64"))
        scene(1000, card, reduce = false) {
            val ask = cardHeight()
            card.value = ToolCardView.Downloading(0, bytes, 0, joined = false)
            frames(4)
            val mid = cardHeight()
            frames(120)
            val settled = cardHeight()
            assertTrue(ask > 0f && settled > ask, "downloading is taller ($ask, $settled)")
            assertTrue(mid > ask && mid < settled, "strictly between while gliding ($ask, $mid, $settled)")
            // Progress ticks don't glide: same state, new numbers, height set at once.
            card.value = ToolCardView.Downloading(7_000_000, bytes, 4_000_000, joined = false)
            frames(1)
            assertEquals(settled, cardHeight(), 1f)
        }
    }

    @Test
    fun cardHeightSnapsUnderReduceMotion() {
        val card = mutableStateOf<ToolCardView?>(ToolCardView.Ask(bytes, "macOS arm64"))
        scene(1000, card, reduce = true) {
            card.value = ToolCardView.Downloading(0, bytes, 0, joined = false)
            frames(2)
            val now = cardHeight()
            frames(120)
            assertEquals(cardHeight(), now, 1f)
        }
    }

    @Test
    fun theTraceItemShowsTheDownloadRing() {
        scene(1000, mutableStateOf(ToolCardView.Downloading(1, bytes, 0, joined = false)), progress = mapOf(ReportSection.Trace to 0.4f)) {
            assertEquals(1, nodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == SidebarRingTag })
        }
        scene(1000, mutableStateOf(null)) {
            assertEquals(0, nodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == SidebarRingTag })
        }
    }
}
