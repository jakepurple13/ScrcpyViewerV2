package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorState
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class ColorsAndTypePageTest {
    private fun parse(json: String) = (SkinParser.parse(json) as SkinParse.Ok).file

    private fun stateOf(json: String, dark: Boolean = false, readOnly: Boolean = false): SkinEditorState {
        val file = parse(json)
        fun spec(d: Boolean) = (SkinResolver.resolve(file, d) { null } as SkinResolve.Ok).spec
        return SkinEditorState(file = file, looks = SkinLooks(spec(false), spec(true)), previewDark = dark, readOnly = readOnly)
    }

    private class Ctx(val driver: SceneDriver, val edits: MutableList<Pair<SkinFile, Any?>>, val done: IntArray) {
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
        fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }
        fun has(text: String) = nodes().any { text in it.texts() }
        fun button(label: String) = nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }
        fun sliders() = nodes().filter { SemanticsProperties.ProgressBarRangeInfo in it.config }
        fun slider(max: Float) = assertNotNull(sliders().firstOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive == max })

        fun click(n: SemanticsNode) {
            n.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }

        fun type(n: SemanticsNode, text: String) {
            n.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))
            driver.frames(10)
        }
    }

    private fun scene(
        state: SkinEditorState,
        width: Int = 600,
        fonts: Set<String> = setOf("Chakra Petch", "Anton"),
        block: Ctx.() -> Unit,
    ) = onEdt {
        val edits = mutableListOf<Pair<SkinFile, Any?>>()
        val done = IntArray(1)
        val d = SceneDriver(ImageComposeScene(width, 6000, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ColorsAndTypePage(state, fonts, onEdit = { f, g -> edits += f to g }, onDone = { done[0]++ })
                }
            }
        })
        try {
            d.frames(20)
            Ctx(d, edits, done).block()
        } finally {
            d.scene.close()
        }
    }

    private val empty = """{"format":1,"name":"S"}"""

    @Test
    fun editsLightColorsInLight() = scene(stateOf("""{"format":1,"name":"S","dark":{"colors":{"surface":"#101010"}}}""")) {
        // The first slider is the first role's (primary) opacity.
        sliders().first().config[SemanticsActions.SetProgress].action!!(50f)
        val file = edits.last().first
        assertTrue("primary" in file.colors)
        assertEquals(setOf("surface"), file.darkColors?.keys)
    }

    @Test
    fun editsDarkColorsInDark() = scene(stateOf("""{"format":1,"name":"S","dark":{"colors":{"surface":"#101010"}}}""", dark = true)) {
        sliders().first().config[SemanticsActions.SetProgress].action!!(50f)
        val file = edits.last().first
        assertTrue("primary" in file.darkColors.orEmpty())
        assertTrue(file.colors.isEmpty())
    }

    @Test
    fun addDarkColorsCopies() = scene(stateOf("""{"format":1,"name":"S","colors":{"primary":"#112233"}}""", dark = true)) {
        assertFalse(has("primary"), "no color rows without dark colors")
        click(assertNotNull(button("Add dark colors")))
        val file = edits.single().first
        assertEquals(file.colors, file.darkColors)
        assertEquals(null, edits.single().second)
    }

    @Test
    fun addColorValidatesName() {
        val existing = MaterialBase.light.keys + "lcd"
        assertFalse(isValidColorName("9x", existing))
        assertFalse(isValidColorName("", existing))
        assertFalse(isValidColorName("lcd", existing))
        assertFalse(isValidColorName("primary", existing))
        assertTrue(isValidColorName("lcd2", existing))
        assertTrue(isValidColorName("a_1", existing))
        scene(stateOf(empty)) {
            val field = nodes().first { SemanticsProperties.EditableText in it.config }
            type(field, "9x")
            assertTrue(has("Start with a letter; then letters, digits or _."))
            type(nodes().first { SemanticsProperties.EditableText in it.config }, "primary")
            assertTrue(has("That name is already used."))
            type(nodes().first { SemanticsProperties.EditableText in it.config }, "lcd2")
            assertFalse(has("That name is already used.") || has("Start with a letter; then letters, digits or _."))
        }
    }

    @Test
    fun extraColorHasRemove() = scene(stateOf("""{"format":1,"name":"S","colors":{"lcd":"#112233"}}""")) {
        click(assertNotNull(button("✕")))
        assertNull(edits.single().first.colors["lcd"])
    }

    @Test
    fun paletteApplyWritesEveryRoleAsOneEdit() = scene(stateOf(empty)) {
        click(assertNotNull(button("Apply")))
        val (file, gesture) = edits.single()
        assertEquals(null, gesture)
        assertTrue(MaterialBase.light.keys.all { it in file.colors })
    }

    private val darkSkin = """{"format":1,"name":"S","dark":{"colors":{"surface":"#101010"}}}"""

    @Test
    fun darkInheritedComesFromDarkSpec() = scene(
        stateOf("""{"format":1,"name":"S","colors":{"primary":"#123456"},"dark":{"colors":{"primary":"#ABCDEF","surface":"#101010"}}}""", dark = true),
    ) {
        assertTrue(has("#ABCDEF"), "dark primary")
        assertFalse(has("#123456"), "light primary")
    }

    @Test
    fun applyInDarkWritesDarkColors() = scene(stateOf(darkSkin, dark = true)) {
        click(assertNotNull(button("Apply")))
        val file = edits.single().first
        assertTrue(file.colors.isEmpty())
        assertTrue(MaterialBase.light.keys.all { it in file.darkColors.orEmpty() })
        assertEquals(SkinColor.Hex(MaterialBase.dark.getValue("bevelDark")), file.darkColors?.get("bevelDark"))
    }

    @Test
    fun bevelAndSoftRowsHaveNoRemove() {
        scene(stateOf(empty)) { assertNull(button("✕")) }
        scene(stateOf("""{"format":1,"name":"S","colors":{"lcd":"#112233"}}""")) {
            assertEquals(1, nodes().count { SemanticsActions.OnClick in it.config && it.holds("✕") })
        }
    }

    @Test
    fun addColorWaitsForTheDragToEnd() = scene(stateOf(empty)) {
        type(nodes().first { SemanticsProperties.EditableText in it.config }, "lcd2")
        val slider = sliders()[MaterialBase.light.size]
        val b = slider.boundsInRoot
        val y = b.center.y
        val start = Offset(b.right - 12f, y)
        driver.scene.sendPointerEvent(PointerEventType.Enter, start)
        driver.scene.sendPointerEvent(PointerEventType.Press, start, button = PointerButton.Primary)
        driver.frames(3)
        for (i in 1..8) {
            driver.scene.sendPointerEvent(PointerEventType.Move, Offset(b.right - 12f - i * 12f, y))
            driver.frames(2)
        }
        assertTrue(edits.none { "lcd2" in it.first.colors }, "the color was added mid-drag")
        driver.scene.sendPointerEvent(PointerEventType.Release, Offset(b.right - 108f, y), button = PointerButton.Primary)
        driver.frames(5)
        assertNotNull(edits.lastOrNull()?.first?.colors?.get("lcd2"), "the color was not added when the drag ended")
    }

    @Test
    fun addColorCompletesAdd() = scene(stateOf(empty)) {
        type(nodes().first { SemanticsProperties.EditableText in it.config }, "lcd2")
        // After the role rows, the next opacity slider is the new color's.
        sliders()[MaterialBase.light.size].config[SemanticsActions.SetProgress].action!!(50f)
        val added = assertNotNull(edits.last().first.colors["lcd2"])
        assertTrue(added is SkinColor.Hex)
    }

    @Test
    fun scaleClampsToRange() {
        assertEquals(1.15f, clampScale(2f))
        assertEquals(0.9f, clampScale(0.5f))
        assertEquals(1.05f, clampScale(1.049f))
        scene(stateOf(empty)) {
            val s = slider(1.15f)
            s.config[SemanticsActions.SetProgress].action!!(5f)
            assertTrue(edits.all { (it.first.type.scale ?: 1f) <= 1.15f })
            assertEquals("type/scale", edits.last().second)
        }
    }

    @Test
    fun titleWeightStepsOfHundred() = scene(stateOf(empty)) {
        slider(900f).config[SemanticsActions.SetProgress].action!!(430f)
        assertEquals(400, edits.last().first.type.titleWeight)
    }

    @Test
    fun fontMenuListsAppDefaultFirst() {
        assertEquals(listOf(null, "Anton", "Chakra Petch"), fontMenuChoices(setOf("Chakra Petch", "Anton")))
        scene(stateOf(empty)) {
            click(assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds("App default ▾") }))
            click(assertNotNull(button("Chakra Petch")))
            assertEquals("Chakra Petch", edits.single().first.type.font)
        }
    }

    @Test
    fun sampleControlsDisabled() = scene(stateOf(empty, readOnly = true)) {
        assertTrue(sliders().all { SemanticsProperties.Disabled in it.config })
    }

    @Test
    fun unknownEntriesNoteAndErrorNotice() {
        scene(stateOf(empty).copy(notes = listOf("a"))) { assertTrue(has("Changes here rewrite the file and drop 1 unknown entries. See Code.")) }
        scene(stateOf(empty).copy(error = com.programmersbox.scrcpyviewer.skins.editor.DraftError("bad", 1))) {
            assertTrue(has("Fix the code error to use the inspector."))
            assertFalse(has("Colors"))
        }
    }

    // --- view model level ---

    private fun TestScope.vm(text: String): SkinEditorViewModel {
        val dir = Files.createTempDirectory("colors-type")
        Files.writeString(dir.resolve("mine.json"), text)
        val skins = SkinRepository(dir, backgroundScope, installedFonts = { emptySet() })
        skins.rescan()
        return SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), backgroundScope).also {
            it.open(SkinId("mine.json"))
            runCurrent()
        }
    }

    @Test
    fun paletteIsOneUndoStep() = runTest {
        val vm = vm(empty)
        val before = vm.state.value.text
        val file = vm.state.value.file!!
        vm.editFile(file.copy(colors = file.colors + com.programmersbox.scrcpyviewer.skins.editor.paletteFromHue(200f, false)))
        assertTrue(vm.state.value.text != before)
        vm.undo()
        assertEquals(before, vm.state.value.text)
        assertFalse(vm.state.value.canUndo)
    }

    @Test
    fun removingUsedTokenKeepsPreview() = runTest {
        val vm = vm("""{"format":1,"name":"S","colors":{"lcd":"#112233"},"components":{"button":{"fill":"${'$'}lcd"}}}""")
        assertNotNull(vm.state.value.looks)
        val file = vm.state.value.file!!
        vm.editFile(file.copy(colors = file.colors - "lcd"))
        assertNull(vm.state.value.error)
        assertNotNull(vm.state.value.looks)
        assertFalse("lcd" in vm.state.value.looks!!.light.colors)
    }
}
