package com.programmersbox.scrcpyviewer.ui.agents

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.agent.AppQuestion
import com.programmersbox.scrcpyviewer.agent.createQuestion
import com.programmersbox.scrcpyviewer.agent.deleteQuestion
import com.programmersbox.scrcpyviewer.agent.runQuestion
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An agent's question in the main window. Motion is passed explicitly: CI runners report reduce motion on. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AppQuestionDialogTest {
    private val create = createQuestion("claude-code", "Pixel 9 Android 15", 1_932_735_283, "Android 15").copy(id = 1)
    private val start = runQuestion("claude-code", "Tablet", start = true).copy(id = 2)
    private val delete = deleteQuestion("claude-code", "Pixel 9").copy(id = 3)

    private var question by mutableStateOf<AppQuestion?>(null)
    private var windowFocused by mutableStateOf(true)
    private val answers = mutableListOf<Pair<Long, AgentAnswer>>()
    private val window = object : WindowInfo {
        override val isWindowFocused get() = windowFocused
    }

    /** The dialog over an empty window, shown with [first] and left until [settle] frames have passed. */
    private fun dialog(
        first: AppQuestion? = create,
        width: Int = 700,
        height: Int = 640,
        motion: Boolean = true,
        settle: Int = 60,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        question = first
        windowFocused = true
        answers.clear()
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalWindowInfo provides window) {
                        AppQuestionDialog(question, { id, a -> answers += id to a }, motion)
                    }
                }
            }
        })
        try {
            d.frames(settle)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.rootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.says(text: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
    private fun SceneDriver.node(text: String) = nodes().lastOrNull { it.says(text) }
    private fun SceneDriver.need(text: String) = assertNotNull(node(text), "no \"$text\"")
    private fun SceneDriver.focused() = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

    private fun SceneDriver.pointer(type: PointerEventType, at: Offset) {
        scene.sendPointerEvent(type, at, type = PointerType.Mouse, button = PointerButton.Primary.takeIf { type != PointerEventType.Move })
    }

    private fun SceneDriver.click(at: Offset) {
        pointer(PointerEventType.Move, at)
        pointer(PointerEventType.Press, at)
        pointer(PointerEventType.Release, at)
        frames(2)
    }

    private fun SceneDriver.click(text: String) = click(need(text).boundsInRoot.center)

    private fun SceneDriver.keyEvent(key: Key, type: KeyEventType) {
        scene.sendKeyEvent(KeyEvent(key, type))
        frame()
    }

    private fun SceneDriver.key(key: Key) {
        keyEvent(key, KeyEventType.KeyDown)
        keyEvent(key, KeyEventType.KeyUp)
    }

    private val outside = Offset(5f, 5f)

    /** Every way to answer: both buttons, outside, Enter, Space and Esc. */
    private fun SceneDriver.tryEverything(allow: String) {
        click(allow)
        click("Don't allow")
        click(outside)
        key(Key.Enter)
        key(Key.Spacebar)
        key(Key.Escape)
    }

    @Test
    fun `every question fits every window width`() {
        val long = deleteQuestion("claude-code", "x".repeat(80)).copy(id = 4)
        for (width in listOf(360, 520, 700, 1000)) for (q in listOf(create, start, delete, long)) {
            dialog(q, width, motion = width != 360) {
                val lines = listOf(q.title) + q.text.split('\n') + q.allow + "Don't allow"
                for (line in lines) {
                    val box = need(line).boundsInRoot
                    assertTrue(box.left >= 0f && box.right <= width && box.width >= 40f, "$line at $width: $box")
                    assertTrue(box.top >= 0f && box.bottom <= 640f, "$line at $width: $box")
                }
                assertTrue(need(q.title).boundsInRoot.width <= 400f - 48f, "the card is at most 400 wide")
            }
        }
    }

    @Test
    fun `focus starts on Don't allow, so Enter refuses`() {
        for (q in listOf(create, delete)) dialog(q) {
            assertTrue(focused()!!.says("Don't allow"))
            key(Key.Enter)
            assertEquals(listOf(q.id to AgentAnswer.Denied), answers)
        }
    }

    @Test
    fun `each button answers with the question's id`() {
        for (q in listOf(create, start, delete)) dialog(q) {
            click(q.allow)
            assertEquals(listOf(q.id to AgentAnswer.Allowed), answers)
            answers.clear()
            click("Don't allow")
            assertEquals(listOf(q.id to AgentAnswer.Denied), answers)
        }
    }

    @Test
    fun `Esc and a click outside dismiss`() {
        dialog {
            key(Key.Escape)
            assertEquals(listOf(1L to AgentAnswer.Dismissed), answers)
            answers.clear()
            click(outside)
            assertEquals(listOf(1L to AgentAnswer.Dismissed), answers)
            frames(30)
            assertNotNull(node(create.title), "it stays until the question is gone")
        }
    }

    @Test
    fun `a question that has just appeared takes no click and no key`() = dialog(delete, settle = 15) {
        tryEverything("Delete")
        assertEquals(emptyList(), answers)
        frames(40)
        click("Delete")
        assertEquals(listOf(3L to AgentAnswer.Allowed), answers)
    }

    @Test
    fun `a press or key from before the question was ready does nothing when let go after`() = dialog(settle = 15) {
        val allow = need("Allow").boundsInRoot.center
        pointer(PointerEventType.Move, allow)
        pointer(PointerEventType.Press, allow)
        keyEvent(Key.Enter, KeyEventType.KeyDown)
        frames(60)
        pointer(PointerEventType.Release, allow)
        keyEvent(Key.Enter, KeyEventType.KeyDown)
        keyEvent(Key.Enter, KeyEventType.KeyUp)
        frames(2)
        assertEquals(emptyList(), answers)
        key(Key.Enter)
        assertEquals(listOf(1L to AgentAnswer.Denied), answers)
    }

    @Test
    fun `a question that replaced another takes no click and no key at first`() = dialog {
        key(Key.Tab)
        question = delete
        frames(15)
        tryEverything("Delete")
        assertEquals(emptyList(), answers)
        frames(40)
        assertNull(node(create.title))
        assertTrue(focused()!!.says("Don't allow"), "focus is back on Don't allow")
        key(Key.Enter)
        assertEquals(listOf(3L to AgentAnswer.Denied), answers)
    }

    @Test
    fun `coming back to the window waits again`() = dialog {
        windowFocused = false
        frames(60)
        windowFocused = true
        frames(10)
        click("Allow")
        assertEquals(emptyList(), answers)
        frames(40)
        click("Allow")
        assertEquals(listOf(1L to AgentAnswer.Allowed), answers)
    }

    @Test
    fun `a question that went away takes nothing while it leaves and keeps its text`() {
        for (motion in listOf(true, false)) dialog(motion = motion) {
            question = null
            frames(2)
            assertNotNull(node(create.title))
            tryEverything("Allow")
            assertEquals(emptyList(), answers)
            frames(60)
            assertNull(node(create.title))
        }
    }

    @Test
    fun `the card follows a window resize in the same frame`() {
        for (swapped in listOf(false, true)) dialog {
            if (swapped) {
                question = delete
                frames(60)
            }
            scene.constraints = Constraints.fixed(360, 640)
            frames(2)
            val button = need("Don't allow").boundsInRoot
            frames(60)
            assertEquals(need("Don't allow").boundsInRoot, button)
        }
    }

    @Test
    fun `the next question fades in without the scrim flickering`() {
        for (motion in listOf(true, false)) dialog(motion = motion) {
            val dimmed = pixel(5, 5)
            question = null
            val scrim = mutableListOf(pixel(5, 5), pixel(5, 5))
            question = delete
            var both = 0
            repeat(60) {
                scrim += pixel(5, 5)
                if (node(create.title) != null && node(delete.title) != null) both++
            }
            assertEquals(emptyList(), scrim.filter { it != dimmed })
            assertTrue(both >= 3, "cross-faded over $both frames")
            assertNull(node(create.title))
        }
    }
}
