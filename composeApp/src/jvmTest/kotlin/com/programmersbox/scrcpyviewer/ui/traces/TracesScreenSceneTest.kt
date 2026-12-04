package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.traces.PerfettoLauncher
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.isOpenReportKey
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Traces screen over a real library in temp folders and sessions whose tool is not downloaded (every trace waits
 * on the Ask card). One scene per width; motion off unless a test turns it on (CI reports reduce motion).
 */
@OptIn(ExperimentalComposeUiApi::class)
class TracesScreenSceneTest {
    private val f = TracesFixture()
    private val height = 800

    @AfterTest
    fun tearDown() = f.close()

    private class Ctx(
        val driver: SceneDriver,
        val width: Int,
        val snackbar: SnackbarHostState,
        val log: MutableList<String>,
        val primary: () -> Color,
        val state: () -> TracesState,
    )

    private fun scene(
        width: Int,
        reduce: Boolean = true,
        scanning: Boolean? = null,
        recording: List<TraceRecordJob> = emptyList(),
        block: Ctx.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val snackbar = SnackbarHostState()
        val log = mutableListOf<String>()
        var made: TracesState? = null
        var primary = Color.Unspecified
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info, LocalSnackbarHostState provides snackbar) {
                    Surface {
                        // The main window's own handler (Main.kt): ⌘⇧O (Ctrl+Shift+O) opens the bug report picker,
                        // seen before any content.
                        Box(
                            Modifier.width(width.dp).height(height.dp).onPreviewKeyEvent { event ->
                                isOpenReportKey(event).also { if (it && event.type == KeyEventType.KeyDown) log += "reportPicker" }
                            },
                        ) {
                            val scope = rememberCoroutineScope()
                            primary = MaterialTheme.colorScheme.primary
                            val state = remember { TracesState(f.library, f.sessions, scope, closeWindow = { log += "closeWindow" }).also { made = it } }
                            val launcher = remember { PerfettoLauncher(scope) }
                            DisposableEffect(state) { onDispose { state.dispose() } }
                            val entries by f.library.entries.collectAsState()
                            val scan by f.library.scanningReports.collectAsState()
                            TracesScreen(
                                state, entries, scanning ?: scan, onOpenFile = { log += "openFile" },
                                onRecord = { log += "record" },
                                onOpenWindow = { log += "window:$it" }, perfetto = launcher, tool = f.tool,
                                panes = rememberListDetailPanes(),
                                recording = recording,
                                onStopRecording = { log += "stop:$it" },
                            )
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            Ctx(d, width, snackbar, log, { primary }) { assertNotNull(made) }.block()
        } finally {
            d.scene.close()
        }
    }

    private fun Ctx.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.shown(width: Int) = bounds().let { it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f } &&
        boundsInRoot.width > 0f && boundsInRoot.height > 0f

    private fun Ctx.text(label: String) = nodes().filter { label in it.texts() && it.shown(width) }
    private fun Ctx.described(label: String) = nodes().filter { label in it.described() && it.shown(width) }

    /**
     * The header's Open file… as a labeled button or, once `AdaptiveRow` drops its label, as an icon named by it. The
     * two-pane list is 300 dp at any window width, and wider fonts (DejaVu on Linux CI) fold the label there.
     */
    private fun Ctx.openFile() = text(OpenTraceFileText) + described(OpenTraceFileText)
    private fun Ctx.tagged(tag: String) = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun Ctx.click(label: String) {
        press(label)
        driver.frames(60)
    }

    /** Clicks [label] without running frames after. */
    private fun Ctx.press(label: String) {
        val target = assertNotNull((text(label) + described(label)).lastOrNull(), "no \"$label\" (texts ${nodes().flatMap { it.texts() }})").bounds()
        val node = nodes().filter { SemanticsActions.OnClick in it.config && it.bounds().contains(target.center) }
            .minBy { it.bounds().width * it.bounds().height }
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun Ctx.rightClick(label: String) {
        val at = assertNotNull(text(label).firstOrNull(), "no row \"$label\"").bounds().center
        val s = driver.scene
        s.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        s.sendPointerEvent(
            PointerEventType.Press, at, type = PointerType.Mouse,
            buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary,
        )
        s.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, buttons = PointerButtons(), button = PointerButton.Secondary)
        driver.frames(30)
    }

    private fun Ctx.menuItem(label: String): SemanticsNode =
        assertNotNull(nodes().firstOrNull { n -> SemanticsActions.OnClick in n.config && n.hasText(label) }, "menu item $label")

    private fun SemanticsNode.hasText(label: String): Boolean = label in texts() || children.any { it.hasText(label) }
    private fun SemanticsNode.enabled() = !config.contains(SemanticsProperties.Disabled)

    private fun Ctx.top(label: String): Float = assertNotNull(text(label).firstOrNull(), "\"$label\" shown").bounds().top

    @Test
    fun groupsShowInOrder() {
        f.standard().reload()
        scene(1000) {
            val labels = listOf(RecordedGroupLabel, OpenedGroupLabel, ReportsGroupLabel)
            val tops = labels.map { top(it) }
            assertEquals(tops.sorted(), tops, "groups in order: $tops")
            assertTrue(top("a15-startup") < top("pixel-scroll"), "newest first")
            assertTrue(top(RecordedGroupLabel) < top("a15-startup") && top("pixel-scroll") < top(OpenedGroupLabel))
            assertTrue(top(OpenedGroupLabel) < top("mine.pftrace") && top("mine.pftrace") < top(ReportsGroupLabel))
            assertTrue(top(ReportsGroupLabel) < top("snap.pftrace"))
            assertTrue(text(DropTracesHint).isNotEmpty(), "drop hint")
            assertTrue(openFile().isNotEmpty(), "Open file…")
            assertTrue(text(NoTraceSelectedText).isNotEmpty(), "the empty panel")
        }
    }

    /** Review Focus 5: the report scan never holds back the rest of the list. */
    @Test
    fun scanningKeepsOtherGroupsVisible() {
        f.trace(f.tracesDir, "a15-startup.perfetto-trace", 10)
        f.library.addOpened(listOf(f.trace(f.elsewhere, "mine.pftrace", 50)))
        f.reload()
        scene(1000, scanning = true) {
            assertTrue(text(RecordedGroupLabel).isNotEmpty() && text("a15-startup").isNotEmpty())
            assertTrue(text(OpenedGroupLabel).isNotEmpty() && text("mine.pftrace").isNotEmpty())
            assertTrue(text(ScanningReportsText).isNotEmpty(), "says it is still looking")
        }
    }

    @Test
    fun rightClickShowsMenu() {
        f.standard().reload()
        scene(1000) {
            rightClick("a15-startup")
            for (label in listOf(OpenTraceText, OpenInNewWindowText, OpenInPerfettoText, RenameTraceText, DeleteTraceText)) {
                assertTrue(menuItem(label).enabled(), "$label enabled")
            }
            assertTrue(nodes().any { it.hasText("Show in Finder") || it.hasText("Show in folder") }, "reveal")
            menuItem(OpenInNewWindowText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            assertEquals(listOf("window:${f.key("a15-startup")}"), log)
        }
    }

    @Test
    fun reportRowDisablesRenameAndDelete() {
        f.standard().reload()
        scene(1000) {
            rightClick("snap.pftrace")
            assertTrue(!menuItem(RenameTraceText).enabled(), "Rename off")
            assertTrue(!menuItem(DeleteTraceText).enabled(), "Delete off")
            assertTrue(menuItem(OpenTraceText).enabled())
        }
    }

    @Test
    fun openedRowSaysRemoveFromList() {
        f.standard().reload()
        scene(1000) {
            rightClick("mine.pftrace")
            assertTrue(menuItem(RemoveFromListText).enabled())
            assertTrue(nodes().none { it.hasText(DeleteTraceText) && SemanticsActions.OnClick in it.config }, "no Delete…")
        }
    }

    @Test
    fun deleteCollapsesAndUndoRestores() {
        f.standard().reload()
        scene(1000) {
            rightClick("a15-startup")
            menuItem(DeleteTraceText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(60)
            assertTrue(text("a15-startup").isEmpty(), "the row collapsed")
            assertEquals("Deleted a15-startup", snackbar.currentSnackbarData?.visuals?.message)
            assertEquals("Undo", snackbar.currentSnackbarData?.visuals?.actionLabel)
            snackbar.currentSnackbarData?.performAction()
            driver.frames(60)
            assertTrue(text("a15-startup").isNotEmpty(), "the row is back")
            assertTrue(f.trashed.isEmpty(), "nothing trashed")
        }
    }

    @Test
    fun deleteCommitsWhenTheSnackbarEnds() {
        f.standard().reload()
        scene(1000) {
            rightClick("pixel-scroll")
            menuItem(DeleteTraceText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            snackbar.currentSnackbarData?.dismiss()
            driver.frames(10)
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(10_000) { while (f.trashed.isEmpty()) kotlinx.coroutines.delay(10) }
            }
            assertEquals("pixel-scroll.pftrace", f.trashed.single().fileName.toString())
        }
    }

    @Test
    fun trashFailureKeepsTheRowAndSaysSo() {
        f.standard().reload()
        f.trashWorks = false
        scene(1000) {
            rightClick("pixel-scroll")
            menuItem(DeleteTraceText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            snackbar.currentSnackbarData?.dismiss()
            val message = "Couldn't move pixel-scroll to the trash"
            // The trash runs on the library's IO scope; frames let the snackbar it asks for show.
            val deadline = System.nanoTime() + 10_000_000_000L
            while (snackbar.currentSnackbarData?.visuals?.message != message && System.nanoTime() < deadline) {
                driver.frame()
                Thread.sleep(10)
            }
            assertEquals(message, snackbar.currentSnackbarData?.visuals?.message)
            driver.frames(60)
            assertTrue(text("pixel-scroll").isNotEmpty(), "the row is back")
            assertTrue(f.tracesDir.resolve("pixel-scroll.pftrace").toFile().exists(), "the file is kept")
        }
    }

    @Test
    fun rowMoveDuringDeleteRowCollapsesWithMotion() {
        f.standard().reload()
        scene(1000, reduce = false) {
            val before = top("mine.pftrace")
            val rowHeight = top("pixel-scroll") - top("a15-startup")
            rightClick("a15-startup")
            menuItem(DeleteTraceText).config[SemanticsActions.OnClick].action?.invoke()
            val tops = mutableListOf<Float>()
            repeat(60) {
                driver.frame()
                text("mine.pftrace").firstOrNull()?.let { tops += it.bounds().top }
            }
            assertTrue(tops.any { it < before - 0.5f && it > before - rowHeight + 0.5f }, "the rows below glide up: $tops (from $before by $rowHeight)")
            assertEquals(before - rowHeight, tops.last(), 1f, "settled one row higher")
        }
    }

    @Test
    fun renameInPlace() {
        f.standard().reload()
        scene(1000) {
            rightClick("mine.pftrace")
            menuItem(RenameTraceText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            val field = assertNotNull(tagged(TraceRenameFieldTag).singleOrNull(), "the row is a text field")
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("Login jank"))
            driver.frames(5)
            tagged(TraceRenameFieldTag).single().config[SemanticsActions.OnImeAction].action?.invoke()
            driver.frames(30)
            assertTrue(tagged(TraceRenameFieldTag).isEmpty(), "back to a row")
            assertTrue(text("Login jank").isNotEmpty(), "renamed: ${nodes().flatMap { it.texts() }}")
            assertEquals("Login jank", f.library.entries.value.first { it.group == TraceGroup.Opened }.name)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun Ctx.keys(key: Key, command: Boolean = false, shift: Boolean = false) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            driver.scene.sendKeyEvent(
                KeyEvent(
                    key = key, type = type,
                    isMetaPressed = command && Os.isMac, isCtrlPressed = command && !Os.isMac, isShiftPressed = shift,
                ),
            )
            driver.frame()
        }
        driver.frames(10)
    }

    private fun Ctx.focusRow(label: String) {
        val at = assertNotNull(text(label).firstOrNull(), "row $label").bounds().center
        val row = nodes().filter { SemanticsActions.RequestFocus in it.config && SemanticsActions.OnClick in it.config && it.bounds().contains(at) }
            .minBy { it.bounds().width * it.bounds().height }
        row.config[SemanticsActions.RequestFocus].action?.invoke()
        driver.frames(5)
        assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.Focused) == true && it.bounds().contains(at) }, "row focused")
    }

    /** Review: ⌘⇧O belongs to the main window (Open bug report); a focused row opens its window with ⌘↩ (Ctrl+Enter). */
    @Test
    fun commandEnterOnAFocusedRowOpensItsWindow() {
        f.standard().reload()
        scene(1000) {
            focusRow("a15-startup")
            keys(Key.Enter, command = true)
            assertEquals(listOf("window:${f.key("a15-startup")}"), log, "the row's window, not the report picker")
            assertEquals(null, state().selected.value, "the row's plain Enter click did not run")

            log.clear()
            keys(Key.O, command = true, shift = true)
            assertEquals(listOf("reportPicker"), log, "⌘⇧O stays Open bug report")

            log.clear()
            keys(Key.Enter)
            assertEquals(f.key("a15-startup"), state().selected.value, "plain Enter still opens the row")
            assertTrue(log.isEmpty())
            rightClick("pixel-scroll")
            assertTrue(nodes().any { it.hasText(if (Os.isMac) "⌘↩" else "Ctrl+Enter") }, "the menu shows the shortcut")
        }
    }

    @Test
    fun escCancelsRename() {
        f.standard().reload()
        scene(1000) {
            rightClick("mine.pftrace")
            menuItem(RenameTraceText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            val field = assertNotNull(tagged(TraceRenameFieldTag).singleOrNull(), "the row is a text field")
            assertEquals(true, field.config.getOrNull(SemanticsProperties.Focused), "the field has focus")
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("Throwaway"))
            driver.frames(5)
            keys(Key.Escape)
            assertTrue(tagged(TraceRenameFieldTag).isEmpty(), "back to a row")
            assertTrue(text("mine.pftrace").isNotEmpty(), "the old name stays")
            assertTrue(text("Throwaway").isEmpty())
            assertEquals("mine.pftrace", f.library.entries.value.first { it.group == TraceGroup.Opened }.name)
        }
    }

    @Test
    fun emptyState() {
        f.reload()
        for (w in listOf(360, 1000)) scene(w) {
            assertTrue(text(EmptyTracesText).isNotEmpty(), "$w: empty text")
            click(OpenTraceFileText)
            assertEquals(listOf("openFile"), log)
        }
    }

    /** The empty state names both actions and offers both buttons under its text. */
    @Test
    fun emptyStateHasBothButtons() {
        f.reload()
        assertEquals(
            "No traces yet. Choose Record trace or Open file…, or drop a .perfetto-trace, .pftrace or .trace file on this window.",
            EmptyTracesText,
        )
        for (w in listOf(360, 520, 700, 1000)) scene(w) {
            val empty = assertNotNull(text(EmptyTracesText).firstOrNull(), "$w: empty text").bounds()
            val tags = tagged(EmptyTracesTag)
            assertEquals(1, tags.size, "$w: the empty state")
            val inEmpty = nodes().filter { tags.first().bounds().contains(it.bounds().center) }
            fun button(label: String) = assertNotNull(
                inEmpty.filter { SemanticsActions.OnClick in it.config && (it.hasText(label) || label in it.described() || it.children.any { c -> label in c.described() }) }
                    .minByOrNull { it.bounds().width },
                "$w: $label button in the empty state",
            ).bounds()
            val record = button(RecordTraceText)
            val open = button(OpenTraceFileText)
            for (b in listOf(record, open)) {
                assertTrue(b.top >= empty.bottom - 0.5f, "$w: buttons under the text: $b vs $empty")
                assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: inside the window: $b")
            }
            log.clear()
            val target = inEmpty.filter { SemanticsActions.OnClick in it.config && it.bounds() == record }.first()
            target.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
            assertEquals(listOf("record"), log, "$w: Record trace in the empty state")
        }
    }

    /** The header: Record trace (filled, primary) then Open file… (tonal), both inside the window at every width. */
    @Test
    fun headerHasRecordAndOpen() {
        f.standard().reload()
        for (w in listOf(360, 520, 700, 1000)) scene(w) {
            fun header(label: String) = assertNotNull(
                (text(label) + described(label)).minByOrNull { it.bounds().top },
                "$w: $label in the header (texts ${nodes().flatMap { it.texts() }})",
            )
            val record = header(RecordTraceText).bounds()
            val open = header(OpenTraceFileText).bounds()
            for (b in listOf(record, open)) {
                assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: inside the window: $b")
                assertTrue(b.top < top(TraceSearchHint), "$w: above the search field")
            }
            assertTrue(record.left < open.left, "$w: Record trace comes first: $record, $open")
            // Filled with the primary color; Open file… is tonal.
            val pixels = driver.snapshot()
            val buttonOf = { b: Rect ->
                nodes().filter { SemanticsActions.OnClick in it.config && it.bounds().contains(b.center) }.minBy { it.bounds().width * it.bounds().height }.bounds()
            }
            val rb = buttonOf(record)
            val ob = buttonOf(open)
            fun near(a: Color, b: Color) = kotlin.math.abs(a.red - b.red) < 0.04f && kotlin.math.abs(a.green - b.green) < 0.04f && kotlin.math.abs(a.blue - b.blue) < 0.04f
            val recordFill = pixels[(rb.left + 8).toInt(), rb.center.y.toInt()]
            val openFill = pixels[(ob.left + 8).toInt(), ob.center.y.toInt()]
            assertTrue(near(recordFill, primary()), "$w: Record trace is filled with primary: $recordFill vs ${primary()}")
            assertTrue(!near(openFill, primary()), "$w: Open file… is not: $openFill")
            log.clear()
            press(RecordTraceText)
            driver.frames(10)
            assertEquals(listOf("record"), log, "$w: Record trace calls onRecord")
        }
    }

    @Test
    fun narrowPushesViewerAndBackReturns() {
        f.standard().reload()
        for (w in listOf(360, 700)) scene(w) {
            assertTrue(text(NoTraceSelectedText).isEmpty(), "$w: list first, no panel")
            click("a15-startup")
            assertEquals(f.key("a15-startup"), state().selected.value)
            assertTrue(described("Back to list").isNotEmpty(), "$w: pushed viewer")
            // The viewer's header names the trace; the list under it is covered (out of the tree).
            assertTrue(text("a15-startup").isNotEmpty(), "$w: viewer header")
            assertTrue(openFile().isEmpty(), "$w: list covered")
            click("Back to list")
            assertTrue(openFile().isNotEmpty(), "$w: list back")
            assertTrue(described("Back to list").isEmpty(), "$w: viewer gone")
            assertEquals(f.key("a15-startup"), state().selected.value, "$w: the selection stays")
        }
    }

    @Test
    fun twoPanesAt1000() {
        f.standard().reload()
        scene(1000) {
            click("a15-startup")
            assertTrue(described("Back to list").isEmpty(), "no back arrow in two panes")
            val names = text("a15-startup")
            assertEquals(2, names.size, "the row and the viewer header")
            assertTrue(names.map { it.bounds().left }.let { it.max() - it.min() } > 200f, "side by side")
            assertTrue(openFile().isNotEmpty(), "the list's Open file…")
            // Another row swaps the panel's trace.
            click("pixel-scroll")
            assertEquals(f.key("pixel-scroll"), state().handle.value?.key)
            assertTrue(f.sessions.loaded.value == setOf<TraceKey>(f.key("pixel-scroll")))
        }
    }

    @Test
    fun selectingFadesTheViewer() {
        f.standard().reload()
        scene(1000, reduce = false) {
            click("a15-startup")
            driver.frames(60)
            // Pick the second row and watch the viewer swap: both headers show for a moment, then only the new one.
            press("pixel-scroll")
            var both = false
            repeat(40) {
                driver.frame()
                if (text("a15-startup").size == 2 && text("pixel-scroll").size == 2) both = true
            }
            assertTrue(both, "the old viewer fades while the new one comes in")
            driver.frames(60)
            assertEquals(1, text("a15-startup").size, "settled: only the row")
            assertEquals(2, text("pixel-scroll").size, "settled: row and header")
        }
    }

    /** Pumps frames, letting real time pass (the library reads the disk on its own threads), until [done]. */
    private fun Ctx.waitFor(what: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            assertTrue(System.nanoTime() < deadline, "timed out waiting for $what")
            driver.frame()
            Thread.sleep(10)
        }
    }

