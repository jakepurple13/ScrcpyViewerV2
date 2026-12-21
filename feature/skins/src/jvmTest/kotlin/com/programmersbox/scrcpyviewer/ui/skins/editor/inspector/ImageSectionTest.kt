package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, kotlin.io.path.ExperimentalPathApi::class)
class ImageSectionTest {
    private fun png(file: Path, w: Int, h: Int) {
        file.parent.createDirectories()
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until w) for (y in 0 until h) image.setRGB(x, y, 0xFFE08A30.toInt())
        ImageIO.write(image, "png", file.toFile())
    }

    /**
     * Frames with pauses until the render stops changing (4 equal renders in a row), so the off-thread file reads
     * and decodes have landed. Gives up after 5 s and the test's own asserts then report what is missing.
     */
    private fun SceneDriver.settle() {
        val deadline = System.nanoTime() + 5_000_000_000L
        var last = 0
        var same = 0
        while (same < 4 && System.nanoTime() < deadline) {
            val now = snapshot().buffer.contentHashCode()
            same = if (now == last) same + 1 else 0
            last = now
            Thread.sleep(20)
        }
    }

    private fun parse(json: String) = (SkinParser.parse(json) as SkinParse.Ok).file

    private fun skin(slot: String, fill: String) = """{"format":2,"name":"S","components":{"$slot":{"fill":$fill}}}"""

    private val woodFill = """{"image":"images/wood.png","slice":[4,4,4,4]}"""

    /** Everything the actions were called with, in order. */
    private class Calls {
        val log = mutableListOf<String>()
        val slices = mutableListOf<Pair<List<Int>, Any?>>()
        val actions = ImageActions(
            replace = { log += "replace" },
            replaceDark = { log += "replaceDark" },
            sameDark = { log += "sameDark" },
            slice = { s, g -> slices += s to g },
            sliceDone = { log += "sliceDone" },
            repeat = { log += "repeat:${it.json}" },
            pixelated = { log += "pixelated:$it" },
            pickState = { log += "pick:${it?.json ?: "normal"}" },
            recipe = { log += "recipe" },
        )
    }

    private class Ctx(val driver: SceneDriver) {
        fun nodes(): List<SemanticsNode> {
            val out = mutableListOf<SemanticsNode>()
            fun walk(n: SemanticsNode) {
                out += n
                if (!n.config.isClearingSemantics) n.children.forEach(::walk)
            }
            driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
            return out.filter { it.layoutInfo.isPlaced }
        }

        fun SemanticsNode.texts(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        private fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }
        fun has(text: String) = nodes().any { text in it.texts() }
        fun count(text: String) = nodes().count { text in it.texts() }
        fun button(label: String) = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }
        fun radio(label: String) = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.holds(label) }
        fun checkbox(label: String) = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox && it.holds(label) }
        fun tagged(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

        fun click(n: SemanticsNode) {
            n.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }

        /** Texts narrower than 40 px that wrap or are cut: the squeezed text `NarrowWidthsTest` hunts for. */
        fun squeezed() = nodes().filter { n ->
            if (n.size.width !in 1..39 || n.size.height <= 0 || n.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
    }

    private class Fixture(val dir: Path) {
        fun imageFile(path: String): Path? = dir.resolve(path).takeIf { Files.isRegularFile(it) }
    }

    private fun fixture(block: Fixture.() -> Unit) {
        val dir = Files.createTempDirectory("image-section")
        try {
            png(dir.resolve("images/wood.png"), 48, 24)
            png(dir.resolve("images/wood@2x.png"), 96, 48)
            png(dir.resolve("images/wood-dark.png"), 48, 24)
            png(dir.resolve("images/hover.png"), 48, 24)
            Fixture(dir).block()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun section(
        fx: Fixture,
        json: String,
        slot: SkinSlot,
        skinState: SkinState?,
        calls: Calls,
        width: Int = 600,
        reduce: Boolean = true,
        notes: List<String> = emptyList(),
        block: Ctx.() -> Unit,
    ) = onEdt {
        val file = parse(json)
        val image = file.components[slot]!!.let { r ->
            (if (skinState == null) r.fill else r.states[skinState]?.fill) as SkinFill.Image
        }
        val d = SceneDriver(ImageComposeScene(width, 3000, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides reduce) {
                    ImageSection(image, slot, skinState, file, fx::imageFile, enabled = true, actions = calls.actions, notes = notes)
                }
            }
        })
        try {
            d.settle()
            Ctx(d).block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun drawWithSwitches() = fixture {
        val file = parse(skin("panel", woodFill))
        val recipeFile = parse("""{"format":2,"name":"S"}""")
        for ((f, expectImage) in listOf(file to true, recipeFile to false)) {
            val calls = Calls()
            onEdt {
                val st = SkinEditorState(file = f, picked = SkinPart.Slot(SkinSlot.Panel, null))
                val d = SceneDriver(ImageComposeScene(600, 3000, Density(1f)) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        CompositionLocalProvider(LocalReduceMotion provides true) {
                            SlotInspector(
                                st, { null }, emptySet(), onEdit = { _, _ -> }, onDone = {}, onPickState = {}, onToggleForce = {},
                                images = calls.actions, imageFile = { p -> imageFile(p) },
                            )
                        }
                    }
                })
                try {
                    d.settle()
                    with(Ctx(d)) {
                        assertNotNull(radio("Recipe"), "Recipe segment")
                        assertNotNull(radio("Image"), "Image segment")
                        assertTrue(has("Draw with"))
                        if (expectImage) {
                            assertTrue(!has("Fill") && !has("Border"), "no Fill or Border in Image mode")
                            click(radio("Recipe")!!)
                            assertEquals(listOf("recipe"), calls.log)
                        } else {
                            assertTrue(has("Fill") && has("Border"), "Fill and Border in Recipe mode")
                            click(radio("Image")!!)
                            assertEquals(listOf("replace"), calls.log)
                        }
                    }
                } finally {
                    d.scene.close()
                }
            }
        }
    }

    @Test
    fun fileRowShowsNameSizeAndHiDpi() = fixture {
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, Calls()) {
            assertTrue(has("wood.png"))
            assertTrue(has("48 × 24 px"))
            assertTrue(has("@2x"))
            assertNotNull(button("Replace…"))
        }
    }

    @Test
    fun replaceButtonCallsReplace() = fixture {
        val calls = Calls()
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, calls) {
            click(button("Replace…")!!)
            assertEquals(listOf("replace"), calls.log)
        }
    }

    @Test
    fun missingImageShowsItsNote() = fixture {
        val json = skin("panel", """{"image":"images/gone.png"}""")
        section(this, json, SkinSlot.Panel, null, Calls(), notes = listOf("Image images/gone.png: file not found")) {
            assertTrue(has("gone.png"))
            assertTrue(has("file not found"), "the note's reason")
        }
    }

    @Test
    fun stateThumbnails() = fixture {
        val json = """{"format":2,"name":"S","components":{"button":{"fill":$woodFill,"states":{"hover":{"fill":{"image":"images/hover.png"}}}}}}"""
        val calls = Calls()
        section(this, json, SkinSlot.Button, null, calls) {
            assertTrue(has("Image for"))
            for (label in listOf("Normal", "Hover", "Pressed", "Focus", "Disabled")) {
                assertNotNull(button(label), "thumbnail $label")
            }
            assertEquals(1, nodes().count { "Normal" in it.texts() })
            // Hover has its own image; the other three states have none.
            assertEquals(3, count("Same as normal"))
            click(button("Pressed")!!)
            assertEquals(listOf("pick:pressed"), calls.log)
            click(button("Hover")!!)
            assertEquals(listOf("pick:pressed", "pick:hover"), calls.log)
        }
    }

    @Test
    fun slotWithoutStatesHasNoThumbnailStrip() = fixture {
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, Calls()) {
            assertTrue(!has("Image for"))
        }
    }

    @Test
    fun repeatAndPixelated() = fixture {
        val calls = Calls()
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, calls) {
            assertTrue(has("Middle and edges"))
            assertNotNull(radio("Stretch"))
            assertNotNull(radio("Tile"))
            click(radio("Stretch")!!)
            assertEquals(listOf("repeat:stretch"), calls.log)
            assertTrue(has("Pixelated"))
            assertTrue(has("Keep hard pixel edges (for pixel art)"))
            click(checkbox("Pixelated")!!)
            assertEquals(listOf("repeat:stretch", "pixelated:true"), calls.log)
        }
    }

    @Test
    fun sliceFieldsShowTheInsetsAndEdit() = fixture {
        val calls = Calls()
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, calls) {
            for (label in listOf("Stretch edges", "Top", "Right", "Bottom", "Left")) assertTrue(has(label), label)
            val fields = nodes().filter { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            assertEquals(listOf("4", "4", "4", "4"), fields.map { it.config[SemanticsProperties.EditableText].text })
            fields[0].config[SemanticsActions.SetText].action?.invoke(androidx.compose.ui.text.AnnotatedString("7"))
            driver.frames(5)
            assertContentEquals(listOf(7, 4, 4, 4), calls.slices.last().first)
        }
    }

    @Test
    fun darkOwnImageRowExpands() = fixture {
        val calls = Calls()
        val same = parse(skin("panel", woodFill)).components.getValue(SkinSlot.Panel).fill as SkinFill.Image
        val own = same.copy(dark = "images/wood-dark.png")
        for (reduce in listOf(true, false)) {
            onEdt {
                var image by mutableStateOf(same)
                val file = parse(skin("panel", woodFill))
                val d = SceneDriver(ImageComposeScene(600, 3000, Density(1f)) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        CompositionLocalProvider(LocalReduceMotion provides reduce) {
                            ImageSection(image, SkinSlot.Panel, null, file, { p -> imageFile(p) }, enabled = true, actions = calls.actions)
                        }
                    }
                })
                try {
                    d.settle()
                    with(Ctx(d)) {
                        assertEquals(1, nodes().count { n -> n.texts().any { it.endsWith(".png") } && "wood.png" in n.texts() }, "one file row")
                        assertTrue(!has("wood-dark.png"))
                        assertNotNull(radio("Same image"))
                        click(radio("Own image")!!)
                        assertEquals("replaceDark", calls.log.last())
                        image = own
                        val heights = mutableListOf<Int>()
                        repeat(8) {
                            d.frame()
                            heights += tagged("darkRow")?.size?.height ?: 0
                        }
                        d.frames(120)
                        val full = tagged("darkRow")!!.size.height
                        assertTrue(full > 0, "settled height")
                        assertTrue(has("wood-dark.png"), "second file row")
                        if (reduce) {
                            // The file facts load off-thread, so the row may grow a line once they land; it must not glide.
                            assertTrue(heights.first() >= full * 9 / 10, "snapped on the first frame: $heights of $full")
                        } else {
                            assertTrue(heights.any { it in 1 until full }, "strictly between 0 and $full in $heights")
                        }
                    }
                } finally {
                    d.scene.close()
                }
            }
        }
    }

    @Test
    fun sameImageCallsSameDark() = fixture {
        val calls = Calls()
        section(this, skin("panel", """{"image":"images/wood.png","dark":"images/wood-dark.png"}"""), SkinSlot.Panel, null, calls) {
            assertTrue(has("wood-dark.png"))
            click(radio("Same image")!!)
            assertEquals(listOf("sameDark"), calls.log)
        }
    }

    @Test
    fun noteShown() = fixture {
        section(this, skin("panel", woodFill), SkinSlot.Panel, null, Calls()) {
            assertTrue(has("Text and its colors come from the skin's colors."))
        }
    }

    @Test
    fun narrowWidths() = fixture {
        for (w in listOf(360, 520, 700, 1000)) {
            section(
                this, skin("button", woodFill), SkinSlot.Button, null, Calls(), width = w,
                notes = emptyList(),
            ) {
                val labels = listOf(
                    "Image for", "wood.png", "48 × 24 px", "@2x", "Stretch edges", "Top", "Right", "Bottom", "Left",
                    "Middle and edges", "Pixelated", "Keep hard pixel edges (for pixel art)", "Dark mode",
                    "Text and its colors come from the skin's colors.",
                )
                for (label in labels) {
                    val n = assertNotNull(nodes().firstOrNull { label in it.texts() }, "no \"$label\" at $w")
                    val b = n.boundsInRoot
                    assertTrue(b.left >= 0f && b.right <= w, "\"$label\" inside $w: $b")
                }
                assertNotNull(button("Replace…"), "Replace… at $w")
                assertTrue(squeezed().isEmpty(), "squeezed texts at $w: ${squeezed().map { it.texts() to it.size.width }}")
            }
        }
    }

    private val buttonJson = """{"format":2,"name":"S","components":{"button":{"fill":$woodFill,"states":{"hover":{"fill":{"image":"images/hover.png"}}}}}}"""

    /** [SlotInspector] on the button with [skinState] picked, in a fresh scene. */
    private fun inspector(fx: Fixture, skinState: SkinState, calls: Calls, edits: MutableList<SkinFile>, block: Ctx.() -> Unit) = onEdt {
        val st = SkinEditorState(file = parse(buttonJson), picked = SkinPart.Slot(SkinSlot.Button, skinState))
        val d = SceneDriver(ImageComposeScene(600, 3000, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    SlotInspector(
                        st, { null }, emptySet(), onEdit = { f, _ -> edits += f }, onDone = {}, onPickState = {}, onToggleForce = {},
                        images = calls.actions, imageFile = { p -> fx.imageFile(p) },
                    )
                }
            }
        })
        try {
            d.settle()
            Ctx(d).block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun stateWithoutImageStaysInTheImageSection() = fixture {
        val calls = Calls()
        val edits = mutableListOf<SkinFile>()
        inspector(this, SkinState.Pressed, calls, edits) {
            assertTrue(has("Image for"), "strip stays")
            assertTrue(has("Same as normal"))
            assertTrue(has("wood.png"), "Normal's file")
            assertTrue(!has("Stretch edges"))
            assertTrue(!has("Fill") && !has("Border"))
            click(button("Replace…")!!)
            assertEquals(listOf("replace"), calls.log)
            click(radio("Recipe")!!)
            val written = edits.last().components.getValue(SkinSlot.Button)
            assertEquals(SkinFill.Solid(com.programmersbox.scrcpyviewer.skins.SkinColor.Token("surface")), written.states[SkinState.Pressed]?.fill)
            assertEquals(1, written.states.size + 0 - (if (written.states.containsKey(SkinState.Hover)) 1 else 0), "only Pressed was added")
            assertTrue(written.fill is SkinFill.Image, "Normal keeps its image")
        }
    }

    @Test
    fun sameAsNormalThumbnailShowsNormalsImageDimmed() = fixture {
        section(this, buttonJson, SkinSlot.Button, null, Calls(), width = 600) {
            fun center(tag: String): androidx.compose.ui.graphics.Color {
                val b = tagged(tag)!!.boundsInRoot
                return driver.pixel(b.center.x.toInt(), b.center.y.toInt())
            }
            var pressed = center("thumb-pressed")
            repeat(100) {
                if (pressed.red - pressed.blue > 0.05f) return@repeat
                driver.frame()
                Thread.sleep(15)
                pressed = center("thumb-pressed")
            }
            val normal = center("thumb-normal")
            assertTrue(pressed.red - pressed.blue > 0.05f, "orange tint over the checkerboard: $pressed")
            assertTrue(pressed.red < normal.red || pressed.blue > normal.blue, "dimmer than Normal's: $pressed vs $normal")
        }
    }

    @Test
    fun fileRowFillsInWhenTheStagedFileLands() = fixture {
        val staged = androidx.compose.runtime.mutableStateOf(false)
        onEdt {
            val file = parse(skin("panel", woodFill))
            val image = file.components[SkinSlot.Panel]!!.fill as SkinFill.Image
            val d = SceneDriver(ImageComposeScene(600, 3000, Density(1f)) {
                ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        ImageSection(image, SkinSlot.Panel, null, file, { p -> if (staged.value) imageFile(p) else null }, enabled = true, actions = Calls().actions)
                    }
                }
            })
            try {
                d.settle()
                with(Ctx(d)) {
                    assertTrue(!has("48 × 24 px"), "no file yet")
                    staged.value = true
                    var seen = false
                    repeat(100) {
                        if (seen) return@repeat
                        d.frame()
                        Thread.sleep(15)
                        seen = has("48 × 24 px")
                    }
                    assertTrue(seen, "size shown once the file exists")
                }
            } finally {
                d.scene.close()
            }
        }
    }

    /** The darkest pixel under [n]: the text's ink, lighter the more the text is faded. */
    private fun SceneDriver.ink(n: SemanticsNode): Float {
        val b = n.boundsInRoot
        val map = snapshot()
        var darkest = 1f
        for (x in b.left.toInt() until b.right.toInt()) for (y in b.top.toInt() until b.bottom.toInt()) {
            val c = map[x, y]
            // The scene has no backdrop: a faded row keeps its alpha, so lay each pixel over white.
            darkest = minOf(darkest, (c.red + c.green + c.blue) / 3f * c.alpha + (1f - c.alpha))
        }
        return darkest
    }

    @Test
    fun replaceInTheSameAsNormalRowIsNotDimmed() = fixture {
        var normal = 0f
        var inherited = 0f
        section(this, buttonJson, SkinSlot.Button, null, Calls()) { normal = driver.ink(button("Replace…")!!) }
        inspector(this, SkinState.Pressed, Calls(), mutableListOf()) {
            assertTrue(has("Same as normal"))
            inherited = driver.ink(button("Replace…")!!)
        }
        assertTrue(kotlin.math.abs(normal - inherited) < 0.02f, "Replace… ink $inherited vs normal $normal")
    }
}
