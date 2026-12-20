package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ColorFieldTest {
    private val tokens = mapOf("lcd" to 0xFF112233L, "ink" to 0xFF000000L)

    private class Ctx(val driver: SceneDriver, val sent: MutableList<SkinColor?>) {
        fun nodes(): List<SemanticsNode> {
            val out = mutableListOf<SemanticsNode>()
            fun walk(n: SemanticsNode) {
                out += n
                if (!n.config.isClearingSemantics) n.children.forEach(::walk)
            }
            driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
            return out.filter { it.layoutInfo.isPlaced }
        }

        private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        private fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }
        private fun SemanticsNode.describes(d: String): Boolean =
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(d) == true || children.any { it.describes(d) }

        fun has(text: String) = nodes().any { text in it.texts() }
        fun button(label: String) = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }
        fun described(d: String) = nodes().lastOrNull { it.describes(d) && SemanticsActions.OnClick in it.config }
        fun field() = nodes().lastOrNull { n ->
            SemanticsActions.SetText in n.config && n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Hex color") == true
        }

        fun click(n: SemanticsNode) {
            n.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }

        fun enter() {
            for (t in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                driver.scene.sendKeyEvent(KeyEvent(Key.Enter, t))
                driver.frames(2)
            }
        }
    }

    private fun scene(
        value: SkinColor?,
        enabled: Boolean = true,
        inherited: Long? = 0xFF445566L,
        showReset: Boolean = true,
        block: Ctx.() -> Unit,
    ) = onEdt {
        val sent = mutableListOf<SkinColor?>()
        val d = SceneDriver(ImageComposeScene(400, 300, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ColorField(value, inherited, tokens, enabled, onChange = { sent += it }, showReset = showReset)
                }
            }
        })
        try {
            d.frames(20)
            Ctx(d, sent).block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun colorWithOpacityToken() {
        assertEquals(SkinColor.Token("lcd", 40), colorWithOpacity(SkinColor.Token("lcd"), 40))
    }

    @Test
    fun colorWithOpacityHex() {
        assertEquals(SkinColor.Hex(0x80112233), colorWithOpacity(SkinColor.Hex(0xFF112233), 50))
    }

    @Test
    fun fullOpacityDropsAlpha() {
        assertEquals(SkinColor.Token("lcd"), colorWithOpacity(SkinColor.Token("lcd", 40), 100))
        assertEquals(SkinColor.Hex(0xFF112233), colorWithOpacity(SkinColor.Hex(0x80112233), 100))
    }

    @Test
    fun pickingTokenSendsToken() = scene(null) {
        click(assertNotNull(described("Color menu")))
        click(assertNotNull(button("lcd"), "no lcd item"))
        assertEquals(listOf<SkinColor?>(SkinColor.Token("lcd")), sent)
    }

    @Test
    fun badHexNotSent() = scene(SkinColor.Hex(0xFF112233)) {
        val f = assertNotNull(field(), "no hex field")
        f.config[SemanticsActions.RequestFocus].action?.invoke()
        driver.frames(5)
        f.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("#12"))
        driver.frames(5)
        enter()
        assertTrue(sent.isEmpty(), "sent $sent")
        field()!!.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("#AABBCC"))
        driver.frames(5)
        enter()
        assertEquals(listOf<SkinColor?>(SkinColor.Hex(0xFFAABBCC)), sent)
    }

    @Test
    fun inheritedShowsLabel() = scene(null) {
        assertTrue(has("inherited"))
        assertTrue(button("Reset") == null)
    }

    @Test
    fun resetSendsNull() = scene(SkinColor.Token("lcd")) {
        assertTrue(!has("inherited"))
        click(assertNotNull(button("Reset")))
        assertEquals(listOf<SkinColor?>(null), sent)
    }

    @Test
    fun disabledRefusesInput() = scene(SkinColor.Hex(0xFF112233), enabled = false) {
        val menu = assertNotNull(described("Color menu"))
        assertTrue(SemanticsProperties.Disabled in menu.config)
        assertTrue(SemanticsProperties.Disabled in assertNotNull(button("Reset")).config)
        assertTrue(field() == null, "a disabled hex field takes no text")
    }

    @Test
    fun showResetFalseHidesChips() {
        scene(null, showReset = false) { assertTrue(!has("inherited")) }
        scene(SkinColor.Token("lcd"), showReset = false) { assertTrue(button("Reset") == null) }
    }
}
