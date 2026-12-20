package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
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
        return SkinEditorViewModel(skins, scope).also { it.open(SkinId("mine.json")) }
    }

    private class Ctx(val driver: SceneDriver, val closes: () -> Int, val request: SkinEditorCloseRequest) {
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

    private fun scene(vm: SkinEditorViewModel, user: AppTheme = AppTheme(mode = ThemeMode.Light), block: Ctx.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        var closes = 0
        val request = SkinEditorCloseRequest()
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(user) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    SkinEditorContent(vm, onCloseConfirmed = { closes++ }, closeRequest = request)
                }
            }
        })
        try {
            d.frames(30)
            Ctx(d, { closes }, request).block()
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
}
