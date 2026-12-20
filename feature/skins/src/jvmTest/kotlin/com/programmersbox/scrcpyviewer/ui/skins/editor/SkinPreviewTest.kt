package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SkinPreviewTest {
    private val width = 700
    private val height = 700
    private val magenta = Color(0xFFFF00FF)

    private fun looks(json: String): SkinLooks {
        val parsed = SkinParser.parse(json) as SkinParse.Ok
        fun spec(dark: Boolean) = (SkinResolver.resolve(parsed.file, dark) { null } as SkinResolve.Ok).spec
        return SkinLooks(spec(false), spec(true))
    }

    private fun preview(
        looks: SkinLooks?,
        dark: Boolean = false,
        onUnconsumed: () -> Unit = {},
        block: (SceneDriver) -> Unit,
    ) = onEdt {
        val scene = ImageComposeScene(width, height, Density(1f)) {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                SkinPreview(looks, dark, AppTheme(mode = ThemeMode.Light), onUnconsumedPointer = onUnconsumed)
            }
        }
        try {
            val d = SceneDriver(scene)
            d.frames(10)
            block(d)
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.countMagenta(): Int {
        val map = snapshot()
        var n = 0
        for (y in 0 until height) for (x in 0 until width) if (map[x, y] == magenta) n++
        return n
    }

    private val loudButton = """{"format":1,"name":"Loud","components":{"button":{"fill":"#ff00ff"}}}"""

    @Test
    fun previewDrawsDraftSkin() {
        preview(looks(loudButton)) { assertTrue(it.countMagenta() > 50, "no #ff00ff pixels") }
    }

    @Test
    fun nullLooksDrawsMaterial() {
        preview(null) { assertEquals(0, it.countMagenta()) }
    }

    @Test
    fun previewFollowsDarkToggle() {
        val skin = looks(
            """{"format":1,"name":"Two","colors":{"background":"#ffffff","surface":"#ffffff"},""" +
                """"dark":{"colors":{"background":"#000000","surface":"#000000"}}}""",
        )
        var light: Color? = null
        var dark: Color? = null
        preview(skin, dark = false) { light = it.snapshot()[2, 2] }
        preview(skin, dark = true) { dark = it.snapshot()[2, 2] }
        assertNotEquals(light, dark)
    }

    @Test
    fun previewClicksNeverAct() {
        var unconsumed = 0
        preview(looks(loudButton), onUnconsumed = { unconsumed++ }) { d ->
            fun walk(n: SemanticsNode, out: MutableList<SemanticsNode>) {
                out += n
                n.children.forEach { walk(it, out) }
            }
            val nodes = mutableListOf<SemanticsNode>()
            d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode, nodes) }
            val switch = assertNotNull(
                nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Switch && it.layoutInfo.isPlaced },
                "no Switch in the preview",
            )
            val at = switch.boundsInRoot.center
            d.scene.sendPointerEvent(PointerEventType.Move, Offset(at.x, at.y))
            d.scene.sendPointerEvent(PointerEventType.Press, Offset(at.x, at.y), button = PointerButton.Primary)
            d.frames(2)
            d.scene.sendPointerEvent(PointerEventType.Release, Offset(at.x, at.y), button = PointerButton.Primary)
            d.frames(2)
        }
        assertEquals(0, unconsumed)
    }

    @Test
    fun wheelScrollOverPreviewMovesSheet() {
        preview(looks(loudButton)) { d ->
            fun walk(n: SemanticsNode, out: MutableList<SemanticsNode>) {
                out += n
                n.children.forEach { walk(it, out) }
            }
            fun offset(): Float {
                val nodes = mutableListOf<SemanticsNode>()
                d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode, nodes) }
                val scrollable = assertNotNull(nodes.firstOrNull { SemanticsProperties.VerticalScrollAxisRange in it.config }, "no scrollable sheet")
                return scrollable.config[SemanticsProperties.VerticalScrollAxisRange].value()
            }
            assertEquals(0f, offset())
            val at = Offset(width / 2f, height / 2f)
            d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            d.scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, 3f), type = PointerType.Mouse)
            d.frames(5)
            assertTrue(offset() > 0f, "the wheel did not scroll the sheet")
        }
    }

    @Test
    fun keyboardNeverReachesPreviewControls() {
        var unconsumed = 0
        preview(looks(loudButton), onUnconsumed = { unconsumed++ }) { d ->
            fun nodes(): List<SemanticsNode> {
                val out = mutableListOf<SemanticsNode>()
                fun walk(n: SemanticsNode) {
                    out += n
                    n.children.forEach(::walk)
                }
                d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                return out
            }
            fun key(k: Key) {
                for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                    d.scene.sendKeyEvent(KeyEvent(k, type))
                    d.frame()
                }
            }
            repeat(6) { key(Key.Tab) }
            key(Key.Spacebar)
            key(Key.Enter)
            d.frames(3)
            val focused = nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertTrue(focused.isEmpty(), "focused in the preview: ${focused.map { it.config }}")
        }
    }
}
