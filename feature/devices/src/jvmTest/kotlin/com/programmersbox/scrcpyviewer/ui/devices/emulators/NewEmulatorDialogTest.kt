package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The New emulator and Delete emulator dialogs. Motion is passed explicitly: CI runners report reduce motion on. */
@OptIn(ExperimentalComposeUiApi::class)
class NewEmulatorDialogTest {
    private val five = listOf(37, 36, 35, 34, 33).map { testImage(it) }

    private class Calls {
        val created = mutableListOf<NewAvd>()
        val deleted = mutableListOf<Boolean>()
        var dismissed = 0
    }

    private var visible by mutableStateOf(true)
    private var images by mutableStateOf(emptyList<SystemImage>())
    private var names by mutableStateOf(emptySet<String>())

    /** The New emulator dialog, open over a plain surface; [block] drives it. */
    private fun newDialog(
        images: List<SystemImage> = five,
        names: Set<String> = emptySet(),
        width: Int = 700,
        height: Int = 1100,
        motion: Boolean = true,
        style: ThemeStyle = ThemeStyle.Material,
        block: SceneDriver.(Calls) -> Unit,
    ): Calls {
        this.images = images
        this.names = names
        return scene(width, height, style, block) { calls ->
            NewEmulatorDialog(
                visible, this.images, this.names,
                onCreate = { calls.created += it; visible = false },
                onDismiss = { calls.dismissed++; visible = false },
                motion = motion,
            )
        }
    }

