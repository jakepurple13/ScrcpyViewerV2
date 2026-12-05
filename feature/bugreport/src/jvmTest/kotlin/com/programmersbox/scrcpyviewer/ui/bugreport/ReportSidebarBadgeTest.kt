package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertTrue

/** A sidebar badge keeps the colors it had while it fades out. */
@OptIn(ExperimentalComposeUiApi::class)
class ReportSidebarBadgeTest {
    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun SceneDriver.text(t: String) =
        nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == t } }

    @Test
    fun alertBadgeKeepsItsColorWhileASearchFadesItOut() {
        val counts = mutableStateOf(emptyMap<ReportSection, Int>())
        val badges = mapOf(ReportSection.Crashes to SectionBadge.Count(3, alert = true))
        val driver = SceneDriver(
            ImageComposeScene(300, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    // Reduce motion: the badge only fades, so it stays in place while it leaves.
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.size(300.dp, 700.dp)) {
                                ReportSidebar(ReportSection.Overview, counts.value, badges, onSelect = {}, width = 1000.dp)
                            }
                        }
                    }
                }
            },
        )
        try {
            driver.frames(20)
            val badge = driver.text("3").single().boundsInRoot
            // Inside the pill's start padding, beside the number.
            val x = (badge.left - 3).toInt()
            val y = badge.center.y.toInt()
            val before = driver.snapshot()[x, y]
            assertTrue(before.red > before.green, "the crash badge is in the error container colors ($before)")
            counts.value = mapOf(ReportSection.Logcat to 5)
            driver.frames(2)
            val fading = driver.snapshot()[x, y]
            assertTrue(driver.text("3").isNotEmpty(), "the badge is still fading out")
            assertTrue(fading.red > fading.green, "the leaving badge keeps the alert colors, not the search's ($fading)")
            driver.frames(20)
            assertTrue(driver.text("3").isEmpty(), "the badge is gone")
        } finally {
            driver.scene.close()
        }
    }
}
