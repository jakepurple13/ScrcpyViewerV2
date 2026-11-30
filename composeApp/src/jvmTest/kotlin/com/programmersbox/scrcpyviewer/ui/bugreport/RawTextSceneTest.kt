package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.RawTarget
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.awt.Canvas
import java.awt.event.KeyEvent as AwtKeyEvent
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The raw text window's content at 360, 520, 700 and 1000 dp, read off the semantics tree. Motion is off: CI runners
 * report reduce motion on. The index builds and Find runs on other threads, so checks wait for them.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RawTextSceneTest {
    private val dir: Path = createTempDirectory("raw-text-scene")
    private val scope = CoroutineScope(SupervisorJob())
    private val awtSource = Canvas()

    /** 400 lines: a header, three sections, and a crash at line 301 (1-based) inside SYSTEM LOG. */
    private val main = buildString {
        append("== dumpstate: 2026-11-30 11:42:07\n")
        append("------ KERNEL LOG (dmesg) ------\n")
        for (i in 3..100) append("<6>[ $i.000] kernel line $i\n")
        append("------ SYSTEM LOG (logcat -v threadtime -d *:v) ------\n")
        for (i in 102..300) append("11-30 11:40:00.000  1000  1500  1500 I ActivityManager: system line $i\n")
        append("11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: FATAL EXCEPTION: main\n")
        for (i in 302..350) append("11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: \tat frame $i\n")
        append("------ EVENT LOG (logcat -b events -d) ------\n")
        for (i in 352..400) append("11-30 11:41:06.000  1000  1500  1500 I am_proc_died: event line $i\n")
    }
    private val crashOffset = main.indexOf("11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: FATAL").toLong()

    private val file: BugReportFile = runBlocking {
        BugReportFile.open(writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to main), dir.resolve("cache"))
    }

    private val opened = mutableListOf<RawTextState>()

    @AfterTest
    fun tearDown() {
        opened.forEach { it.close() }
        scope.cancel()
        file.close()
        dir.toFile().deleteRecursively()
    }

    private fun state(start: RawTarget = RawTarget.Top, sections: Boolean = true) =
        RawTextState("bugreport-a15xus-2026-11-30.txt", scope, start) {
            RawSource(file.mainPath, if (sections) file.sections else emptyList())
        }.also { opened += it }

    private fun scene(width: Int, state: RawTextState, opens: MutableList<Unit> = mutableListOf(), block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 640, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(640.dp)) {
                            RawTextContent(state, onOpenExternally = { opens += Unit })
                        }
                    }
                }
            }
        })
        try {
            d.awaitReady(state)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.awaitReady(state: RawTextState) {
        repeat(400) {
            frames(2)
            if (state.index.value != null) {
                frames(30)
                return
            }
            Thread.sleep(5)
        }
        error("the index never built (${state.error.value})")
    }

    private fun SceneDriver.awaitFind(state: RawTextState, count: Int) {
        repeat(400) {
            frames(2)
            if (!state.finding.value && state.matches.value.size == count) {
                frames(20)
                return
            }
            Thread.sleep(5)
        }
        error("expected $count matches, have ${state.matches.value.size}")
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
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    /** Visible (not clipped away) inside the [width] × 640 window. */
    private fun SemanticsNode.shown(width: Int): Boolean {
        val b = boundsInRoot
        return b.width > 0f && b.height > 0f && b.left >= -0.5f && b.right <= width + 0.5f && b.top >= -0.5f && b.bottom <= 640.5f
    }

    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    private fun SceneDriver.textNodes(part: String) = nodes().filter { n -> n.texts().any { part in it } }
    private fun SceneDriver.shownText(part: String, width: Int) = textNodes(part).any { it.shown(width) }
    private fun SceneDriver.shownDescribed(label: String, width: Int) = nodes().any { it.described(label) && it.shown(width) }

    private fun SceneDriver.click(node: SemanticsNode) {
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(30)
    }

    /** Clicks the innermost clickable node under [node]'s centre. */
    private fun SceneDriver.clickAt(node: SemanticsNode) =
        click(nodes().last { SemanticsActions.OnClick in it.config && it.bounds().contains(node.bounds().center) })

    private fun key(code: Int, mods: Int = 0, shift: Boolean = false): KeyEvent = KeyEvent(
        Key(code), KeyEventType.KeyDown,
        isCtrlPressed = mods and AwtKeyEvent.CTRL_DOWN_MASK != 0,
        isMetaPressed = mods and AwtKeyEvent.META_DOWN_MASK != 0,
        isShiftPressed = shift,
        nativeEvent = AwtKeyEvent(awtSource, AwtKeyEvent.KEY_PRESSED, 0L, mods, code, AwtKeyEvent.CHAR_UNDEFINED),
    )

    @Test
    fun aCrashOpensOnItsLineNearTheTop() = scene(1000, state(RawTarget.Byte(crashOffset))) {
        val crash = textNodes("FATAL EXCEPTION: main").filter { it.shown(1000) }
        assertTrue(crash.isNotEmpty(), "the crash line is on screen")
        // Second row: one line of context above it.
        assertTrue(shownText("system line 300", 1000), "the line before it shows")
        assertFalse(shownText("system line 290", 1000), "scrolled down to it")
        assertTrue(shownText("Line 300", 1000), "the toolbar tells the first line on screen")
    }

    @Test
    fun aLaterRequestMovesThereAndJumpListFollows() {
        val s = state()
        scene(1000, s) {
            assertTrue(shownText("== dumpstate", 1000))
            assertEquals("dumpstate header", s.currentSection()?.title, "the jump list's current section at the top")
            s.goTo(RawTarget.Line(360))
            frames(60)
            assertTrue(shownText("event line 360", 1000))
            assertEquals("EVENT LOG", s.currentSection()?.title)
            // A jump list click opens a section on its header line.
            clickAt(nodes().first { "SYSTEM LOG" in it.texts() && it.shown(1000) })
            frames(60)
            assertEquals("SYSTEM LOG", s.currentSection()?.title)
            assertTrue(shownText("------ SYSTEM LOG", 1000), "the header line shows")
        }
    }

    @Test
    fun jumpListAt700SectionsButtonAt360() {
        for (w in listOf(1000, 700, 520)) scene(w, state()) {
            assertTrue(shownText("EVENT LOG", w), "$w: the jump list lists the sections")
            assertFalse(shownDescribed("Sections", w) || shownText("Sections", w), "$w: no Sections button")
        }
        scene(360, state()) {
            assertFalse(shownText("EVENT LOG", 360), "360: no jump list")
            clickAt(nodes().first { (it.described("Sections") || "Sections" in it.texts()) && it.shown(360) })
            assertTrue(shownText("EVENT LOG", 360), "the Sections menu lists them")
        }
    }

    @Test
    fun noJumpListForAFileWithoutSections() = scene(1000, state(sections = false)) {
        assertFalse(nodes().any { "EVENT LOG" in it.texts() && it.shown(1000) }, "no jump list rows")
        assertFalse(nodes().any { it.described("Sections") }, "no Sections button either")
        assertTrue(shownText("------ EVENT LOG", 1000).not() && shownText("== dumpstate", 1000), "the text itself shows")
    }

    @Test
    fun openInDefaultAppAtEveryWidth() {
        for (w in listOf(360, 520, 700, 1000)) {
            val opens = mutableListOf<Unit>()
            scene(w, state(), opens) {
                val node = nodes().firstOrNull { it.described("Open in default app") && it.shown(w) }
                assertTrue(node != null, "$w: Open in default app is shown")
                clickAt(node!!)
                assertEquals(1, opens.size, "$w: it opens")
                assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.EditableText) != null && it.shown(w) }, "$w: Find is inside the window")
            }
        }
    }

    /** Reduce motion: crossing 520 dp never pushes Open in default app out, not even for a frame (its 20 dp icon whole). */
    @Test
    fun foldingKeepsOpenInDefaultAppWholeUnderReduceMotion() = onEdt {
        val s = state()
        var width by mutableStateOf(700)
        val d = SceneDriver(ImageComposeScene(700, 640, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(640.dp)) { RawTextContent(s, onOpenExternally = {}) }
                    }
                }
            }
        })
        try {
            d.awaitReady(s)
            for (w in listOf(519, 700, 519)) {
                width = w
                repeat(12) { frame ->
                    d.frame()
                    val open = d.nodes().filter { it.described("Open in default app") }
                    assertTrue(
                        open.isNotEmpty() && open.all { it.boundsInRoot.right <= w + 0.5f && it.boundsInRoot.width >= 19.5f },
                        "$w, frame $frame: Open in default app whole inside the window (${open.map { it.boundsInRoot }})",
                    )
                }
            }
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun findCountsAndStepsThroughMatches() {
        val s = state()
        scene(1000, s) {
            s.find = "fatal exception"
            awaitFind(s, 1)
            assertTrue(shownText("1 of 1", 1000), "the count")
            assertTrue(shownText("FATAL EXCEPTION: main", 1000), "the match scrolled into view")
            s.find = "AndroidRuntime"
            awaitFind(s, 50)
            assertTrue(shownText("1 of 50", 1000))
            // Keys arrive at the window first.
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_G, AwtKeyEvent.META_DOWN_MASK), s, isMac = true))
            frames(30)
            assertTrue(shownText("2 of 50", 1000), "⌘G: next")
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_G, AwtKeyEvent.META_DOWN_MASK, shift = true), s, isMac = true))
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_G, AwtKeyEvent.META_DOWN_MASK, shift = true), s, isMac = true))
            frames(30)
            assertTrue(shownText("50 of 50", 1000), "⇧⌘G: previous wraps")
            assertFalse(rawTextKey(key(AwtKeyEvent.VK_ENTER), s, isMac = true), "Enter is Find's only while it has focus")
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_F, AwtKeyEvent.META_DOWN_MASK), s, isMac = true))
            frames(10)
            assertTrue(s.findFocused, "⌘F focuses Find")
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_ENTER), s, isMac = true))
            frames(30)
            assertTrue(shownText("1 of 50", 1000), "Enter: next")
            assertTrue(rawTextKey(key(AwtKeyEvent.VK_ESCAPE), s, isMac = true))
            frames(10)
            assertEquals("", s.find, "Esc clears Find")
            assertFalse(rawTextKey(key(AwtKeyEvent.VK_G, AwtKeyEvent.CTRL_DOWN_MASK), s, isMac = true), "Ctrl+G is not ⌘G on a Mac")
        }
    }
}
