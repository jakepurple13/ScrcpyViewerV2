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
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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

/** The sidebar's groups: entry order, and the headers the full list shows and the icon column drops. */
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
                                crashBadge = 0,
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

    private fun SceneDriver.texts(): List<String> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
    }

    @Test
    fun sectionsAreInGroupOrder() =
        assertEquals(ReportSection.entries.map { it.group }, ReportSection.entries.map { it.group }.sortedBy { it.ordinal })

    @Test
    fun fullSidebarShowsGroupHeaders() = scene(1000) {
        val shown = texts()
        for (g in ReportGroup.entries) assertTrue(g.label.uppercase() in shown, "${g.label} header in $shown")
    }

    @Test
    fun iconSidebarHidesGroupHeaders() = scene(360) {
        val shown = texts().map { it.uppercase() }
        for (g in ReportGroup.entries) assertTrue(g.label.uppercase() !in shown, "${g.label} header hidden")
    }
}
