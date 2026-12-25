package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AndroidSdk
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The line under the emulator rows while an Android version is unused. Motion is passed explicitly. */
@OptIn(ExperimentalComposeUiApi::class)
class UnusedVersionsNoticeTest {
    private val root = Path.of("sdk-root")
    private val row = EmulatorRow(
        Avd("Pixel_9", "Pixel 9", 36, "16", AvdKind.Phone, root.resolve("avd")), AvdState.Stopped, null, EmulatorPrefs(),
    )
    private val one = listOf(testVersion(34, size = ANDROID_14_SIZE))
    private val two = one + testVersion(33, size = ANDROID_13_SIZE)
    private val oneText = "Android 14 isn't used by any emulator. It takes 3.1 GB."
    private val twoText = "2 Android versions aren't used by any emulator. They take 6.8 GB."
    private val widths = listOf(360, 520, 700, 1000)

    private fun ui(unused: List<InstalledVersion>, rows: List<EmulatorRow> = listOf(row), expanded: Boolean = true) =
        EmulatorsUiState(
            sdk = SdkLookup.Found(AndroidSdk(root, root.resolve("emulator"), "37.3.9")), installFolder = InstallFolder.Ready(root),
            rows = rows, expanded = expanded, versions = unused, unused = unused,
        )

    private var state by mutableStateOf(ui(emptyList()))

    private fun section(from: EmulatorsUiState, width: Int = 420, motion: Boolean = false, block: SceneDriver.() -> Unit) = onEdt {
        state = from
        val scene = ImageComposeScene(width, 640, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(12.dp)) { EmulatorSection(state, {}, {}, motion = motion, now = { 0 }) }
                }
            }
        }
        try {
            SceneDriver(scene).apply { framesUntilStill(150) }.block()
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.set(next: EmulatorsUiState) {
        state = next
        Snapshot.sendApplyNotifications()
    }

    /** Where the SDK line is in each of the frames after [next]: it moves as the notice above it comes and goes. */
    private fun SceneDriver.sdkLine(next: EmulatorsUiState): List<Float> {
        set(next)
        return List(60) {
            frame()
            need("Change").boundsInRoot.top
        }
    }

    @Test
    fun `it says which version is unused, or how many, at every width`() {
        for (width in widths) for ((unused, text) in listOf(one to oneText, two to twoText)) {
            section(ui(unused), width) {
                for (label in listOf(text, "Review")) {
                    val bounds = need(label).boundsInRoot
                    assertTrue(bounds.left >= 0 && bounds.right <= width - 12, "$label at $width: $bounds")
                }
                assertTrue(need(text).size.width >= 40, "squeezed at $width")
                assertTrue(need(text).boundsInRoot.bottom < need("Change").boundsInRoot.top + 1, "not above the SDK line")
            }
        }
    }

    @Test
    fun `with nothing unused there is none, and it folds away with the section`() {
        section(ui(emptyList())) { assertNull(node("Review")) }
        section(ui(one, expanded = false)) { assertNull(node("Review")) }
    }

    @Test
    fun `it also shows when no emulator is left`() {
        section(ui(one, rows = emptyList())) { need(oneText); need("Review") }
    }

    @Test
    fun `it grows in and shrinks away, keeping its text`() = section(ui(emptyList()), motion = true) {
        val before = need("Change").boundsInRoot.top
        val down = sdkLine(ui(one))
        assertGlides(before, down, "growing in")
        set(ui(emptyList()))
        frames(3)
        assertNotNull(node(oneText), "its text went before it did")
        val up = List(60) { frame(); need("Change").boundsInRoot.top }
        assertGlides(down.last(), up, "shrinking away")
        assertNull(node("Review"))
    }

    @Test
    fun `reduced motion moves it in one step`() = section(ui(emptyList())) {
        val before = need("Change").boundsInRoot.top
        val down = sdkLine(ui(one))
        assertSnaps(before, down, "growing in")
    }

    @Test
    fun `a new count crossfades`() = section(ui(two), motion = true) {
        set(ui(one))
        frames(3)
        assertNotNull(node(twoText), "the old text is gone at once")
        assertNotNull(node(oneText))
        framesUntilStill(150)
        assertNull(node(twoText))
    }

    @Test
    fun `Review opens the Android versions`() = section(ui(one)) {
        assertNull(node("Android versions"))
        click("Review")
        framesUntilStill(150)
        need("Android versions")
        need("Delete Android 14 Play Store")
    }
}
