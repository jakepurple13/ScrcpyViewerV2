package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
import com.programmersbox.scrcpyviewer.bugreport.reportZone
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.DropboxTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.badge
import com.programmersbox.scrcpyviewer.bugreport.sections.ExitSummary
import com.programmersbox.scrcpyviewer.bugreport.sections.ProcessExit
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGrouping
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.DropboxCardTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ExitCardTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.SummaryHeaderSuffix
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.dropboxCardTitle
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.dropboxValue
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.exitCardTitle
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSharer
import com.programmersbox.scrcpyviewer.ui.common.RecordingSharer
import com.programmersbox.scrcpyviewer.ui.common.Sharer
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.crashCopyText
import dev.nucleusframework.share.ShareItem
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Crashes' summary cards (why processes ended, the system health log) at 360, 520, 700 and 1000 dp. */
class CrashSummarySceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 900

    private val crashes = listOf(
        CrashEvent(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38, 2), "com.example.shop",
            "IllegalStateException: boom", listOf("java.lang.IllegalStateException: boom"), CrashSource.MainText(0),
        ),
    )

    private fun exit(reason: String) = ProcessExit("com.example", "com.example", 0L, reason, null, null, null)

    private val summary = CrashSummary(
        ExitSummary(
            List(40) { exit("Trimmed by the system") } + List(3) { exit("Low memory") } + exit("Not responding"),
            listOf("Trimmed by the system" to 40, "Low memory" to 3, "Not responding" to 1),
        ),
        listOf(DropboxTag("system_server_wtf", 58, 1_764_560_000_000), DropboxTag("SYSTEM_BOOT", 1, 1_764_500_000_000)),
    )

    private fun scene(
        width: Int,
        crashes: List<CrashEvent>,
        reduce: Boolean = true,
        summary: () -> CrashSummary? = { this.summary },
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            CrashesScreen(
                                crashes, "", null, {}, CrashGrouping.Time, {},
                                onCopy = {}, onShowInLogcat = {}, onOpen = {}, summary = summary(),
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
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.tagged(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun SceneDriver.click(node: SemanticsNode) {
        val c = node.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
    }

    private fun SceneDriver.assertShown(label: String, width: Int) {
        val n = text(label).singleOrNull() ?: error("\"$label\" not shown at $width")
        val b = n.bounds()
        assertTrue(b.left >= -0.5f && b.right <= width + 0.5f, "\"$label\" inside the window at $width: $b")
        assertTrue(b.width >= 40f, "\"$label\" not squeezed at $width: ${b.width}")
    }

    @Test
    fun cardsStartClosedWhenThereAreCrashes() {
        for (w in widths) scene(w, crashes) {
            assertShown(exitCardTitle(44), w)
            assertShown(dropboxCardTitle(59), w)
            assertTrue(text("Low memory").isEmpty(), "bars hidden at $w")
            assertTrue(text("system_server_wtf").isEmpty(), "dropbox bars hidden at $w")
            // The crash list still shows below them.
            assertTrue(text("com.example.shop").isNotEmpty(), "crash card shown at $w")
        }
    }

    @Test
    fun cardsStartOpenWhenThereAreNoCrashes() {
        for (w in widths) scene(w, emptyList()) {
            assertShown("No crashes, ANRs or native crashes in this report.", w)
            assertShown("Trimmed by the system", w)
            assertShown("Low memory", w)
            assertShown("Not responding", w)
            assertShown("system_server_wtf", w)
            assertShown(dropboxValue(summary.dropbox.first()), w)
        }
    }

    @Test
    fun clickingAHeaderOpensAndClosesItsCard() = scene(700, crashes) {
        click(tagged(ExitCardTag + SummaryHeaderSuffix))
        frames(30)
        assertShown("Low memory", 700)
        // The other card stays closed.
        assertTrue(text("system_server_wtf").isEmpty())
        click(tagged(ExitCardTag + SummaryHeaderSuffix))
        frames(30)
        assertTrue(text("Low memory").isEmpty())
    }

    @Test
    fun openingGlidesTheCardsHeight() = scene(1000, crashes, reduce = false) {
        fun h() = tagged(DropboxCardTag).size.height
        val old = h()
        click(tagged(DropboxCardTag + SummaryHeaderSuffix))
        frames(4)
        val mid = h()
        frames(120)
        val settled = h()
        assertTrue(settled > old, "taller open: $old -> $settled")
        assertTrue(mid in (old + 1) until settled, "mid-open the height is between: $old < $mid < $settled")
        frames(10)
        assertEquals(settled, h(), "settled")
    }

    @Test
    fun aSummaryWithNothingToShowLeavesTheListAsItWas() {
        for (w in widths) {
            var before = 0f
            scene(w, crashes, summary = { null }) { before = text("com.example.shop").single().bounds().top }
            scene(w, crashes, summary = { CrashSummary(null, emptyList()) }) {
                assertEquals(before, text("com.example.shop").single().bounds().top, "first row's top at $w")
                assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == ExitCardTag }, "no card at $w")
            }
        }
    }

    @Test
    fun cardsThatArriveLateShowAtTheTop() {
        var current by mutableStateOf<CrashSummary?>(null)
        scene(700, crashes, summary = { current }) {
            val rowTop = text("com.example.shop").single().bounds().top
            current = summary
            frames(30)
            val title = text(exitCardTitle(44)).single().bounds()
            assertTrue(title.top >= 0f && title.top < rowTop, "the cards show above the list at its top: $title")
            assertTrue(text("com.example.shop").single().bounds().top > rowTop, "the list moved down under them")
        }
    }

    @Test
    fun theDropboxValueHasTheNewestTime() {
        val t = DropboxTag("x", 3, LocalDateTime.of(2026, 12, 1, 3, 53).atZone(reportZone()).toInstant().toEpochMilli())
        assertEquals("3 · Dec 1, 03:53", dropboxValue(t))
    }

    // Share on a crash card: shows only when the screen is given onShare.

    private fun shareScene(width: Int, sharer: Sharer?, viaWindow: Boolean, onShare: (CrashEvent) -> Unit = {}, block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    *(sharer?.let { arrayOf(LocalSharer provides it) } ?: emptyArray()),
                ) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            val launcher = rememberShareLauncher()
                            CrashesScreen(
                                crashes, "", null, {}, CrashGrouping.Time, {},
                                onCopy = {}, onShowInLogcat = {}, onOpen = {},
                                onShare = if (viaWindow) crashShareAction(launcher) else onShare,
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

    private fun SceneDriver.openCard() {
        click(text("com.example.shop").single())
        frames(40)
    }

    private fun SceneDriver.pressShare(width: Int) {
        // At 360 the bar folds Share into the menu.
        val direct = text("Share").filter { it.bounds().let { b -> b.width > 0 && b.right <= width } }
        if (direct.isNotEmpty()) click(direct.last()) else {
            click(nodes().last { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("More") == true })
            frames(10)
            click(text("Share").last())
        }
        frames(10)
    }

    @Test
    fun crashShareCallsOnShareWithThatCrash() {
        for (w in widths) {
            val got = mutableListOf<CrashEvent>()
            shareScene(w, null, viaWindow = false, onShare = { got += it }) {
                openCard()
                pressShare(w)
                assertEquals(crashes, got, "$w")
            }
        }
    }

    @Test
    fun crashShareSendsText() {
        for (w in widths) {
            val sharer = RecordingSharer()
            shareScene(w, sharer, viaWindow = true) {
                openCard()
                pressShare(w)
                val request = sharer.requests.single()
                assertEquals(listOf<ShareItem>(ShareItem.Text(crashCopyText(crashes.single()))), request.items, "$w")
                assertEquals("${crashes.single().type.badge} com.example.shop", request.title, "$w")
            }
        }
    }

    @Test
    fun noCrashShareWithoutSupport() {
        for (w in widths) shareScene(w, null, viaWindow = true) {
            openCard()
            assertTrue(text("Share").isEmpty(), "$w: no Share action")
        }
    }
}