    private fun scene(
        width: Int, height: Int, style: ThemeStyle, block: SceneDriver.(Calls) -> Unit,
        content: @androidx.compose.runtime.Composable (Calls) -> Unit,
    ): Calls {
        visible = true
        val calls = Calls()
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(ThemeMode.Light, style = style)) { Surface(Modifier.fillMaxSize()) { content(calls) } }
        })
        try {
            d.frames(60)
            d.block(calls)
        } finally {
            d.scene.close()
        }
        return calls
    }

    private fun SceneDriver.nameField(): SemanticsNode = assertNotNull(nodes().firstOrNull { SemanticsActions.SetText in it.config }, "no name field")
    private fun SceneDriver.name() = nameField().config[SemanticsProperties.EditableText].text
    private fun SceneDriver.type(name: String) {
        nameField().config[SemanticsActions.SetText].action?.invoke(AnnotatedString(name))
        frames(40)
    }

    /** What the device picker says at first. */
    private val deviceField = "Device, Pixel 9, 6.3″, 1080 × 2424"

    private fun SceneDriver.versions() = nodes().filter {
        it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.says("On this computer")
    }

    private fun SceneDriver.picked() = versions().single { it.config.getOrNull(SemanticsProperties.Selected) == true }

    // --- New emulator -------------------------------------------------------------------------------------------------

    @Test
    fun `Create sends what the form shows`() = onEdt {
        val opened = newDialog { click("Create") }
        assertEquals(listOf(NewAvd("Pixel 9 Android 17", deviceProfiles.first(), five[0], 6, 4096)), opened.created)
        assertEquals(0, opened.dismissed)

        val changed = newDialog {
            click("Tablet")
            frames(40)
            click("Android 15")
            type("  My tablet ")
            click("More options")
            frames(60)
            click("16 GB")
            click("8 GB")
            click("Create")
        }
        val tablet = deviceProfiles.first { it.kind == AvdKind.Tablet }
        assertEquals(listOf(NewAvd("My tablet", tablet, five[2], 16, 8192)), changed.created)
    }

    @Test
    fun `the device menu picks a device, and the name follows`() = onEdt {
        newDialog {
            click(deviceField)
            frames(40)
            click("Pixel 8a, 6.1″, 1080 × 2400")
            frames(40)
            assertEquals("Pixel 8a Android 17", name())
        }
    }

    @Test
    fun `Play Store off lists the images without it, and is only offered for phones and tablets`() = onEdt {
        val rooted = testImage(34, "google_apis")
        val calls = newDialog(five + rooted) {
            click("Play Store")
            frames(60)
            assertEquals(1, versions().size)
            click("Create")
        }
        assertEquals(listOf(rooted), calls.created.map { it.image })
        newDialog(five + testImage(34, "android-wear", "Wear OS 5")) {
            click("Watch")
            frames(60)
            assertNull(node("Play Store"))
            assertTrue(picked().says("Wear OS 5"))
        }
    }

    @Test
    fun `more than three versions fold behind Older versions`() = onEdt {
        newDialog {
            assertEquals(3, versions().size)
            click("Older versions")
            frames(60)
            assertEquals(5, versions().size)
            assertNull(node("Older versions"))
            click("Android 13")
            frames(60)
            assertTrue(picked().says("Android 13"))
        }
        newDialog(five.take(3)) {
            assertEquals(3, versions().size)
            assertNull(node("Older versions"))
        }
    }

    @Test
    fun `a selected older version stays listed`() = onEdt {
        // Android 13 has both kinds of image; the newer ones differ.
        val rooted = listOf(36, 35, 34, 33).map { testImage(it, "google_apis") }
        newDialog(listOf(testImage(33)) + rooted) {
            click("Play Store")
            frames(60)
            assertEquals(4, versions().size, "the newest three and the selected one")
            assertTrue(picked().says("Android 13"))
        }
    }

    @Test
    fun `Create is off with a name error`() = onEdt {
        val calls = newDialog(names = setOf("Taken")) {
            assertFalse(need("Create").off)
            type("taken ")
            assertNotNull(node("You already have an emulator with this name."))
            assertTrue(need("Create").off)
            click("Create")
            type("")
            assertNotNull(node("Give it a name."))
            assertTrue(need("Create").off)
            type("Free")
            assertNull(node("Give it a name."))
            assertFalse(need("Create").off)
        }
        assertEquals(emptyList(), calls.created)
    }

    @Test
    fun `a type with no installed version says so and turns Create off`() = onEdt {
        newDialog {
            click("TV")
            frames(60)
            assertNotNull(node("No Android TV version on this computer yet."))
            assertEquals(0, versions().size)
            assertTrue(need("Create").off)
            assertNull(node("Ready in a few seconds. Nothing to download."))
            click("Phone")
            frames(60)
            assertFalse(need("Create").off)
        }
    }

    @Test
    fun `Esc, Cancel and the scrim create nothing`() = onEdt {
        val ways = mapOf<String, SceneDriver.() -> Unit>(
            "Esc" to { key(Key.Escape) }, "Cancel" to { click("Cancel") }, "scrim" to { click(Offset(4f, 4f)) },
            "Esc in the name" to { click(nameField().boundsInRoot.center); key(Key.Escape) },
        )
        for ((way, close) in ways) {
            val calls = newDialog {
                close()
                frames(30)
                assertNull(node("New emulator"), "$way closes it")
            }
            assertEquals(1, calls.dismissed)
            assertEquals(emptyList(), calls.created)
        }
        // A click on the card itself does nothing.
        assertEquals(0, newDialog { click("New emulator") }.dismissed)
    }

    @Test
    fun `an Esc while the device menu is open does not dismiss the dialog`() = onEdt {
        // The window closes the menu on Esc; a test scene has no window, so only the dialog is checked.
        val calls = newDialog {
            click(deviceField)
            frames(40)
            assertNotNull(node("Pixel 8a, 6.1″, 1080 × 2400"))
            key(Key.Escape)
            frames(40)
            assertNotNull(node("New emulator"))
        }
        assertEquals(0, calls.dismissed)
    }

    @Test
    fun `Enter in the name field creates only when Create is on`() = onEdt {
        val calls = newDialog {
            click(nameField().boundsInRoot.center)
            type(" ")
            key(Key.Enter)
            type("Mine")
            key(Key.Enter)
            // Already closing: a second Enter does nothing.
            key(Key.Enter)
        }
        assertEquals(listOf("Mine"), calls.created.map { it.name })
    }

    @Test
    fun `Tab follows the layout`() = onEdt {
        newDialog(five.take(1)) {
            val seen = mutableListOf<Float>()
            repeat(6) {
                key(Key.Tab)
                seen += assertNotNull(focused()).positionInRoot.y
            }
            assertEquals(seen.sorted(), seen, "down the form")
            assertTrue(seen.last() > seen.first())
        }
    }

    @Test
    fun `Older versions hands focus to the first version it reveals`() = onEdt {
        val calls = newDialog {
            click("Older versions")
            frames(60)
            assertTrue(assertNotNull(focused(), "nothing is focused").says("Android 14"))
            key(Key.Tab)
            assertTrue(assertNotNull(focused()).says("Android 13"), "Tab goes on down the list")
            key(Key.Escape)
            frames(30)
        }
        assertEquals(1, calls.dismissed)
        // It moves focus once: a later change of the list leaves it alone.
        newDialog(five + five.map { testImage(it.api.major, "google_apis") }) {
            click("Older versions")
            frames(60)
            click(nameField().boundsInRoot.center)
            images = images.drop(1)
            frames(60)
            assertNotNull(assertNotNull(focused()).config.getOrNull(SemanticsActions.SetText), "focus stays in the name")
        }
    }

    @Test
    fun `Esc and Tab work after the focused version left the list`() = onEdt {
        // Android 13 is picked and listed after the newest three; its image goes while its row has focus.
        val lone = listOf(testImage(33)) + listOf(36, 35, 34, 33).map { testImage(it, "google_apis") }
        for (way in listOf(Key.Escape, Key.Tab)) {
            val calls = newDialog(lone) {
                click("Play Store")
                frames(60)
                click("Android 13")
                images = lone.filter { it.api.major != 33 }
                frames(60)
                key(way)
                if (way == Key.Tab) assertTrue(assertNotNull(focused(), "Tab finds a control").says("New emulator"))
                frames(30)
            }
            assertEquals(if (way == Key.Escape) 1 else 0, calls.dismissed)
        }
    }

    @Test
    fun `the open device menu keeps the keyboard`() = onEdt {
        newDialog {
            click(deviceField)
            frames(60)
            key(Key.DirectionDown)
            key(Key.DirectionDown)
            key(Key.Enter)
            frames(60)
            assertEquals("Pixel 9 Pro Android 17", name())
        }
    }

    @Test
    fun `Tab goes round without a stop on the dialog itself`() = onEdt {
        newDialog(five.take(1)) {
            repeat(20) {
                key(Key.Tab)
                assertNotNull(focused(), "Tab ${it + 1} lands on a control")
            }
        }
    }

    @Test
    fun `the device picker says which device is picked`() = onEdt {
        newDialog {
            click(deviceField)
            frames(40)
            click("Pixel 8a, 6.1″, 1080 × 2400")
            frames(40)
            assertNotNull(node("Device, Pixel 8a, 6.1″, 1080 × 2400"))
        }
    }

    @Test
    fun `choices stay when the images or names change while it is open`() = onEdt {
        newDialog {
            click("Android 15")
            assertEquals("Pixel 9 Android 15", name())
            names = setOf("Pixel 9 Android 15")
            frames(40)
            assertEquals("Pixel 9 Android 15 (2)", name())
            assertTrue(picked().says("Android 15"))
            // Its image goes: the newest one takes over.
            images = five - five[2]
            frames(60)
            assertTrue(picked().says("Android 17"))
            type("Mine")
            images = five
            frames(60)
            assertEquals("Mine", name())
            type("")
            names = setOf("Other")
            frames(40)
            assertEquals("", name(), "a cleared name is not filled in under the user's hands")
        }
    }

    @Test
    fun `it keeps its look while it closes, and opens fresh the next time`() = onEdt {
        newDialog {
            type("Mine")
            click("Create")
            names = setOf("Mine")
            images = emptyList()
            frame()
            assertEquals("Mine", name())
            assertNull(node("You already have an emulator with this name."))
            assertTrue(versions().isNotEmpty())
            frames(30)
            assertNull(node("New emulator"))
            images = five
            visible = true
            frames(40)
            assertEquals("Pixel 9 Android 17", name())
        }
    }

    @Test
    fun `title and Create stay in view at 360 x 480`() = onEdt {
        for (style in listOf(ThemeStyle.Material, ThemeStyle.Retro)) newDialog(width = 360, height = 480, style = style) {
            fun check(what: String) {
                for (text in listOf("New emulator", "Create", "Cancel")) {
                    val at = need(text).boundsInRoot
                    assertTrue(at.width > 0 && at.height > 0 && at.top >= 0 && at.bottom <= 480 && at.left >= 0 && at.right <= 360, "$style $what: $text at $at")
                }
            }
            check("open")
            need("Older versions").config[SemanticsActions.OnClick].action?.invoke()
            need("More options").config[SemanticsActions.OnClick].action?.invoke()
            frames(80)
            check("everything unfolded")
            // Opening More options brings them into view.
            assertTrue(need("8 GB").boundsInRoot.height > 0, "$style: memory is in view")
        }
    }

    /** How far apart [a] and [b] are laid out, each frame after [change], and before it. */
    private fun distances(motion: Boolean, a: String, b: String, width: Int = 700, change: SceneDriver.() -> Unit): Pair<Float, List<Float>> {
        var from = 0f
        var values = emptyList<Float>()
        newDialog(width = width, motion = motion) {
            fun apart() = nodes().last { it.says(b) }.positionInRoot.y - need(a).positionInRoot.y
            from = apart()
            change()
            values = List(70) { frame(); apart() }
        }
        return from to values
    }

    @Test
    fun `the version list and the footer change height`() = onEdt {
        val older: SceneDriver.() -> Unit = { need("Older versions").config[SemanticsActions.OnClick].action?.invoke() }
        distances(motion = true, "New emulator", "More options", change = older).let { (from, v) -> assertGlides(from, v, "version list") }
        distances(motion = false, "New emulator", "More options", change = older).let { (from, v) -> assertSnaps(from, v, "version list") }
        // With no version there is nothing to say in the footer; at 360 its line sits above the buttons.
        val tv: SceneDriver.() -> Unit = { nodes().first { it.says("TV") && SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action?.invoke() }
        distances(motion = true, "More options", "Create", width = 360, change = tv).let { (from, v) -> assertGlides(from, v, "footer") }
        distances(motion = false, "More options", "Create", width = 360, change = tv).let { (from, v) -> assertSnaps(from, v, "footer") }
    }

    // --- Delete emulator ----------------------------------------------------------------------------------------------

    private val pixel = EmulatorRow(
        Avd("Pixel_9", "Pixel 9", 34, "14", AvdKind.Phone, Path.of("avd", "Pixel_9.avd")), AvdState.Stopped, 5L shl 29, EmulatorPrefs(),
    )

    private fun deleteDialog(
        image: SystemImage? = testImage(34), size: Long? = 3L shl 30, row: EmulatorRow = pixel, motion: Boolean = true,
        width: Int = 520, height: Int = 480, block: SceneDriver.(Calls) -> Unit,
    ): Calls {
        images = listOfNotNull(image)
        return scene(width, height, ThemeStyle.Material, block) { calls ->
            DeleteEmulatorDialog(
                visible, row, images.firstOrNull(), size,
                onDelete = { calls.deleted += it; visible = false },
                onDismiss = { calls.dismissed++; visible = false },
                motion = motion,
            )
        }
    }

    private val offer = "Also delete Android 14, 3.0 GB"

    @Test
    fun `focus starts on Cancel`() = onEdt {
        val calls = deleteDialog { key(Key.Enter) }
        assertEquals(1, calls.dismissed)
        assertEquals(emptyList(), calls.deleted)
        assertEquals(listOf(false), deleteDialog { key(Key.Tab); key(Key.Enter) }.deleted, "Tab goes on to Delete")
        assertEquals(1, deleteDialog { key(Key.Escape) }.dismissed)
        assertEquals(1, deleteDialog { click(Offset(4f, 4f)) }.dismissed)
    }

    @Test
    fun `the checkbox is off, and only shown with an image`() = onEdt {
        val calls = deleteDialog {
            assertNotNull(node("Delete Pixel 9?"))
            assertNotNull(node("This deletes the emulator with its apps, accounts and files. It can't be undone."))
            assertNotNull(node("No other emulator uses it. You can download it again."))
            click("Delete")
        }
        assertEquals(listOf(false), calls.deleted)
        assertEquals(listOf(true), deleteDialog { click(offer); click("Delete") }.deleted)
        deleteDialog(image = null) { assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }) }
        deleteDialog(size = null) { assertNotNull(node("Also delete Android 14")) }
    }

    @Test
    fun `an image that stops being deletable is not deleted`() = onEdt {
        val calls = deleteDialog {
            click(offer)
            images = emptyList()
            frames(40)
            assertNull(node(offer))
            assertNotNull(node("Frees 2.5 GB"))
            click("Delete")
        }
        assertEquals(listOf(false), calls.deleted)
    }

    @Test
    fun `an image that comes back is not ticked`() = onEdt {
        val calls = deleteDialog {
            click(offer)
            images = emptyList()
            frames(40)
            images = listOf(testImage(34))
            frames(40)
            assertNotNull(node(offer))
            assertNotNull(node("Frees 2.5 GB"))
            click("Delete")
        }
        assertEquals(listOf(false), calls.deleted)
    }

    @Test
    fun `Esc works after the focused checkbox went away`() = onEdt {
        for (motion in listOf(true, false)) {
            val calls = deleteDialog(motion = motion) {
                click(offer)
                images = emptyList()
                frames(60)
                key(Key.Escape)
                frames(30)
            }
            assertEquals(1, calls.dismissed)
            assertEquals(emptyList(), calls.deleted)
        }
    }

    @Test
    fun `Frees follows the checkbox`() = onEdt {
        for (motion in listOf(true, false)) deleteDialog(motion = motion) {
            assertNotNull(node("Frees 2.5 GB"))
            click(offer)
            frames(40)
            assertNotNull(node("Frees 5.5 GB"))
            assertNull(node("Frees 2.5 GB"))
            click(offer)
            frames(40)
            assertNotNull(node("Frees 2.5 GB"))
        }
        // Never started: its few files would read "0.0 MB".
        assertNull(freedText(pixel.copy(size = 4096), ticked = false))
        assertNull(freedText(pixel.copy(size = null), ticked = true))
        assertEquals("Frees 3.0 GB", freedText(pixel.copy(size = 4096), ticked = true))
    }

    private fun freedText(row: EmulatorRow, ticked: Boolean): String? {
        var text: String? = null
        deleteDialog(row = row) {
            if (ticked) click(offer)
            frames(40)
            text = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }.firstOrNull { it.startsWith("Frees") }
        }
        return text
    }

    @Test
    fun `the delete dialog stays readable while it closes`() = onEdt {
        deleteDialog {
            click(offer)
            frames(40)
            click("Delete")
            images = emptyList()
            frame()
            assertNotNull(node(offer))
            assertNotNull(node("Frees 5.5 GB"))
        }
    }

    @Test
    fun `the delete dialog fits 360 x 480`() = onEdt {
        val long = pixel.copy(avd = pixel.avd.copy(name = "Pixel 9 Pro Fold API 36 Google Play Large Screen for the tests of the shop app on Mondays"))
        deleteDialog(row = long, width = 360, height = 480) {
            for (text in listOf("Cancel", "Delete", offer)) {
                val at = need(text).boundsInRoot
                assertTrue(at.height > 0 && at.left >= 0 && at.right <= 360 && at.bottom <= 480, "$text at $at")
            }
        }
    }
}
