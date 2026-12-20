package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.runtime.CompositionLocalProvider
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
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.editor.DraftError
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.skins.editor.recipeAt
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
class SlotInspectorTest {
    private fun parse(json: String) = (SkinParser.parse(json) as SkinParse.Ok).file

    private fun stateOf(
        json: String,
        slot: SkinSlot = SkinSlot.Panel,
        skinState: SkinState? = null,
        lookup: (String) -> SkinFile? = { null },
        readOnly: Boolean = false,
        notes: List<String> = emptyList(),
        error: DraftError? = null,
    ): SkinEditorState {
        val file = parse(json)
        fun spec(dark: Boolean) = (SkinResolver.resolve(file, dark, lookup) as SkinResolve.Ok).spec
        return SkinEditorState(
            file = file, looks = SkinLooks(spec(false), spec(true)), picked = SkinPart.Slot(slot, skinState),
            readOnly = readOnly, notes = notes, error = error,
        )
    }

    private class Ctx(val driver: SceneDriver, val edits: MutableList<Pair<SkinFile, Any?>>, val done: IntArray, val picks: MutableList<SkinState?>) {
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
        fun button(label: String) = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }
        fun radio(label: String) = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.holds(label) }
        fun sliders() = nodes().filter { SemanticsProperties.ProgressBarRangeInfo in it.config }
        fun switches() = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Switch }
        fun text(label: String) = nodes().firstOrNull { label in it.texts() }

        fun click(n: SemanticsNode) {
            n.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }
    }

    private fun scene(
        state: SkinEditorState,
        width: Int = 600,
        lookup: (String) -> SkinFile? = { null },
        block: Ctx.() -> Unit,
    ) = onEdt {
        val edits = mutableListOf<Pair<SkinFile, Any?>>()
        val done = IntArray(1)
        val picks = mutableListOf<SkinState?>()
        val d = SceneDriver(ImageComposeScene(width, 3000, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    SlotInspector(
                        state, lookup, setOf("Chakra Petch"),
                        onEdit = { f, g -> edits += f to g }, onDone = { done[0]++ },
                        onPickState = { picks += it }, onToggleForce = {},
                    )
                }
            }
        })
        try {
            d.frames(20)
            Ctx(d, edits, done, picks).block()
        } finally {
            d.scene.close()
        }
    }

    private val empty = """{"format":1,"name":"S"}"""

    @Test
    fun showsOnlySupportedStates() {
        scene(stateOf(empty, SkinSlot.Panel)) {
            assertNotNull(radio("Normal"))
            assertTrue(radio("Hover") == null, "panel has no states")
        }
        scene(stateOf(empty, SkinSlot.Button)) {
            for (s in listOf("Normal", "Hover", "Pressed", "Focus", "Disabled")) assertNotNull(radio(s), "no $s")
            assertTrue(radio("Selected") == null)
            click(assertNotNull(radio("Pressed")))
            assertEquals(listOf<SkinState?>(SkinState.Pressed), picks)
        }
    }

    @Test
    fun settingFillWritesRecipe() = scene(stateOf(empty)) {
        click(assertNotNull(radio("Color")))
        val (file, gesture) = edits.single()
        assertEquals(SkinFill.Solid(SkinColor.Token("surface")), file.recipeAt(SkinSlot.Panel, null).fill)
        assertEquals(null, gesture)
    }

    @Test
    fun settingBorderOutlineAddsControls() = scene(stateOf(empty), width = 1000) {
        assertTrue(!has("Width"))
        click(assertNotNull(radio("Outline")))
        assertEquals(BorderKind.Outline, edits.single().first.recipeAt(SkinSlot.Panel, null).border?.kind)
    }

    @Test
    fun cornerDragUndoesInOneStep() = scene(stateOf(empty)) {
        // Corner is the slider after Fill's none (an unset fill shows no sub-controls): find it by its range.
        val corner = assertNotNull(sliders().firstOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive == 32f })
        val set = corner.config[SemanticsActions.SetProgress].action!!
        set(10f)
        driver.frames(3)
        set(20f)
        driver.frames(3)
        assertEquals(2, edits.size)
        assertEquals("panel/normal/corner", edits[0].second)
        assertEquals(edits[0].second, edits[1].second)
        assertEquals(20f, edits[1].first.recipeAt(SkinSlot.Panel, null).corner)
        assertTrue(done[0] >= 1, "no gesture end")
    }

    @Test
    fun stateEditsUseStateGesture() = scene(stateOf(empty, SkinSlot.Button, SkinState.Hover)) {
        val corner = assertNotNull(sliders().firstOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive == 32f })
        corner.config[SemanticsActions.SetProgress].action!!(8f)
        assertEquals("button/hover/corner", edits.single().second)
        assertEquals(8f, edits.single().first.recipeAt(SkinSlot.Button, SkinState.Hover).corner)
    }

    @Test
    fun pillWrites999() = scene(stateOf(empty)) {
        // The first switch is `Show in preview`, which only toggles; Pill is the second.
        click(switches()[1])
        assertEquals(999f, edits.single().first.recipeAt(SkinSlot.Panel, null).corner)
        assertEquals(null, edits.single().second)
    }

    @Test
    fun resetShowsInheritedFromParent() {
        val parent = parse("""{"format":1,"name":"P","components":{"panel":{"corner":20}}}""")
        val lookup = { id: String -> if (id == "p") parent else null }
        val json = """{"format":1,"name":"S","extends":"p"}"""
        scene(stateOf(json, lookup = lookup), lookup = lookup) {
            assertTrue(has("inherited"))
            assertTrue(has("20"), "inherited corner shown")
            assertTrue(button("Reset") == null)
        }
        scene(stateOf("""{"format":1,"name":"S","extends":"p","components":{"panel":{"corner":4}}}""", lookup = lookup), lookup = lookup) {
            assertTrue(has("4"))
            click(assertNotNull(button("Reset")))
            assertEquals(null, edits.single().first.recipeAt(SkinSlot.Panel, null).corner)
        }
    }

    @Test
    fun noShadowWritesEmptyList() = scene(
        stateOf("""{"format":1,"name":"S","components":{"panel":{"shadow":[{"x":1,"y":2,"blur":3}]}}}"""),
    ) {
        click(assertNotNull(button("No shadow")))
        assertEquals(emptyList(), edits.single().first.recipeAt(SkinSlot.Panel, null).shadow)
    }

    @Test
    fun unknownEntriesNoteShows() = scene(stateOf(empty, notes = listOf("a", "b"))) {
        assertTrue(has("Changes here rewrite the file and drop 2 unknown entries. See Code."))
    }

    @Test
    fun errorHidesControls() = scene(stateOf(empty, error = DraftError("bad", 1))) {
        assertTrue(has("Fix the code error to use the inspector."))
        assertTrue(!has("Fill") && !has("Normal"), "controls hidden")
    }

    @Test
    fun sampleControlsDisabled() = scene(stateOf(empty, readOnly = true), width = 1000) {
        for (label in listOf("Color", "Outline")) {
            assertTrue(SemanticsProperties.Disabled in assertNotNull(radio(label)).config, "$label enabled")
        }
        assertTrue(sliders().all { SemanticsProperties.Disabled in it.config }, "a slider is enabled")
        // The state row stays usable: it only navigates.
        assertTrue(SemanticsProperties.Disabled !in assertNotNull(radio("Normal")).config)
    }

    @Test
    fun narrowRowsStack() = scene(stateOf(empty), width = 320) {
        val label = assertNotNull(text("Corner"))
        val slider = assertNotNull(sliders().firstOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive == 32f })
        assertTrue(label.boundsInRoot.bottom <= slider.boundsInRoot.top + 1f, "label ${label.boundsInRoot} slider ${slider.boundsInRoot}")
        // A short word laid out whole on one line is not squeezed; one that wraps or is cut is.
        val squeezed = nodes().filter { n ->
            if (n.size.width !in 1..39 || n.size.height <= 0 || n.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
        val outside = nodes().filter { it.size.width > 0 && (it.boundsInRoot.left < -1f || it.boundsInRoot.right > 321f) }
        assertTrue(outside.isEmpty(), "outside the 320 px root: ${outside.map { it.texts() to it.boundsInRoot }}")
    }

    @Test
    fun borderMenuAt320() = scene(stateOf(empty), width = 320) {
        assertTrue(radio("Outline") == null, "border is a menu at 320")
        val label = assertNotNull(text("Border"))
        val menu = assertNotNull(
            nodes().filter { SemanticsActions.OnClick in it.config && it.boundsInRoot.top >= label.boundsInRoot.top - 1f }
                .minByOrNull { it.boundsInRoot.top },
            "no border menu button",
        )
        click(menu)
        click(assertNotNull(button("Outline"), "no Outline item"))
        assertEquals(BorderKind.Outline, edits.single().first.recipeAt(SkinSlot.Panel, null).border?.kind)
    }

    @Test
    fun outlineBorderShowsWidthAt320() = scene(
        stateOf("""{"format":1,"name":"S","components":{"panel":{"border":{"kind":"outline"}}}}"""), width = 320,
    ) {
        assertTrue(has("Width"))
    }

    @Test
    fun resetOnStateVariant() = scene(
        stateOf(
            """{"format":1,"name":"S","components":{"button":{"corner":9,"states":{"hover":{"corner":4},"pressed":{"corner":5}}}}}""",
            SkinSlot.Button, SkinState.Hover,
        ),
    ) {
        click(assertNotNull(button("Reset")))
        val file = edits.single().first
        assertEquals(null, file.recipeAt(SkinSlot.Button, SkinState.Hover).corner)
        assertEquals(5f, file.recipeAt(SkinSlot.Button, SkinState.Pressed).corner)
        assertEquals(9f, file.recipeAt(SkinSlot.Button, null).corner)
    }

    /** At 500 dp (the inspector under the preview at a 520 window) and wider, a row's label stays readable beside its control. */
    private fun labelsReadableAt(width: Int) = scene(
        stateOf(
            """{"format":1,"name":"S","components":{"button":{"fill":{"gradient":["#626A7E","#3A3F4B"]},"text":"#EEF1F6"}}}""",
            SkinSlot.Button,
        ),
        width = width,
    ) {
        for (label in listOf("From", "To", "Angle", "Text")) {
            val node = assertNotNull(text(label), "$label shown at $width")
            val box = node.boundsInRoot
            // A short word like "Text" is ~29 px wide; squeezed letter by letter it would be ~10 px wide and several lines tall.
            assertTrue(box.width >= 24f && box.height <= 28f, "$label is ${box.width} x ${box.height} px at $width")
            // Beside its control: the row's control starts to the right of the label and overlaps it vertically.
            val control = nodes().filter { it !== node && it.boundsInRoot.left >= box.right && it.boundsInRoot.top < box.bottom && it.boundsInRoot.bottom > box.top }
            assertTrue(control.isNotEmpty(), "$label has a control beside it at $width")
        }
    }

    @Test
    fun wideColumnRowsKeepLabelsReadable() = labelsReadableAt(500)

    @Test
    fun wideColumnRowsKeepLabelsReadableAt700() = labelsReadableAt(700)

    @Test
    fun wideColumnRowsKeepLabelsReadableAt1000() = labelsReadableAt(1000)
}
