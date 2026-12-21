package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccessibilitySegmentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun n(cls: String, id: String? = null, text: String? = null, b: Bounds, clickable: Boolean = false, kids: List<ScreenNode> = emptyList()) =
        ScreenNode(cls, id, text, null, b, "com.trailhead", clickable, false, false, false, false, true, false, kids)

    // At 480 dpi: the Button is 360 × 40 dp (a small target), the heart 23 × 23 dp with no label.
    private val add = n("android.widget.Button", "com.trailhead:id/add_to_cart_0", "Add", b = Bounds(0, 300, 1080, 420), clickable = true)
    private val heart = n("android.widget.ImageButton", "com.trailhead:id/fav_0", b = Bounds(900, 200, 970, 270), clickable = true)
    private val tree = ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), kids = listOf(add, heart))))
    private val clean = ScreenTree(listOf(n("android.widget.TextView", text = "Hello", b = Bounds(0, 0, 1080, 300))))

    private class Source(var fail: String? = null, var tree: ScreenTree) : TreeSource {
        override suspend fun read(serial: String): ScreenTree {
            delay(150)
            return fail?.let { throw TreeReadException(it) } ?: tree
        }
    }

    private val notices = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun state(source: TreeSource = Source(tree = tree)) = InspectState("s", source, scope, shell = { cmd ->
        if (cmd == "wm density") "Physical density: 480" else "Physical size: 1080x2340"
    }, deviceName = { "Pixel 8" }, notify = { notices += it })

    private fun on(s: InspectState) {
        s.segment.value = InspectTool.Accessibility
        s.setOn(InspectTool.Accessibility, true)
    }

    private fun waitFor(s: InspectState, done: (A11yRun) -> Boolean) = runBlocking {
        withTimeout(5_000) { while (!done(s.a11y.run.value)) delay(10) }
    }

    private fun scene(
        s: InspectState, width: Int = 420, motion: Boolean = false, onCopy: (String) -> Unit = {}, onSave: suspend (String) -> Path? = { null },
    ) = helpScene(width, 1000) { Column { InspectTab(s, width.dp, motion = motion, onTap = {}, onCopy = onCopy, onSave = onSave) } }.also { it.frames(3) }

    @Test
    fun offCardShowsAccessibilityCosts() {
        val s = state()
        s.segment.value = InspectTool.Accessibility
        val d = scene(s)
        for (line in listOf(
            "Finds missing labels, small touch targets and low-contrast text on the current screen.",
            "Nothing between checks.",
            "Each check is one layout read: about 0.5 to 2 s on one core.",
            "Contrast uses the frame the mirror already has, so it costs the phone nothing.",
            "Under 100 ms of work per check.",
            "Turn on",
        )) assertNotNull(d.node(line), line)
    }

    @Test
    fun notCheckedYetThenChecking() {
        val s = state()
        on(s)
        val d = scene(s)
        assertNotNull(d.node("Not checked yet."))
        assertNotNull(d.node("On. Checks when you press Check screen."))
        d.click("Check screen")
        d.frames(2)
        assertNotNull(d.node("Checking…"))
        waitFor(s) { it is A11yRun.Done }
        d.frames(5)
        assertNotNull(d.node("Check again"))
    }

    @Test
    fun rowsShowNumberTitleBadgeDetail() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val d = scene(s)
        d.frames(20)
        assertNotNull(d.node("1"))
        assertNotNull(d.node("No label"))
        assertNotNull(d.node("Error"))
        assertNotNull(d.node("ImageButton #fav_0 has no content description."))
    }

    @Test
    fun clickingARowExpandsTheFix() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val d = scene(s, motion = true)
        d.frames(30)
        assertNull(d.node("Add contentDescription = \"…\"."))
        d.click("No label")
        d.frames(3)
        // Unmerged: the clickable row merges its children's semantics.
        fun fixHeight(): Float {
            val all = mutableListOf<androidx.compose.ui.semantics.SemanticsNode>()
            fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
                all += n
                n.children.forEach(::walk)
            }
            d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
            return all.first { it.config.getOrNull(SemanticsProperties.TestTag) == A11Y_FIX_TAG }.boundsInRoot.height
        }
        val mid = fixHeight()
        d.frames(60)
        val full = fixHeight()
        assertTrue(mid > 0f && mid < full, "expanding: $mid of $full")
        assertNotNull(s.a11y.expanded.value)
        d.click("No label")
        d.frames(60)
        assertNull(s.a11y.expanded.value)
        assertNull(d.node("Add contentDescription = \"…\"."))
    }

    @Test
    fun chipsFilterWithCounts() {
        val s = state()
        on(s)
        val d = scene(s)
        assertNotNull(d.node("All"))
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        d.frames(20)
        for (chip in listOf("All 3", "Labels 1", "Targets 2", "Contrast 0")) assertNotNull(d.node(chip), chip)
        d.click("Labels 1")
        d.frames(30)
        assertEquals(IssueKind.Labels, s.a11y.filter.value)
        assertNull(d.nodeContaining("is 360 × 40 dp"), d.nodeContaining("is 360 × 40 dp")?.config?.toString())
        assertNotNull(d.node("ImageButton #fav_0 has no content description."))
    }

    @Test
    fun noIssuesShowsAllClear() {
        val s = state(Source(tree = clean))
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        var copied: String? = null
        val d = scene(s, onCopy = { copied = it })
        d.frames(10)
        assertNotNull(d.node("No issues found"))
        d.click("Copy as Markdown")
        assertTrue(copied!!.contains("No issues found."))
    }

    @Test
    fun copyAsMarkdownCopies() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        var copied: String? = null
        val d = scene(s, onCopy = { copied = it })
        d.frames(10)
        d.click("Copy as Markdown")
        assertEquals(a11yMarkdown(s.a11y.run.value as A11yRun.Done, "Pixel 8"), copied)
    }

    @Test
    fun saveWritesTheFile() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val file = Files.createTempFile("a11y", ".md")
        var suggested: String? = null
        val d = scene(s, onSave = { suggested = it; file })
        d.frames(10)
        d.click("Save…")
        runBlocking { withTimeout(5_000) { while (Files.size(file) == 0L) delay(10) } }
        assertEquals(a11yMarkdown(s.a11y.run.value as A11yRun.Done, "Pixel 8"), Files.readString(file))
        assertTrue(Regex("a11y-com\\.trailhead-\\d{8}-\\d{4}").matches(suggested!!), suggested)
    }

    @Test
    fun autoCheckBoxStartsOff() {
        val s = state()
        on(s)
        val d = scene(s)
        assertFalse(s.a11y.autoCheck.value)
        d.click("Check again when the screen changes")
        assertTrue(s.a11y.autoCheck.value)
    }

    @Test
    fun failedShowsReasonAndRetry() {
        val src = Source(fail = "ERROR: null root node returned by UiTestAutomationBridge.", tree = tree)
        val s = state(src)
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Failed }
        val d = scene(s)
        assertNotNull(d.node("Couldn't check this screen"))
        assertNotNull(d.node("ERROR: null root node returned by UiTestAutomationBridge."))
        src.fail = null
        d.click("Try again")
        waitFor(s) { it is A11yRun.Done }
    }

    // Review 1: the list stays while checking again.
    @Test
    fun checkAgainKeepsTheList() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val d = scene(s)
        d.frames(10)
        d.click("Check again")
        d.frames(2)
        assertNotNull(d.node("Checking…"))
        assertNotNull(d.node("ImageButton #fav_0 has no content description."))
        assertNull(d.node("Not checked yet."))
        waitFor(s) { it is A11yRun.Done }
    }

    // Review 3: a skipped check is said in the list.
    @Test
    fun skippedContrastIsSaid() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val d = scene(s)
        d.frames(10)
        assertNotNull(d.node("Contrast not checked: no mirror frame."))
    }

    // Review 4: a write that fails says so and doesn't throw.
    @Test
    fun saveFailureNotifies() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val d = scene(s, onSave = { Path.of("/nonexistent-dir-for-test/x.md") })
        d.frames(10)
        d.click("Save…")
        runBlocking { withTimeout(5_000) { while (notices.isEmpty()) delay(10) } }
        assertTrue(notices.single().startsWith("Couldn't save"), notices.toString())
    }

    @Test
    fun saveSaysWhereItSaved() {
        val s = state()
        on(s)
        s.a11y.check()
        waitFor(s) { it is A11yRun.Done }
        val file = Files.createTempFile("a11y", ".md")
        val d = scene(s, onSave = { file })
        d.frames(10)
        d.click("Save…")
        runBlocking { withTimeout(5_000) { while (notices.isEmpty()) delay(10) } }
        assertEquals("Saved ${file.fileName}", notices.single())
    }
}
