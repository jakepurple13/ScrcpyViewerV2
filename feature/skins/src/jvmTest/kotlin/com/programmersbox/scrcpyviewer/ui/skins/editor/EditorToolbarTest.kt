package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.SkinResolve
import com.programmersbox.scrcpyviewer.skins.SkinResolver
import com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode
import com.programmersbox.scrcpyviewer.skins.editor.PreviewMode
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class EditorToolbarTest {
    private val dir = Files.createTempDirectory("skin-editor-toolbar")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val saved = """{"format":1,"name":"Mine"}"""
    private val edited = """{"format":1,"name":"Mine","corner":4}"""
    private val height = 600

    /** 40 characters: wider than the picker's 180 dp cap. */
    private val longName = "A skin with a very long name for testing"

    @AfterTest
    fun tearDown() = scope.cancel()

    private class Rig(val skins: SkinRepository, val vm: SkinEditorViewModel)

    private fun rig(id: String = "mine.json"): Rig {
        Files.writeString(dir.resolve("mine.json"), saved)
        Files.writeString(dir.resolve("other.json"), """{"format":1,"name":"Other"}""")
        Files.writeString(dir.resolve("long.json"), """{"format":1,"name":"$longName"}""")
        val skins = SkinRepository(dir, scope, installedFonts = { emptySet() })
        skins.rescan()
        return Rig(skins, SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), scope).also { it.open(SkinId(id)) })
    }

    private class Ctx(val driver: SceneDriver, val width: Int, val picked: List<SkinId>) {
        fun nodes(): List<SemanticsNode> {
            val out = mutableListOf<SemanticsNode>()
            fun walk(node: SemanticsNode) {
                out += node
                if (!node.config.isClearingSemantics) node.children.forEach(::walk)
            }
            driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
            return out.filter { it.layoutInfo.isPlaced }
        }

        private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        private fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }

        fun has(text: String) = nodes().any { text in it.texts() }

        fun button(label: String): SemanticsNode? =
            nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }

        /** The first match: the toolbar comes before the preview's sample sheet, which has its own Light and Dark. */
        fun toolbarButton(label: String): SemanticsNode? =
            nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }

        fun describedButton(description: String): SemanticsNode? =
            nodes().lastOrNull { n -> SemanticsActions.OnClick in n.config && n.describes(description) }

        private fun SemanticsNode.describes(description: String): Boolean =
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true || children.any { it.describes(description) }

        fun click(node: SemanticsNode) {
            node.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }

        fun click(label: String) = click(assertNotNull(button(label), "no \"$label\" to click"))

        /** The node's whole box, not clipped by the bar (boundsInRoot is), lies inside the window. */
        fun assertUnclipped(node: SemanticsNode, what: String) {
            val p = node.positionInRoot
            val right = p.x + node.size.width
            assertTrue(p.x >= 0f && right <= width, "$what at $width spans ${p.x}..$right")
        }

        fun enabled(node: SemanticsNode) = SemanticsProperties.Disabled !in node.config

        fun key(key: Key, shift: Boolean = false) {
            val mac = Os.isMac
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                driver.scene.sendKeyEvent(KeyEvent(key, type, isCtrlPressed = !mac, isMetaPressed = mac, isShiftPressed = shift))
                driver.frames(2)
            }
        }

        fun waitFor(what: String, cond: () -> Boolean) {
            repeat(250) {
                driver.frames(2)
                if (cond()) return
                Thread.sleep(20)
            }
            error("timed out waiting for $what")
        }
    }

    private fun scene(
        rig: Rig,
        width: Int,
        user: AppTheme = AppTheme(mode = ThemeMode.Light),
        onDuplicated: (SkinId, SkinId) -> Unit = { _, _ -> },
        block: Ctx.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val picked = mutableListOf<SkinId>()
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(user) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    SkinEditorContent(
                        rig.vm,
                        onCloseConfirmed = {},
                        skins = rig.skins.entries.value,
                        onOpenSkin = { picked += it },
                        onDuplicated = onDuplicated,
                    )
                }
            }
        })
        try {
            d.frames(30)
            Ctx(d, width, picked).block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun saveShownAtEveryWidth() {
        for (w in listOf(360, 520, 700, 1000)) {
            val r = rig().also { it.vm.edit(edited) }
            scene(r, w) {
                val save = assertNotNull(button("Save"), "no Save at $w")
                val b = save.boundsInRoot
                assertTrue(b.left >= 0f && b.right <= w, "Save at $w is $b")
            }
        }
    }

    @Test
    fun sampleDuplicateToEditAndMoreFitAt360() {
        val r = rig("builtin:equalizer")
        scene(r, 360) {
            assertUnclipped(assertNotNull(button("Duplicate to edit"), "no Duplicate to edit"), "Duplicate to edit")
            val more = assertNotNull(describedButton("More"), "no overflow button")
            assertUnclipped(more, "More")
            click(more)
            assertTrue(has("Code"), "Code is in the overflow menu")
        }
    }

    @Test
    fun longNameKeepsSaveAndMoreInside() {
        assertEquals(40, longName.length)
        for (w in listOf(360, 520)) {
            val r = rig("long.json").also { it.vm.edit("""{"format":1,"name":"$longName","corner":4}""") }
            scene(r, w) {
                assertUnclipped(assertNotNull(button("Save"), "no Save at $w"), "Save")
                assertUnclipped(assertNotNull(describedButton("More"), "no overflow button at $w"), "More")
            }
        }
    }

    @Test
    fun codeAndModeFoldUnder700() {
        val r = rig().also { it.vm.togglePreviewDark() }
        scene(r, 520) {
            assertEquals(null, button("Code"), "Code stays out of the bar")
            click(assertNotNull(describedButton("More"), "no overflow button"))
            assertTrue(has("Code"))
            assertTrue(has("Dark"))
        }
        scene(r, 1000) {
            assertNotNull(button("Code"))
            assertNotNull(button("Dark"))
        }
    }

    @Test
    fun sampleShowsDuplicateToEditNotSave() {
        val r = rig("builtin:equalizer")
        scene(r, 1000) {
            assertNotNull(button("Duplicate to edit"))
            assertEquals(null, button("Save"))
        }
    }

    @Test
    fun duplicateToEditSwitchesToTheCopy() {
        val r = rig("builtin:equalizer")
        var moved: Pair<SkinId, SkinId>? = null
        // The window moves its view model when the host retargets; stand in for it.
        scene(r, 1000, onDuplicated = { old, new ->
            moved = old to new
            r.vm.open(new)
        }) {
            click("Duplicate to edit")
            waitFor("the copy") { r.vm.state.value.id?.isBuiltin == false }
            assertEquals(SkinId("builtin:equalizer"), moved?.first)
            driver.frames(10)
            assertNotNull(button("Save"))
            assertEquals(null, button("Duplicate to edit"))
        }
    }

    @Test
    fun duplicateInMenuOpensCopyEditor() {
        val r = rig()
        scene(r, 1000) {
            click(assertNotNull(describedButton("More")))
            click("Duplicate")
            waitFor("the copy's editor") { picked.isNotEmpty() }
            assertEquals(SkinId("mine.json"), r.vm.state.value.id)
        }
    }

    @Test
    fun saveShortcutIgnoredWhenNothingToSave() {
        val r = rig()
        scene(r, 1000) {
            val before = Files.getLastModifiedTime(dir.resolve("mine.json"))
            key(Key.S)
            driver.frames(10)
            assertEquals(before, Files.getLastModifiedTime(dir.resolve("mine.json")))
        }
    }

    @Test
    fun undoDisabledWithNoHistory() {
        val r = rig()
        scene(r, 1000) {
            assertFalse(enabled(assertNotNull(button("Undo"))))
            r.vm.edit(edited)
            driver.frames(10)
            assertTrue(enabled(assertNotNull(button("Undo"))))
        }
    }

    @Test
    fun menuItemsNeedSavedFile() {
        val r = rig().also { it.vm.edit(edited) }
        scene(r, 1000) {
            click(assertNotNull(describedButton("More")))
            assertTrue(has("Save first"))
            assertFalse(enabled(assertNotNull(button("Duplicate"))))
            assertFalse(enabled(assertNotNull(button("Export…"))))
            assertTrue(enabled(assertNotNull(button("Revert to saved"))))
        }
    }

    @Test
    fun pickingAnotherSkinOpensItsEditor() {
        val r = rig()
        scene(r, 1000) {
            click("Mine")
            click("Other")
            assertEquals(listOf(SkinId("other.json")), picked)
            assertEquals(SkinId("mine.json"), r.vm.state.value.id)
        }
    }

    @Test
    fun shortcutsUndoRedoAndSave() {
        val r = rig().also { it.vm.edit(edited) }
        scene(r, 1000) {
            key(Key.Z)
            assertEquals(saved, r.vm.state.value.text)
            key(Key.Z, shift = true)
            assertEquals(edited, r.vm.state.value.text)
            key(Key.S)
            // Save marks the draft saved before it writes, so wait for the write itself to finish.
            waitFor("save") { r.vm.state.value.let { !it.dirty && !it.saving } }
            assertEquals(edited, Files.readString(dir.resolve("mine.json")))
        }
    }

    @Test
    fun toolbarClicksReachTheViewModel() {
        val r = rig().also { it.vm.edit(edited) }
        scene(r, 1000) {
            click("Undo")
            assertEquals(saved, r.vm.state.value.text)
            click("Redo")
            assertEquals(edited, r.vm.state.value.text)
            click(assertNotNull(toolbarButton("Light")))
            assertTrue(r.vm.state.value.previewDark)
            click("Code")
            assertTrue(r.vm.state.value.showCode)
        }
    }

    @Test
    fun modeSwitchShowsDevices() {
        val r = rig()
        scene(r, 1000) {
            assertEquals(PreviewMode.AllParts, r.vm.state.value.previewMode)
            click(assertNotNull(toolbarButton("Devices screen")))
            assertEquals(PreviewMode.DevicesScreen, r.vm.state.value.previewMode)
            assertTrue(has("Pixel 8 · USB"), "the Devices sample is shown")
            click(assertNotNull(toolbarButton("All parts")))
            assertEquals(PreviewMode.AllParts, r.vm.state.value.previewMode)
        }
    }

    @Test
    fun modeFoldsUnder700() {
        val r = rig()
        scene(r, 520) {
            assertEquals(null, button("Devices screen"), "the switch stays out of the bar")
            click(assertNotNull(describedButton("More"), "no overflow button"))
            assertTrue(has("All parts"))
            assertTrue(has("Devices screen"))
            // The current mode is a checked row, not a disabled one.
            val current = assertNotNull(button("All parts"), "no All parts row")
            assertTrue(enabled(current), "the current mode row is disabled")
            val checks = nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "✓" } == true }
            assertEquals(2, checks, "a check on the current mode and one on Inspect/Code")
            click("Devices screen")
            assertEquals(PreviewMode.DevicesScreen, r.vm.state.value.previewMode)
        }
        scene(r, 1000) {
            assertNotNull(button("Devices screen"))
            assertNotNull(button("All parts"))
        }
    }

    @Test
    fun inspectCodeSwitchReplacesCodeUnder840() {
        val r = rig()
        scene(r, 760) {
            val inspect = assertNotNull(toolbarButton("Inspect"), "no Inspect segment at 760")
            val code = assertNotNull(toolbarButton("Code"), "no Code segment at 760")
            assertUnclipped(inspect, "Inspect")
            assertUnclipped(code, "Code")
            assertEquals(InspectOrCode.Inspect, r.vm.state.value.inspectOrCode)
            click(code)
            assertEquals(InspectOrCode.Code, r.vm.state.value.inspectOrCode)
            assertTrue(r.vm.state.value.showCode, "Code under 840 is the same Code the wide view shows")
            click(assertNotNull(toolbarButton("Inspect")))
            assertEquals(InspectOrCode.Inspect, r.vm.state.value.inspectOrCode)
        }
        scene(r, 1000) {
            assertNotNull(button("Code"))
            assertEquals(null, button("Inspect"), "no Inspect switch at 1000")
        }
    }

    @Test
    fun switchFoldsUnder700() {
        val r = rig()
        scene(r, 520) {
            assertEquals(null, button("Inspect"), "the switch stays out of the bar")
            click(assertNotNull(describedButton("More"), "no overflow button"))
            assertTrue(has("Inspect") && has("Code"))
            assertTrue(has("✓"), "the current one is checked")
            click("Code")
            assertEquals(InspectOrCode.Code, r.vm.state.value.inspectOrCode)
        }
    }
}
