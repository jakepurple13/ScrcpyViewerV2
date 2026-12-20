package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.ContrastCheck
import com.programmersbox.scrcpyviewer.skins.ContrastWarning
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.contrastWarnings
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PartsListTest {
    private fun spec(json: String) = (SkinResolver.resolve((SkinParser.parse(json) as SkinParse.Ok).file, false) { null } as SkinResolve.Ok).spec

    @Test
    fun partsListHasAllGroupsAndSlots() {
        val picks = mutableListOf<SkinPart>()
        var rows = emptyList<String>()
        var headers = emptyList<String>()
        onEdt {
            val scene = ImageComposeScene(360, 1600, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        PartsList(SkinPart.ColorsAndType, emptyMap(), { picks += it })
                    }
                }
            }
            try {
                val d = SceneDriver(scene)
                d.frames(10)
                val all = mutableListOf<SemanticsNode>()
                fun walk(n: SemanticsNode) { all += n; n.children.forEach(::walk) }
                scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                val placed = all.filter { it.layoutInfo.isPlaced }
                fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
                val radios = placed.filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
                fun SemanticsNode.firstText(): String =
                    text().ifEmpty { children.firstNotNullOfOrNull { c -> c.firstText().ifEmpty { null } }.orEmpty() }
                rows = radios.map { it.firstText() }
                val names = PartGroups.map { it.first }.toSet()
                headers = placed.map { it.text() }.filter { it in names }
                radios.last().config[SemanticsActions.OnClick].action?.invoke()
            } finally {
                scene.close()
            }
        }
        assertEquals(30, rows.size)
        assertEquals(ColorsAndTypeLabel, rows.first())
        assertEquals(29, rows.drop(1).distinct().size)
        assertEquals(SkinSlot.entries.map { it.json }.toSet(), rows.drop(1).toSet())
        assertEquals(listOf("Window", "Navigation", "Content", "Buttons", "Inputs", "Overlays"), headers.distinct())
        assertEquals(listOf<SkinPart>(SkinPart.Slot(SkinSlot.Snackbar)), picks)
    }

    @Test
    fun slotSwatchesUsesGradientFirstColor() {
        val s = spec(
            """{"format":1,"name":"S","components":{
              "button":{"fill":{"gradient":["#ff0000","#0000ff"]}},
              "panel":{"fill":"#00ff00"},
              "badge":{"fill":{"pattern":"dots","color":"#123456"}}
            }}""",
        )
        val swatches = slotSwatches(s)
        assertEquals(Color(0xFFFF0000), swatches[SkinSlot.Button])
        assertEquals(Color(0xFF00FF00), swatches[SkinSlot.Panel])
        assertEquals(Color(0xFF123456), swatches[SkinSlot.Badge])
        assertNull(swatches[SkinSlot.Card])
    }

    @Test
    fun imagePartsSayImage() {
        val s = spec(
            """{"format":2,"name":"S","components":{
              "button":{"fill":{"image":"images/wood.png"}},
              "switchTrack":{"fill":"#336699"}
            }}""",
        )
        val images = slotImages(s)
        assertEquals(setOf(SkinSlot.Button), images)
        var texts = emptyList<String>()
        onEdt {
            val scene = ImageComposeScene(360, 1600, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        PartsList(SkinPart.ColorsAndType, emptyMap(), {}, images = images)
                    }
                }
            }
            try {
                SceneDriver(scene).frames(10)
                val all = mutableListOf<SemanticsNode>()
                fun walk(n: SemanticsNode) { all += n; n.children.forEach(::walk) }
                scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                texts = all.filter { it.layoutInfo.isPlaced }.flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            } finally {
                scene.close()
            }
        }
        assertEquals(1, texts.count { it == "image" }, "one image label: $texts")
        assertEquals(1, texts.count { it == "button" })
    }

    private val failing = """{"format":1,"name":"S","components":{"button":{"fill":"#336699","text":"#336699"}}}"""

    private fun nodesOf(scene: ImageComposeScene): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { all += n; if (!n.config.isClearingSemantics) n.children.forEach(::walk) }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return all.filter { it.layoutInfo.isPlaced }
    }

    private fun dots(json: String): List<Pair<SemanticsNode, String>> {
        val warnings = contrastWarnings(spec(json))
        var out = emptyList<Pair<SemanticsNode, String>>()
        onEdt {
            val scene = ImageComposeScene(360, 1600, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        PartsList(SkinPart.ColorsAndType, emptyMap(), {}, warnings = warnings)
                    }
                }
            }
            try {
                SceneDriver(scene).frames(10)
                out = nodesOf(scene).mapNotNull { n ->
                    n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.let { n to it }
                }
            } finally {
                scene.close()
            }
        }
        return out
    }

    @Test
    fun contrastDotOnFailingSlot() {
        val warnings = contrastWarnings(spec(failing))
        assertEquals(listOf(ContrastCheck.ButtonText), warnings.map { it.check })
        val found = dots(failing)
        // The button row's dot, and Colors & type's.
        assertEquals(2, found.size, "dots: ${found.map { it.second }}")
        found.forEach { assertEquals(contrastTooltip(warnings.single()), it.second) }
        assertEquals(0, dots("""{"format":1,"name":"S"}""").size)
    }

    @Test
    fun contrastDotTooltipCopy() {
        val w = ContrastWarning(ContrastCheck.ButtonText, 1.0)
        assertEquals("Filled button text: 1.0:1, needs 3:1", contrastTooltip(w))
        assertEquals("Body text on panes: 2.9:1, needs 4.5:1", contrastTooltip(ContrastWarning(ContrastCheck.PaneText, 2.99)))
    }

    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }

    private fun SemanticsNode.firstText(): String =
        text().ifEmpty { children.firstNotNullOfOrNull { c -> c.firstText().ifEmpty { null } }.orEmpty() }

    @Test
    fun pickedSlotStaysSelectedInAnyState() {
        var selected = emptyList<String>()
        onEdt {
            val scene = ImageComposeScene(360, 1600, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        PartsList(SkinPart.Slot(SkinSlot.Button, SkinState.Hover), emptyMap(), {})
                    }
                }
            }
            try {
                SceneDriver(scene).frames(10)
                selected = nodesOf(scene)
                    .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.config.getOrNull(SemanticsProperties.Selected) == true }
                    .map { it.firstText() }
            } finally {
                scene.close()
            }
        }
        assertEquals(listOf("button"), selected)
    }

    private fun dropdown(picked: SkinPart, json: String, width: Int = 900, images: Set<SkinSlot> = emptySet(), block: (ImageComposeScene, SceneDriver) -> Unit) {
        val warnings = contrastWarnings(spec(json))
        onEdt {
            val scene = ImageComposeScene(width, 1600, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                        PartDropdown(picked, emptyMap(), {}, warnings = warnings, images = images)
                    }
                }
            }
            try {
                val d = SceneDriver(scene)
                d.frames(10)
                block(scene, d)
            } finally {
                scene.close()
            }
        }
    }

    private fun descriptions(scene: ImageComposeScene) =
        nodesOf(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }

    @Test
    fun dropdownMarksImageParts() {
        val json = """{"format":2,"name":"S","components":{"button":{"fill":{"image":"images/wood.png"}}}}"""
        val images = slotImages(spec(json))
        fun texts(scene: ImageComposeScene) = nodesOf(scene).flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        // The picked part uses an image: the closed button says so; the menu adds one label for the button part only.
        dropdown(SkinPart.Slot(SkinSlot.Button), json, width = 520, images = images) { scene, d ->
            assertEquals(1, texts(scene).count { it == "image" }, "closed button: ${texts(scene)}")
            nodesOf(scene).first { SemanticsActions.OnClick in it.config && it.firstText() == "button" }.config[SemanticsActions.OnClick].action?.invoke()
            d.frames(10)
            assertEquals(2, texts(scene).count { it == "image" }, "button + menu item: ${texts(scene)}")
        }
        dropdown(SkinPart.Slot(SkinSlot.Panel), json, width = 520, images = images) { scene, _ ->
            assertEquals(0, texts(scene).count { it == "image" }, "picked part has none")
        }
    }

    @Test
    fun dropdownMenuHasContrastDots() {
        val tooltip = contrastTooltip(contrastWarnings(spec(failing)).single())
        // Picked part clean: no dot on the button; the menu lists a dot per failing slot and one on Colors & type.
        dropdown(SkinPart.Slot(SkinSlot.Panel), failing) { scene, d ->
            assertEquals(emptyList(), descriptions(scene))
            nodesOf(scene).first { SemanticsActions.OnClick in it.config && it.firstText() == "panel" }.config[SemanticsActions.OnClick].action?.invoke()
            d.frames(10)
            assertEquals(listOf(tooltip, tooltip), descriptions(scene), "dots in the menu")
        }
        // Picked part failing: a dot on the button itself.
        dropdown(SkinPart.Slot(SkinSlot.Button), failing) { scene, _ ->
            assertEquals(listOf(tooltip), descriptions(scene))
        }
        dropdown(SkinPart.ColorsAndType, failing) { scene, _ -> assertEquals(listOf(tooltip), descriptions(scene)) }
        dropdown(SkinPart.ColorsAndType, """{"format":1,"name":"S"}""") { scene, _ -> assertEquals(emptyList(), descriptions(scene)) }
    }

    @Test
    fun dropdownMarksPickedSlotWhateverItsState() {
        dropdown(SkinPart.Slot(SkinSlot.Button, SkinState.Hover), """{"format":1,"name":"S"}""") { scene, d ->
            nodesOf(scene).first { SemanticsActions.OnClick in it.config && it.firstText() == "button" }.config[SemanticsActions.OnClick].action?.invoke()
            d.frames(10)
            // The button's own label and the menu row both read "button"; the menu row is the last.
            val rows = nodesOf(scene).filter { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == "button" && SemanticsActions.GetTextLayoutResult in it.config }
            val menuRow = rows.last()
            val out = mutableListOf<TextLayoutResult>()
            menuRow.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
            assertEquals(FontWeight.Bold, out.first().layoutInput.style.fontWeight)
            val other = nodesOf(scene).first { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } == "tonalButton" && SemanticsActions.GetTextLayoutResult in it.config }
            val otherOut = mutableListOf<TextLayoutResult>()
            other.config[SemanticsActions.GetTextLayoutResult].action?.invoke(otherOut)
            assertNotEquals(FontWeight.Bold, otherOut.first().layoutInput.style.fontWeight)
        }
    }
}
