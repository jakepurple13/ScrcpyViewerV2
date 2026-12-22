package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.window.AppTitleBarScope
import com.programmersbox.scrcpyviewer.ui.window.WindowChrome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The title bar's Repro button: in the strip when there is room, else "Save a repro…" in ⋮; its dot while keeping. */
class MirrorTopStripReproTest {
    private object Bar : AppTitleBarScope {
        override val chrome get() = WindowChrome.Custom
        override fun Modifier.interactive(key: String): Modifier = this
    }

    private val uiState = MirrorUiState(
        model = "Pixel 8 Pro", details = "Android 15 · USB", status = SessionStatus.Running,
        frameSize = IntSize(1344, 2992), fps = 59.8, fittedScale = 0.37f, command = "scrcpy -s 39121FDJH004AB",
    )

    private fun withStrip(width: Int, repro: ReproStripState?, block: SceneDriver.() -> Unit) = onEdt {
        val driver = SceneDriver(
            ImageComposeScene(width, 300, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Box(Modifier.fillMaxSize()) { Bar.TopStrip(uiState, repro = repro) {} }
                    }
                }
            },
        )
        try {
            driver.frames(30)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            all += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return all
    }

    private fun SceneDriver.described(label: String) = nodes().firstOrNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d == label } == true && it.boundsInWindow.width >= 1f
    }

    private fun SceneDriver.text(label: String) = nodes().firstOrNull {
        it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == label } == true && it.boundsInWindow.width >= 1f
    }

    private fun SceneDriver.click(node: SemanticsNode) {
        val at = node.boundsInWindow.center
        scene.sendPointerEvent(PointerEventType.Move, at)
        scene.sendPointerEvent(PointerEventType.Press, at)
        scene.sendPointerEvent(PointerEventType.Release, at)
        frames(30)
    }

    @Test
    fun wideShowsTheButton() {
        var clicks = 0
        withStrip(1000, ReproStripState(keeping = true) { clicks++ }) {
            val button = assertNotNull(described(SAVE_REPRO_LABEL))
            click(button)
            assertEquals(1, clicks)
        }
        withStrip(1000, null) { assertNull(described(SAVE_REPRO_LABEL)) }
    }

    @Test
    fun narrowMovesItIntoTheOverflowMenu() {
        var clicks = 0
        withStrip(344, ReproStripState(keeping = true) { clicks++ }) {
            assertNull(described(SAVE_REPRO_LABEL), "no room in the strip at 344 dp")
            val model = assertNotNull(text("Pixel 8 Pro"))
            assertTrue(model.boundsInWindow.right <= 344f, "the model stays inside: ${model.boundsInWindow}")
            click(assertNotNull(described("More")))
            click(assertNotNull(text("Save a repro…")))
            assertEquals(1, clicks)
        }
    }

    @Test
    fun theDotShowsOnlyWhileKeeping() {
        withStrip(1000, ReproStripState(keeping = true) {}) { assertNotNull(described(KEEPING_LABEL)) }
        withStrip(1000, ReproStripState(keeping = false) {}) { assertNull(described(KEEPING_LABEL)) }
    }
}
