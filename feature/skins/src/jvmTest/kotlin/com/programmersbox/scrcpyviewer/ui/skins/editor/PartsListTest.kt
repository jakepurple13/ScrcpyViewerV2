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
import com.programmersbox.scrcpyviewer.skins.SkinParse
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
}
