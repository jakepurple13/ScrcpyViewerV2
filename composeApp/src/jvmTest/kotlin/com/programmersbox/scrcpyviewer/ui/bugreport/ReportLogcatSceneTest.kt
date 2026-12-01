package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.ui.mirror.logcat.WithLogcatWrap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LocalLogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatTab
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.MemoryLogcatWrap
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
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A saved report's Logcat section inside a report window, read off the semantics tree. Motion is off: CI runners
 * report reduce motion on. Filtering runs on a background thread, so each check waits for its result.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ReportLogcatSceneTest {
    private val dir: Path = createTempDirectory("report-logcat-scene")
    private val scope = CoroutineScope(SupervisorJob())
    private val toasts = mutableListOf<String>()
    private val awtSource = Canvas()

    private val main = """
        == dumpstate: 2026-11-30 11:42:07

        ------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
        --------- beginning of main
        11-30 11:40:00.000  1000  1500  1500 I ActivityManager: Start proc 18402:com.example.shop/u0a231 for activity
        11-30 11:40:00.100  1000  1500  1500 I ActivityManager: Start proc 18500:com.example.mail/u0a232 for service
        11-30 11:40:01.000 10231 18402 18402 V Shop: verbose line
        11-30 11:40:02.000 10231 18402 18402 D Shop: debug line
        11-30 11:40:03.000 10231 18402 18402 I Shop: info line
        11-30 11:40:04.000 10232 18500 18500 W Mail: warn line
        11-30 11:40:05.000 10232 18500 18500 E Mail: error line
        --------- beginning of crash
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: FATAL EXCEPTION: main
        11-30 11:41:05.000 10231 18402 18402 E AndroidRuntime: Process: com.example.shop, PID: 18402
        ------ 0.050s was the duration of 'SYSTEM LOG' ------
    """.trimIndent() + "\n"

    private val file: BugReportFile = runBlocking {
        BugReportFile.open(writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to main), dir.resolve("cache"))
    }
    private val log: ReportLog = runBlocking { ReportLog.build(file) }
    private val state = ReportLogcatState(log, scope, initialQuery = null, initialMine = "com.example.shop")

    @AfterTest
    fun tearDown() {
        state.close()
        scope.cancel()
        log.close()
        file.close()
    }

    /** The section on screen; the sidebar changes it. */
    private var selected by mutableStateOf(ReportSection.Logcat)

    /** The scene's wrap switch; [scene] provides it, so a test can flip it as the status bar would. */
    private val wrap = MemoryLogcatWrap()

    private fun scene(
        width: Int,
        start: ReportSection = ReportSection.Logcat,
        st: ReportLogcatState = state,
        motion: Boolean = false,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        selected = start
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides !motion, LocalLogcatWrap provides wrap) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = selected,
                                onSelect = { selected = it },
                                badges = mapOf(ReportSection.Crashes to SectionBadge.Count(1, alert = true)),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { section ->
                                if (section == ReportSection.Logcat) {
                                    ReportLogcatScreen(st, toast = { toasts += it }, motion = motion)
                                } else {
                                    SectionPlaceholder(section)
                                }
                            }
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
    private fun SemanticsNode.inside(width: Int) = bounds().let {
        it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f && it.top >= -0.5f && it.bottom <= 700.5f
    }

    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.textContaining(part: String) = nodes().filter { n -> n.texts().any { part in it } }
    private fun SceneDriver.shownText(label: String) = text(label).any { it.size.width > 0 }

    /** The Logcat filter (the window's toolbar has a search field too). */
    private fun SceneDriver.field(): SemanticsNode = checkNotNull(
        nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.EditableText) != null &&
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Logcat filter") == true
        },
    ) { "no field" }

    private fun SceneDriver.click(node: SemanticsNode, alt: Boolean = false) {
        val c = node.bounds().center
        val mods = PointerKeyboardModifiers(isAltPressed = alt)
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse, keyboardModifiers = mods)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary, keyboardModifiers = mods)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary, keyboardModifiers = mods)
        frames(10)
    }

    private fun key(id: Int, code: Int, char: Char = AwtKeyEvent.CHAR_UNDEFINED, mods: Int = 0): KeyEvent {
        val typed = id == AwtKeyEvent.KEY_TYPED
        val awt = AwtKeyEvent(awtSource, id, 0L, mods, if (typed) AwtKeyEvent.VK_UNDEFINED else code, char)
        val type = when (id) {
            AwtKeyEvent.KEY_PRESSED -> KeyEventType.KeyDown
            AwtKeyEvent.KEY_RELEASED -> KeyEventType.KeyUp
            else -> KeyEventType.Unknown
        }
        return KeyEvent(
            Key(if (typed) AwtKeyEvent.VK_UNDEFINED else code), type, codePoint = char.code,
            isCtrlPressed = mods and AwtKeyEvent.CTRL_DOWN_MASK != 0,
            isMetaPressed = mods and AwtKeyEvent.META_DOWN_MASK != 0,
            nativeEvent = awt,
        )
    }

    private fun SceneDriver.type(text: String) = text.forEach { c ->
        val code = AwtKeyEvent.getExtendedKeyCodeForChar(c.code)
        scene.sendKeyEvent(key(AwtKeyEvent.KEY_PRESSED, code, c))
        scene.sendKeyEvent(key(AwtKeyEvent.KEY_TYPED, code, c))
        scene.sendKeyEvent(key(AwtKeyEvent.KEY_RELEASED, code, c))
        frame()
    }

    private fun SceneDriver.press(code: Int, mods: Int = 0) {
        scene.sendKeyEvent(key(AwtKeyEvent.KEY_PRESSED, code, mods = mods))
        scene.sendKeyEvent(key(AwtKeyEvent.KEY_RELEASED, code, mods = mods))
        frames(5)
    }

    /** Renders frames until the filter has settled with [rows] rows (it runs on another thread). */
    private fun SceneDriver.awaitRows(rows: Int, st: ReportLogcatState = state) {
        repeat(400) {
            frames(2)
            if (st.settled.value && st.shown.value.size == rows) {
                frames(20)
                return
            }
            Thread.sleep(5)
        }
        error("expected $rows rows, have ${st.shown.value.size} (settled ${st.settled.value})")
    }

    @Test
    fun typingLevelWarnLeavesWarningsAndErrors() = scene(1000) {
        awaitRows(8)
        assertTrue(shownText("verbose line"), "every line at first")
        assertTrue(textContaining(" of 8 lines").any { it.texts().any { t -> t.startsWith("8 of") } }, "8 of 8 lines")
        click(field())
        type("level:warn")
        awaitRows(3)
        assertFalse(shownText("verbose line"))
        assertFalse(shownText("info line"))
        assertTrue(shownText("warn line"))
        assertTrue(shownText("error line"))
        assertTrue(shownText("FATAL EXCEPTION: main"))
        assertTrue(textContaining("3 of 8 lines").isNotEmpty(), "status counts the shown lines")
    }

    @Test
    fun crashesChipAddsIsCrash() = scene(1000) {
        awaitRows(8)
        click(text("Crashes").first())
        assertEquals("is:crash", state.query)
        awaitRows(1)
        assertTrue(shownText("FATAL EXCEPTION: main"))
        click(text("Crashes").first())
        assertEquals("", state.query)
    }

    @Test
    fun tagClickFiltersAndAltClickHides() = scene(1000) {
        awaitRows(8)
        click(text("Mail").first())
        assertEquals("tag:Mail", state.query)
        assertEquals("Filtering to Mail", toasts.last())
        awaitRows(2)
        state.query = ""
        awaitRows(8)
        click(text("Shop").first(), alt = true)
        assertEquals("-tag:Shop", state.query)
        assertEquals("Hiding Shop", toasts.last())
        awaitRows(5)
    }

    @Test
    fun mineMenuListsTheReportsPackages() = scene(1000) {
        awaitRows(8)
        assertTrue(text("mine =").isNotEmpty())
        click(text("com.example.shop").first())
        assertTrue(text("com.example.mail").isNotEmpty(), "the menu lists the report's packages")
        assertTrue(text("com.example.shop").size >= 2, "the picked package is in the menu too")
        click(text("com.example.mail").last())
        assertEquals("com.example.mail", state.mine)
        state.query = "package:mine"
        awaitRows(2)
        assertTrue(shownText("warn line"))
    }

    @Test
    fun columnsHideByWindowWidth() {
        for (w in listOf(360, 520, 700, 1000)) scene(w) {
            awaitRows(8)
            val pkg = shownText("PACKAGE")
            val ids = shownText("PID-TID")
            // The section is about 800 dp wide at 1000, 524 at 700, 376 at 520 and 295 at 360.
            when (w) {
                1000 -> assertTrue(pkg && ids && shownText("com.example.mail"), "$w: package and pid-tid shown")
                700 -> assertTrue(!pkg && ids && !shownText("com.example.mail"), "$w: package hidden, pid-tid shown")
                520, 360 -> assertTrue(!pkg && !ids && !shownText("18500-18500"), "$w: both hidden")
            }
            if (w >= 700) assertTrue(shownText("18500-18500"), "$w: pid-tid cells")
            // Every row keeps room for its message.
            val message = text("error line").single()
            assertTrue(message.inside(w) && message.bounds().left <= w - 150, "$w: the message has room (starts at ${message.bounds().left})")
            val status = textContaining(" of 8 lines")
            assertTrue(status.isNotEmpty() && status.all { it.inside(w) }, "$w: status inside the window")
            assertTrue(field().inside(w), "$w: filter field inside the window")
            for (label in listOf("Crashes", "Warnings and up")) {
                assertTrue(text(label).all { it.inside(w) && it.size.width >= 40 }, "$w: \"$label\" chip inside, not squeezed")
            }
        }
    }

    @Test
    fun bufferIsSuggestedHereNotInTheLiveTab() {
        scene(1000) {
            awaitRows(8)
            click(field())
            frames(10)
            assertTrue(text("level:").isNotEmpty(), "key suggestions are open")
            assertTrue(text("buffer:").isNotEmpty(), "buffer: is suggested in a report")
        }
        onEdt {
            val liveScope = CoroutineScope(SupervisorJob())
            val controller = LogcatController(null, liveScope, {})
            val d = SceneDriver(ImageComposeScene(700, 600, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    WithLogcatWrap { Surface(Modifier.fillMaxSize()) { LogcatTab(controller, 700.dp, motion = false, isMac = true) } }
                }
            })
            try {
                d.frames(10)
                d.click(d.field())
                d.frames(10)
                assertTrue(d.text("level:").isNotEmpty(), "key suggestions are open")
                assertTrue(d.text("buffer:").isEmpty(), "no buffer: in the live tab")
            } finally {
                d.scene.close()
                liveScope.cancel()
            }
        }
    }

    @Test
    fun commandKeysWorkRightAfterPickingLogcatInTheSidebar() = scene(1000, start = ReportSection.Overview) {
        state.query = "level:warn"
        click(text("Logcat").first())
        assertEquals(ReportSection.Logcat, selected)
        awaitRows(3)
        // No click in the section: the window's key handler routes ⌘F and ⌘K to Logcat.
        windowPress(AwtKeyEvent.VK_F, AwtKeyEvent.META_DOWN_MASK)
        frames(5)
        assertEquals(true, field().config.getOrNull(SemanticsProperties.Focused), "⌘F focuses the filter")
        windowPress(AwtKeyEvent.VK_K, AwtKeyEvent.META_DOWN_MASK)
        assertEquals("", state.query, "⌘K clears it")
        awaitRows(8)
        // Another section: the keys are not Logcat's.
        click(text("Overview").first())
        state.query = "level:warn"
        windowPress(AwtKeyEvent.VK_K, AwtKeyEvent.META_DOWN_MASK)
        assertEquals("level:warn", state.query)
    }

    /** A key as the report window delivers it: its handler first ([reportLogcatKey]), then the focused content. */
    private fun SceneDriver.windowPress(code: Int, mods: Int) {
        val logcat = if (selected == ReportSection.Logcat) state else null
        for (id in listOf(AwtKeyEvent.KEY_PRESSED, AwtKeyEvent.KEY_RELEASED)) {
            val e = key(id, code, mods = mods)
            if (!reportLogcatKey(e, logcat, isMac = true)) scene.sendKeyEvent(e)
        }
        frames(5)
    }

    @Test
    fun aFailedFilterSettlesEmptyAndSaysWhy() {
        val failing = ReportLogcatState(log, scope, "level:warn", null) { _, _, _ -> throw java.io.IOException("disk gone") }
        try {
            var waited = 0
            while (!failing.settled.value && waited++ < 400) Thread.sleep(5)
            assertTrue(failing.settled.value)
            assertEquals(0, failing.shown.value.size)
            assertEquals("Couldn't filter these lines: disk gone", failing.error.value)
        } finally {
            failing.close()
        }
    }

    @Test
    fun windowSearchNarrowsOnTopOfTheFilter() = scene(1000) {
        state.query = "level:warn"
        awaitRows(3)
        state.search = "error"
        awaitRows(1)
        assertTrue(shownText("error line"))
        assertFalse(shownText("warn line"))
    }

    @Test
    fun noMatchesSaysSo() = scene(700) {
        state.query = "tag:Nothing"
        awaitRows(0)
        assertTrue(text("No lines match this filter.").isNotEmpty())
    }

    @Test
    fun startingMineIsTheNewestCrashsApp() {
        fun crash(pkg: String, minute: Int) = CrashEvent(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, minute), pkg, "boom", emptyList(), CrashSource.MainText(0),
        )
        assertEquals("com.b", startingMine(listOf(crash("com.a", 1), crash("com.b", 5), crash("/system/bin/x", 9))))
        assertNull(startingMine(emptyList()))
    }

    @Test
    fun levelCountsFollowTheFilter() = scene(1000) {
        awaitRows(8)
        state.query = "level:error"
        awaitRows(2)
        assertEquals(mapOf(LogLevel.Error to 2), state.levelCounts.value)
    }

    private fun SceneDriver.described(label: String) =
        nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    @Test
    fun wrapButtonShownWide() {
        // The section is under 420 dp at a 520 window (376), so only 700 and 1000 keep the button in the bar.
        for (w in listOf(700, 1000)) scene(w) {
            awaitRows(8)
            val button = described("Soft wrap")
            assertTrue(button.size == 1 && button.single().inside(w), "$w: Soft wrap shown inside the window")
            assertTrue(described("More status options").isEmpty(), "$w: no ⋮ while the button shows")
            click(button.single())
            assertTrue(wrap.wrap, "$w: the button turns wrap on")
            click(described("Soft wrap").single())
            assertFalse(wrap.wrap, "$w: and off again")
        }
    }

    @Test
    fun wrapFoldsIntoMenuAt360() {
        for (w in listOf(360, 520)) scene(w) {
            awaitRows(8)
            assertTrue(described("Soft wrap").isEmpty(), "$w: no Soft wrap button")
            val more = described("More status options")
            assertTrue(more.size == 1 && more.single().inside(w), "$w: ⋮ inside the window")
            click(more.single())
            val item = text("Wrap lines")
            assertTrue(item.isNotEmpty(), "$w: the menu has Wrap lines")
            click(item.first())
            assertTrue(wrap.wrap, "$w: Wrap lines turns wrap on")
            wrap.toggle()
            frames(10)
        }
    }

    /** A report whose first line is a [chars]-char stack-like message, then a short one. */
    private fun withLong(chars: Int = 2_000, block: (ReportLogcatState) -> Unit) {
        val long = buildString {
            append("java.lang.IllegalStateException: boom")
            while (length < chars) append(" at com.example.shop.CheckoutFragment.onViewCreated(CheckoutFragment.kt:${length % 97})")
        }.take(chars)
        val text = listOf(
            "== dumpstate: 2026-11-30 11:42:07",
            "",
            "------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------",
            "--------- beginning of main",
            "11-30 11:40:00.000 10231 18402 18402 I Shop: $long",
            "11-30 11:40:01.000 10231 18402 18402 I Shop: after line",
            "------ 0.050s was the duration of 'SYSTEM LOG' ------",
        ).joinToString("\n", postfix = "\n")
        val f = runBlocking {
            BugReportFile.open(writeFixtureZip(dir.resolve("long.zip"), "main_entry.txt" to "l.txt", "l.txt" to text), dir.resolve("long-cache"))
        }
        val l = runBlocking { ReportLog.build(f) }
        val st = ReportLogcatState(l, scope, initialQuery = null, initialMine = null)
        try {
            block(st)
        } finally {
            st.close()
            l.close()
            f.close()
        }
    }

    @Test
    fun wrapGrowsLongRow() = withLong { st ->
        for (w in listOf(360, 1000)) scene(w, st = st) {
            awaitRows(2, st)
            val message = { textContaining("IllegalStateException: boom").single().bounds() }
            val off = message().height
            wrap.toggle()
            frames(30)
            val on = message().height
            assertTrue(on > off * 3, "$w: the wrapped row is taller ($off -> $on)")
            val out = nodes().filter { it.size.width > 0 && it.bounds().right > w + 0.5f }
            assertTrue(out.isEmpty(), "$w: nothing past the right edge: ${out.map { it.texts() to it.bounds() }}")
            wrap.toggle()
            frames(30)
        }
    }

    @Test
    fun wrapAnimatesHeight() = withLong(chars = 600) { st ->
        scene(1000, st = st, motion = true) {
            awaitRows(2, st)
            frames(60)
            val below = { text("after line").single().bounds().top }
            val off = below()
            wrap.toggle()
            // The glide starts on the frame after the flip (that one still shows the old height).
            frames(3)
            val mid = below()
            frames(90)
            val on = below()
            frames(10)
            assertEquals(on, below(), "settled")
            assertTrue(on > off + 100, "the row below moved down ($off -> $on)")
            assertTrue(mid > off && mid < on, "a few frames in, the row is between ($off < $mid < $on)")
            wrap.toggle()
            frames(3)
            val back = below()
            frames(90)
            assertEquals(off, below(), "back to one line")
            assertTrue(back > off && back < on, "unwrapping glides too ($off < $back < $on)")
        }
    }

    /** A report of [lines] info lines, with an error at each row of [errors] and a warning at each of [warns]. */
    private fun withLines(lines: Int, errors: Set<Int>, warns: Set<Int> = emptySet(), block: (ReportLogcatState) -> Unit) {
        val rows = (0 until lines).map { r ->
            val (level, word) = when (r) {
                in errors -> 'E' to "error"
                in warns -> 'W' to "warning"
                else -> 'I' to "line"
            }
            "11-30 11:40:%02d.%03d 10231 18402 18402 %s Shop: %s at row %d".format(r / 1000, r % 1000, level, word, r)
        }
        val text = (
            listOf(
                "== dumpstate: 2026-11-30 11:42:07",
                "",
                "------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------",
                "--------- beginning of main",
            ) + rows + "------ 0.050s was the duration of 'SYSTEM LOG' ------"
            ).joinToString("\n", postfix = "\n")
        val f = runBlocking {
            BugReportFile.open(writeFixtureZip(dir.resolve("many.zip"), "main_entry.txt" to "n.txt", "n.txt" to text), dir.resolve("many-cache"))
        }
        val l = runBlocking { ReportLog.build(f) }
        val st = ReportLogcatState(l, scope, initialQuery = null, initialMine = null)
        try {
            block(st)
        } finally {
            st.close()
            l.close()
            f.close()
        }
    }

    private fun SceneDriver.strip(): SemanticsNode = described("Error and warning marks").single()

    /** Clicks the marks strip at [fraction] of its height, a pixel below that point (a tick's top). */
    private fun SceneDriver.clickStrip(fraction: Float) {
        val b = strip().bounds()
        val at = Offset(b.center.x, b.top + b.height * fraction + 1f)
        scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(10)
    }

    @Test
    fun marksJumpToError() = withLines(500, errors = setOf(400)) { st ->
        for (w in listOf(360, 520, 700, 1000)) scene(w, st = st) {
            awaitRows(500, st)
            assertFalse(shownText("error at row 400"), "$w: row 400 starts off screen")
            val b = strip().bounds()
            assertTrue(b.width == 12f && b.right <= w - 9.5f && b.left > w - 40f, "$w: a 12 dp strip left of the scrollbar ($b)")
            // The 22 dp gutter (strip + scrollbar) leaves every row's text room: none squeezed under 40 px. As in
            // NarrowWidthsTest, a short word laid out whole on one line (the "Shop" tag) is not squeezed.
            val squeezed = nodes().filter { n ->
                if (n.size.width !in 1..39 || n.size.height <= 0 || n.texts().none { it.length > 3 }) return@filter false
                val layouts = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
            }
            assertTrue(squeezed.isEmpty(), "$w: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
            clickStrip(400f / 500)
            assertTrue(shownText("error at row 400"), "$w: clicking the tick shows row 400")
        }
    }

    @Test
    fun clickAwayFromTicksDoesNothing() = withLines(500, errors = setOf(400)) { st ->
        scene(1000, st = st) {
            awaitRows(500, st)
            clickStrip(0.1f)
            assertTrue(shownText("line at row 0"), "no tick there: the list stays at the top")
        }
    }

    @Test
    fun marksFollowAFilterDownToOneLineAndNone() = withLines(500, errors = setOf(400), warns = setOf(10)) { st ->
        scene(1000, st = st) {
            awaitRows(500, st)
            clickStrip(10f / 500)
            assertTrue(shownText("warning at row 10"), "the warning's tick jumps to it")
            st.query = "level:error"
            awaitRows(1, st)
            // One line left: its tick sits at the top.
            clickStrip(0f)
            assertTrue(shownText("error at row 400"))
            st.query = "tag:Nothing"
            awaitRows(0, st)
            clickStrip(0f)
            assertTrue(text("No lines match this filter.").isNotEmpty(), "no lines, no ticks, no crash")
        }
    }
}
