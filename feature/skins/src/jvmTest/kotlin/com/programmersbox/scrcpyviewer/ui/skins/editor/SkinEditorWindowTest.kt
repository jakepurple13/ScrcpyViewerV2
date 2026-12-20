package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SkinEditorWindowTest {
    private val dir = Files.createTempDirectory("skin-editor-window")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val saved = """{"format":1,"name":"Mine"}"""
    private val width = 700
    private val height = 600

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun vm(text: String = saved): SkinEditorViewModel {
        Files.writeString(dir.resolve("mine.json"), text)
        val skins = SkinRepository(dir, scope, installedFonts = { emptySet() })
        skins.rescan()
        return SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), scope).also { it.open(SkinId("mine.json")) }
    }

    private class Ctx(val driver: SceneDriver, val closes: () -> Int, val request: SkinEditorCloseRequest, val cancels: () -> Int) {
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

        fun has(text: String) = nodes().any { text in it.texts() }

        fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }

        fun focused(): SemanticsNode? = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

        fun codeField(): SemanticsNode? = nodes().firstOrNull { SemanticsProperties.EditableText in it.config }

        fun key(key: Key, shift: Boolean = false, command: Boolean = false) {
            val mac = Os.isMac
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                driver.scene.sendKeyEvent(
                    KeyEvent(key, type, isShiftPressed = shift, isMetaPressed = command && mac, isCtrlPressed = command && !mac),
                )
                driver.frames(2)
            }
        }

        /** Frames until [cond] holds (real time: the view model saves on the IO dispatcher). */
        fun waitFor(what: String, cond: () -> Boolean) {
            repeat(250) {
                driver.frames(2)
                if (cond()) return
                Thread.sleep(20)
            }
            error("timed out waiting for $what")
        }

        fun click(label: String) {
            fun SemanticsNode.holds(): Boolean = label in texts() || children.any { it.holds() }
            val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds() }, "no \"$label\" to click")
            node.config[SemanticsActions.OnClick].action?.invoke()
            driver.frames(10)
        }
    }

    private fun scene(
        vm: SkinEditorViewModel,
        user: AppTheme = AppTheme(mode = ThemeMode.Light),
        w: Int = width,
        block: Ctx.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(w, height)
        }
        var closes = 0
        var cancels = 0
        val request = SkinEditorCloseRequest()
        val d = SceneDriver(ImageComposeScene(w, height, Density(1f)) {
            ScrcpyViewerTheme(user) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    SkinEditorContent(vm, onCloseConfirmed = { closes++ }, onCloseCancelled = { cancels++ }, closeRequest = request)
                }
            }
        })
        try {
            d.frames(30)
            Ctx(d, { closes }, request, { cancels }).block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun titleHasDotWhenDirty() {
        assertEquals("Skin editor · Mine •", skinEditorTitle("Mine", true))
        assertEquals("Skin editor · Mine", skinEditorTitle("Mine", false))
    }

    @Test
    fun titleFollowsDraftName() {
        val vm = vm()
        assertEquals("Skin editor · Mine", skinEditorTitle(vm.state.value.name, vm.state.value.dirty))
        vm.edit("""{"format":1,"name":"Other"}""")
        val deadline = System.nanoTime() + 5_000_000_000L
        while (vm.state.value.name != "Other" && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("Skin editor · Other •", skinEditorTitle(vm.state.value.name, vm.state.value.dirty))
    }

    @Test
    fun closeCleanClosesAtOnce() {
        scene(vm()) {
            request.request()
            driver.frames(10)
            assertEquals(1, closes())
        }
    }

    @Test
    fun closeDirtyAsks() {
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        scene(vm) {
            request.request()
            driver.frames(20)
            assertTrue(has("Save changes to Mine?"))
            assertTrue(has("Your edits are lost if you don't save."))
            assertTrue(has("Cancel") && has("Don't save") && has("Save"))
            assertEquals(0, closes())
        }
    }

    @Test
    fun closeCancelKeepsOpen() {
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        scene(vm) {
            request.request()
            driver.frames(20)
            click("Cancel")
            driver.frames(20)
            assertTrue(!has("Save changes to Mine?"))
            assertEquals(0, closes())
            assertTrue(vm.state.value.dirty)
        }
    }

    @Test
    fun closeDontSaveClosesWithoutWriting() {
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        scene(vm) {
            request.request()
            driver.frames(20)
            click("Don't save")
            assertEquals(1, closes())
            assertEquals(saved, Files.readString(dir.resolve("mine.json")))
        }
    }

    @Test
    fun closeSaveWritesAndCloses() {
        val edited = """{"format":1,"name":"Mine","corner":4}"""
        val vm = vm().also { it.edit(edited) }
        scene(vm) {
            request.request()
            driver.frames(20)
            click("Save")
            waitFor("close") { closes() == 1 }
            assertEquals(edited, Files.readString(dir.resolve("mine.json")))
        }
    }

    @Test
    fun closeSaveWithBrokenDraftStaysOpen() {
        val vm = vm().also { it.edit("""{"format":1,""") }
        scene(vm) {
            request.request()
            driver.frames(20)
            click("Save")
            waitFor("the error") { nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("Line ") } } }
            assertTrue(has("Save changes to Mine?"))
            assertEquals(0, closes())
        }
    }

    @Test
    fun chromeIsMaterialWhileUserStyleIsCustom() {
        val loud = """{"fill":"#ff00ff"}"""
        val parsed = SkinParser.parse(
            """{"format":1,"name":"Loud","components":{"button":$loud,"iconButton":$loud,"window":$loud,"panel":$loud}}""",
        ) as SkinParse.Ok
        fun spec(dark: Boolean) = (SkinResolver.resolve(parsed.file, dark) { null } as SkinResolve.Ok).spec
        val skin = AppTheme(mode = ThemeMode.Light, style = ThemeStyle.Custom, skin = SkinLooks(spec(false), spec(true)))
        // Dirty, so Save is an enabled Button too.
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        scene(vm, skin) {
            val map = driver.snapshot()
            for (y in 0 until 64) for (x in 0 until width) {
                assertNotEquals(Color(0xFFFF00FF), map[x, y], "toolbar pixel ($x, $y)")
            }
        }
    }
    @Test
    fun refusedSaveOpensTheCodeViewWithItsError() {
        val vm = vm().also { it.edit("""{"format":1,""") }
        assertFalse(vm.state.value.showCode)
        scene(vm) {
            key(Key.S, command = true)
            waitFor("the code view") { vm.state.value.showCode }
            waitFor("the error") { nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("Line ") } } }
            assertTrue(has("The preview shows the last version that worked."))
            waitFor("focus in the code field") { focused()?.let { SemanticsProperties.EditableText in it.config } == true }
            assertEquals(saved, Files.readString(dir.resolve("mine.json")))
        }
    }

    @Test
    fun previewStartsInTheUsersDarkMode() {
        val vm = vm()
        scene(vm, user = AppTheme(mode = ThemeMode.Dark)) {
            assertTrue(vm.state.value.previewDark)
        }
    }

    @Test
    fun tabSkipsThePreviewBothWays() {
        // Wide (parts list beside) and medium/narrow (the Part dropdown above).
        for (w in listOf(700, 1100)) {
            val vm = vm().also {
                it.edit("""{"format":1,"name":"Mine","corner":4}""")
                it.showCode()
                it.setInspectOrCode(com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode.Code)
            }
            scene(vm, w = w) {
                driver.frames(10)
                val code = assertNotNull(codeField(), "no code field at $w")
                val codeTop = code.positionInRoot.y
                val undo = assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds("Undo") }, "no Undo")
                undo.config[SemanticsActions.RequestFocus].action?.invoke()
                driver.frames(4)
                assertTrue(focused()?.holds("Undo") == true, "Undo focused at $w")
                // The preview: under the Part dropdown (medium and narrow), or right of the 240 dp parts list (wide),
                // and above the code.
                val wide = w >= 1100
                val above = if (wide) undo else assertNotNull(
                    nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds(ColorsAndTypeLabel) }, "no Part dropdown",
                )
                val previewTop = above.positionInRoot.y + above.size.height
                val previewLeft = if (wide) 240f else 0f
                // The inspector (320 dp) sits right of the preview.
                val previewRight = if (wide) w - 320f else w.toFloat()
                fun inPreview(n: SemanticsNode): Boolean {
                    val p = n.positionInRoot
                    return p.x >= previewLeft && p.x < previewRight && p.y >= previewTop && p.y < codeTop
                }
                var reached = false
                repeat(80) {
                    if (reached) return@repeat
                    key(Key.Tab)
                    val f = focused()
                    if (f != null && SemanticsProperties.EditableText in f.config) reached = true
                    else if (f != null) assertFalse(inPreview(f), "Tab focused a preview control at $w: ${f.config}")
                }
                assertTrue(reached, "Tab never reached the code field at $w")
                key(Key.Tab, shift = true)
                val back = assertNotNull(focused(), "nothing focused after Shift+Tab at $w")
                assertFalse(inPreview(back), "Shift+Tab focused a preview control at $w: ${back.config}")
                assertTrue(SemanticsProperties.EditableText !in back.config, "Shift+Tab stayed in the code field at $w")
                // Back from the code view: the inspector's last control (beside the preview) when it shows, else the part picker above.
                if (w >= 840) assertTrue(back.positionInRoot.x >= w - 320f, "Shift+Tab did not go back to the inspector at $w")
                else assertTrue(back.positionInRoot.y < codeTop, "Shift+Tab went past the chrome before the preview at $w")
            }
        }
    }

    @Test
    fun tabGoesThroughTheInspectorBeforeTheCode() {
        // Wide (parts list), medium (Part dropdown in the inspector column) and narrow (inspector under the preview).
        for (w in listOf(700, 900, 1100)) {
            val vm = vm().also {
                it.edit("""{"format":1,"name":"Mine","corner":4}""")
                it.showCode()
            }
            scene(vm, w = w) {
                driver.frames(10)
                val wide = w >= 1100
                val narrow = w < 840
                // The inspector: right of the preview (wide, medium) or under it (narrow, 600 dp tall window).
                fun inInspector(n: SemanticsNode) = if (narrow) n.positionInRoot.y >= 320f else n.positionInRoot.x >= w - 320f
                fun inPreview(n: SemanticsNode): Boolean {
                    val p = n.positionInRoot
                    return if (narrow) p.y > 60f && p.y < 320f else p.x >= (if (wide) 240f else 0f) && p.x < w - 320f
                }
                val start = if (wide) {
                    // The last row of the parts list.
                    nodes().last { it.positionInRoot.x < 240f && it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && SemanticsActions.RequestFocus in it.config }
                } else {
                    assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.holds(ColorsAndTypeLabel) }, "no Part dropdown")
                }
                start.config[SemanticsActions.RequestFocus].action?.invoke()
                driver.frames(4)
                assertNotNull(focused(), "nothing focused to start at $w")
                key(Key.Tab)
                val first = assertNotNull(focused(), "nothing focused after Tab at $w")
                assertTrue(inInspector(first), "Tab from the parts did not land in the inspector at $w: ${first.positionInRoot} ${first.config}")
                assertFalse(inPreview(first), "Tab focused a preview control at $w")
                assertTrue(SemanticsProperties.EditableText !in first.config, "Tab skipped the inspector for the code at $w")
                key(Key.Tab, shift = true)
                val back = assertNotNull(focused(), "nothing focused after Shift+Tab at $w")
                assertFalse(inPreview(back), "Shift+Tab focused a preview control at $w")
            }
        }
    }

    @Test
    fun closeSaveThatFailsToWriteCountsAsCancel() {
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        scene(vm) {
            request.request()
            driver.frames(20)
            // A non-empty folder where the skin file was makes the move fail on every OS (read-only flags don't on Windows).
            val target = dir.resolve("mine.json")
            Files.delete(target)
            Files.createDirectory(target)
            Files.writeString(target.resolve("keep"), "x")
            click("Save")
            waitFor("the failed write") { cancels() == 1 }
            driver.frames(10)
            assertEquals(0, closes())
            assertTrue(!has("Save changes to Mine?"))
            assertTrue(vm.state.value.dirty)
        }
    }
}
