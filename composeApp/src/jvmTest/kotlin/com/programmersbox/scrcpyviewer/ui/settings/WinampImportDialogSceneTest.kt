package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.winamp.WinampRow
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The Winamp import summary at 360, 520, 700 and 1000 dp. Motion is passed explicitly: CI runners report reduce motion on. */
@OptIn(ExperimentalComposeUiApi::class)
class WinampImportDialogSceneTest {
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 640

    private val rows = List(12) {
        val kind = WinampRow.Kind.entries[it % 3]
        WinampRow(kind, "Part $it", "What happened to part $it, said in a sentence long enough to wrap in a narrow window")
    }
    private val done = WinampDone(SkinId("neon.json"), "Neon", rows, null)

    private fun scene(
        width: Int,
        dialog: SkinDialog.Winamp = SkinDialog.Winamp("Neon.wsz", 1f, done),
        reduceMotion: Boolean,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val driver = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            WinampImportDialog(dialog, onUse = {}, onOpen = {}, onClose = {})
                        }
                    }
                }
            }
        })
        try {
            driver.block()
        } finally {
            driver.scene.close()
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
    private fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }

    private fun SceneDriver.rowAlpha(index: Int): Float? =
        nodes().firstOrNull { it.config.getOrNull(WinampRowAlpha) != null && it.holds("Part $index") }?.config?.getOrNull(WinampRowAlpha)

    @Test
    fun buttonsStayInsideAtEveryWidth() = widths.forEach { w ->
        scene(w, reduceMotion = true) {
            frames(150)
            listOf("Use it", "Open in editor").forEach { label ->
                val button = assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }, "$w dp: $label")
                val b = button.boundsInRoot
                assertTrue(b.left >= 0f && b.right <= w && b.top >= 0f && b.bottom <= height, "$w dp: $label at $b")
            }
        }
    }

    @Test
    fun noTextSqueezed() = widths.forEach { w ->
        scene(w, reduceMotion = true) {
            frames(150)
            val squeezed = nodes().filter { node ->
                if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
            }
            assertTrue(squeezed.isEmpty(), "$w dp: squeezed ${squeezed.map { it.texts() to it.size.width }}")
        }
    }

    @Test
    fun convertingShowsStatusAndNoButtons() = scene(360, SkinDialog.Winamp("Neon.wsz", 0.4f, null), reduceMotion = true) {
        frames(60)
        assertTrue(nodes().any { it.texts().contains("Reading the skin's images…") })
        assertTrue(nodes().none { it.holds("Use it") })
        assertTrue(nodes().any { it.texts().contains("Importing Neon.wsz") })
    }

    @Test
    fun rowsRiseAndSettleWithMotion() = scene(520, reduceMotion = false) {
        var sawBetween = false
        repeat(120) {
            frames(1)
            val a = rowAlpha(0)
            if (a != null && a > 0f && a < 1f) sawBetween = true
        }
        assertTrue(sawBetween, "row 0 alpha went strictly between 0 and 1")
        frames(120)
        assertEquals(1f, rowAlpha(0))
    }

    @Test
    fun rowsSnapUnderReduceMotion() = scene(520, reduceMotion = true) {
        frames(1)
        (0 until 3).forEach { assertEquals(1f, rowAlpha(it), "row $it") }
    }
}
