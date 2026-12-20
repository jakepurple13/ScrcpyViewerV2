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
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.ContrastCheck
import com.programmersbox.scrcpyviewer.skins.ContrastWarning
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.contrastWarnings
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals("Filled button text: 1.0:1, needs 3.0:1", contrastTooltip(w))
        assertEquals("Body text on panes: 2.9:1, needs 4.5:1", contrastTooltip(ContrastWarning(ContrastCheck.PaneText, 2.99)))
    }
}
