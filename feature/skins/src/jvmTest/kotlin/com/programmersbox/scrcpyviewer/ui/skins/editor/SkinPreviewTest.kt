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
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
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
        userTheme: AppTheme = AppTheme(mode = ThemeMode.Light),
        picked: SkinPart = SkinPart.ColorsAndType,
        force: Boolean = true,
        onPick: (SkinPart.Slot) -> Unit = {},
        w: Int = width,
        block: (SceneDriver) -> Unit,
    ) = onEdt {
        val scene = ImageComposeScene(w, height, Density(1f)) {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                SkinPreview(
                    looks, dark, userTheme, picked = picked, force = force, onPick = onPick,
                    onUnconsumedPointer = onUnconsumed,
                )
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

    private fun nodes(d: SceneDriver): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        d.scene.semanticsOwners.forEach { walk(it.rootSemanticsNode) }
        return out
    }

    private fun SceneDriver.disabledButtonCenter(): Offset {
        val node = assertNotNull(
            nodes(this).firstOrNull {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == "Disabled"
            },
            "no disabled button",
        )
        return node.boundsInRoot.center
    }

    private fun SceneDriver.hasText(text: String) =
        nodes(this).any { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == text } == true }

    @Test
    fun hoverShowsLabel() {
        preview(looks(loudButton)) { d ->
            val at = d.disabledButtonCenter()
            assertTrue(!d.hasText("button \u00b7 Disabled"))
            d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            d.frames(3)
            assertTrue(d.hasText("button \u00b7 Disabled"), "no hover label")
            d.scene.sendPointerEvent(PointerEventType.Exit, Offset(-5f, -5f), type = PointerType.Mouse)
            d.frames(3)
            assertTrue(!d.hasText("button \u00b7 Disabled"), "label stayed after the pointer left")
        }
    }

    @Test
    fun clickPicksSlotAndState() {
        val picks = mutableListOf<SkinPart.Slot>()
        preview(looks(loudButton), onPick = { picks += it }) { d ->
            val at = d.disabledButtonCenter()
            d.scene.sendPointerEvent(PointerEventType.Move, at)
            d.scene.sendPointerEvent(PointerEventType.Press, at, button = PointerButton.Primary)
            d.frames(2)
            d.scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary)
            d.frames(2)
        }
        assertEquals(listOf(SkinPart.Slot(SkinSlot.Button, SkinState.Disabled)), picks)
    }

    private val hoverMagenta =
        """{"format":1,"name":"H","components":{"button":{"fill":"#0000ff","states":{"hover":{"fill":"#ff00ff"}}}}}"""

    @Test
    fun pickedStateIsForcedInPreview() {
        val skin = looks(hoverMagenta)
        // The sheet's own Hover sample shows the hover look whatever is picked, so compare with that as the base.
        var base = 0
        preview(skin, picked = SkinPart.ColorsAndType, force = false) { base = it.countMagenta() }
        preview(skin, picked = SkinPart.Slot(SkinSlot.Button, SkinState.Hover), force = true) {
            assertTrue(it.countMagenta() > base, "forcing Hover added nothing")
        }
        preview(skin, picked = SkinPart.Slot(SkinSlot.Button), force = true) { assertEquals(base, it.countMagenta()) }
    }

    private fun SceneDriver.buttonCenter(label: String): Offset = assertNotNull(
        nodes(this).firstOrNull {
            it.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == label
        },
        "no $label button",
    ).boundsInRoot.center

    @Test
    fun clickingTheStateSamplesPicksThem() {
        val picks = mutableListOf<SkinPart.Slot>()
        preview(looks(loudButton), onPick = { picks += it }) { d ->
            for (label in listOf("Hover", "Pressed")) {
                val at = d.buttonCenter(label)
                d.scene.sendPointerEvent(PointerEventType.Move, at)
                d.scene.sendPointerEvent(PointerEventType.Press, at, button = PointerButton.Primary)
                d.frames(2)
                d.scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary)
                d.frames(2)
            }
        }
        assertEquals(
            listOf(SkinPart.Slot(SkinSlot.Button, SkinState.Hover), SkinPart.Slot(SkinSlot.Button, SkinState.Pressed)),
            picks,
        )
    }

    @Test
    fun hoverChipStaysInsideTheOverlay() {
        val narrow = 150
        preview(looks(loudButton), w = narrow) { d ->
            val at = d.disabledButtonCenter()
            d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            d.frames(3)
            val chip = nodes(d).first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "button \u00b7 Disabled" } == true }
            val b = chip.boundsInRoot
            assertTrue(b.left >= 0f && b.right <= narrow + 1f, "the chip runs off the right edge: $b")
            assertTrue(b.top >= 0f, "the chip runs off the top: $b")
        }
    }

    @Test
    fun overlayChipIsMaterialUnderCustomAppTheme() {
        fun chipPixel(theme: AppTheme): Color {
            var px = Color.Unspecified
            preview(looks(loudButton), userTheme = theme) { d ->
                val node = assertNotNull(
                    nodes(d).firstOrNull {
                        it.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                            it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == "Disabled"
                    },
                )
                val at = node.boundsInRoot.center
                d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
                d.frames(3)
                val chip = nodes(d).first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "button \u00b7 Disabled" } == true }
                px = d.snapshot()[chip.boundsInRoot.left.toInt() + 1, chip.boundsInRoot.top.toInt() + 1]
            }
            return px
        }
        val material = chipPixel(AppTheme(mode = ThemeMode.Light))
        val loudApp = AppTheme(
            mode = ThemeMode.Light, style = ThemeStyle.Custom,
            skin = looks("""{"format":1,"name":"L","colors":{"primary":"#ff00ff","surface":"#00ff00"}}"""),
        )
        assertEquals(material, chipPixel(loudApp))
        assertNotEquals(magenta, material)
    }

    @Test
    fun hoverOutlineFollowsScroll() {
        preview(looks(loudButton)) { d ->
            fun disabledButton() = nodes(d).first {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == "Disabled"
            }.boundsInRoot
            fun chipTop(): Float = nodes(d).first { n ->
                n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "button \u00b7 Disabled" } == true
            }.boundsInRoot.top
            // One wheel unit scrolls a different distance per platform (10 px on macOS, more on Windows and Linux).
            // The pointer sits 2 px below the button's top and the wheel moves a quarter unit, so the button
            // stays under the pointer on every platform and only the label has to follow it.
            val button = disabledButton()
            val at = Offset(button.center.x, button.top + 2f)
            d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
            d.frames(3)
            val before = chipTop()
            d.scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, 0.25f), type = PointerType.Mouse)
            d.frames(5)
            val after = disabledButton()
            assertTrue(after.top < button.top, "the sheet did not scroll")
            assertTrue(at.y in after.top..after.bottom, "the scroll moved the button out from under the pointer: $after")
            assertTrue(chipTop() < before, "the label did not follow the scrolled part")
        }
    }
}
