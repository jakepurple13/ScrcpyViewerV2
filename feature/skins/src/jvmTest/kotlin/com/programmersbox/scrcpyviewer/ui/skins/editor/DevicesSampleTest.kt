package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class DevicesSampleTest {
    private fun sample(width: Int, height: Int = 700, block: (SceneDriver, PartTags) -> Unit) = onEdt {
        val tags = PartTags()
        val scene = ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalPartTags provides tags) {
                    DevicesSample(Modifier)
                }
            }
        }
        try {
            val d = SceneDriver(scene)
            d.frames(10)
            block(d, tags)
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    @Test
    fun sampleTagsEveryListedSlot() {
        for (w in listOf(360, 520, 1000)) {
            sample(w) { _, tags ->
                val slots = tags.all.map { it.slot }.toSet()
                val want = listOf(
                    SkinSlot.TitleBar, SkinSlot.Rail, SkinSlot.RailItem, SkinSlot.Field, SkinSlot.Button, SkinSlot.TonalButton,
                    SkinSlot.IconButton, SkinSlot.Card, SkinSlot.ListRow, SkinSlot.Chip, SkinSlot.SwitchTrack, SkinSlot.Snackbar,
                )
                assertTrue(slots.containsAll(want), "at $w missing ${want - slots}")
                assertEquals(4, tags.all.count { it.slot == SkinSlot.RailItem }, "four rail items at $w")
                assertEquals(3, tags.all.count { it.slot == SkinSlot.Card }, "three cards at $w")
                assertTrue(tags.all.any { it.slot == SkinSlot.RailItem && it.state == SkinState.Selected })
                assertTrue(tags.all.any { it.slot == SkinSlot.ListRow && it.state == SkinState.Selected })
                assertTrue(tags.all.any { it.slot == SkinSlot.SwitchTrack && it.state == SkinState.Checked })
            }
        }
    }

    @Test
    fun sampleShowsItsText() {
        sample(1000) { d, _ ->
            val all = d.nodes().flatMap { it.texts() }
            for (t in listOf("Pixel 8 · USB", "Galaxy A15 · Wi-Fi", "Tablet · Not connected", "Pair", "Emulators")) {
                assertTrue(t in all, "no \"$t\" in $all")
            }
        }
    }

    @Test
    fun sampleFitsAt360() {
        sample(360, height = 640) { d, tags ->
            val squeezed = d.nodes().filter { node ->
                if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
            }
            assertTrue(squeezed.isEmpty(), "squeezed: ${squeezed.map { it.texts() to it.size.width }}")
            // The rail is a row under 520 dp: wider than tall.
            val rail = tags.all.first { it.slot == SkinSlot.Rail }.bounds
            assertTrue(rail.width > rail.height, "rail is a top row at 360: $rail")
        }
    }

    @Test
    fun railStandsAtTheLeftFrom520() {
        sample(700) { _, tags ->
            val rail = tags.all.first { it.slot == SkinSlot.Rail }.bounds
            assertTrue(rail.height > rail.width, "rail is a column at 700: $rail")
        }
    }

    @Test
    fun cardEdgePicksCard() {
        sample(700) { _, tags ->
            val card = tags.all.first { it.slot == SkinSlot.Card }.bounds
            val row = tags.all.first { it.slot == SkinSlot.ListRow && it.state == SkinState.Selected }.bounds
            assertTrue(row.top - card.top >= 8f, "card margin is at least 8 px: $card vs $row")
            assertEquals(SkinSlot.Card, tags.at(Offset(card.center.x, card.top + 4f))?.slot)
            assertEquals(SkinSlot.ListRow, tags.at(Offset(row.center.x, row.top + 4f))?.slot)
        }
    }
}
