package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.AskTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CheckTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CheckingText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DownloadBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DownloadTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.FromPerfettoFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.JoinedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MismatchBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.MismatchTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OfflineTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadFailedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReadTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.StaysHereFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardActions
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolCardView
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ToolSteps
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceToolCard
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceToolCardTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.UnsupportedTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.UpdateTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.checkBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.diskFullBody
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.updateBody
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The trace processor card (the shared viewer's not-ready card) at 360, 520, 700 and 1000 dp (one scene per width),
 * read off the semantics tree. Its buttons stack under 520, as in the viewer. Motion is off unless a test turns it on:
 * CI runners report reduce motion.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceToolCardSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 1400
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
        card: MutableState<ToolCardView>,
        reduce: Boolean = true,
        calls: Calls = Calls(),
        perfetto: Boolean = true,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp).padding(16.dp)) {
                            TraceToolCard(card.value, actions(calls), stacked = width < 520, perfetto = perfetto)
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

    private fun SceneDriver.button(label: String): SemanticsNode {
        val target = text(label).first().bounds()
        return nodes().filter {
            it.config.getOrNull(SemanticsActions.OnClick) != null && it.bounds().contains(target.center)
        }.minBy { it.bounds().width * it.bounds().height }
    }

    private fun SceneDriver.click(label: String) {
        button(label).config[SemanticsActions.OnClick].action?.invoke()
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
            assertTextsFit(w)
        }
    }

    @Test
    fun buttonsCallTheirActions() {
        val calls = Calls()
        val card = mutableStateOf<ToolCardView>(ToolCardView.Ask(bytes, "macOS arm64"))
        scene(1000, card, calls = calls) {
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
        assertEquals(listOf("download", "perfetto", "cancel", "download", "back", "download", "keep", "retry"), calls.log)
    }

    @Test
    fun theCardsPerfettoButtonsAreOffWhileAServerIsBusy() {
        scene(1000, mutableStateOf(ToolCardView.Ask(bytes, "macOS arm64")), perfetto = false) {
            assertTrue(SemanticsProperties.Disabled in button("Open in Perfetto UI instead").config, "off while busy")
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
        val card = mutableStateOf<ToolCardView>(ToolCardView.Ask(bytes, "macOS arm64"))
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
        val card = mutableStateOf<ToolCardView>(ToolCardView.Ask(bytes, "macOS arm64"))
        scene(1000, card, reduce = true) {
            card.value = ToolCardView.Downloading(0, bytes, 0, joined = false)
            frames(2)
            val now = cardHeight()
            frames(120)
            assertEquals(cardHeight(), now, 1f)
        }
    }

    /** The report's sidebar ring on Trace (fed by `ReportTrace.downloadRing`): shown with a value, gone without. */
    @Test
    fun theTraceItemShowsTheDownloadRing() {
        fun rings(progress: Map<ReportSection, Float>): Int {
            var count = 0
            onEdt {
                val d = SceneDriver(ImageComposeScene(1000, 700, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true) {
                            Surface {
                                Box(Modifier.width(1000.dp).height(700.dp)) {
                                    ReportWindowContent(
                                        source = ReportSource.FromDevice, fileName = "bugreport.zip", selected = ReportSection.Trace,
                                        onSelect = {}, badges = emptyMap(), counts = emptyMap(), search = "", onSearch = {},
                                        onEnter = {}, menu = emptyList(), progress = progress,
                                    ) {}
                                }
                            }
                        }
                    }
                })
                try {
                    d.frames(60)
                    count = d.nodes().count { it.config.getOrNull(SemanticsProperties.TestTag) == SidebarRingTag }
                } finally {
                    d.scene.close()
                }
            }
            return count
        }
        assertEquals(1, rings(mapOf(ReportSection.Trace to 0.4f)))
        assertEquals(0, rings(emptyMap()))
    }
}
