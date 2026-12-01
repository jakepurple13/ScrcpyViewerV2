package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverviewFactsTag
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.ZipItem
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.Overview
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.CrashesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.FilesScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.OverviewScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PropertiesScreen
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Overview, Crashes, Properties and Files screens inside a report window at 360, 520, 700 and 1000 dp, one scene
 * per width, read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportSectionsSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private val overview = Overview(
        deviceName = "Galaxy A15 5G", model = "SM-A156U1", software = "Android 14 · One UI 6.1",
        build = "UP1A.231005.007.A156U1UES3BXH1", securityPatch = "2024-08-01", uptime = "up 3 days",
        batteryLevel = 82, batteryTempC = 31.5, sdk = 34,
    )

    private val crashes = listOf(
        CrashEvent(
            CrashType.Crash, LocalDateTime.of(2026, 11, 30, 11, 38, 2), "com.example.shop",
            "IllegalStateException: Fragment CartFragment not attached to a context.",
            listOf("java.lang.IllegalStateException: Fragment CartFragment not attached", "\tat com.example.shop.CartFragment.onResume(CartFragment.kt:141)"),
            CrashSource.MainText(120),
        ),
        CrashEvent(
            CrashType.Anr, LocalDateTime.of(2026, 11, 30, 11, 40, 15), "com.example.shop",
            "Input dispatching timed out", listOf("\"main\" prio=5 tid=1 Blocked"), CrashSource.ZipEntry("FS/data/anr/anr_1"),
        ),
    )

    private fun scene(width: Int, section: ReportSection, body: @Composable () -> Unit, block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = section,
                                onSelect = {},
                                crashBadge = 2,
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { body() }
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
    private fun SemanticsNode.inside(width: Int) = bounds().let {
        it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f && it.top >= -0.5f && it.bottom <= 700.5f
    }

    private fun SceneDriver.text(label: String) = nodes().filter { n -> n.texts().any { it == label } }
    private fun SceneDriver.textContaining(part: String) = nodes().filter { n -> n.texts().any { part in it } }

    private fun SceneDriver.click(node: SemanticsNode) {
        val c = node.bounds().center
        scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
        scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
        frames(40)
    }

    @Test
    fun overviewCardsAreInsideTheWindow() {
        for (w in widths) scene(w, ReportSection.Overview, {
            OverviewScreen(overview, crashes, memoryKills = 3, memoryLoading = false, onGo = {})
        }) {
            for (label in listOf("App crash", "App not responding", "Native crashes", "Apps closed for memory")) {
                val n = text(label)
                assertTrue(n.isNotEmpty() && n.all { it.inside(w) }, "$w: \"$label\" card inside the window")
            }
            assertTrue(text("Galaxy A15 5G").any { it.inside(w) }, "$w: the device name")
            for (label in listOf("App crash", "Apps closed for memory")) {
                assertTrue(text(label).all { it.size.width >= 40 }, "$w: \"$label\" not squeezed")
            }
        }
    }

    @Test
    fun theFactsGridHeightGlidesWhenItsColumnsChange() = onEdt {
        var width by mutableStateOf(700)
        val d = SceneDriver(ImageComposeScene(1000, 1200, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false) {
                    Surface {
                        Box(Modifier.width(width.dp).height(1200.dp)) {
                            OverviewScreen(overview, crashes, memoryKills = 3, memoryLoading = false, onGo = {})
                        }
                    }
                }
            }
        })
        try {
            fun height() = d.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == OverviewFactsTag }.size.height
            d.frames(60)
            val old = height() // 3 columns: 2 rows
            width = 400 // 2 columns: 3 rows
            d.frames(4)
            val mid = height()
            d.frames(120)
            val settled = height()
            assertTrue(settled > old, "more rows at 2 columns: $old -> $settled")
            assertTrue(mid in (old + 1) until settled, "mid-flip the height is between: $old < $mid < $settled")
            d.frames(10)
            assertEquals(settled, height(), "settled")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun overviewCardsJumpToTheirSection() {
        var went: ReportSection? = null
        scene(1000, ReportSection.Overview, {
            OverviewScreen(overview, crashes, memoryKills = 3, memoryLoading = false, onGo = { went = it })
        }) {
            click(text("Apps closed for memory").first())
            assertEquals(ReportSection.Memory, went)
            click(text("App not responding").first())
            assertEquals(ReportSection.Crashes, went)
        }
    }

    @Test
    fun aCrashCardExpandsToShowItsTrace() {
        for (w in widths) scene(w, ReportSection.Crashes, {
            CrashesScreen(crashes, search = "", onCopy = {}, onShowInLogcat = {}, onOpen = {})
        }) {
            assertTrue(textContaining("CartFragment.kt:141").isEmpty(), "$w: collapsed at first")
            val header = textContaining("not attached to a context").first()
            assertTrue(header.inside(w), "$w: the message inside the window")
            click(header)
            val trace = textContaining("CartFragment.kt:141")
            assertTrue(trace.isNotEmpty() && trace.all { it.inside(w) }, "$w: the trace shows")
            assertTrue(text("Open in raw text").any { it.inside(w) }, "$w: the open action stays")
        }
    }

    @Test
    fun propertiesHideRowsWithoutAMatch() {
        val props = mapOf("ro.build.version.sdk" to "34", "ro.product.model" to "SM-A156U1", "ro.build.version.release" to "14")
        for (w in widths) {
            scene(w, ReportSection.Properties, { PropertiesScreen(props, search = "") }) {
                assertTrue(textContaining("ro.product.model").isNotEmpty(), "$w: all rows without a search")
            }
            scene(w, ReportSection.Properties, { PropertiesScreen(props, search = "sdk") }) {
                assertTrue(textContaining("ro.build.version.sdk").any { it.inside(w) }, "$w: the match shows")
                assertTrue(textContaining("ro.product.model").isEmpty(), "$w: the model row hides")
                assertTrue(textContaining("ro.build.version.release").isEmpty(), "$w: the release row hides")
            }
        }
    }

    @Test
    fun filesOfferOpenForTextAndRevealForOthers() {
        val items = listOf(ZipItem("bugreport-x.txt", 12_000_000), ZipItem("FS/data/misc/trace.pb", 2048))
        for (w in widths) scene(w, ReportSection.Files, {
            FilesScreen(items, search = "", revealLabel = "Show in Finder", onOpen = {}, onReveal = {})
        }) {
            assertTrue(text("Open").any { it.inside(w) }, "$w: Open on the text file")
            val reveal = nodes().filter { n ->
                (n.texts().contains("Show in Finder") ||
                    n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Show in Finder") == true) && n.inside(w)
            }
            assertTrue(reveal.isNotEmpty(), "$w: Show in Finder on the other file")
            assertTrue(textContaining("bugreport-x.txt").all { it.size.width >= 40 }, "$w: the name not squeezed")
        }
    }
}
