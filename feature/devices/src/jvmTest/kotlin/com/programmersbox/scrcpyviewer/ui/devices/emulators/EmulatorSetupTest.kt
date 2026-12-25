package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AndroidSdk
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Emulators section on a computer without all it needs: its cards, New, and the rows of emulators that wait for their
 * tools. Motion is passed explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class EmulatorSetupTest {
    private val root = Path.of("sdk-root")
    private val sdk = SdkLookup.Found(AndroidSdk(root, root.resolve("emulator").resolve("emulator"), "37.3.9"))
    private val ready = InstallFolder.Ready(root)
    private val noTools = EmulatorTools(needed = null, emulatorInstalled = false)
    private val toDownload = EmulatorTools(needed = listOf(testTool()), emulatorInstalled = false)

    private val create = "Create a virtual phone, tablet, watch or TV to use without a real device."
    private val downloadsWhatItNeeds = "$create Scrcpy Vwr downloads what it needs from Google."
    private val haveSdk = "I already have the Android SDK"
    private val otherFolder = "Choose another folder"
    private val wrong = "$root has other files in it, so nothing is installed there."
    private val readOnly = "Scrcpy Vwr can't write to $root."
    private val unsupported = "Google has no Android Emulator for this computer."

    private fun row(name: String, state: AvdState = AvdState.Stopped) = EmulatorRow(
        Avd(name.replace(' ', '_'), name, 36, "16", AvdKind.Phone, root.resolve(name)), state, 8_804_682_956L, EmulatorPrefs(),
    )

    private val pixel = row("Pixel 9")

    private fun empty(folder: InstallFolder = ready, tools: EmulatorTools = noTools, supported: Boolean = true) =
        EmulatorsUiState(sdk = SdkLookup.NotFound("the default folder", root), installFolder = folder, tools = tools, supported = supported)

    private fun withRows(tools: EmulatorTools = toDownload, installing: Map<String, PendingState> = emptyMap(), folder: InstallFolder = ready) =
        EmulatorsUiState(sdk = SdkLookup.NoEmulator(root), rows = listOf(pixel), installFolder = folder, tools = tools, installing = installing)

    private var section by mutableStateOf(EmulatorsUiState())
    private val events = mutableListOf<EmulatorEvent>()
    private var chosen = 0

    /** The section in the list of a [window] wide Devices screen; [block] drives it, changes [section] and reads [events]. */
    private fun withSection(state: EmulatorsUiState, motion: Boolean = true, window: Int = 700, block: SceneDriver.() -> Unit) = onEdt {
        section = state
        events.clear()
        chosen = 0
        val scene = ImageComposeScene(window, 900, Density(1f), coroutineContext = endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.width(minOf(window - 61, 460).dp)) {
                        EmulatorSection(section, { events += it }, { chosen++ }, motion = motion, now = { 10_000 })
                    }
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

    private fun SceneDriver.assertInside(window: Int, text: String) {
        val node = need(text)
        val at = node.boundsInRoot
        assertTrue(at.width > 0 && at.height > 0 && at.left >= 0 && at.right <= window && node.size.width <= window, "$text at $at in $window")
        assertNull(cutOff(text), "$text is cut off at $window")
    }

    /** The text of [text] when it shows only a part of itself. */
    private fun SceneDriver.cutOff(text: String): String? {
        val layouts = mutableListOf<TextLayoutResult>()
        need(text).config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        // Not hasVisualOverflow: the layout semantics makes again says so for short texts that show in full.
        return text.takeIf { layouts.any { it.isLineEllipsized(it.lineCount - 1) } }
    }

    private fun SceneDriver.buttons(label: String) = nodes().filter { SemanticsActions.OnClick in it.config && it.says(label) }

    private val windows = listOf(360, 520, 700, 1000)

    // --- The cards ------------------------------------------------------------------------------------------------------

    @Test
    fun `on an empty computer the card offers New and choosing an SDK`() {
        for (window in windows) for (motion in listOf(true, false)) withSection(empty(), motion, window) {
            assertInside(window, "No emulators yet")
            assertInside(window, downloadsWhatItNeeds)
            val new = buttons("New emulator")
            assertEquals(2, new.size, "the header's and the card's")
            assertTrue(new.none { it.off })
            assertInside(window, haveSdk)
            assertNull(node("Change"), "no folder yet")
            click(haveSdk)
            assertEquals(1, chosen)
            click(new.last().boundsInRoot.center)
            frames(40)
            assertNotNull(node("Create"), "the dialog is open")
        }
    }

    @Test
    fun `an SDK with its tools gets the card it had`() {
        withSection(EmulatorsUiState(sdk = sdk, installFolder = ready)) {
            assertNotNull(node(create))
            assertNull(node(haveSdk))
            assertNotNull(node("· emulator 37.3.9"))
        }
    }

    @Test
    fun `an SDK without an emulator has its line without a version`() {
        withSection(EmulatorsUiState(sdk = SdkLookup.NoEmulator(root), installFolder = ready, tools = toDownload)) {
            assertNotNull(node(downloadsWhatItNeeds))
            assertNotNull(node(root.toString()))
            assertTrue(nodes().none { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "· emulator" in it.text } })
            click("Change")
            assertEquals(1, chosen)
        }
    }

    @Test
    fun `a folder that isn't an SDK is named, with another to choose`() {
        for (window in windows) for (motion in listOf(true, false)) withSection(
            empty(folder = InstallFolder.NotAnSdk(root)).copy(sdk = SdkLookup.NoEmulator(root)), motion, window,
        ) {
            assertInside(window, "This isn't an Android SDK")
            assertInside(window, wrong)
            assertNull(node("No emulators yet"))
            assertNull(node("Change"))
            assertTrue(buttons("New emulator").single().off)
            click(otherFolder)
            assertEquals(1, chosen)
        }
    }

    @Test
    fun `a read-only folder that lacks tools says so`() {
        for (tools in listOf(noTools, toDownload)) for (window in windows) {
            withSection(empty(folder = InstallFolder.ReadOnly(root), tools = tools), window = window) {
                assertInside(window, readOnly)
                assertNull(node("No emulators yet"))
                assertTrue(buttons("New emulator").single().off)
                click(otherFolder)
                assertEquals(1, chosen)
            }
        }
    }

    @Test
    fun `a read-only SDK with its tools works as before`() {
        withSection(EmulatorsUiState(sdk = sdk, installFolder = InstallFolder.ReadOnly(root))) {
            assertNull(node(readOnly))
            assertTrue(buttons("New emulator").none { it.off })
        }
    }

    @Test
    fun `with no folder at all only choosing one is offered`() {
        withSection(empty(folder = InstallFolder.None).copy(sdk = SdkLookup.NotFound("the default folder"))) {
            assertNotNull(node("No emulators yet"))
            assertTrue(buttons("New emulator").single().off, "the header's only")
            click(haveSdk)
            assertEquals(1, chosen)
        }
    }

    @Test
    fun `where Google has no emulator New is off and says why`() {
        for (window in windows) withSection(empty(supported = false), window = window) {
            assertInside(window, unsupported)
            val new = buttons("New emulator")
            assertEquals(2, new.size)
            assertTrue(new.all { it.off })
            assertInside(window, haveSdk)
        }
        // With rows the tooltip is all that says it, and they keep working.
        withSection(withRows(tools = EmulatorTools()).copy(sdk = sdk, supported = false)) {
            assertFalse(need("New emulator").off, "nothing to download")
            click("Start")
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.Start(pixel.avd.id)), events)
        }
        withSection(withRows(tools = noTools).copy(supported = false)) {
            assertTrue(need("New emulator").off)
            assertFalse(need("Start").off)
        }
    }

    @Test
    fun `rows stay whatever the SDK is, with the folder's card under them`() {
        for (window in windows) for (motion in listOf(true, false)) {
            withSection(withRows(folder = InstallFolder.NotAnSdk(root)), motion, window) {
                assertNotNull(node("Pixel 9"))
                assertNotNull(node("1"), "counted")
                assertInside(window, wrong)
                assertTrue(need(wrong).positionInRoot.y > need("Pixel 9").positionInRoot.y)
                assertNull(node("Change"))
            }
            withSection(withRows(folder = InstallFolder.ReadOnly(root)), motion, window) {
                assertInside(window, readOnly)
                assertNotNull(node("Change"))
            }
        }
        withSection(withRows(tools = EmulatorTools(), folder = InstallFolder.ReadOnly(root))) { assertNull(node(readOnly)) }
    }

    @Test
    fun `pending rows show and count before there is an SDK`() {
        val new = PendingEmulator(1, NewAvd("Mine", deviceProfiles.first(), testDownload(37)), PendingState.Waiting)
        withSection(empty().copy(pending = listOf(new))) {
            assertNotNull(node("Mine"))
            assertNotNull(node("1"))
            assertNull(node("No emulators yet"))
        }
    }

    @Test
    fun `the folder's card grows in under the rows`() {
        for (motion in listOf(true, false)) withSection(withRows(tools = EmulatorTools(), folder = InstallFolder.ReadOnly(root)), motion) {
            val from = need("Change").positionInRoot.y
            section = withRows(folder = InstallFolder.ReadOnly(root))
            val values = List(70) { frame(); need("Change").positionInRoot.y }
            if (motion) assertGlides(from, values, "card") else assertSnaps(from, values, "card")
        }
    }

    // --- Emulators that wait for their tools ----------------------------------------------------------------------------

    private val downloading = PendingState.Downloading(210L shl 20, 420L shl 20)
    private val failed = PendingState.Failed("Download stopped. Check your connection.")
    private fun waits(state: PendingState) = withRows(installing = mapOf(pixel.avd.id to state))

    @Test
    fun `a row that waits for its tools shows the download, with Cancel`() {
        for (window in windows) for (motion in listOf(true, false)) withSection(waits(downloading), motion, window) {
            assertNotNull(node("Downloading 210.0 of 420.0 MB"))
            assertNotNull(nodes().firstOrNull { SemanticsProperties.ProgressBarRangeInfo in it.config })
            assertNull(node("Start"))
            click("Cancel download")
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.CancelInstall(pixel.avd.id)), events)
        }
    }

    @Test
    fun `a failed download of the tools is retried from its row`() = withSection(waits(failed)) {
        assertNotNull(node(failed.reason))
        click("Retry")
        assertEquals(listOf<EmulatorEvent>(EmulatorEvent.RetryInstall(pixel.avd.id)), events)
        assertNull(node("Download Android Emulator?"))
    }

    @Test
    fun `the wait for emulators to stop is said in full`() {
        val text = "Stop all emulators to update Android Emulator."
        for (window in windows) for (motion in listOf(true, false)) {
            withSection(waits(PendingState.WaitingForStop), motion, window) {
                assertInside(window, text)
                assertNotNull(node("Cancel download"))
            }
        }
        withSection(waits(PendingState.Unpacking(tool = true))) { assertNotNull(node("Installing Android Emulator…")) }
        withSection(waits(PendingState.Unpacking())) { assertNotNull(node("Unpacking…")) }
    }

    @Test
    fun `its menu keeps the folder, wipe and delete, without a start`() = withSection(waits(downloading)) {
        click("More")
        frames(40)
        assertNull(node("Cold boot"))
        assertFalse(need("Wipe data…").off)
        assertFalse(need("Delete emulator…").off)
    }

    @Test
    fun `the row carries on as before once the tools are there`() {
        for (motion in listOf(true, false)) withSection(waits(downloading), motion) {
            val at = need("Pixel 9").positionInRoot
            section = withRows(tools = EmulatorTools()).copy(sdk = sdk)
            repeat(60) {
                frame()
                assertEquals(at, need("Pixel 9").positionInRoot, "motion $motion, frame $it")
            }
            assertNotNull(node("Start"))
            assertNull(node("Cancel download"))
        }
    }

    @Test
    fun `whose turn it is goes over new and waiting emulators alike`() {
        fun pending(key: Long, state: PendingState, api: Int = 37) =
            PendingEmulator(key, NewAvd("New $key", deviceProfiles.first(), testDownload(api)), state)
        fun queued(pending: List<PendingEmulator>, installing: Map<String, PendingState>) =
            listedRows(listOf(pixel), pending, emptyMap(), installing).filter { it.queued }.map { it.name }
        val mine = pixel.avd.id
        assertEquals(listOf("New 1"), queued(listOf(pending(1, PendingState.Waiting)), mapOf(mine to downloading)))
        assertEquals(listOf("Pixel 9"), queued(listOf(pending(1, downloading)), mapOf(mine to PendingState.Waiting)))
        assertEquals(emptyList(), queued(listOf(pending(1, PendingState.Waiting)), mapOf(mine to PendingState.Waiting)))
        assertEquals(emptyList(), queued(listOf(pending(1, downloading)), mapOf(mine to downloading)))
        assertEquals(emptyList(), queued(listOf(pending(1, PendingState.Waiting)), mapOf(mine to failed)))
    }

    // --- Start without the tools ----------------------------------------------------------------------------------------

    private val question = "Download Android Emulator?"

    @Test
    fun `Start, Cold boot and Retry without the tools ask first`() {
        val crashed = row("Pixel 9", AvdState.Failed("Emulator exited (code 1).", cold = true))
        val ways = listOf<Triple<EmulatorRow, Boolean, SceneDriver.() -> Unit>>(
            Triple(pixel, false, { click("Start") }),
            Triple(pixel, true, { click("More"); frames(40); click("Cold boot") }),
            Triple(crashed, true, { click("Retry") }),
        )
        for ((row, cold, ask) in ways) withSection(
            withRows().copy(rows = listOf(row), licensesToAccept = mapOf(sdkLicense.id to sdkLicense)),
        ) {
            ask()
            frames(60)
            assertNotNull(node(question))
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.LoadVersions), events)
            events.clear()
            click(need("I accept the Android SDK License").boundsInRoot.centerLeft + androidx.compose.ui.geometry.Offset(12f, 0f))
            frames(10)
            click("Download and start")
            frames(30)
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.InstallAndStart(row.avd.id, cold, setOf(sdkLicense))), events)
            assertNull(node(question))
        }
    }

    @Test
    fun `an emulator that is deleted meanwhile takes the question along`() = withSection(withRows()) {
        click("Start")
        frames(60)
        section = withRows().copy(rows = listOf(pixel.copy(deleting = true)))
        frames(60)
        assertNull(node(question))
        key(Key.Escape)
    }

    @Test
    fun `paths show home as a tilde`() {
        val home = Path.of("home")
        withSection(empty(folder = InstallFolder.NotAnSdk(home.resolve("Documents"))).copy(home = home)) {
            assertNotNull(node("~${File.separator}Documents has other files in it, so nothing is installed there."))
        }
    }
}
