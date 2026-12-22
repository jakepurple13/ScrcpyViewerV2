package com.programmersbox.scrcpyviewer.repro.open

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.repro.ReproManifest
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The repro window's content at 360, 520, 700 and 1000 dp: its layout, its empty video, and rows that seek. */
@OptIn(InternalComposeUiApi::class)
class ReproWindowContentTest {
    private val repro = OpenedRepro(
        Path.of("repro-Pixel_8-1221-1230.vwrrepro"),
        ReproManifest(appVersion = "1", savedAtMs = 60_000, startMs = 0, endMs = 60_000, model = "Pixel 8", note = "Checkout froze"),
        videos = emptyList(),
        steps = listOf(ReproStep(5_000, "Tap at 540, 1170", "you"), ReproStep(12_000, "Back", "Claude")),
        logFile = null,
        requests = listOf(ReproRequest(8_000, "POST", "https://api.example.com/pay", 500, 120, true, emptyList(), emptyList(), "oops")),
        device = mapOf("model" to "Pixel 8", "android" to "15"),
        screenshot = null,
        layout = listOf(LayoutRow(0, "android.widget.FrameLayout", null, null, "[0,0][1080,2400]")),
        skippedOnOpen = emptyList(),
        macroSteps = emptyList(),
    )

    private fun scene(
        width: Int,
        timeline: ReproTimeline = ReproTimeline(repro, emptyList(), emptyList()),
        onMacro: () -> Unit = {},
        shown: OpenedRepro = repro,
        onBugReport: () -> Unit = {},
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.size(width.dp, 700.dp)) {
                            ReproWindowContent(
                                shown, timeline, frames = emptyMap(), logcat = null, onOpenAsMacro = onMacro, motion = false,
                                onOpenBugReport = onBugReport,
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
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SceneDriver.text(label: String) = assertNotNull(nodes().firstOrNull { label in it.texts() && it.size.width > 0 }, "no $label")
    private fun SceneDriver.described(label: String) =
        assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }, "no $label")

    private fun SceneDriver.click(node: SemanticsNode) {
        val c = node.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(20)
    }

    @Test
    fun layoutFollowsTheWidth() {
        scene(1000) {
            val timeline = described(TIMELINE_LABEL).bounds()
            val video = text(NO_VIDEO).bounds()
            val panes = text("Steps").bounds()
            assertTrue(video.right <= panes.left, "video left of panes: $video $panes")
            assertTrue(video.top >= timeline.bottom && panes.top >= timeline.bottom, "both below the timeline")
        }
        scene(520) {
            val video = text(NO_VIDEO).bounds()
            val panes = text("Steps").bounds()
            assertTrue(video.bottom <= panes.top, "panes below the video: $video $panes")
        }
    }

    @Test
    fun noVideoSaysSo() = scene(700) {
        text(NO_VIDEO)
        text("Tap at 540, 1170")
        text("Checkout froze")
    }

    @Test
    fun clickingAStepSeeks() {
        val timeline = ReproTimeline(repro, emptyList(), emptyList())
        scene(700, timeline) {
            click(text("Back"))
            assertEquals(12_000, timeline.playheadMs)
            var row: SemanticsNode? = text("Back")
            while (row != null && row.config.getOrNull(SemanticsProperties.Selected) == null) row = row.parent
            assertEquals(true, row?.config?.getOrNull(SemanticsProperties.Selected))
        }
    }

    @Test
    fun arrowKeysMoveThePlayhead() {
        val timeline = ReproTimeline(repro, emptyList(), emptyList())
        timeline.seek(20_000)
        fun key(k: Key, shift: Boolean = false) = KeyEvent(k, KeyEventType.KeyDown, isShiftPressed = shift)
        assertTrue(reproKey(key(Key.DirectionRight), timeline))
        assertEquals(21_000, timeline.playheadMs)
        assertTrue(reproKey(key(Key.DirectionLeft, shift = true), timeline))
        assertEquals(16_000, timeline.playheadMs)
        assertTrue(reproKey(key(Key.Spacebar), timeline))
        assertTrue(timeline.playing)
        assertTrue(!reproKey(key(Key.A), timeline))
    }

    @Test
    fun aTextFieldKeepsSpaceAndArrows() {
        val timeline = ReproTimeline(repro, emptyList(), emptyList())
        timeline.seek(20_000)
        fun key(k: Key) = KeyEvent(k, KeyEventType.KeyDown)
        // Typing "foo bar" in the logcat filter: Space reaches the root after the field took the typed character.
        assertTrue(!reproKey(key(Key.Spacebar), timeline, inField = true))
        assertTrue(!timeline.playing)
        assertTrue(!reproKey(key(Key.DirectionRight), timeline, inField = true))
        assertEquals(20_000, timeline.playheadMs)
    }

    @Test
    fun openAsMacroCallsBack() {
        var asked = 0
        scene(1000, onMacro = { asked++ }) { click(text("Open as macro")) }
        assertEquals(1, asked)
    }

    @Test
    fun nothingIsSqueezed() {
        for (w in listOf(360, 520, 700, 1000)) scene(w) {
            val squeezed = nodes().filter { node ->
                if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
            }
            assertTrue(squeezed.isEmpty(), "$w: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
            // Under 420 dp the pane picker is icons only: check a step row instead.
            assertTrue(text("Tap at 540, 1170").bounds().right <= w, "$w: panes inside")
        }
    }

    @Test
    fun aBugReportInsideOpensFromTheHeader() {
        val withReport = OpenedRepro(
            repro.file, repro.manifest, repro.videos, repro.steps, repro.logFile, repro.requests, repro.device, repro.screenshot,
            repro.layout, repro.skippedOnOpen, repro.macroSteps, hasBugReport = true,
        )
        for (w in listOf(360, 1000)) {
            var opened = 0
            scene(w, shown = withReport, onBugReport = { opened++ }) {
                val b = text("Open bug report").bounds()
                assertTrue(b.right <= w && b.left >= 0, "inside the window at $w: $b")
                click(text("Open bug report"))
                assertEquals(1, opened)
            }
        }
        scene(1000) { assertTrue(nodes().none { "Open bug report" in it.texts() }, "no button without a bug report") }
    }
}
