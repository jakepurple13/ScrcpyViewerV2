package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Settings › Appearance's "Save this look as a skin…" row at 360, 520, 700 and 1000 dp. Motion is passed explicitly. */
@OptIn(ExperimentalComposeUiApi::class)
class SaveLookRowTest {
    private val button = "Save this look as a skin…"
    private val plainNote = "Writes a skin file you can edit."
    private val glassNote = "Writes a skin file you can edit. Glass blur isn't saved."

    private fun scene(window: Int, style: ThemeStyle, saves: () -> Unit = {}, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(window, 2000)
        }
        val settings = Settings(themeStyle = style.name, customSkin = if (style == ThemeStyle.Custom) "builtin:equalizer" else null)
        val driver = SceneDriver(ImageComposeScene(1280, 2000, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(window.dp).height(2000.dp)) {
                            SettingsContent(
                                SettingsUiState(settings = settings), UpdateUiState(),
                                SettingsNav(selected = SettingsCategoryId.Appearance), SettingsActions(onSaveLook = saves),
                            )
                        }
                    }
                }
            }
        })
        try {
            driver.frames(150)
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
    private fun SemanticsNode.rect() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
    private fun SceneDriver.texts(label: String) = nodes().filter { label in it.texts() && it.size.width > 0 && it.size.height > 0 }

    /** The button, inside the window, and no text over 3 characters squeezed under 40 px. */
    private fun SceneDriver.assertFits(window: Int) {
        val shown = texts(button)
        assertTrue(shown.isNotEmpty(), "the button at $window")
        assertTrue(shown.all { it.rect().left >= -0.5f && it.rect().right <= window + 0.5f }, "button inside $window: ${shown.map { it.rect() }}")
        val squeezed = nodes().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px at $window: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun rowFitsAt360() = scene(360, ThemeStyle.Glass) { assertFits(360) }

    @Test
    fun rowFitsAtEveryWidthUnderEveryBuiltInStyle() {
        for (style in listOf(ThemeStyle.Material, ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)) {
            for (window in listOf(360, 520, 700, 1000)) scene(window, style) { assertFits(window) }
        }
    }

    @Test
    fun rowHiddenUnderCustom() = scene(1000, ThemeStyle.Custom) {
        assertTrue(texts(button).isEmpty(), "no button under Custom")
        assertTrue(texts(plainNote).isEmpty() && texts(glassNote).isEmpty(), "no note under Custom")
    }

    @Test
    fun glassNoteMentionsBlur() {
        scene(1000, ThemeStyle.Glass) {
            assertTrue(texts(glassNote).isNotEmpty(), "Glass note")
        }
        for (style in listOf(ThemeStyle.Material, ThemeStyle.Soft, ThemeStyle.Retro)) scene(1000, style) {
            assertTrue(texts(plainNote).isNotEmpty(), "$style note")
            assertTrue(texts(glassNote).isEmpty(), "$style has no blur sentence")
        }
    }

    @Test
    fun clickingTheButtonSaves() {
        var saves = 0
        scene(520, ThemeStyle.Retro, saves = { saves++ }) {
            val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has(button) }, "the button")
            node.config[SemanticsActions.OnClick].action?.invoke()
            frames(50)
        }
        assertEquals(1, saves)
    }
}
