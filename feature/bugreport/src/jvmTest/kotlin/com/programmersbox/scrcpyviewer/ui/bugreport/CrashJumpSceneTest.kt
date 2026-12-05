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
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashFlashTag
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashGrouping
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashesScreen
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opening Crashes on one crash ([CrashesScreen]'s focus): it scrolls to the card, opens it and flashes it once. */
class CrashJumpSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 900

    // Index 0 is the oldest, so it is the last card in the list.
    private val crashes = List(40) { n ->
        CrashEvent(
            if (n % 3 == 0) CrashType.Crash else CrashType.Anr,
            LocalDateTime.of(2026, 11, 1, 0, 0).plusHours(n * 7L), "com.example.app$n",
            "IllegalStateException: boom [$n]",
            listOf("java.lang.IllegalStateException: boom [$n]", "at com.example.app$n.Main.run(Main.kt:${1000 + n})"),
            CrashSource.MainText(n.toLong()),
        )
    }

    private class Jump(focus: CrashEvent?, filter: CrashType?) {
        var focus by mutableStateOf(focus)
        var filter by mutableStateOf(filter)
    }

    private fun scene(
        width: Int,
        jump: Jump,
        grouping: CrashGrouping = CrashGrouping.Time,
        reduce: Boolean = true,
        list: List<CrashEvent> = crashes,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            CrashesScreen(
                                list, "", jump.filter, { jump.filter = it }, grouping, {},
                                onCopy = {}, onShowInLogcat = {}, onOpen = {},
                                focus = jump.focus, onFocusDone = { jump.focus = null },
                            )
                        }
                    }
                }
            }
        })
        try {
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
    private fun SceneDriver.containing(part: String) = nodes().filter { n -> n.texts().any { part in it } }
    private fun SceneDriver.flashing() = nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == CrashFlashTag }

    /** The card for crash [n] is inside the window and open (its trace frame is shown and on screen). */
    private fun SceneDriver.assertOpenOnScreen(n: Int, width: Int) {
        val message = containing("IllegalStateException: boom [$n]").firstOrNull() ?: error("card $n not composed at $width")
        val b = message.bounds()
        assertTrue(b.top >= -0.5f && b.bottom <= height + 0.5f, "card $n on screen at $width: $b")
        assertTrue(b.left >= -0.5f && b.right <= width + 0.5f, "card $n inside the window at $width: $b")
        val frame = containing("Main.kt:${1000 + n}").firstOrNull() ?: error("card $n not open at $width")
        assertTrue(frame.bounds().top < height, "card $n's trace on screen at $width: ${frame.bounds()}")
    }

    @Test
    fun focusScrollsToTheCardAndOpensIt() {
        for (w in widths) {
            val jump = Jump(null, null)
            scene(w, jump) {
                frames(30)
                assertTrue(containing("IllegalStateException: boom [0]").isEmpty(), "the oldest card starts out of view at $w")
                jump.focus = crashes[0]
                frames(120)
                assertOpenOnScreen(0, w)
                assertNull(jump.focus, "focus handed back at $w")
            }
        }
    }

    @Test
    fun focusOnAWindowThatOpensOnItShowsIt() {
        val jump = Jump(crashes[3], null)
        scene(1000, jump) {
            frames(120)
            assertOpenOnScreen(3, 1000)
        }
    }

    @Test
    fun aFilterThatHidesTheCrashIsCleared() {
        val jump = Jump(null, CrashType.Anr)
        scene(700, jump) {
            frames(30)
            jump.focus = crashes[0]
            frames(120)
            assertNull(jump.filter, "the Anr filter hid a crash, so it cleared")
            assertOpenOnScreen(0, 700)
        }
    }

    @Test
    fun groupedByAppItStillFindsTheCard() {
        for (w in listOf(360, 1000)) {
            val jump = Jump(null, null)
            scene(w, jump, grouping = CrashGrouping.App) {
                frames(30)
                jump.focus = crashes[0]
                frames(120)
                assertOpenOnScreen(0, w)
            }
        }
    }

    @Test
    fun theCardFlashesOnceThenStops() {
        val jump = Jump(null, null)
        scene(1000, jump, reduce = false) {
            frames(30)
            jump.focus = crashes[0]
            var seen = false
            repeat(120) {
                frame()
                if (flashing()) seen = true
            }
            assertTrue(seen, "the card flashed")
            assertEquals(false, flashing(), "the flash ended")
            assertOpenOnScreen(0, 1000)
        }
    }

    @Test
    fun reduceMotionOpensWithoutAFlash() {
        val jump = Jump(null, null)
        scene(1000, jump, reduce = true) {
            frames(30)
            jump.focus = crashes[0]
            repeat(120) {
                frame()
                assertEquals(false, flashing(), "no flash under reduce motion")
            }
            assertOpenOnScreen(0, 1000)
        }
    }

    @Test
    fun withNoCrashesTheFocusIsHandedBack() {
        val jump = Jump(crashes[0], null)
        scene(700, jump, list = emptyList()) {
            frames(10)
            assertNull(jump.focus, "nothing to jump to: focus handed back")
        }
    }

    @Test
    fun aProtobufTombstoneHasNoOpenAction() {
        val pb = CrashEvent(
            CrashType.Native, LocalDateTime.of(2026, 11, 30, 11, 41), "com.example.native", "signal 11 (SIGSEGV)",
            listOf("#00 pc 0000 /system/lib64/libfoo.so"), CrashSource.ZipEntry("FS/data/tombstones/tombstone_05.pb"),
        )
        val text = pb.copy(at = pb.at.minusHours(1), source = CrashSource.ZipEntry("FS/data/tombstones/tombstone_04"))
        assertNull(com.programmersbox.scrcpyviewer.ui.bugreport.sections.openLabel(pb))
        assertEquals("Open tombstone", com.programmersbox.scrcpyviewer.ui.bugreport.sections.openLabel(text))
        fun SceneDriver.labelled(label: String) = nodes().count { n ->
            label in n.texts() || n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        }
        val jump = Jump(pb, null)
        scene(1000, jump, list = listOf(pb, text)) {
            frames(60)
            assertTrue(containing("libfoo.so").isNotEmpty(), "the .pb card is open")
            assertEquals(0, labelled("Open tombstone"), "no open action on the open .pb card")
            jump.focus = text
            frames(60)
            assertTrue(labelled("Open tombstone") > 0, "the text tombstone keeps its open action")
        }
    }
}
