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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportGroup
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The sidebar's groups: entry order, and the headers the named list shows (520, 700 and 1000 dp) and the icon column
 * drops (360 dp). Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportSidebarGroupsTest {
    private fun scene(width: Int, block: SceneDriver.() -> Unit) = onEdt {
        var selected by mutableStateOf(ReportSection.Overview)
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = selected,
                                onSelect = { selected = it },
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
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
    private fun SceneDriver.texts(): List<String> = nodes().flatMap { it.texts() }

    /** Every visible text of six or more characters is at least 40 px wide, or shown whole on one line. */
    private fun SceneDriver.assertNotSqueezed(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = Rect(n.positionInRoot, n.size.toSize())
            if (t.length < 6 || b.top > 700 || b.bottom < 0 || b.width >= 40f) continue
            val out = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
            val layout = out.singleOrNull() ?: continue
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    @Test
    fun sectionsAreInGroupOrder() =
        assertEquals(ReportSection.entries.map { it.group }, ReportSection.entries.map { it.group }.sortedBy { it.ordinal })

    @Test
    fun namedSidebarShowsGroupHeadersAt520To1000() {
        for (w in listOf(520, 700, 1000)) scene(w) {
            val shown = texts()
            for (g in ReportGroup.entries) assertTrue(g.label.uppercase() in shown, "$w: ${g.label} header in $shown")
            assertNotSqueezed(w)
        }
    }

    @Test
    fun groupHeadersAreHeadings() = scene(1000) {
        val labels = ReportGroup.entries.map { it.label.uppercase() }.toSet()
        val headers = nodes().filter { n -> n.texts().any { it in labels } }
        assertEquals(labels.size, headers.size, "one node per header")
        assertTrue(headers.all { SemanticsProperties.Heading in it.config }, "headers are headings")
    }

    @Test
    fun iconSidebarHidesGroupHeaders() = scene(360) {
        val shown = texts().map { it.uppercase() }
        for (g in ReportGroup.entries) assertTrue(g.label.uppercase() !in shown, "${g.label} header hidden")
    }
}
