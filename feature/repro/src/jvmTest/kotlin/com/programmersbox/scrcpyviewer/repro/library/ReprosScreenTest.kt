package com.programmersbox.scrcpyviewer.repro.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.SnackbarHost
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReprosScreenTest {
    private val today = LocalDate.of(2026, 12, 21)
    private fun at(day: LocalDate, h: Int, m: Int) = day.atTime(h, m).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun summary(name: String, ms: Long, phone: String, note: String?, parts: List<String> = listOf("Video"), crash: Boolean = false) =
        ReproSummary(Path.of("/r/$name.vwrrepro"), Instant.ofEpochMilli(ms), 1000, phone, ms, 60_000, note, parts, crash, startMs = ms - 60_000)

    private val rows = listOf(
        summary("a", at(today, 12, 30), "Pixel 8", "Checkout froze", listOf("Video", "Steps 14", "Logcat", "Network 38", "Screenshot")),
        summary("b", at(today, 10, 5), "Galaxy A15 5G", "Crash on rotate", crash = true),
        summary("c", at(today.minusDays(1), 16, 48), "Pixel 8", "Login spinner"),
        summary("d", at(LocalDate.of(2026, 12, 18), 9, 12), "Pixel 6a", null),
    )

    private class Host(rows: List<ReproSummary>) {
        var entries by mutableStateOf(rows)
        val trashed = mutableListOf<Path>()
        val opened = mutableListOf<Path>()
        val bugReports = mutableListOf<Path>()
        val snackbar = SnackbarHostState()
        val state = ReprosState(CoroutineScope(SupervisorJob() + Dispatchers.Main), trash = { trashed.add(it); true })
    }

    private fun scene(width: Int, host: Host = Host(rows), block: SceneDriver.(Host) -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalSnackbarHostState provides host.snackbar) {
                    Surface {
                        Box(Modifier.size(width.dp, 700.dp)) {
                            ReprosScreen(
                                host.state, host.entries, onOpen = { host.opened.add(it) }, onOpenFile = {}, onOpenAsMacro = {},
                                onOpenBugReport = { host.bugReports.add(it) },
                                picture = { _, _ -> null }, today = { today }, zone = ZoneOffset.UTC,
                            )
                            SnackbarHost(host.snackbar, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            d.block(host)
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
    private fun SceneDriver.texts() = nodes().filter { it.size.width > 0 }.flatMap { it.texts() }
    private fun SceneDriver.text(label: String) = assertNotNull(nodes().firstOrNull { label in it.texts() && it.size.width > 0 }, "no $label in ${texts()}")
    private fun SceneDriver.textOrNull(label: String, w: Int) =
        nodes().firstOrNull { label in it.texts() && it.size.width > 0 && it.bounds().left < w && it.bounds().right > 0 }
    private fun SceneDriver.described(label: String) =
        assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }, "no $label")

    private fun SceneDriver.click(node: SemanticsNode) {
        val c = node.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(30)
    }

    @Test
    fun rowsShowPhoneNoteAndChips() = scene(1000) {
        val t = texts()
        assertTrue("Checkout froze" in t && "Galaxy A15 5G" in t, t.toString())
        assertTrue("Crash" in t, "crash chip: $t")
        assertTrue("+2" in t, "more parts: $t")
    }

    @Test
    fun groupsByDay() = scene(1000) {
        val t = texts()
        assertTrue("Today" in t && "Yesterday" in t && "Dec 18" in t, t.toString())
        assertTrue(text("Today").bounds().top < text("Yesterday").bounds().top)
    }

    @Test
    fun searchFiltersAndSaysWhenNothingMatches() = scene(1000) { h ->
        h.state.query = "spinner"
        frames(30)
        assertNull(textOrNull("Checkout froze", 1000))
        assertNotNull(textOrNull("Login spinner", 1000))
        h.state.query = "zzz"
        frames(30)
        text("No repro matches “zzz”")
    }

    @Test
    fun emptyStateSaysHowToAdd() = scene(1000, Host(emptyList())) {
        text("No repros yet")
    }

    @Test
    fun narrowPushesTheDetail() = scene(520) { h ->
        click(text("Login spinner"))
        frames(60)
        assertEquals(Path.of("/r/c.vwrrepro"), h.state.selected)
        click(described("Back to list"))
        frames(60)
        assertNotNull(textOrNull("Checkout froze", 520), "list is back")
    }

    @Test
    fun wideShowsBothAndOpens() = scene(1000) { h ->
        click(text("Checkout froze"))
        val listRow = text("Galaxy A15 5G").bounds()
        val open = text("Open")
        assertTrue(open.bounds().left > listRow.right, "detail beside the list")
        click(open)
        assertEquals(listOf(Path.of("/r/a.vwrrepro")), h.opened)
    }

    @Test
    fun deleteHidesThenUndoKeeps() = scene(1000) { h ->
        click(text("Login spinner"))
        click(text("Delete"))
        frames(30)
        // A Path is Iterable: a set plus a path must hold the path, not its parts.
        assertEquals(listOf(Path.of("/r/c.vwrrepro")), h.state.hidden.toList(), "hidden")
        val still = nodes().filter { "Login spinner" in it.texts() && it.size.width > 0 }.map { it.bounds() }
        assertTrue(still.isEmpty(), "row hidden while Undo shows: $still")
        click(text("Undo"))
        frames(60)
        assertNotNull(textOrNull("Login spinner", 1000))
        assertTrue(h.trashed.isEmpty())
    }

    @Test
    fun vanishedSelectionClears() = scene(1000) { h ->
        click(text("Login spinner"))
        h.entries = rows.filterNot { it.note == "Login spinner" }
        frames(30)
        assertNull(h.state.selected)
    }

    @Test
    fun narrowGoesBackToTheListWhenTheSelectedReproVanishes() = scene(520) { h ->
        click(text("Login spinner"))
        frames(60)
        assertNotNull(described("Back to list"), "detail is pushed")
        h.entries = rows.filterNot { it.note == "Login spinner" }
        frames(90)
        assertNull(h.state.selected)
        assertNotNull(textOrNull("Checkout froze", 520), "list is showing")
        assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back to list") == true && it.bounds().right > 0 && it.bounds().left < 520 }, "still on the placeholder")
    }

    @Test
    fun nothingIsSqueezed() {
        for (w in listOf(360, 520, 700, 1000)) scene(w) {
            val open = described("Open…")
            assertTrue(open.bounds().right <= w, "$w: Open… inside")
            for (n in nodes()) {
                val layout = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
                val r = layout.firstOrNull() ?: continue
                // Squeezed: forced under 40 px so it wraps or clips (a short word that fits is fine).
                if (n.bounds().right > 0 && n.bounds().left < w && n.size.width < 40) {
                    val cut = r.size.width + 0.5f < r.multiParagraph.intrinsics.maxIntrinsicWidth
                    assertTrue(r.lineCount <= 1 && !cut, "$w: squeezed ${n.texts()}")
                }
            }
        }
    }

    @Test
    fun aReproWithABugReportOffersToOpenIt() {
        val withReport = summary("e", at(today, 13, 0), "Pixel 9", "Battery drain", listOf("Video", "Bug report"))
        scene(1000, Host(rows + withReport)) { host ->
            click(text("Battery drain"))
            frames(30)
            click(text("Open bug report"))
            frames(5)
            assertEquals(listOf(withReport.file), host.bugReports)
            // A repro without one has no such button.
            click(text("Checkout froze"))
            frames(30)
            assertNull(textOrNull("Open bug report", 1000))
        }
    }
}
