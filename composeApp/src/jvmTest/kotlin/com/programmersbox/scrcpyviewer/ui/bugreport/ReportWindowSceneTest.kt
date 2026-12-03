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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSharer
import com.programmersbox.scrcpyviewer.ui.common.RecordingSharer
import com.programmersbox.scrcpyviewer.ui.common.Sharer
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import dev.nucleusframework.share.ShareItem
import java.nio.file.Paths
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
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The report window's content (sidebar, toolbar, placeholder body) at 360, 520, 700 and 1000 dp, one scene per width,
 * read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportWindowSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private fun scene(
        width: Int,
        badges: Map<ReportSection, SectionBadge> = mapOf(ReportSection.Crashes to SectionBadge.Count(3, alert = true)),
        counts: Map<ReportSection, Int> = emptyMap(),
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        var selected by mutableStateOf(ReportSection.Overview)
        var search by mutableStateOf("")
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                selected = selected,
                                onSelect = { selected = it },
                                badges = badges,
                                counts = counts,
                                search = search,
                                onSearch = { search = it },
                                onEnter = {},
                                menu = listOf(ReportMenuItem("Copy device info") {}, ReportMenuItem("Open raw text") {}),
                            )
                        }
                    }
                }
            }
        })
        try {
            d.frames(150)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.shown(width: Int) = Rect(positionInRoot, size.toSize()).let {
        it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f
    }

    private fun SceneDriver.text(label: String, width: Int) = nodes().filter { label in it.texts() && it.shown(width) }
    private fun SceneDriver.described(label: String, width: Int) = nodes().filter { it.described(label) && it.shown(width) }
    private fun SceneDriver.fields(width: Int) = nodes().filter { SemanticsActions.SetText in it.config && it.shown(width) }

    @Test
    fun everySectionIsInTheSidebarAtEveryWidth() {
        for (w in widths) scene(w) {
            for (s in ReportSection.entries) {
                assertTrue((text(s.label, w) + described(s.label, w)).isNotEmpty(), "$w: ${s.label} in the sidebar")
            }
            assertTrue(text("3", w).isNotEmpty(), "$w: the crash badge shows 3")
        }
    }

    private val memoryAndHeat = mapOf(
        ReportSection.Crashes to SectionBadge.Count(3, alert = true),
        ReportSection.Memory to SectionBadge.Count(2, alert = false),
        ReportSection.Heat to SectionBadge.Dot,
    )

    @Test
    fun sidebarShowsBadges() {
        scene(1000, memoryAndHeat) {
            assertTrue(text("2", 1000).isNotEmpty(), "the memory kill count beside Memory")
            assertTrue(text("3", 1000).isNotEmpty(), "the crash count")
        }
        scene(360, memoryAndHeat) {
            val kills = text("2", 360)
            assertTrue(kills.isNotEmpty(), "the memory badge shows in the icon form")
            assertTrue(kills.all { it.shown(360) }, "inside the window")
            assertTrue(text("3", 360).isNotEmpty(), "the crash badge shows in the icon form")
        }
    }

    @Test
    fun searchCountsReplaceBadges() {
        scene(1000, memoryAndHeat, counts = mapOf(ReportSection.Logcat to 7, ReportSection.Memory to 0)) {
            assertTrue(text("7", 1000).isNotEmpty(), "the search count")
            assertTrue(text("2", 1000).isEmpty(), "the memory badge gives way")
            assertTrue(text("3", 1000).isEmpty(), "the crash badge gives way")
        }
    }

    @Test
    fun wideShowsLabelsAndTheSearchField() {
        scene(1000) {
            for (s in ReportSection.entries) assertTrue(text(s.label, 1000).isNotEmpty(), "${s.label} as text")
            assertEquals(1, fields(1000).size, "the search field")
            assertTrue(text("From device", 1000).isNotEmpty())
            assertTrue(text("bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip", 1000).isNotEmpty(), "the file name")
        }
    }

    @Test
    fun narrowShowsIconsAndFoldsTheSearch() {
        scene(360) {
            for (s in ReportSection.entries.drop(1)) {
                assertTrue(described(s.label, 360).isNotEmpty(), "${s.label} as an icon")
                assertTrue(text(s.label, 360).isEmpty(), "${s.label} has no label text at 360")
            }
            assertTrue(fields(360).isEmpty(), "no search field at 360")
            assertTrue(described("Search whole report", 360).isNotEmpty(), "the search icon")
            assertTrue(text("bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip", 360).isEmpty(), "the file name hides")
        }
    }

    // Share report: a toolbar button from 520 dp, the ⋮ menu under it; nothing without a sharer.

    private val sharedZip = Paths.get("/tmp/reports/bugreport-x.zip")

    private fun shareScene(width: Int, sharer: Sharer?, block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    *(sharer?.let { arrayOf(LocalSharer provides it) } ?: emptyArray()),
                ) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            val launcher = rememberShareLauncher()
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                selected = ReportSection.Overview,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = listOfNotNull(
                                    ReportMenuItem("Copy device info") {},
                                    reportShareItem(launcher, sharedZip),
                                    ReportMenuItem("Show in Finder", toolbar = true) {},
                                ),
                            )
                        }
                    }
                }
            }
        })
        try {
            d.frames(150)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.clickNamed(label: String, width: Int) {
        fun SemanticsNode.has(): Boolean = label in texts() || described(label) || children.any { it.has() }
        val node = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() && it.shown(width) }
            ?: error("no $label to click at $width: ${nodes().flatMap { it.texts() }}")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(10)
    }

    @Test
    fun reportMenuSharesZip() {
        val expected = ShareItem.File(sharedZip.toString(), "application/zip")
        for (w in widths) {
            val sharer = RecordingSharer()
            shareScene(w, sharer) {
                if (w >= 520) {
                    assertTrue(described("Share report", w).isNotEmpty(), "$w: Share report is a toolbar button")
                    clickNamed("Share report", w)
                } else {
                    assertTrue(described("Share report", w).isEmpty(), "$w: folded into the menu")
                    clickNamed("More options", w)
                    clickNamed("Share report", w)
                }
                assertEquals(expected, sharer.requests.single().items.single(), "$w")
            }
        }
    }

    @Test
    fun theToolbarStillFitsWithShareAt520And700() {
        for (w in listOf(520, 700)) shareScene(w, RecordingSharer()) {
            for (label in listOf("Share report", "Show in Finder", "More options", SearchWholeReport)) {
                assertTrue((described(label, w) + text(label, w)).isNotEmpty(), "$w: $label inside the window")
            }
            assertTrue(text("From device", w).isNotEmpty(), "$w: the source badge")
        }
    }

    @Test
    fun noShareItemWithoutSupport() {
        for (sharer in listOf<Sharer?>(null, RecordingSharer(supported = false))) for (w in widths) shareScene(w, sharer) {
            assertTrue(described("Share report", w).isEmpty(), "$w: no Share report button")
            clickNamed("More options", w)
            assertTrue(text("Share report", w).isEmpty(), "$w: no Share report in the menu")
        }
    }

    @Test
    fun viewModelLoadsTheReportAndClosesItsFile() = runBlocking<Unit> {
        val dir = createTempDirectory("report-vm")
        val zip = writeFixtureZip(
            dir.resolve("r.zip"),
            "main_entry.txt" to "bugreport-x.txt",
            "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n" +
                "------ SYSTEM PROPERTIES (getprop) ------\n[ro.product.model]: [SM-A156U1]\n[ro.build.version.release]: [14]\n",
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val vm = ReportViewModel(zip, dir.resolve("cache"), scope, start = ReportSection.Logcat, logcatQuery = "is:crash")
            assertEquals(ReportSection.Logcat, vm.selected)
            assertEquals("is:crash", vm.pendingLogcatQuery)
            val ready = assertIs<ReportState.Ready>(withTimeout(30_000) { vm.state.first { it !is ReportState.Loading } })
            assertEquals(emptyList(), ready.crashes)
            val props = withTimeout(30_000) { vm.section(ReportSection.Properties).first { it !is SectionState.Loading } }
            assertEquals("SM-A156U1", assertIs<SectionState.Ready<Map<String, String>>>(props).data["ro.product.model"])
            assertIs<SectionState.Missing>(withTimeout(30_000) { vm.section(ReportSection.Heat).first { it !is SectionState.Loading } })
            vm.go(ReportSection.Crashes)
            assertEquals(ReportSection.Crashes, vm.selected)
            assertEquals("is:crash", vm.pendingLogcatQuery)
            vm.go(ReportSection.Logcat, logcatQuery = "level:error")
            assertEquals("level:error", vm.pendingLogcatQuery)
            vm.close()
            assertTrue(ready.file.isClosed, "the window closed its report file")
        } finally {
            scope.cancel()
        }
    }
}
