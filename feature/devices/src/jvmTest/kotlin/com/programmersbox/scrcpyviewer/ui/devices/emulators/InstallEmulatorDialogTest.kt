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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The question before an emulator's tools are downloaded. Motion is passed explicitly: CI runners report it reduced. */
@OptIn(ExperimentalComposeUiApi::class)
class InstallEmulatorDialogTest {
    private val root = Path.of("sdk-root")
    private val two = listOf(testTool("platform-tools", sdkLicense, 10L shl 20), testTool("emulator", armLicense))

    private val question = "Download Android Emulator?"
    private val needs = "Pixel 9 needs it to start."
    private fun downloads(tools: List<RemotePackage>) = "$needs Downloads ${formatSize(tools.sumOf { it.size })} from Google."
    private val offline = "Couldn't load the list of downloads. Check your connection."
    private val accept = "I accept the Android SDK License"
    private val acceptArm = "I accept the Android SDK Arm DBT License"

    private data class Given(
        val tools: List<RemotePackage>?,
        val licenses: List<License> = listOf(sdkLicense, armLicense),
        val remote: RemoteState = RemoteState.Loaded,
        val folder: InstallFolder? = null,
        val supported: Boolean = true,
        val freeSpace: Long? = 100L shl 30,
    )

    private var given by mutableStateOf(Given(null))
    private var visible by mutableStateOf(true)
    private val started = mutableListOf<Set<License>>()
    private var dismissed = 0
    private var loads = 0

    private fun dialog(state: Given, motion: Boolean = true, width: Int = 700, height: Int = 700, block: SceneDriver.() -> Unit) = onEdt {
        given = state
        visible = true
        started.clear()
        dismissed = 0
        loads = 0
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    InstallEmulatorDialog(
                        visible, "Pixel 9", given.tools, given.licenses.associateBy { it.id }, given.remote,
                        given.folder ?: InstallFolder.Ready(root), given.supported, given.freeSpace, home = null,
                        onLoad = { loads++ },
                        onStart = { started += it; visible = false },
                        onDismiss = { dismissed++; visible = false },
                        motion = motion,
                    )
                }
            }
        }
        val d = SceneDriver(scene)
        try {
            d.frames(60)
            d.block()
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.tick(label: String) {
        click(need(label).boundsInRoot.centerLeft + Offset(12f, 0f))
        frames(10)
    }

    private fun SceneDriver.boxes() = nodes().count { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }

    @Test
    fun `it says what it downloads, and fits every window`() {
        for (window in listOf(360, 520, 700, 1000)) for (motion in listOf(true, false)) dialog(Given(two), motion, window) {
            for (text in listOf(question, downloads(two), accept, acceptArm, "Cancel", "Download and start")) {
                val at = need(text).boundsInRoot
                assertTrue(at.width > 0 && at.height > 0 && at.left >= 0 && at.right <= window, "$text at $at in $window")
            }
            assertEquals(1, loads)
        }
    }

    @Test
    fun `each license has its box and link, and the button waits for all`() = dialog(Given(two)) {
        assertEquals(2, boxes())
        assertTrue(need("Download and start").off)
        tick(accept)
        assertTrue(need("Download and start").off)
        tick(acceptArm)
        assertFalse(need("Download and start").off)
        for (title in listOf("Android SDK License", "Android SDK Arm DBT License")) {
            click(title)
            frames(60)
            assertNotNull(node(if (title == "Android SDK License") "Terms and Conditions" else "Arm Terms and Conditions"))
            key(Key.Escape)
            frames(60)
            assertTrue(assertNotNull(focused()).says(title), "back on its link")
            assertNotNull(node(question))
        }
        click("Download and start")
        frames(30)
        assertEquals(listOf(setOf(sdkLicense, armLicense)), started.toList())
    }

    @Test
    fun `licenses with the same text share a box, and one accepted before has none`() {
        val same = License("android-sdk-preview-license", sdkLicense.text)
        dialog(Given(listOf(testTool("platform-tools"), testTool(license = same)), listOf(sdkLicense, same))) {
            assertEquals(1, boxes())
            tick(accept)
            click("Download and start")
            assertEquals(listOf(setOf(sdkLicense, same)), started.toList())
        }
        dialog(Given(two, licenses = emptyList())) {
            assertEquals(0, boxes())
            click("Download and start")
            assertEquals(listOf(emptySet<License>()), started.toList())
        }
    }

    @Test
    fun `it waits for the list, and offers to load it again`() {
        for (motion in listOf(true, false)) dialog(Given(null, remote = RemoteState.Loading), motion) {
            assertNotNull(node("$needs Loading its size…"))
            assertTrue(need("Download and start").off)
            given = Given(null, remote = RemoteState.Failed)
            frames(60)
            assertNotNull(node(offline))
            assertTrue(need("Download and start").off)
            click("Retry")
            assertEquals(2, loads)
            given = Given(listOf(testTool()), licenses = emptyList())
            frames(60)
            assertNull(node(offline))
            assertNotNull(node(downloads(listOf(testTool()))))
            assertFalse(need("Download and start").off)
        }
    }

    @Test
    fun `what keeps it from downloading is said`() {
        val cases = mapOf(
            "Google has no Android Emulator for this computer." to Given(null, supported = false),
            "$root has other files in it, so nothing is installed there." to Given(two, emptyList(), folder = InstallFolder.NotAnSdk(root)),
            "Scrcpy Vwr can't write to $root." to Given(two, emptyList(), folder = InstallFolder.ReadOnly(root)),
            "No folder for the Android SDK." to Given(two, emptyList(), folder = InstallFolder.None),
            "Needs about 2 GB free. This computer has 1.0 GB." to Given(two, emptyList(), freeSpace = 1L shl 30),
        )
        for ((sentence, state) in cases) dialog(state, width = 360) {
            assertNotNull(node(sentence), sentence)
            assertTrue(need("Download and start").off, sentence)
        }
    }

    @Test
    fun `tools that are there after all leave only Start`() = dialog(Given(two)) {
        given = Given(emptyList())
        frames(60)
        assertNull(node("Download and start"))
        assertEquals(0, boxes())
        click("Start")
        assertEquals(listOf(emptySet<License>()), started.toList())
    }

    @Test
    fun `focus starts on Cancel, and Esc, Cancel and the scrim close it`() {
        dialog(Given(two)) {
            assertTrue(assertNotNull(focused()).says("Cancel"))
            key(Key.Enter)
            assertEquals(1, dismissed)
        }
        val ways = listOf<SceneDriver.() -> Unit>({ key(Key.Escape) }, { click("Cancel") }, { click(Offset(4f, 4f)) })
        for (way in ways) dialog(Given(two)) {
            way()
            frames(30)
            assertNull(node(question))
            assertEquals(1, dismissed)
            assertEquals(emptyList(), started.toList())
        }
    }

    @Test
    fun `it keeps its look while it closes`() = dialog(Given(two)) {
        key(Key.Escape)
        given = Given(emptyList())
        frame()
        assertNotNull(node("Download and start"))
        assertNotNull(node(downloads(two)))
    }

    @Test
    fun `a license box comes and goes over frames`() {
        for (motion in listOf(true, false)) dialog(Given(two, licenses = listOf(sdkLicense)), motion) {
            fun apart() = need("Cancel").positionInRoot.y - need(question).positionInRoot.y
            val from = apart()
            given = Given(two)
            val values = List(70) { frame(); apart() }
            if (motion) assertGlides(from, values, "box") else assertSnaps(from, values, "box")
        }
    }
}
