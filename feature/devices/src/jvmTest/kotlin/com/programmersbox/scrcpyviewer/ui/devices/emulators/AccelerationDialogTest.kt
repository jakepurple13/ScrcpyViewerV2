package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.AndroidSdk
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.plainText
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

/**
 * An emulator that this computer can't run yet: its row, and the dialog behind Fix…. Motion is passed explicitly: CI
 * runners report it reduced.
 */
@OptIn(ExperimentalComposeUiApi::class)
class AccelerationDialogTest {
    private val windows = listOf(360, 520, 700, 1000)
    private val question = "Turn on Windows Hypervisor Platform?"
    private val why = "Emulators need this Windows feature. Windows asks for permission, then needs a restart."
    private val waiting = "Waiting for Windows…"
    private val restart = "Restart Windows to finish."
    private val failed = "Windows couldn't turn it on, but you can do it in \"Turn Windows features on or off\"."
    private val noKvm = "This computer can't use KVM."
    private val command = "sudo gpasswd -a \$USER kvm"
    private val logOut = "Then log out and in again."
    private val howTo = "How to set up KVM"

    private val copied = mutableListOf<String?>()
    private val clipboard = object : Clipboard {
        override suspend fun getClipEntry(): ClipEntry? = null
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            copied += clipEntry?.plainText()
        }

