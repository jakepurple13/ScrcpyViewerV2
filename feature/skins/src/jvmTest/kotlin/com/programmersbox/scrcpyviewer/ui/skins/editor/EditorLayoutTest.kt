package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.editor.SkinPart
import com.programmersbox.scrcpyviewer.skins.editor.InspectOrCode
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class EditorLayoutTest {
    private val dir = Files.createTempDirectory("editor-layout")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val saved = """{"format":1,"name":"Mine"}"""

    @AfterTest
    fun tearDown() = scope.cancel()

    private lateinit var skins: SkinRepository

    private fun vm(): SkinEditorViewModel {
        Files.writeString(dir.resolve("mine.json"), saved)
        skins = SkinRepository(dir, scope, installedFonts = { emptySet() })
        skins.rescan()
        return SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), scope).also { it.open(SkinId("mine.json")) }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            if (!n.config.isClearingSemantics) n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SceneDriver.has(text: String) = nodes().any { text in it.texts() }

    private fun content(window: Int, vm: SkinEditorViewModel, block: (SceneDriver) -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(window, 700)
        }
        val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    SkinEditorContent(vm, onCloseConfirmed = {})
                }
            }
        })
        try {
            d.frames(40)
            block(d)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun layoutShapes() {
        content(1100, vm()) { d ->
            assertTrue(d.has("titleBar"), "parts list at 1100")
            assertTrue(!d.has("Part"), "no dropdown at 1100")
        }
        for (w in listOf(900, 520)) content(w, vm()) { d ->
            assertTrue(d.has("Part"), "Part dropdown at $w")
            assertTrue(!d.has("titleBar"), "no parts list at $w")
        }
        content(360, vm()) { d ->
            val save = assertNotNull(d.nodes().firstOrNull { "Save" in it.texts() }, "no Save at 360")
            assertTrue(save.boundsInRoot.left >= 0f && save.boundsInRoot.right <= 360f, "Save inside: ${save.boundsInRoot}")
            assertTrue(d.has("Part"))
        }
    }

    /** R10: both inspector pages, placed in the layout, at every width: the first row inside, no squeezed text. */
    @Test
    fun inspectorPagesFitAtEveryWidth() {
        val picks = listOf(SkinPart.ColorsAndType to "Colors", SkinPart.Slot(SkinSlot.Button) to "Fill")
        for (w in listOf(360, 520, 700, 1000)) for ((part, first) in picks) {
            val vm = vm().also { it.pick(part) }
            content(w, vm) { d ->
                val row = assertNotNull(d.nodes().firstOrNull { first in it.texts() }, "no \"$first\" at $w")
                val b = row.boundsInRoot
                assertTrue(b.left >= 0f && b.right <= w, "\"$first\" inside $w: $b")
                val squeezed = d.nodes().filter { n ->
                    if (n.size.width !in 1..39 || n.size.height <= 0 || n.texts().none { it.length > 3 }) return@filter false
                    val layouts = mutableListOf<TextLayoutResult>()
                    n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
                }
                assertTrue(squeezed.isEmpty(), "squeezed texts at $w: ${squeezed.map { it.texts() to it.size.width }}")
            }
        }
    }

    // The layout alone: three marked boxes.

    private fun layout(width: () -> Int, showCode: () -> Boolean, reduce: Boolean, block: (SceneDriver, () -> Int) -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(1400, 800, Density(1f)) {
            CompositionLocalProvider(LocalReduceMotion provides reduce) {
                Box(Modifier.width(width().dp).height(800.dp)) {
                    EditorLayout(
                        width = width().dp,
                        showCode = showCode(),
                        partsList = { Box(Modifier.fillMaxSize().semantics { contentDescription = "list" }) },
                        partPicker = { Box(Modifier.height(40.dp).width(100.dp).semantics { contentDescription = "picker" }) },
                        preview = { Box(Modifier.fillMaxSize().semantics { contentDescription = "preview" }) },
                        code = { Box(Modifier.fillMaxSize().background(Color.Blue).semantics { contentDescription = "code" }) },
                        inspector = { Box(Modifier.fillMaxSize().background(Color.Red).semantics { contentDescription = "inspector" }) },
                        inspectOrCode = inspectOrCode,
                    )
                }
            }
        })
        try {
            d.frames(10)
            block(d) { 0 }
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.box(name: String): SemanticsNode? =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true }

    private fun SceneDriver.codeHeight() = box("code")?.size?.height ?: 0

    private var showCode by mutableStateOf(false)
    private var width by mutableStateOf(1200)
    private var inspectOrCode by mutableStateOf(InspectOrCode.Inspect)

    @Test
    fun codeShowHideGlides() {
        showCode = false
        width = 1200
        layout({ width }, { showCode }, reduce = false) { d, _ ->
            assertEquals(0, d.codeHeight())
            showCode = true
            val seen = mutableListOf<Int>()
            repeat(60) {
                d.frame()
                seen += d.codeHeight()
            }
            val full = seen.last()
            assertTrue(full >= 160, "settled height $full")
            assertTrue(seen.any { it in 1 until full }, "no in-between height: $seen")
            assertTrue(seen.takeLast(5).all { it == full }, "not settled: $seen")
            showCode = false
            val closing = mutableListOf<Int>()
            repeat(80) {
                d.frame()
                closing += d.codeHeight()
            }
            assertTrue(closing.any { it in 1 until full }, "no in-between height closing: $closing")
            assertEquals(0, closing.last())
        }
    }

    @Test
    fun reducedMotionHasNoInBetweenHeight() {
        showCode = false
        width = 1200
        layout({ width }, { showCode }, reduce = true) { d, _ ->
            showCode = true
            val seen = mutableListOf<Int>()
            repeat(30) {
                d.frame()
                seen += d.codeHeight()
            }
            val full = seen.last()
            assertTrue(full >= 160, "settled height $full")
            assertTrue(seen.all { it == 0 || it == full }, "intermediate height: $seen")
            showCode = false
            val closing = mutableListOf<Int>()
            repeat(30) {
                d.frame()
                closing += d.codeHeight()
            }
            assertTrue(closing.all { it == 0 || it == full }, "intermediate height closing: $closing")
        }
    }

    @Test
    fun dragWithinShapeFollowsSameFrame() {
        showCode = true
        width = 1150
        layout({ width }, { showCode }, reduce = false) { d, _ ->
            d.frames(80)
            assertEquals(1150 - 240 - 320, d.box("preview")?.size?.width)
            for (w in listOf(1200, 1300, 1120)) {
                width = w
                d.frame()
                assertEquals(w - 240 - 320, d.box("preview")?.size?.width, "preview width one frame after a drag to $w")
                assertEquals(w - 240 - 320, d.box("code")?.size?.width, "code width one frame after a drag to $w")
            }
            // And inside the stacked shape.
            inspectOrCode = InspectOrCode.Code
            width = 700
            d.frames(300)
            // Settled after the flip: picker, preview and code stack with no gaps.
            val picker = assertNotNull(d.box("picker")).boundsInRoot
            val preview = assertNotNull(d.box("preview")).boundsInRoot
            val code = assertNotNull(d.box("code")).boundsInRoot
            assertEquals(0f, picker.top)
            assertEquals(picker.bottom, preview.top)
            assertEquals(preview.bottom, code.top)
            assertEquals(800f, code.bottom)
            for (w in listOf(650, 600, 720)) {
                width = w
                d.frame()
                assertEquals(w, d.box("preview")?.size?.width, "stacked preview width one frame after a drag to $w")
            }
        }
    }

    @Test
    fun wideHasThreeColumns() {
        width = 1200
        showCode = true
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = true) { d, _ ->
            d.frames(10)
            val list = assertNotNull(d.box("list")).boundsInRoot
            val preview = assertNotNull(d.box("preview")).boundsInRoot
            val inspector = assertNotNull(d.box("inspector")).boundsInRoot
            val code = assertNotNull(d.box("code")).boundsInRoot
            assertEquals(240f, list.width)
            assertEquals(320f, inspector.width)
            assertEquals(list.right, preview.left)
            assertEquals(preview.right, inspector.left)
            assertEquals(1200f, inspector.right)
            assertEquals(0f, inspector.top)
            assertEquals(800f, inspector.bottom)
            assertEquals(preview.left, code.left, "code sits under the preview")
            assertEquals(preview.bottom, code.top)
            assertEquals(null, d.box("picker"), "no Part dropdown while the list shows")
        }
    }

    @Test
    fun mediumPutsPartInInspector() {
        width = 900
        showCode = false
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = true) { d, _ ->
            d.frames(10)
            val picker = assertNotNull(d.box("picker")).boundsInRoot
            val preview = assertNotNull(d.box("preview")).boundsInRoot
            val inspector = assertNotNull(d.box("inspector")).boundsInRoot
            assertEquals(null, d.box("list"), "no parts list at 900")
            assertEquals(0f, preview.left)
            assertEquals(900f - 320f, preview.right)
            assertEquals(inspector.left, picker.left, "the dropdown is in the inspector's column")
            assertEquals(0f, picker.top)
            assertEquals(picker.bottom, inspector.top)
            assertEquals(800f, inspector.bottom)
        }
    }

    @Test
    fun narrowSwitchesInspectAndCode() {
        width = 700
        showCode = false
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = false) { d, _ ->
            d.frames(60)
            val preview = assertNotNull(d.box("preview")).boundsInRoot
            val inspector = assertNotNull(d.box("inspector")).boundsInRoot
            assertEquals(null, d.box("code"), "no code under the preview while inspecting")
            assertEquals(preview.bottom, inspector.top)
            assertEquals(800f, inspector.bottom)
            assertEquals(700f, inspector.width)
            inspectOrCode = InspectOrCode.Code
            d.frames(60)
            assertEquals(null, d.box("inspector"))
            val code = assertNotNull(d.box("code")).boundsInRoot
            assertEquals(inspector, code, "the code takes the inspector's place")
            inspectOrCode = InspectOrCode.Inspect
            d.frames(60)
            assertEquals(null, d.box("code"))
            assertEquals(inspector, assertNotNull(d.box("inspector")).boundsInRoot)
        }
    }

    @Test
    fun narrowSwapCrossfades() {
        width = 700
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = false) { d, _ ->
            d.frames(30)
            assertEquals(1f, d.pixel(350, 790).red)
            inspectOrCode = InspectOrCode.Code
            val blues = mutableListOf<Float>()
            repeat(30) { blues += d.pixel(350, 790).blue }
            assertTrue(blues.any { it > 0.05f && it < 0.95f }, "no in-between blend: $blues")
            assertTrue(blues.takeLast(3).all { it == 1f }, "not settled: $blues")
            assertEquals(null, d.box("inspector"), "the inspector leaves once faded")
        }
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = true) { d, _ ->
            d.frames(10)
            inspectOrCode = InspectOrCode.Code
            d.frame()
            d.frame()
            assertEquals(1f, d.pixel(350, 790).blue, "reduced motion switches at once")
            assertEquals(null, d.box("inspector"))
        }
    }

    @Test
    fun shapeFlipGlides() {
        width = 1200
        showCode = false
        inspectOrCode = InspectOrCode.Inspect
        layout({ width }, { showCode }, reduce = false) { d, _ ->
            d.frames(60)
            val before = assertNotNull(d.box("inspector")).boundsInRoot.left
            width = 700
            val seen = mutableListOf<Float>()
            repeat(120) {
                d.frame()
                d.box("inspector")?.let { seen += it.boundsInRoot.left }
            }
            val after = seen.last()
            assertEquals(0f, after, "settled under the preview")
            assertTrue(seen.any { it > after && it < before }, "no in-between position: $seen")
            assertTrue(seen.takeLast(5).all { it == after }, "not settled: $seen")
        }
    }

    // Undo and redo stay the editor's, even with the code field focused.

    @Test
    fun cmdZInCodeFieldUndoesEditorStep() {
        val vm = vm().also { it.toggleCode() }
        content(1000, vm) { d ->
            val field = assertNotNull(d.nodes().firstOrNull { SemanticsProperties.EditableText in it.config && SemanticsActions.SetText in it.config })
            field.config[SemanticsActions.RequestFocus].action?.invoke()
            d.frames(3)
            val edited = """{"format":1,"name":"Mine","corner":4}"""
            field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(edited))
            d.frames(3)
            assertEquals(edited, vm.state.value.text)
            // The step boundary: the 300 ms pause ends and the draft re-parses (the preview shows the new corner).
            val deadline = System.nanoTime() + 10_000_000_000L
            while (vm.state.value.looks?.light?.corner != 4f && System.nanoTime() < deadline) {
                Thread.sleep(20)
                d.frames(1)
            }
            d.frames(3)
            val mac = Os.isMac
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                d.scene.sendKeyEvent(KeyEvent(key = Key.Z, type = type, isMetaPressed = mac, isCtrlPressed = !mac))
                d.frame()
            }
            d.frames(5)
            assertEquals(saved, vm.state.value.text)
            val shown = d.nodes().first { SemanticsProperties.EditableText in it.config }.config[SemanticsProperties.EditableText].text
            assertEquals(saved, shown)
        }
    }

    @Test
    fun diskBannersShowAndClear() {
        val vm = vm().also { it.edit("""{"format":1,"name":"Mine","corner":4}""") }
        content(700, vm) { d ->
            assertTrue(!d.has("mine.json changed on disk."))
            Files.writeString(dir.resolve("mine.json"), """{"format":1,"name":"Mine","corner":9}""")
            skins.rescan()
            d.frames(40)
            assertTrue(d.has("mine.json changed on disk."))
            assertTrue(d.has("Reload from disk") && d.has("Keep my edits"))
            vm.keepMine()
            d.frames(80)
            assertTrue(!d.has("mine.json changed on disk."))
            Files.delete(dir.resolve("mine.json"))
            skins.rescan()
            d.frames(40)
            assertTrue(d.has("mine.json was deleted. Save writes it again."))
        }
    }
}
