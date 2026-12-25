package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The installed Android versions, and deleting the unused ones. Motion is passed explicitly: CI reports it reduced. */
@OptIn(ExperimentalComposeUiApi::class)
class AndroidVersionsDialogTest {
    private val used = testVersion(36, listOf("Pixel 9", "Pixel Tablet"))
    private val old14 = testVersion(34)
    private val old13 = testVersion(33, size = ANDROID_13_SIZE, tag = "google_apis")
    private val widths = listOf(360, 520, 700, 1000)

    private data class Given(
        val versions: List<InstalledVersion>,
        val unused: List<InstalledVersion> = versions.filter { it.users.isEmpty() },
        val deleting: Set<String> = emptySet(),
    )

    private var given by mutableStateOf(Given(emptyList()))
    private var visible by mutableStateOf(true)
    private val deleted = mutableListOf<Set<String>>()
    private var dismissed = 0

    private fun dialog(
        state: Given = Given(listOf(used, old14, old13)),
        width: Int = 700,
        height: Int = 700,
        motion: Boolean = false,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        given = state
        visible = true
        deleted.clear()
        dismissed = 0
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    AndroidVersionsDialog(
                        visible, given.versions, given.unused, given.deleting,
                        onDelete = { deleted += it },
                        onDismiss = { dismissed++; visible = false },
                        motion = motion,
                    )
                }
            }
        }
        try {
            SceneDriver(scene).apply { framesUntilStill(150) }.block()
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.set(next: Given) {
        given = next
        Snapshot.sendApplyNotifications()
    }

    private fun SceneDriver.press(label: String) {
        click(label)
        framesUntilStill(150)
    }

    private fun SceneDriver.has(text: String) = assertNotNull(node(text), "no $text")

    @Test
    fun `each version says what it is, its size and who uses it`() = dialog {
        need("Android versions")
        need("On this computer, for your emulators.")
        need("Android 16 Play Store")
        need("Android 14 Play Store")
        need("Android 13 Google APIs")
        need("Used by Pixel 9, Pixel Tablet")
        assertEquals(2, nodes().count { it.says("Not used") })
        need("3.7 GB")
        need("9.9 GB in all")
    }

    @Test
    fun `only an unused version has a bin`() {
        val unknown = testVersion(32)
        dialog(Given(listOf(used, old14, unknown), unused = listOf(old14))) {
            has("Delete Android 14 Play Store")
            assertNull(node("Delete Android 16 Play Store"))
            // No users and not unused: it can't be told, so it says nothing.
            assertNull(node("Delete Android 12L Play Store"))
            assertEquals(1, nodes().count { it.says("Not used") })
        }
    }

    @Test
    fun `the bins of two versions with one title say which is which`() {
        val play = testVersion(35)
        val google = testVersion(35, tag = "google_apis")
        dialog(Given(listOf(play, google))) {
            has("Delete Android 15 Play Store")
            press("Delete Android 15 Google APIs")
            press("Delete")
            assertEquals(listOf(setOf(google.image.sysdir)), deleted)
        }
    }

    @Test
    fun `the bin asks in the row, one row at a time, and Keep puts it back`() = dialog {
        press("Delete Android 14 Play Store")
        need("Keep")
        assertNull(node("Delete Android 14 Play Store"))
        press("Delete Android 13 Google APIs")
        assertEquals(1, nodes().count { it.says("Keep") })
        has("Delete Android 14 Play Store")
        press("Keep")
        assertNull(node("Keep"))
        has("Delete Android 13 Google APIs")
        assertEquals(emptyList(), deleted)
    }

    @Test
    fun `Delete in the row sends that version, and the dialog stays`() = dialog {
        press("Delete Android 14 Play Store")
        press("Delete")
        assertEquals(listOf(setOf(old14.image.sysdir)), deleted)
        assertEquals(0, dismissed)
    }

    @Test
    fun `the footer deletes all that are unused`() = dialog {
        press("Delete 2 unused, 6.8 GB")
        assertEquals(listOf(setOf(old14.image.sysdir, old13.image.sysdir)), deleted)
    }

    @Test
    fun `the footer names one, or is off with none`() {
        dialog(Given(listOf(used, old14))) { need("Delete unused, 3.1 GB") }
        dialog(Given(listOf(used))) {
            assertTrue(nodes().first { it.says("Delete unused") && SemanticsActions.OnClick in it.config }.off)
        }
    }

    @Test
    fun `focus starts on Close, a question puts it on Keep, and Esc closes`() = dialog {
        assertTrue(assertNotNull(focused()).says("Close"))
        press("Delete Android 14 Play Store")
        assertTrue(assertNotNull(focused()).says("Keep"))
        key(Key.Escape)
        assertEquals(1, dismissed)
        assertEquals(emptyList(), deleted)
    }

    @Test
    fun `Close closes`() = dialog {
        press("Close")
        assertEquals(1, dismissed)
    }

    @Test
    fun `a second click on the bin does not delete`() = dialog(motion = true) {
        val at = need("Delete Android 14 Play Store").boundsInRoot.center
        click(at)
        click(at)
        framesUntilStill(150)
        assertEquals(emptyList(), deleted)
    }

    @Test
    fun `a question goes away once the version is used, and does not come back`() = dialog {
        press("Delete Android 14 Play Store")
        set(Given(listOf(used, old14, old13), unused = listOf(old13)))
        framesUntilStill(150)
        assertNull(node("Keep"))
        set(Given(listOf(used, old14, old13)))
        framesUntilStill(150)
        assertNull(node("Keep"))
        has("Delete Android 14 Play Store")
    }

    @Test
    fun `a version being deleted says so and offers nothing`() =
        dialog(Given(listOf(used, old14), unused = emptyList(), deleting = setOf(old14.image.sysdir))) {
            need("Deleting…")
            need("Progress")
            assertNull(node("Delete Android 14 Play Store"))
            assertNull(node("Keep"))
            assertNull(node("Not used"))
        }

    /** Where the footer is in each of the frames after [next]: it moves as the dialog's height changes. */
    private fun SceneDriver.footer(next: Given): List<Float> {
        set(next)
        return List(60) {
            frame()
            need("Close").boundsInRoot.top
        }
    }

    @Test
    fun `a row shrinks away once the version is gone, and the dialog with it`() =
        dialog(Given(listOf(used, old14), unused = emptyList(), deleting = setOf(old14.image.sysdir)), motion = true) {
            val before = need("Close").boundsInRoot.top
            set(Given(listOf(used)))
            frames(3)
            assertNotNull(node("Android 14 Play Store"), "the row went at once")
            val after = List(60) { frame(); need("Close").boundsInRoot.top }
            assertGlides(before, after, "footer")
            assertNull(node("Android 14 Play Store"))
        }

    @Test
    fun `reduced motion takes a row away in one step`() =
        dialog(Given(listOf(used, old14), unused = emptyList(), deleting = setOf(old14.image.sysdir))) {
            val before = need("Close").boundsInRoot.top
            assertSnaps(before, footer(Given(listOf(used))), "footer")
        }

    @Test
    fun `with the last version gone it says so and stays`() = dialog(Given(listOf(old14))) {
        set(Given(emptyList()))
        framesUntilStill(150)
        need("No Android versions on this computer.")
        need("Close")
        assertEquals(0, dismissed)
    }

    private fun SceneDriver.layout(text: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        need(text).config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    @Test
    fun `many users take two lines at most, and all of them are in the tooltip`() {
        val names = (1..30).map { "Pixel number $it" }
        val text = "Used by ${names.joinToString()}"
        dialog(Given(listOf(testVersion(36, names))), width = 360) {
            val layout = layout(text)
            assertEquals(2, layout.lineCount)
            assertTrue(layout.isLineEllipsized(1))
            scene.sendPointerEvent(PointerEventType.Move, need(text).boundsInRoot.center, type = PointerType.Mouse)
            val until = System.currentTimeMillis() + 5_000
            while (nodes().count { it.says(text) } < 2 && System.currentTimeMillis() < until) {
                Thread.sleep(50)
                frame()
            }
            assertEquals(2, nodes().count { it.says(text) }, "no tooltip")
        }
    }

    @Test
    fun `at every width nothing is squeezed or cut off, also with a question open`() {
        for (width in widths) dialog(width = width, height = 480) {
            fun inside(label: String) {
                val node = need(label)
                val b = node.boundsInRoot
                assertTrue(b.left >= 0 && b.right <= width && b.top >= 0 && b.bottom <= 480, "$label at $width: $b")
                assertTrue(b.width >= node.size.width, "$label is cut off at $width: $b, ${node.size}")
            }
            listOf("Close", "Delete 2 unused, 6.8 GB", "9.9 GB in all", "Delete Android 14 Play Store").forEach(::inside)
            press("Delete Android 14 Play Store")
            listOf("Keep", "Delete", "Android 14 Play Store").forEach(::inside)
            for (text in listOf("Android 14 Play Store", "9.9 GB in all", "Not used")) {
                assertTrue(need(text).size.width >= 40, "$text is squeezed at $width")
            }
        }
    }

    @Test
    fun `a long list scrolls between the header and the footer`() =
        dialog(Given((21..36).map { testVersion(it) }), width = 360, height = 480) {
            val footer = need("Close").boundsInRoot
            assertTrue(footer.bottom <= 480 && footer.height > 0, "footer: $footer")
            assertTrue(need("Android versions").boundsInRoot.top >= 0)
            assertTrue((node("Android 8.1 Play Store")?.boundsInRoot?.height ?: 0f) == 0f, "the last one is in view already")
        }
}