        override val nativeClipboard: NativeClipboard get() = error("not used")
    }

    private fun SceneDriver.assertInside(window: Int, vararg texts: String) = texts.forEach { text ->
        val at = need(text).boundsInRoot
        assertTrue(at.width > 0 && at.height > 0 && at.left >= 0 && at.right <= window, "$text at $at in $window")
        val layouts = mutableListOf<TextLayoutResult>()
        need(text).config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertTrue(layouts.none { it.isLineEllipsized(it.lineCount - 1) }, "$text is cut off at $window")
    }

    // --- The dialog ---------------------------------------------------------------------------------------------------

    private var visible by mutableStateOf(true)
    private var problem by mutableStateOf(AccelProblem.WindowsFeatureOff)
    private var status by mutableStateOf(TurnOnStatus.NotAsked)
    private var asked = 0
    private var dismissed = 0
    private val opened = mutableListOf<String>()

    private fun dialog(
        what: AccelProblem = AccelProblem.WindowsFeatureOff,
        at: TurnOnStatus = TurnOnStatus.NotAsked,
        motion: Boolean = true,
        window: Int = 700,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        visible = true
        problem = what
        status = at
        asked = 0
        dismissed = 0
        opened.clear()
        copied.clear()
        val d = SceneDriver(ImageComposeScene(window, 600, Density(1f), coroutineContext = endlessAnimationsHeld) {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        AccelerationDialog(
                            visible, problem, status, onTurnOn = { asked++; status = TurnOnStatus.Waiting },
                            onDismiss = { dismissed++; visible = false }, motion = motion, openLink = { opened += it },
                        )
                    }
                }
            }
        })
        try {
            d.frames(60)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `each problem says what to do, at every window width`() {
        for (window in windows) for (motion in listOf(true, false)) {
            dialog(motion = motion, window = window) { assertInside(window, question, why, "Cancel", "Turn on") }
            dialog(at = TurnOnStatus.Waiting, motion = motion, window = window) { assertInside(window, question, why, waiting, "Close", "Turn on") }
            dialog(at = TurnOnStatus.Failed, motion = motion, window = window) { assertInside(window, question, failed, "Cancel", "Turn on") }
            dialog(at = TurnOnStatus.RestartNeeded, motion = motion, window = window) {
                assertInside(window, restart, "Close")
                for (gone in listOf(question, why, "Turn on", waiting)) assertNull(node(gone), gone)
            }
            dialog(AccelProblem.KvmNoAccess, motion = motion, window = window) {
                assertInside(window, noKvm, command, "Copy", logOut, "Close")
                assertNull(node(howTo))
                assertNull(node("Turn on"))
            }
            dialog(AccelProblem.KvmMissing, motion = motion, window = window) {
                assertInside(window, noKvm, howTo, "Close")
                assertNull(node(command))
            }
        }
    }

    @Test
    fun `it stays while Windows is asked, and asks once`() {
        for (motion in listOf(true, false)) dialog(motion = motion) {
            assertNull(node(waiting))
            click("Turn on")
            frames(60)
            assertNotNull(node(waiting))
            assertTrue(need("Turn on").off)
            click("Turn on")
            assertEquals(1, asked)
            assertTrue(assertNotNull(focused()).says("Close"), "focus is on what still works")
            // Declined: the question again, with nothing said to be wrong.
            status = TurnOnStatus.NotAsked
            frames(60)
            assertNull(node(waiting))
            assertFalse(need("Turn on").off)
            status = TurnOnStatus.RestartNeeded
            frames(60)
            assertNotNull(node(restart))
            assertNull(node(question))
            key(Key.Escape)
            assertEquals(1, dismissed)
        }
    }

    @Test
    fun `a failure can be tried again`() = dialog(at = TurnOnStatus.Failed) {
        click("Turn on")
        frames(60)
        assertEquals(1, asked)
        assertNull(node(failed))
    }

    @Test
    fun `Copy copies the command as it is written, and the link opens Google's page`() {
        dialog(AccelProblem.KvmNoAccess) {
            click("Copy")
            frames(5)
            assertEquals(listOf<String?>("sudo gpasswd -a \$USER kvm"), copied.toList())
        }
        dialog(AccelProblem.KvmMissing) {
            click(howTo)
            assertEquals(listOf("https://developer.android.com/studio/run/emulator-acceleration"), opened.toList())
            assertEquals(0, dismissed)
        }
    }

    @Test
    fun `focus starts on Cancel, and Esc, Cancel and the scrim close it`() {
        dialog {
            assertTrue(assertNotNull(focused()).says("Cancel"))
            key(Key.Enter)
            assertEquals(1, dismissed)
            assertEquals(0, asked)
        }
        for (what in listOf(AccelProblem.WindowsFeatureOff, AccelProblem.KvmNoAccess, AccelProblem.KvmMissing)) {
            val button = if (what == AccelProblem.WindowsFeatureOff) "Cancel" else "Close"
            val ways = listOf<SceneDriver.() -> Unit>({ key(Key.Escape) }, { click(button) }, { click(Offset(4f, 4f)) })
            for (way in ways) dialog(what) {
                way()
                frames(30)
                assertNull(node(if (what == AccelProblem.WindowsFeatureOff) question else noKvm))
                assertEquals(1, dismissed)
            }
        }
    }

    @Test
    fun `it keeps its look while it closes`() = dialog(at = TurnOnStatus.Waiting) {
        visible = false
        status = TurnOnStatus.NotAsked
        frame()
        assertNotNull(node(waiting))
        frames(60)
        assertNull(node(question))
    }

    @Test
    fun `what is said comes and goes over frames`() {
        for (motion in listOf(true, false)) dialog(motion = motion) {
            fun apart() = need("Turn on").positionInRoot.y - need(question).positionInRoot.y
            val from = apart()
            status = TurnOnStatus.Failed
            val values = List(70) { frame(); apart() }
            if (motion) assertGlides(from, values, "failure") else assertSnaps(from, values, "failure")
        }
    }

    // --- The row ------------------------------------------------------------------------------------------------------

    private val root = Path.of("sdk-root")
    private val sdk = SdkLookup.Found(AndroidSdk(root, root.resolve("emulator").resolve("emulator"), "37.3.9"))
    private val sentences = mapOf(
        AccelProblem.WindowsFeatureOff to "Windows Hypervisor Platform is off.",
        AccelProblem.KvmMissing to noKvm,
        AccelProblem.KvmNoAccess to noKvm,
        AccelProblem.FirmwareOff to "Virtualization is off in this computer's BIOS.",
    )

    private fun row(state: AvdState, turnOn: TurnOnStatus = TurnOnStatus.NotAsked) = EmulatorRow(
        Avd("Pixel_9", "Pixel 9", 36, "16", AvdKind.Phone, root.resolve("Pixel_9")), state, 8_804_682_956L, EmulatorPrefs(), turnOn = turnOn,
    )

    private fun failed(what: AccelProblem) = AvdState.Failed(sentences.getValue(what), cold = true, what)

    private var shown by mutableStateOf(row(AvdState.Stopped))
    private val events = mutableListOf<EmulatorEvent>()

    private fun section(row: EmulatorRow, motion: Boolean = true, window: Int = 700, block: SceneDriver.() -> Unit) = onEdt {
        shown = row
        events.clear()
        val d = SceneDriver(ImageComposeScene(window, 600, Density(1f), coroutineContext = endlessAnimationsHeld) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.width(minOf(window - 61, 460).dp)) {
                        EmulatorSection(
                            EmulatorsUiState(sdk = sdk, rows = listOf(shown), installFolder = InstallFolder.Ready(root)),
                            { events += it }, {}, motion = motion, now = { 10_000 },
                        )
                    }
                }
            }
        })
        try {
            d.frames(60)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `the row says the problem in full, with Fix where there is one, and Retry`() {
        for (window in windows) for (motion in listOf(true, false)) for ((what, sentence) in sentences) {
            section(row(failed(what)), motion, window) {
                assertInside(window, sentence, "Retry")
                if (what == AccelProblem.FirmwareOff) assertNull(node("Fix…")) else assertInside(window, "Fix…")
                click("Retry")
                assertEquals(listOf<EmulatorEvent>(EmulatorEvent.Retry("Pixel_9")), events.toList())
            }
        }
    }

    @Test
    fun `Fix asks, and only Turn on sends anything`() = section(row(failed(AccelProblem.WindowsFeatureOff))) {
        click("Fix…")
        frames(60)
        assertNotNull(node(question))
        assertEquals(emptyList(), events.toList())
        click("Turn on")
        assertEquals(listOf<EmulatorEvent>(EmulatorEvent.TurnOnVirtualization("Pixel_9")), events.toList())
        // Done: it starts again.
        shown = row(AvdState.Booting("emulator-5554", com.programmersbox.scrcpyviewer.emulator.BootStage.Starting, 0, cold = true))
        frames(60)
        assertNull(node(question))
        assertNull(node("Fix…"))
        // A later failure doesn't open it by itself.
        shown = row(failed(AccelProblem.WindowsFeatureOff))
        frames(60)
        assertNotNull(node("Fix…"))
        assertNull(node(question))
    }

    @Test
    fun `the row says when only a restart is missing`() {
        for (window in windows) for (motion in listOf(true, false)) {
            section(row(failed(AccelProblem.WindowsFeatureOff), TurnOnStatus.RestartNeeded), motion, window) {
                assertInside(window, restart, "Retry")
                assertNull(node("Fix…"))
                assertNull(node(sentences.getValue(AccelProblem.WindowsFeatureOff)))
            }
        }
    }

    @Test
    fun `the open dialog goes on to the restart while the row loses Fix`() = section(row(failed(AccelProblem.WindowsFeatureOff))) {
        click("Fix…")
        frames(60)
        shown = shown.copy(turnOn = TurnOnStatus.RestartNeeded)
        frames(60)
        assertNull(node("Fix…"))
        assertEquals(2, nodes().count { it.says(restart) }, "the row's and the dialog's")
        click("Close")
        frames(60)
        assertEquals(1, nodes().count { it.says(restart) })
    }

    @Test
    fun `Fix comes in over frames`() {
        for (motion in listOf(true, false)) section(row(AvdState.Stopped), motion) {
            fun line() = need("Change").positionInRoot.y
            val from = line()
            shown = row(failed(AccelProblem.KvmMissing))
            val values = List(90) { frame(); line() }
            if (motion) assertGlides(from, values, "row") else assertTrue(values.last() > from)
        }
    }
}
