package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportHealth
import com.programmersbox.scrcpyviewer.bugreport.sections.parseDumpstateLog
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportHealthScreen
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Report health screen and the toolbar's health chip inside a report window at 360, 520, 700 and 1000 dp, one
 * scene per width, read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportHealthSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    /** The sample log with a board dump: five problems and the slowest step. */
    private val health = parseDumpstateLog(bugReportFixture("dumpstate-log-sample.txt"), hasBoardDump = true)

    private fun scene(
        width: Int,
        health: ReportHealth?,
        selected: () -> ReportSection = { ReportSection.Health },
        onSelect: (ReportSection) -> Unit = {},
        body: @Composable (ReportSection) -> Unit = { ReportHealthScreen(health) },
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = selected(),
                                onSelect = onSelect,
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                                health = health,
                                body = body,
                            )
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
    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
    private fun SemanticsNode.allTexts(): List<String> = texts() + children.flatMap { it.allTexts() }
    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.chip() = nodes().filter { it.tag() == HealthChipTag }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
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

    @Test
    fun rowsShowTitleAndDetailAt360To1000() {
        val perfetto = health.items.first { it.title == "Perfetto trace not saved" }
        for (w in widths) scene(w, health) {
            val title = text(perfetto.title).singleOrNull()
            assertNotNull(title, "$w: the Perfetto row's title")
            // Other failed commands share "Exit code 1."; this row's is the one right under its title.
            val t = title.bounds()
            val detail = text(perfetto.detail).firstOrNull { it.bounds().top in (t.bottom - 0.5f)..(t.bottom + 8f) }
            assertNotNull(detail, "$w: the Perfetto row's detail under its title")
            assertTrue(text("Report health").isNotEmpty(), "$w: the header")
            assertTextsFit(w)
        }
    }

    @Test
    fun slowestStepRowShown() {
        scene(1000, health) {
            assertTrue(text("Slowest step: Wait for DUMP TRACES").isNotEmpty(), "the slowest step")
            assertTrue(text("7.48 s").isNotEmpty(), "its seconds")
        }
    }

    @Test
    fun emptyHealthSaysEverythingWasCollected() {
        scene(700, ReportHealth(emptyList(), null)) {
            assertTrue(text("Everything was collected.").isNotEmpty())
        }
    }

    /** Opens [zip] in a [ReportViewModel], waits for its health, runs [block], then closes it and deletes [dir]. */
    private fun withHealthVm(dir: Path, zip: Path, block: (ReportViewModel, ReportHealth) -> Unit) = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vm = ReportViewModel(zip, dir.resolve("cache"), scope)
        try {
            // Filled right after open, before any section is asked for.
            val loaded = withTimeout(30_000) { vm.health.first { it != null } }
            block(vm, assertNotNull(loaded))
        } finally {
            vm.close()
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun chipShowsProblemCountAndOpensHealth() {
        val dir = createTempDirectory("report-health")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
            "dumpstate_log.txt" to bugReportFixture("dumpstate-log-sample.txt"),
            "dumpstate_board.txt" to "board\n",
        )
        withHealthVm(dir, zip) { vm, loaded ->
            assertEquals(5, loaded.problems)
            fun vmScene(w: Int, block: SceneDriver.() -> Unit) =
                scene(w, loaded, selected = { vm.selected }, onSelect = { vm.go(it) }, body = { SectionPlaceholder(it) }, block)
            for (w in widths) {
                vmScene(w) {
                    val chip = chip().single()
                    assertTrue("5" in chip.allTexts(), "$w: the chip shows 5 (${chip.allTexts()})")
                    assertTrue(chip.bounds().right <= w + 0.5f, "$w: the chip is inside the window")
                    // The sidebar's Health badge also shows the count.
                    val sidebar = nodes().single { it.tag() == ReportSidebarTag }
                    assertTrue("5" in sidebar.allTexts(), "$w: the sidebar badge shows 5 (${sidebar.allTexts()})")
                }
            }
            assertEquals(ReportSection.Overview, vm.selected)
            vmScene(1000) {
                chip().single().config[SemanticsActions.OnClick].action!!.invoke()
                frames(30)
            }
            assertEquals(ReportSection.Health, vm.selected)
        }
    }

    @Test
    fun reportWithoutLogNeverSaysEverythingWasCollected() {
        val dir = createTempDirectory("report-health")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
            "dumpstate_board.txt" to "board\n",
        )
        withHealthVm(dir, zip) { _, loaded ->
            // Info only: nothing for the chip to count.
            assertEquals(0, loaded.problems)
            for (w in widths) scene(w, loaded) {
                assertTrue(text("Everything was collected.").isEmpty(), "$w: no all-clear without a log")
                assertTrue(text("No dumpstate log in this report").isNotEmpty(), "$w: the missing-log row")
                assertTrue(chip().isEmpty(), "$w: no chip")
            }
        }
    }

    @Test
    fun chipHiddenWhenNoProblems() {
        for (w in widths) scene(w, ReportHealth(emptyList(), null)) {
            assertTrue(chip().isEmpty(), "$w: no chip")
        }
    }

    @Test
    fun chipLabelDropsUnder420() {
        scene(360, health) {
            val chip = chip().single()
            assertTrue("5" in chip.allTexts(), "the count stays")
            assertTrue(chip.allTexts().none { "missing" in it }, "no label at 360 (${chip.allTexts()})")
        }
        for (w in listOf(520, 700, 1000)) scene(w, health) {
            assertTrue(chip().single().allTexts().any { "missing" in it }, "the label at $w")
        }
    }
}
