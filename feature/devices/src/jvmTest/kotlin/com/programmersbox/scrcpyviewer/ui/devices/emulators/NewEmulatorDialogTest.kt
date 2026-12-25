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
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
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
        val accepted = mutableListOf<License?>()
        val deleted = mutableListOf<Boolean>()
        var dismissed = 0
        var loads = 0
    }

    private var visible by mutableStateOf(true)
    private var images by mutableStateOf(emptyList<SystemImage>())
    private var names by mutableStateOf(emptySet<String>())
    private var remote by mutableStateOf(RemoteState.Loaded)
    private var licenses by mutableStateOf(emptyMap<String, License>())
    private var downloading by mutableStateOf(emptySet<Path>())

    /** The New emulator dialog, open over a plain surface; [block] drives it. */
    private fun newDialog(
        images: List<SystemImage> = five,
        names: Set<String> = emptySet(),
        width: Int = 700,
        height: Int = 1100,
        motion: Boolean = true,
        style: ThemeStyle = ThemeStyle.Material,
        remote: RemoteState = RemoteState.Loaded,
        licenses: List<License> = emptyList(),
        tools: EmulatorTools = EmulatorTools(),
        freeSpace: Long? = null,
        emulator: Revision? = null,
        downloading: Set<Path> = emptySet(),
        noDownloads: String? = null,
        block: SceneDriver.(Calls) -> Unit,
    ): Calls {
        this.downloading = downloading
        this.images = images
        this.names = names
        this.remote = remote
        this.licenses = licenses.associateBy { it.id }
        return scene(width, height, style, block) { calls ->
            NewEmulatorDialog(
                visible, this.images, this.names,
                emulator = emulator, remote = this.remote, freeSpace = freeSpace, licensesToAccept = this.licenses,
                downloading = this.downloading, tools = tools, noDownloads = noDownloads,
                onLoad = { calls.loads++ },
                onCreate = { new, license -> calls.created += new; calls.accepted += license; visible = false },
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
            assertNotNull(node("No Android TV version for this computer."))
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

    // --- Downloading a version ----------------------------------------------------------------------------------------

    private val ready = "Ready in a few seconds. Nothing to download."
    private val downloads = "Downloads 2.2 GB from Google first."
    private val loading = "Loading more versions…"
    private val failed = "Couldn't load the versions to download."
    private fun accept(title: String = "Android SDK License") = "I accept the $title"
    private fun SceneDriver.box() = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
    private fun SceneDriver.ticked() = box()?.config?.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On

    /** On the box itself: the middle of the row is the link. */
    private fun SceneDriver.tick() = click(assertNotNull(box()).boundsInRoot.centerLeft + Offset(12f, 0f))

    @Test
    fun `a version says it is on this computer or how big it is`() = onEdt {
        newDialog(listOf(testDownload(37), testImage(36), testDownload(35, size = 800L shl 20))) {
            assertTrue(need("Android 17").says("2.2 GB"))
            assertTrue(need("Android 16").says("On this computer"))
            assertTrue(need("Android 15").says("800.0 MB"))
        }
    }

    @Test
    fun `a version that needs a newer emulator is off and says so`() = onEdt {
        val images = listOf(testDownload(37, minEmulator = Revision(36, 5)), testImage(36))
        newDialog(images, emulator = Revision(36, 1)) {
            val row = need("Android 17")
            assertTrue(row.says("Needs emulator 36.5") && row.off && !row.says("2.2 GB"))
            click("Android 17")
            frames(40)
            assertTrue(picked().says("Android 16"))
            repeat(12) {
                key(Key.Tab)
                assertFalse(assertNotNull(focused()).says("Android 17"), "Tab passes it by")
            }
        }
        newDialog(images, emulator = Revision(36, 5)) { assertFalse(need("Android 17").off) }
    }

    @Test
    fun `Older versions hands focus to the first one that can be chosen`() = onEdt {
        val old = testDownload(34, minEmulator = Revision(36, 5))
        newDialog(five.take(3) + old + testImage(33), emulator = Revision(36, 1)) {
            click("Older versions")
            frames(60)
            assertTrue(assertNotNull(focused()).says("Android 13"))
        }
    }

    @Test
    fun `more versions load, or fail with Retry`() = onEdt {
        for (motion in listOf(true, false)) {
            val calls = newDialog(five.take(2), remote = RemoteState.Loading, motion = motion) {
                assertTrue(need(loading).boundsInRoot.top >= need("Android 16").boundsInRoot.bottom, "after the versions")
                assertFalse(need("Create").off)
                remote = RemoteState.Failed
                frames(60)
                assertNull(node(loading))
                assertNotNull(node(failed))
                click("Retry")
                remote = RemoteState.Loading
                frames(60)
                assertNull(node(failed))
                remote = RemoteState.Loaded
                images = five.take(2) + testDownload(35)
                frames(60)
                assertNull(node(loading))
                assertNotNull(node("Android 15"))
            }
            assertEquals(1, calls.loads)
        }
    }

    @Test
    fun `with no versions at all the loading and failure lines take the list's place`() = onEdt {
        val none = "No Android version without the Play Store for this computer."
        newDialog(emptyList(), remote = RemoteState.NotLoaded) {
            assertNotNull(node(loading))
            assertNull(node(none))
            assertTrue(need("Create").off)
            remote = RemoteState.Failed
            frames(60)
            assertNotNull(node(failed))
            assertNull(node(none))
            remote = RemoteState.Loaded
            frames(60)
            assertNotNull(node(none))
        }
    }

    @Test
    fun `the loading line has a spinner only with motion`() = onEdt {
        for (motion in listOf(true, false)) newDialog(five.take(2), remote = RemoteState.Loading, motion = motion) {
            assertNotNull(node(loading))
            assertEquals(motion, nodes().any { SemanticsProperties.ProgressBarRangeInfo in it.config }, "motion $motion")
        }
    }

    @Test
    fun `lists that arrive move an untouched form to a version with a license, and Create waits for it`() = onEdt {
        val calls = newDialog(listOf(testImage(36)), remote = RemoteState.Loading, licenses = listOf(sdkLicense)) {
            assertFalse(need("Create").off)
            assertNull(box())
            images = listOf(testDownload(37)) + images
            remote = RemoteState.Loaded
            frames(60)
            assertEquals("Pixel 9 Android 17", name())
            assertNotNull(box())
            assertTrue(need("Create").off)
            click(nameField().boundsInRoot.center)
            key(Key.Enter)
            frames(30)
        }
        assertEquals(emptyList(), calls.created)
    }

    @Test
    fun `lists that arrive keep the version of a form the user changed`() = onEdt {
        val touches = mapOf<String, SceneDriver.() -> Unit>(
            "name" to { type("Mine") },
            "storage" to { click("More options"); frames(60); click("16 GB") },
            "memory" to { click("More options"); frames(60); click("8 GB") },
        )
        for ((what, touch) in touches) newDialog(listOf(testImage(36)), remote = RemoteState.Loading, licenses = listOf(sdkLicense)) {
            touch()
            images = listOf(testDownload(37)) + images
            remote = RemoteState.Loaded
            frames(60)
            assertNull(box(), "$what: still Android 16")
            assertNotNull(node(ready), what)
            assertFalse(need("Create").off, what)
        }
        // The tick was for this version.
        newDialog(listOf(testDownload(36)), remote = RemoteState.Loading, licenses = listOf(sdkLicense)) {
            tick()
            images = listOf(testDownload(37)) + images
            remote = RemoteState.Loaded
            frames(60)
            assertEquals("Pixel 9 Android 16", name())
            assertFalse(need("Create").off)
        }
    }

    @Test
    fun `a new text of the license clears the tick by itself`() = onEdt {
        newDialog(listOf(testDownload(37)), licenses = listOf(sdkLicense)) {
            tick()
            assertFalse(need("Create").off)
            val changed = License(sdkLicense.id, "Other terms")
            images = listOf(testDownload(37, license = changed))
            licenses = mapOf(changed.id to changed)
            frames(30)
            assertTrue(need("Create").off)
        }
    }

    @Test
    fun `the license is read and accepted with the keyboard alone`() = onEdt {
        val calls = newDialog(listOf(testDownload(37)), licenses = listOf(sdkLicense)) {
            fun tabTo(what: String, found: () -> Boolean) {
                repeat(20) { if (!found()) key(Key.Tab) }
                assertTrue(found(), "Tab reaches $what")
            }
            tabTo("the box") { focused()?.config?.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
            key(Key.Spacebar)
            assertEquals(ToggleableState.On, box()?.config?.getOrNull(SemanticsProperties.ToggleableState))
            key(Key.Tab)
            assertTrue(assertNotNull(focused()).says("Android SDK License"), "then the link")
            key(Key.Enter)
            frames(60)
            assertNotNull(node("1. Introduction"))
            tabTo("Close") { focused()?.says("Close") == true }
            key(Key.Enter)
            frames(60)
            assertNull(node("1. Introduction"))
            assertTrue(assertNotNull(focused()).says("Android SDK License"), "back on the link")
            tabTo("Create") { focused()?.says("Create") == true }
            key(Key.Enter)
            frames(30)
        }
        assertEquals(1, calls.created.size)
        assertEquals(listOf<License?>(sdkLicense), calls.accepted)
    }

    @Test
    fun `focus stays on its version while more load`() = onEdt {
        newDialog(listOf(testImage(36), testImage(35)), remote = RemoteState.Loading) {
            click("Android 15")
            assertTrue(assertNotNull(focused()).says("Android 15"))
            images = listOf(testDownload(37)) + images
            remote = RemoteState.Loaded
            frames(60)
            assertTrue(assertNotNull(focused()).says("Android 15"))
        }
    }

    @Test
    fun `the footer says what Create does`() = onEdt {
        val versions = listOf(testDownload(37), testImage(36))
        newDialog(versions, freeSpace = 100L shl 30) {
            assertNotNull(node(downloads))
            assertFalse(need("Create").off)
            click("Android 16")
            frames(40)
            assertNotNull(node(ready))
            assertNull(node(downloads))
            assertFalse(need("Create").off)
        }
        val calls = newDialog(versions, freeSpace = 9L shl 30) {
            assertNotNull(node("Needs about 11 GB free. This computer has 9.0 GB."))
            assertNull(node(downloads))
            assertTrue(need("Create").off)
            click(nameField().boundsInRoot.center)
            key(Key.Enter)
            assertNotNull(node("New emulator"), "Enter doesn't get past it")
            click("Android 16")
            frames(40)
            assertNotNull(node(ready))
            assertFalse(need("Create").off)
        }
        assertEquals(emptyList(), calls.created)
    }

    @Test
    fun `a version that is downloading for another emulator says so`() = onEdt {
        val versions = listOf(testDownload(37), testDownload(36))
        val shared = "Already downloading. Yours is created after it."
        // Room for the emulator, not for another download.
        newDialog(versions, freeSpace = 5L shl 30, licenses = listOf(sdkLicense), downloading = setOf(versions[0].dir)) {
            assertNotNull(node(shared))
            assertTrue(need("Android 17").says("Downloading"))
            assertFalse(need("Android 17").says("2.2 GB"))
            assertTrue(need("Android 16").says("2.2 GB"))
            assertNotNull(box(), "its license is asked for like any other")
            assertTrue(need("Create").off)
            tick()
            frames(40)
            assertFalse(need("Create").off)
            // The other one was canceled.
            downloading = emptySet()
            frames(60)
            assertNull(node(shared))
            assertTrue(need("Android 17").says("2.2 GB"))
            assertTrue(need("Create").off)
        }
    }

    @Test
    fun `the size of a version fades to Downloading, with motion or not`() = onEdt {
        val version = testDownload(37)
        for (motion in listOf(true, false)) {
            newDialog(listOf(version), motion = motion) {
                downloading = setOf(version.dir)
                frames(2)
                need("Android 17").let { assertTrue(it.says("Downloading") && it.says("2.2 GB"), "motion $motion") }
                frames(60)
                need("Android 17").let { assertTrue(it.says("Downloading") && !it.says("2.2 GB"), "motion $motion") }
            }
        }
    }

    @Test
    fun `the box shows only for a license not accepted yet`() = onEdt {
        newDialog(listOf(testDownload(37), testDownload(36, armLicense), testImage(35)), licenses = listOf(sdkLicense)) {
            assertTrue(assertNotNull(box()).says(accept()))
            click("Android 16")
            frames(60)
            assertNull(box(), "accepted before")
            assertFalse(need("Create").off)
            click("Android 15")
            frames(60)
            assertNull(box(), "installed")
        }
    }

    @Test
    fun `Create is off until it is ticked`() = onEdt {
        val calls = newDialog(listOf(testDownload(37)), licenses = listOf(sdkLicense)) {
            assertTrue(need("Create").off)
            click("Create")
            click(nameField().boundsInRoot.center)
            key(Key.Enter)
            frames(30)
            assertNotNull(node("New emulator"))
            tick()
            assertFalse(need("Create").off)
            tick()
            assertTrue(need("Create").off)
            tick()
            click("Create")
        }
        assertEquals(1, calls.created.size)
    }

    @Test
    fun `another license clears the tick`() = onEdt {
        val changed = sdkLicense.copy(text = "New terms")
        val versions = listOf(testDownload(37), testDownload(36, armLicense), testImage(35), testDownload(34, changed))
        newDialog(versions, licenses = listOf(sdkLicense, armLicense)) {
            click("Older versions")
            frames(60)
            tick()
            assertTrue(ticked())
            click("Android 15")
            frames(60)
            click("Android 17")
            frames(60)
            assertTrue(ticked(), "still the same license")
            for (other in listOf("Android 16", "Android 14")) {
                click(other)
                frames(60)
                assertFalse(ticked(), other)
                assertTrue(need("Create").off)
                click("Android 17")
                frames(60)
                assertFalse(ticked(), "back from $other")
                tick()
            }
        }
    }

    @Test
    fun `closing the dialog clears the tick`() = onEdt {
        newDialog(listOf(testDownload(37)), licenses = listOf(sdkLicense)) {
            tick()
            key(Key.Escape)
            frames(30)
            visible = true
            frames(60)
            assertFalse(ticked())
            assertTrue(need("Create").off)
        }
    }

    @Test
    fun `its link shows the text, and Esc closes only that`() = onEdt {
        val ways = mapOf<String, SceneDriver.() -> Unit>(
            "Esc" to { key(Key.Escape) }, "Close" to { click("Close") }, "scrim" to { click(Offset(4f, 4f)) },
        )
        for ((way, close) in ways) {
            val calls = newDialog(listOf(testDownload(37)), licenses = listOf(sdkLicense)) {
                tick()
                click("Android SDK License")
                frames(60)
                assertNotNull(node("Terms and Conditions"))
                assertTrue(ticked(), "the link isn't the box")
                close()
                frames(60)
                assertNull(node("Terms and Conditions"), way)
                assertNotNull(node("New emulator"), way)
                assertTrue(ticked())
                assertTrue(assertNotNull(focused(), "$way: nothing is focused").says("Android SDK License"), way)
                key(Key.Escape)
                frames(30)
                assertNull(node("New emulator"))
            }
            assertEquals(1, calls.dismissed)
        }
    }

    @Test
    fun `a long license opens in parts, and is all there soon after`() = onEdt {
        val paragraphs = List(120) { "Paragraph $it. " + "All of this is part of the license. ".repeat(15).trim() }
        val long = sdkLicense.copy(text = paragraphs.joinToString("\n\n"))
        newDialog(listOf(testDownload(37, long)), licenses = listOf(long), width = 360, height = 480) {
            fun laidOut() = paragraphs.count { node(it) != null }
            click("Android SDK License")
            assertTrue(laidOut() in 1..40, "at first: ${laidOut()}")
            frames(60)
            assertEquals(120, laidOut())
            for (text in listOf("Close", "Android SDK License")) {
                val at = nodes().last { it.says(text) }.boundsInRoot
                assertTrue(at.height > 0 && at.top >= 0 && at.bottom <= 480 && at.left >= 0 && at.right <= 360, "$text at $at")
            }
            val first = nodes().first { it.says(paragraphs[0]) }.positionInRoot.y
            key(Key.PageDown)
            frames(60)
            assertTrue(nodes().first { it.says(paragraphs[0]) }.positionInRoot.y < first, "Page Down scrolls")
        }
    }

    @Test
    fun `the footer with a license and a problem stays in view at 360 x 480`() = onEdt {
        for (style in listOf(ThemeStyle.Material, ThemeStyle.Retro)) {
            newDialog(listOf(testDownload(37, armLicense)), licenses = listOf(armLicense), freeSpace = 1L shl 30, width = 360, height = 480, style = style) {
                val problem = "Needs about 11 GB free. This computer has 1.0 GB."
                val tops = listOf("New emulator", problem, accept("Android SDK Arm DBT License"), "Create").map {
                    val at = need(it).boundsInRoot
                    assertTrue(at.height > 0 && at.top >= 0 && at.bottom <= 480 && at.left >= 0 && at.right <= 360, "$style: $it at $at")
                    at.top
                }
                assertEquals(tops.sorted(), tops)
                assertTrue(need("Android SDK Arm DBT License").boundsInRoot.right <= 360 - 16)
            }
        }
    }

    @Test
    fun `the license row and the footer text move`() = onEdt {
        val versions = listOf(testDownload(37), testImage(36))
        for (width in listOf(360, 700)) for (motion in listOf(true, false)) {
            var from = 0f
            var values = emptyList<Float>()
            newDialog(versions, licenses = listOf(sdkLicense), width = width, motion = motion) {
                fun height() = need("Create").positionInRoot.y - need("More options").positionInRoot.y
                from = height()
                click(need("Android 16").boundsInRoot.center)
                values = List(70) { frame(); height() }
            }
            if (motion) {
                assertGlides(from, values, "license row at $width")
            } else {
                // Two snaps where the new note wraps, which depends on the font: the note, then the license once it faded.
                val heights = (listOf(from) + values).distinct()
                assertTrue(from != values.last() && heights.size <= 3, "license row at $width: moved through $heights")
            }
        }
        for (motion in listOf(true, false)) newDialog(versions, freeSpace = 9L shl 30, motion = motion) {
            need("Android 16").config[SemanticsActions.OnClick].action?.invoke()
            frames(4)
            assertNotNull(node(ready))
            assertNotNull(node("Needs about 11 GB free. This computer has 9.0 GB."), "the old line fades out")
            frames(40)
            assertNull(node("Needs about 11 GB free. This computer has 9.0 GB."))
        }
    }

    @Test
    fun `the buttons keep their place from side to side while the license comes and goes`() = onEdt {
        newDialog(listOf(testDownload(37), testImage(36)), licenses = listOf(sdkLicense), width = 700) {
            val x = need("Create").positionInRoot.x
            for (version in listOf("Android 16", "Android 17")) {
                need(version).config[SemanticsActions.OnClick].action?.invoke()
                repeat(70) {
                    frame()
                    assertEquals(x, need("Create").positionInRoot.x, 1f, "$version, frame $it")
                }
            }
        }
    }

    @Test
    fun `a read-only SDK says so when it has no version, and not that the list couldn't load`() = onEdt {
        val readOnly = "Scrcpy Vwr can't write to /opt/android-sdk."
        for (width in listOf(360, 520, 700, 1000)) for (motion in listOf(true, false)) for (remote in RemoteState.entries) {
            newDialog(emptyList(), width = width, motion = motion, remote = remote, noDownloads = readOnly) {
                val at = need(readOnly).boundsInRoot
                assertTrue(at.height > 0 && at.left >= 0 && at.right <= width, "$at in $width")
                assertTrue(need("Create").off)
                for (text in listOf("Couldn't load the versions to download.", "Loading more versions…", "No Android version")) {
                    assertNull(node(text), "$remote")
                }
            }
        }
        newDialog(five, remote = RemoteState.Failed, noDownloads = readOnly) {
            assertNull(node(readOnly))
            assertNull(node("Couldn't load the versions to download."))
            assertFalse(need("Create").off)
        }
    }

    @Test
    fun `a list that isn't asked for yet hasn't failed`() = onEdt {
        val failed = "Couldn't load the list of downloads. Check your connection."
        val tools = EmulatorTools(needed = null, emulatorInstalled = false)
        for (remote in listOf(RemoteState.NotLoaded, RemoteState.Loading)) {
            newDialog(remote = remote, tools = tools) { assertNull(node(failed), "$remote") }
        }
        newDialog(remote = RemoteState.Failed, tools = tools) { assertNotNull(node(failed)) }
    }

    // --- Several licenses ---------------------------------------------------------------------------------------------

    private val emulatorTools = EmulatorTools(
        needed = listOf(testTool("platform-tools"), testTool("emulator", armLicense)), emulatorInstalled = false,
    )

    private fun SceneDriver.tickThe(label: String) {
        click(need(label).boundsInRoot.centerLeft + Offset(12f, 0f))
        frames(10)
    }

    private fun SceneDriver.boxes() = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }

    @Test
    fun `the image's and the tools' licenses each have a box, and Create waits for all`() = onEdt {
        for (width in listOf(360, 520, 700, 1000)) for (motion in listOf(true, false)) {
            val calls = newDialog(
                listOf(testDownload(37)), licenses = listOf(sdkLicense, armLicense), tools = emulatorTools, width = width, motion = motion,
            ) {
                assertEquals(2, boxes().size)
                for (label in listOf(accept(), accept("Android SDK Arm DBT License"), "Create")) {
                    val at = need(label).boundsInRoot
                    assertTrue(at.height > 0 && at.left >= 0 && at.right <= width, "$label at $at in $width")
                }
                tickThe(accept())
                assertTrue(need("Create").off)
                tickThe(accept("Android SDK Arm DBT License"))
                assertFalse(need("Create").off)
                click("Android SDK Arm DBT License")
                frames(60)
                assertNotNull(node("Arm Terms and Conditions"))
                key(Key.Escape)
                frames(60)
                assertTrue(assertNotNull(focused()).says("Android SDK Arm DBT License"), "back on its link")
                click("Create")
            }
            assertEquals(listOf<License?>(sdkLicense, armLicense), calls.accepted)
        }
    }

    @Test
    fun `switching the version keeps the tick of a license that is still asked for`() = onEdt {
        val versions = listOf(testDownload(37), testDownload(36, armLicense), testImage(35))
        val tools = EmulatorTools(needed = listOf(testTool()), emulatorInstalled = false)
        newDialog(versions, licenses = listOf(sdkLicense, armLicense), tools = tools) {
            tickThe(accept())
            assertEquals(1, boxes().size)
            assertFalse(need("Create").off)
            click("Android 16")
            frames(60)
            assertEquals(2, boxes().size)
            assertTrue(need("Create").off, "the arm one is new")
            tickThe(accept("Android SDK Arm DBT License"))
            assertFalse(need("Create").off, "the tools' stayed ticked")
            click("Android 15")
            frames(60)
            assertEquals(1, boxes().size)
            assertFalse(need("Create").off)
        }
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