    @Test
    fun recordingRowShowsRing() {
        f.standard().reload()
        val job = TraceRecordJob("R5CX", "Galaxy A15", TraceRecordOptions(), RecordState.Recording(7_000, 10_000, null), 0L)
        scene(1000, recording = listOf(job)) {
            assertTrue(top(RecordedGroupLabel) < top("Galaxy A15") && top("Galaxy A15") < top("a15-startup"), "at the top of Recorded")
            assertTrue(text("Recording 0:07 / 0:10").isNotEmpty(), "the step")
            val row = assertNotNull(tagged(recordingRowTag("R5CX")).singleOrNull(), "the recording row").bounds()
            val ring = nodes().filter { n -> n.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null && row.contains(n.bounds().center) }
            assertEquals(0.7f, assertNotNull(ring.singleOrNull(), "a ring in the row").config[SemanticsProperties.ProgressBarRangeInfo].current, 0.01f)
            assertTrue(nodes().none { SemanticsActions.OnClick in it.config && it.bounds().contains(row.center) }, "not clickable into the viewer")
            rightClick("Galaxy A15")
            menuItem(StopNowRowText).config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(30)
            assertEquals(listOf("stop:R5CX"), log)
            assertEquals(null, state().selected.value)
        }
        // Copying and Opening name their step.
        scene(360, recording = listOf(job.copy(state = RecordState.Copying(1_200_000, 3_400_000)))) {
            assertTrue(text("Copying 1.2 MB of 3.4 MB").isNotEmpty())
        }
        scene(520, recording = listOf(job.copy(state = RecordState.Opening))) {
            assertTrue(text("Opening").isNotEmpty())
            assertTrue(text(EmptyTracesText).isEmpty())
        }
    }

    @Test
    fun doneSelectsNewRowAndOpensViewer() {
        f.standard().reload()
        for (w in listOf(360, 700, 1000)) scene(w) {
            val name = "new-$w"
            val file = f.trace(f.tracesDir, "$name.perfetto-trace", 0)
            state().landRecorded(file)
            val key = TraceKey.File(file.toAbsolutePath().normalize())
            assertEquals(key, state().selected.value, "$w: the new trace is selected")
            waitFor("$w: the new row") { f.library.entries.value.any { it.key == key } }
            driver.frames(60)
            if (w < 840) {
                assertTrue(described("Back to list").isNotEmpty(), "$w: the viewer is pushed")
                assertTrue(text(name).isNotEmpty(), "$w: the viewer header")
                click("Back to list")
                assertTrue(top(RecordedGroupLabel) < top(name) && top(name) < top("a15-startup"), "$w: at the top of Recorded")
            } else {
                assertEquals(2, text(name).size, "$w: the row and the viewer header")
                assertTrue(top(name) < top("a15-startup"), "$w: at the top of Recorded")
            }
            assertEquals(null, state().openRequest.value, "$w: the open request was handled")
        }
    }
}
