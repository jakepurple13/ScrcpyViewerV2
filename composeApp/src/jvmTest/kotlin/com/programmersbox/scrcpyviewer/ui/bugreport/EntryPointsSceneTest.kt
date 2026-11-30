package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.bugreport.BUG_REPORT_SDK_REASON
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.devices.DevicesUiState
import com.programmersbox.scrcpyviewer.ui.devices.SimpleDevicePane
import com.programmersbox.scrcpyviewer.ui.mirror.ActionsTabContent
import com.programmersbox.scrcpyviewer.ui.mirror.BugReportTileController
import com.programmersbox.scrcpyviewer.ui.mirror.BugReportTileState
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionEvent
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsUiState
import com.programmersbox.scrcpyviewer.ui.mirror.bugReportTile
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The places a bug report starts from: the device detail button, the mirror Actions tile, the main title bar's ⋮
 * menu and ⌘⇧O, and a dropped `.zip`. Motion is passed explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class EntryPointsSceneTest {
    private fun device(serial: String, sdk: Int?, state: DeviceState = DeviceState.Device, model: String = "Galaxy A15 5G") = Device(
        serial, state, state.name.lowercase(), model, null, null, isTcp = false,
        info = sdk?.let { DeviceInfo(model, "14", it) },
    )

    private fun scene(width: Int = 520, height: Int = 800, content: @Composable () -> Unit, block: SceneDriver.() -> Unit) = onEdt {
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface(Modifier.fillMaxSize()) { content() }
                }
            }
        })
        try {
            d.frames(30)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.holds(label: String): Boolean = label in texts() || children.any { it.holds(label) }
    private fun SceneDriver.texts() = nodes().flatMap { it.texts() }

    /** The clickable node holding [label]. */
    private fun SceneDriver.clickable(label: String): SemanticsNode =
        assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.holds(label) }, "no $label to click in ${texts()}")

    private fun SceneDriver.click(label: String) {
        clickable(label).config[SemanticsActions.OnClick].action?.invoke()
        frames(10)
    }

    private fun SemanticsNode.enabled() = SemanticsProperties.Disabled !in config

    // A. Device detail

    private fun detail(dev: Device, jobs: Map<String, BugReportJob> = emptyMap(), taken: MutableList<String> = mutableListOf()) = @Composable {
        SimpleDevicePane(
            DevicesUiState(devices = listOf(dev), selectedSerial = dev.serial, canMirror = true),
            onPreset = {}, onMirror = {}, onConnectWifi = {}, onAdvanced = {}, onBack = null,
            reportJob = jobs[dev.serial], onTakeBugReport = { taken += it },
        )
    }

    @Test
    fun `device detail takes a bug report on Android 14`() {
        val taken = mutableListOf<String>()
        scene(content = detail(device("R5CX", 34), taken = taken)) {
            val button = clickable("Take bug report")
            assertTrue(button.enabled(), "enabled for SDK 34")
            assertFalse(BUG_REPORT_SDK_REASON in texts())
            click("Take bug report")
            assertEquals(listOf("R5CX"), taken)
        }
    }

    @Test
    fun `device detail turns the button off on Android 6 and says why`() {
        scene(content = detail(device("OLD", 23))) {
            assertFalse(clickable("Take bug report").enabled(), "disabled for SDK 23")
            assertTrue(BUG_REPORT_SDK_REASON in texts(), "reason shown, texts ${texts()}")
        }
    }

    @Test
    fun `the device detail button fits at every width`() {
        for (width in listOf(360, 520, 700, 1000)) {
            scene(width = width, content = detail(device("OLD", 23))) {
                for (label in listOf("Take bug report", BUG_REPORT_SDK_REASON)) {
                    val b = assertNotNull(nodes().firstOrNull { label in it.texts() }, "$label at $width").boundsInRoot
                    assertTrue(b.left >= 0f && b.right <= width, "$label inside the $width window: $b")
                    assertTrue(b.width >= 40f, "$label not squeezed at $width: $b")
                }
            }
        }
    }

    @Test
    fun `the title bar menu button stays in a 360 window`() {
        scene(width = 360, content = {
            androidx.compose.foundation.layout.Row(Modifier.width(344.dp)) {
                androidx.compose.material3.Text("Scrcpy Vwr", Modifier.weight(1f))
                MainMenuButton(listOf(device("R5CX", 34)), {}, {}, {}, isMac = true)
            }
        }) {
            val more = assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Menu") == true })
            assertTrue(more.boundsInRoot.right <= 360f, "${more.boundsInRoot}")
        }
    }

    @Test
    fun `device detail shows the running job's step`() {
        val jobs = mapOf("R5CX" to BugReportJob("R5CX", "Galaxy A15 5G", JobState.Collecting(0.42f)))
        scene(content = detail(device("R5CX", 34), jobs)) {
            assertTrue("Collecting · 42%" in texts(), "texts ${texts()}")
        }
    }

    // B. Mirror Actions tile

    private fun tiles(state: QuickActionsUiState, events: MutableList<QuickActionEvent>) = @Composable {
        Box(Modifier.width(360.dp)) { ActionsTabContent(state, { events += it }, columns = 3) }
    }

    @Test
    fun `the Bug report tile follows Developer options and sends TakeBugReport`() {
        val events = mutableListOf<QuickActionEvent>()
        scene(content = tiles(QuickActionsUiState(enabled = true), events)) {
            val dev = nodes().first { "Developer options" in it.texts() }.positionInRoot
            val bug = nodes().first { "Bug report" in it.texts() }.positionInRoot
            val reboot = nodes().first { "Reboot" in it.texts() }.positionInRoot
            fun order(p: Offset) = p.y * 10_000 + p.x
            assertTrue(order(dev) < order(bug) && order(bug) < order(reboot), "Developer options, Bug report, Reboot: $dev $bug $reboot")
            assertTrue("Take one" in texts())
            click("Bug report")
            assertEquals(listOf<QuickActionEvent>(QuickActionEvent.TakeBugReport), events)
        }
    }

    @Test
    fun `the Bug report tile reads the job's step`() {
        val state = QuickActionsUiState(enabled = true, bugReport = BugReportTileState(stateLine = "Collecting · 42%", progress = 0.42f, running = true))
        scene(content = tiles(state, mutableListOf())) {
            assertTrue("Collecting · 42%" in texts(), "texts ${texts()}")
        }
    }

    @Test
    fun `tile state lines`() {
        fun job(state: JobState) = BugReportJob("S", "Pixel", state)
        assertEquals(BugReportTileState(), bugReportTile(null, 34, failure = null, opened = false))
        assertEquals("Collecting · 42%", bugReportTile(job(JobState.Collecting(0.42f)), 34, null, false).stateLine)
        assertEquals(0.42f, bugReportTile(job(JobState.Collecting(0.42f)), 34, null, false).progress)
        assertEquals("Collecting…", bugReportTile(job(JobState.Collecting(null)), 34, null, false).stateLine)
        assertEquals("Copying…", bugReportTile(job(JobState.Copying(10)), 34, null, false).stateLine)
        val opened = bugReportTile(null, 34, null, opened = true)
        assertEquals("Opened", opened.stateLine)
        val failed = bugReportTile(null, 34, failure = "Pixel disconnected. The bug report stopped.", opened = false)
        assertEquals("Failed", failed.stateLine)
        assertEquals("Pixel disconnected. The bug report stopped.", failed.tooltip)
        val old = bugReportTile(null, 23, null, false)
        assertEquals(BUG_REPORT_SDK_REASON, old.tooltip)
        assertFalse(old.enabled)
        // A running job wins over an old failure.
        assertTrue(bugReportTile(job(JobState.Collecting(0.1f)), 34, "old", false).running)
    }

    @Test
    fun `the tile shows Opened for a second and a half, and a failure it started as a toast`() = runTest {
        val finished = MutableSharedFlow<BugReportJob>(extraBufferCapacity = 4)
        val toasts = mutableListOf<String>()
        val phone = device("S", 34)
        var result: StartResult = StartResult.Started
        val tile = BugReportTileController("S", start = { result }, finished = finished, device = { phone }, notify = { toasts += it })
        val watcher = launch { tile.watch() }
        runCurrent()
        finished.emit(BugReportJob("S", "Pixel", JobState.Done(Paths.get("a.zip"))))
        runCurrent()
        assertTrue(tile.opened)
        advanceTimeBy(1_400)
        assertTrue(tile.opened)
        advanceTimeBy(200)
        assertFalse(tile.opened)

        // A job this tile didn't start: its failure shows on the tile, but no toast.
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("elsewhere")))
        runCurrent()
        assertEquals("elsewhere", tile.failure)
        assertEquals(emptyList(), toasts)

        tile.take()
        assertNull(tile.failure, "a new job clears the failure")
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("Pixel disconnected. The bug report stopped.")))
        runCurrent()
        assertEquals(listOf("Pixel disconnected. The bug report stopped."), toasts)

        result = StartResult.Refused("A bug report is already running on Pixel")
        tile.take()
        assertEquals("A bug report is already running on Pixel", toasts.last())
        // Other devices' jobs are not this tile's.
        finished.emit(BugReportJob("OTHER", "Tab", JobState.Failed("x")))
        runCurrent()
        assertEquals("Pixel disconnected. The bug report stopped.", tile.failure)
        watcher.cancel()
    }

    // C. Title bar menu and ⌘⇧O

    @Test
    fun `the title bar menu lists connected devices`() {
        val devices = listOf(
            device("R5CX", 34),
            device("EMU", 35, model = "Pixel 8"),
            device("LOCK", null, DeviceState.Unauthorized, model = "Locked"),
        )
        val taken = mutableListOf<String>()
        var settings = 0
        var opens = 0
        scene(content = {
            MainMenuButton(devices, onOpenReport = { opens++ }, onTakeReport = { taken += it.serial }, onSettings = { settings++ }, isMac = true)
        }) {
            val more = assertNotNull(
                nodes().lastOrNull { n -> SemanticsActions.OnClick in n.config && n.children.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Menu") == true } },
                "no ⋮ button",
            )
            more.config[SemanticsActions.OnClick].action?.invoke()
            frames(20)
            val t = texts()
            assertTrue("Open bug report…" in t && "⌘⇧O" in t, "texts $t")
            assertTrue("Take bug report on" in t)
            assertTrue("Galaxy A15 5G" in t && "Pixel 8" in t, "connected devices listed: $t")
            assertFalse("Locked" in t, "an unauthorized phone is not listed")
            assertTrue("Settings…" in t)
            click("Pixel 8")
            assertEquals(listOf("EMU"), taken)
        }
    }

    @Test
    fun `the shortcut is Cmd Shift O on macOS and Ctrl Shift O elsewhere`() {
        assertEquals("⌘⇧O", openReportShortcutLabel(isMac = true))
        assertEquals("Ctrl+Shift+O", openReportShortcutLabel(isMac = false))
        fun key(meta: Boolean = false, ctrl: Boolean = false, shift: Boolean = true, k: Key = Key.O) =
            KeyEvent(k, KeyEventType.KeyDown, isMetaPressed = meta, isCtrlPressed = ctrl, isShiftPressed = shift)
        assertTrue(isOpenReportKey(key(meta = true), isMac = true))
        assertFalse(isOpenReportKey(key(ctrl = true), isMac = true))
        assertFalse(isOpenReportKey(key(meta = true, shift = false), isMac = true))
        assertTrue(isOpenReportKey(key(ctrl = true), isMac = false))
        assertFalse(isOpenReportKey(key(meta = true), isMac = false))
        assertFalse(isOpenReportKey(key(ctrl = true, k = Key.P), isMac = false))
    }

    // Drag and drop

    private fun dropEvent() = DragAndDropEvent(DragAndDropTransferAction.Copy, null, Offset.Zero)

    private fun filesOf(vararg paths: Path): DragData = object : DragData.FilesList {
        override fun readFiles() = paths.map { it.toUri().toString() }
    }

    @Test
    fun `dropping a zip on the main window opens it`() {
        val opened = mutableListOf<Path>()
        val zip = Paths.get("/tmp/x.zip").toAbsolutePath()
        val target = ReportZipDropTarget({ opened += it }) { filesOf(zip, Paths.get("/tmp/notes.txt").toAbsolutePath()) }
        assertTrue(target.accepts(dropEvent()))
        target.onEntered(dropEvent())
        assertEquals(ReportDropHint(DROP_REPORT_LABEL, allowed = true), target.hint)
        assertTrue(target.onDrop(dropEvent()))
        assertEquals(listOf(zip), opened)
        assertNull(target.hint, "the overlay goes with the drop")
    }

    @Test
    fun `a drop without a zip opens nothing`() {
        val opened = mutableListOf<Path>()
        val target = ReportZipDropTarget({ opened += it }) { filesOf(Paths.get("/tmp/notes.txt").toAbsolutePath()) }
        target.onEntered(dropEvent())
        assertEquals(false, target.hint?.allowed)
        assertFalse(target.onDrop(dropEvent()))
        assertEquals(emptyList(), opened)
        val text = object : DragData.Text {
            override val bestMimeType = "text/plain"
            override fun readText() = "hello"
        }
        assertFalse(ReportZipDropTarget({ opened += it }) { text }.accepts(dropEvent()))
    }
}
