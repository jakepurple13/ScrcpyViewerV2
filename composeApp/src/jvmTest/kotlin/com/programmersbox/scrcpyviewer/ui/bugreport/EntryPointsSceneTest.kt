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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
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
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalBarProbe
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.devices.DevicesUiState
import com.programmersbox.scrcpyviewer.ui.devices.SimpleDevicePane
import com.programmersbox.scrcpyviewer.ui.mirror.ActionsTabContent
import com.programmersbox.scrcpyviewer.ui.mirror.BugReportTileController
import com.programmersbox.scrcpyviewer.ui.mirror.BugReportTileState
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionEvent
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsUiState
import com.programmersbox.scrcpyviewer.ui.mirror.bugReportTile
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorUiState
import com.programmersbox.scrcpyviewer.ui.mirror.StatusLine
import com.programmersbox.scrcpyviewer.ui.mirror.StatusReadouts
import com.programmersbox.scrcpyviewer.ui.mirror.TraceTileState
import com.programmersbox.scrcpyviewer.ui.mirror.traceRecordingLabel
import com.programmersbox.scrcpyviewer.ui.mirror.traceTile
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.traces.record.RECORD_TRACE_LABEL
import com.programmersbox.scrcpyviewer.ui.traces.record.TRACE_NEEDS_ANDROID_9
import com.programmersbox.scrcpyviewer.ui.mirror.files.shortcutLabel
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
    fun `the button's measuring copy in a bar draws the plain icon, no animated ring`() {
        val running = BugReportJob("R5CX", "Galaxy A15 5G", JobState.Collecting(0.4f))
        fun SceneDriver.rings() = nodes().filter { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }
        for (probe in listOf(false, true)) {
            scene(content = {
                CompositionLocalProvider(LocalBarProbe provides probe) {
                    TakeBugReportButton(device("R5CX", 34), running, onClick = {})
                }
            }) {
                if (probe) {
                    assertTrue(rings().isEmpty(), "a bar's measuring copy runs no ring animation")
                } else {
                    assertEquals(1, rings().size, "the shown button has its ring")
                }
                assertNotNull(nodes().firstOrNull { "Collecting · 40%" in it.texts() }, "same label either way: ${texts()}")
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
    fun `the main window leaves the failures of tile and tray jobs to them`() {
        val failed = BugReportJob("S", "Pixel", JobState.Failed("Pixel disconnected. The bug report stopped."))
        assertEquals("Pixel disconnected. The bug report stopped.", finishedMessage(failed))
        assertNull(finishedMessage(failed.copy(origin = ReportOrigin.MirrorTile)))
        assertNull(finishedMessage(failed.copy(origin = ReportOrigin.Tray)))
        // Where a report was saved is said whoever started it.
        assertEquals(SAVED_MESSAGE, finishedMessage(failed.copy(state = JobState.Done(Paths.get("a.zip")), origin = ReportOrigin.Tray)))
    }

    @Test
    fun `the tile shows Opened for a second and a half, and a failure it started as a toast`() = runTest {
        val finished = MutableSharedFlow<BugReportJob>(extraBufferCapacity = 4)
        val toasts = mutableListOf<String>()
        val phone = device("S", 34)
        var result: StartResult = StartResult.Started
        val origins = mutableListOf<ReportOrigin>()
        val tile = BugReportTileController(
            "S", start = { _, origin -> origins += origin; result }, finished = finished, device = { phone }, notify = { toasts += it },
        )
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
        assertEquals(listOf(ReportOrigin.MirrorTile), origins)
        assertNull(tile.failure, "a new job clears the failure")
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("Pixel disconnected. The bug report stopped."), ReportOrigin.MirrorTile))
        runCurrent()
        assertEquals(listOf("Pixel disconnected. The bug report stopped."), toasts)

        // A tile job that was cancelled is never emitted; a later job started in the main window fails: no toast.
        tile.take()
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("later"), ReportOrigin.MainWindow))
        runCurrent()
        assertEquals(listOf("Pixel disconnected. The bug report stopped."), toasts)
        assertEquals("later", tile.failure)
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("Pixel disconnected. The bug report stopped."), ReportOrigin.MirrorTile))
        runCurrent()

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
            assertTrue("Open bug report…" in t && "⇧⌘O" in t, "texts $t")
            assertTrue("Take bug report on" in t)
            assertTrue("Galaxy A15 5G" in t && "Pixel 8" in t, "connected devices listed: $t")
            assertFalse("Locked" in t, "an unauthorized phone is not listed")
            assertTrue("Settings…" in t)
            click("Pixel 8")
            assertEquals(listOf("EMU"), taken)
        }
    }

    @Test
    fun `Open repro… shows only when the app can open repros`() {
        var repros = 0
        for (withRepro in listOf(true, false)) scene(content = {
            MainMenuButton(emptyList(), {}, {}, {}, isMac = true, onOpenRepro = if (withRepro) ({ repros++ }) else null)
        }) {
            val more = assertNotNull(
                nodes().lastOrNull { n -> SemanticsActions.OnClick in n.config && n.children.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Menu") == true } },
                "no ⋮ button",
            )
            more.config[SemanticsActions.OnClick].action?.invoke()
            frames(20)
            assertEquals(withRepro, "Open repro…" in texts(), texts().toString())
            if (withRepro) click("Open repro…")
        }
        assertEquals(1, repros)
    }

    @Test
    fun `the main title wraps its name, so a centring bar keeps it centred on Linux`() {
        // Nucleus places the title slot centred on Linux only when it is narrower than the bar (TitleBarLayoutPolicy:
        // a centre child wider than the room left by the window controls is not placed at all). The ⋮ is in the bar's
        // end slot, so the title slot is just the name, as before. On Windows the slot also holds the app icon before
        // the name, so the whole slot (tagged below) is what the bar centres, not the name alone.
        scene(width = 800, content = {
            Box(Modifier.width(800.dp), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                Box(Modifier.testTag("title")) { com.programmersbox.scrcpyviewer.MainTitle() }
            }
        }) {
            val name = assertNotNull(nodes().firstOrNull { it.texts().any { t -> t.startsWith("Scrcpy Vwr") } }, "texts ${texts()}")
            val slot = assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "title" }).boundsInRoot
            val b = name.boundsInRoot
            assertTrue(slot.width < 400f, "the title is as wide as its content: $slot")
            assertTrue(b.left >= slot.left - 0.5f && b.right <= slot.right + 0.5f, "the name is inside the title: $b in $slot")
            assertEquals(slot.right, b.right, 1f, "nothing after the name: the ⋮ is not in the title")
            assertEquals(400f, slot.center.x, 1f, "the title's centre is the row's centre")
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Menu") == true })
        }
    }

    @Test
    fun `the shortcut is Shift Cmd O on macOS and Ctrl Shift O elsewhere`() {
        // The app's menu label helper, as the Files menus use it.
        assertEquals("⇧⌘O", shortcutLabel("O", isMac = true, shift = true))
        assertEquals("Ctrl+Shift+O", shortcutLabel("O", isMac = false, shift = true))
        var label = ""
        onEdt {
            val d = SceneDriver(ImageComposeScene(400, 400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        MainMenuButton(emptyList(), {}, {}, {}, isMac = false)
                    }
                }
            })
            try {
                d.frames(5)
                d.nodes().first { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action?.invoke()
                d.frames(20)
                label = d.texts().first { it.startsWith("Ctrl") }
            } finally {
                d.scene.close()
            }
        }
        assertEquals("Ctrl+Shift+O", label, "the menu shows the Windows / Linux label off macOS")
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

    @Test
    fun `the main window takes trace files too`() {
        val zips = mutableListOf<Path>()
        val traces = mutableListOf<Path>()
        val trace = Paths.get("/tmp/a.perfetto-trace").toAbsolutePath()
        val notes = Paths.get("/tmp/notes.txt").toAbsolutePath()
        val target = ReportZipDropTarget({ zips += it }, { traces += it }) { filesOf(trace, notes) }
        target.onEntered(dropEvent())
        assertEquals(ReportDropHint(DROP_TRACE_LABEL, allowed = true), target.hint)
        assertTrue(target.onDrop(dropEvent()))
        assertEquals(listOf(trace), traces)
        assertEquals(emptyList(), zips)

        val neither = ReportZipDropTarget({ zips += it }, { traces += it }) { filesOf(notes) }
        neither.onEntered(dropEvent())
        assertEquals(ReportDropHint(DROP_NOT_A_REPORT_OR_TRACE_LABEL, allowed = false), neither.hint)
        assertFalse(neither.onDrop(dropEvent()))
    }

    @Test
    fun `files that are neither a report nor a trace go to the other drop, which shows its own overlay`() {
        val zips = mutableListOf<Path>()
        val taken = mutableListOf<List<Path>>()
        var tracked = 0
        var cleared = 0
        val others = object : OtherFilesDrop {
            override fun track(paths: List<Path>, position: Offset?): Boolean { tracked++; return true }
            override fun clear() { cleared++ }
            override fun drop(paths: List<Path>, position: Offset?): Boolean { taken += paths; return true }
        }
        val apk = Paths.get("/tmp/app.apk").toAbsolutePath()
        val target = ReportZipDropTarget({ zips += it }, {}, others) { filesOf(apk) }
        target.onEntered(dropEvent())
        assertNull(target.hint, "no report overlay over the other one")
        target.onMoved(dropEvent())
        assertEquals(2, tracked, "moves follow the pointer")
        assertTrue(target.onDrop(dropEvent()))
        assertEquals(listOf(listOf(apk)), taken)
        // A report .zip still opens as a report.
        val zip = Paths.get("/tmp/x.zip").toAbsolutePath()
        val withZip = ReportZipDropTarget({ zips += it }, {}, others) { filesOf(zip, apk) }
        withZip.onEntered(dropEvent())
        assertEquals(ReportDropHint(DROP_REPORT_LABEL, allowed = true), withZip.hint)
        assertTrue(withZip.onDrop(dropEvent()))
        assertEquals(listOf(zip), zips)
        assertEquals(1, taken.size, "the other drop got nothing more")
        assertTrue(cleared > 0)
    }

    // D. Record trace: the device detail, the ⋮ menu, the mirror Actions tile and its status line.

    private fun traceDetail(dev: Device, recorded: MutableList<String>, job: TraceRecordJob? = null) = @Composable {
        SimpleDevicePane(
            DevicesUiState(devices = listOf(dev), selectedSerial = dev.serial, canMirror = true),
            onPreset = {}, onMirror = {}, onConnectWifi = {}, onAdvanced = {}, onBack = null,
            onTakeBugReport = {}, traceJob = job, onRecordTrace = { recorded += it },
        )
    }

    @Test
    fun devicePaneRecordTraceOpensDialogForThatPhone() {
        val recorded = mutableListOf<String>()
        for (width in listOf(360, 520, 700, 1000)) scene(width = width, content = traceDetail(device("R5CX", 34), recorded)) {
            val record = clickable(RECORD_TRACE_LABEL)
            assertTrue(record.enabled())
            val bug = clickable(TAKE_BUG_REPORT_LABEL).boundsInRoot
            assertTrue(record.boundsInRoot.top >= bug.bottom, "beside (under) Take bug report: ${record.boundsInRoot} vs $bug")
            assertTrue(record.boundsInRoot.left >= 0f && record.boundsInRoot.right <= width, "inside the $width window")
            click(RECORD_TRACE_LABEL)
        }
        assertEquals(List(4) { "R5CX" }, recorded)
        // Android 8: off, with the reason.
        scene(content = traceDetail(device("OLD", 27), recorded)) {
            assertFalse(clickable(RECORD_TRACE_LABEL).enabled())
            assertTrue(TRACE_NEEDS_ANDROID_9 in texts(), "reason shown: ${texts()}")
        }
        // While it records, the button shows the step and opens the running dialog again.
        val job = TraceRecordJob("R5CX", "Galaxy A15 5G", TraceRecordOptions(), RecordState.Recording(7_000, 10_000, null), 0)
        scene(content = traceDetail(device("R5CX", 34), recorded, job)) {
            assertTrue("Recording 0:07" in texts(), "texts ${texts()}")
            click("Recording 0:07")
            assertEquals("R5CX", recorded.last())
        }
    }

    @Test
    fun mainMenuListsRecordTraceOnEachDevice() {
        val devices = listOf(
            device("R5CX", 34),
            device("EMU", 35, model = "Pixel 8"),
            device("OLD", 27, model = "Nexus 5X"),
            device("LOCK", null, DeviceState.Unauthorized, model = "Locked"),
        )
        val recorded = mutableListOf<String>()
        val taken = mutableListOf<String>()
        scene(content = {
            MainMenuButton(devices, onOpenReport = {}, onTakeReport = { taken += it.serial }, onSettings = {}, onRecordTrace = { recorded += it.serial }, isMac = true)
        }) {
            nodes().last { n -> SemanticsActions.OnClick in n.config && n.children.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Menu") == true } }
                .config[SemanticsActions.OnClick].action?.invoke()
            frames(20)
            val t = texts()
            assertTrue("Record trace on" in t, "texts $t")
            fun top(label: String) = nodes().first { label in it.texts() }.boundsInRoot.top
            assertTrue(top("Take bug report on") < top("Record trace on") && top("Record trace on") < top("Settings…"), "after the bug report items")
            // Each connected device under Record trace on; the unauthorized one is not listed.
            val items = nodes().filter { SemanticsActions.OnClick in it.config && it.boundsInRoot.top > top("Record trace on") && it.boundsInRoot.bottom < top("Settings…") }
            assertEquals(3, items.size, "one item per connected device")
            val old = items.first { it.holds("Nexus 5X") }
            assertFalse(old.enabled(), "Android 8 is off")
            assertTrue(old.holds(TRACE_NEEDS_ANDROID_9), "with the reason")
            assertTrue(items.filter { it !== old }.all { it.enabled() })
            items.first { it.holds("Pixel 8") }.config[SemanticsActions.OnClick].action?.invoke()
            frames(10)
            assertEquals(listOf("EMU"), recorded)
            assertEquals(emptyList(), taken)
        }
    }

    @Test
    fun `the Record trace tile follows Bug report and sends RecordTrace`() {
        val events = mutableListOf<QuickActionEvent>()
        scene(content = tiles(QuickActionsUiState(enabled = true), events)) {
            fun order(label: String) = nodes().first { label in it.texts() }.positionInRoot.let { it.y * 10_000 + it.x }
            assertTrue(order("Bug report") < order(RECORD_TRACE_LABEL) && order(RECORD_TRACE_LABEL) < order("Reboot"))
            assertTrue("Record one" in texts(), "texts ${texts()}")
            click(RECORD_TRACE_LABEL)
            assertEquals(listOf<QuickActionEvent>(QuickActionEvent.RecordTrace), events)
        }
        // Recording: the step on the tile, and a tap opens the running dialog again.
        val running = QuickActionsUiState(enabled = true, trace = traceTile(TraceRecordJob("S", "Pixel", TraceRecordOptions(), RecordState.Recording(7_000, 10_000, null), 0), 34))
        events.clear()
        scene(content = tiles(running, events)) {
            assertTrue("Recording 0:07" in texts(), "texts ${texts()}")
            click(RECORD_TRACE_LABEL)
            assertEquals(listOf<QuickActionEvent>(QuickActionEvent.RecordTrace), events)
        }
        val old = traceTile(null, 27)
        assertFalse(old.enabled)
        assertEquals(TRACE_NEEDS_ANDROID_9, old.tooltip)
        assertEquals(TraceTileState(), traceTile(null, 34))
        assertEquals("Copying…", traceTile(TraceRecordJob("S", "Pixel", TraceRecordOptions(), RecordState.Copying(1, 2), 0), 34).stateLine)
    }

    @Test
    fun mirrorShowsRecordingLabelWhileRecording() {
        fun job(state: RecordState) = TraceRecordJob("S", "Pixel", TraceRecordOptions(), state, 0)
        assertEquals("Recording trace 0:12", traceRecordingLabel(job(RecordState.Recording(12_400, 30_000, null))))
        assertEquals("Recording trace 1:05", traceRecordingLabel(job(RecordState.Recording(65_000, 600_000, null))))
        assertNull(traceRecordingLabel(job(RecordState.Copying(null, null))))
        assertNull(traceRecordingLabel(null))
        var error = androidx.compose.ui.graphics.Color.Unspecified
        // 344: the mirror window's minimum width.
        for (width in listOf(344, 360, 520, 700, 1000)) {
            for (screenRecording in listOf(false, true)) {
                val trace = androidx.compose.runtime.mutableStateOf<String?>("Recording trace 0:12")
                val readouts = StatusReadouts(
                    androidx.compose.runtime.mutableStateOf(60.0),
                    androidx.compose.runtime.mutableStateOf(if (screenRecording) "● REC 00:05" else null),
                    trace,
                )
                scene(width = width, content = {
                    error = androidx.compose.material3.MaterialTheme.colorScheme.error
                    Box(Modifier.width(width.dp)) {
                        StatusLine(MirrorUiState("Pixel", "Android 15 · USB", com.programmersbox.scrcpyviewer.scrcpy.SessionStatus.Running, frameSize = androidx.compose.ui.unit.IntSize(1080, 2340)), readouts)
                    }
                }) {
                    val label = assertNotNull(nodes().firstOrNull { "Recording trace 0:12" in it.texts() }, "$width: label in ${texts()}")
                    assertTrue(label.boundsInRoot.left >= 0f && label.boundsInRoot.right <= width, "$width: inside: ${label.boundsInRoot}")
                    assertTrue(label.boundsInRoot.width >= 40f, "$width: not squeezed: ${label.boundsInRoot}")
                    val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    assertEquals(error, layouts.single().layoutInput.style.color, "$width: red")
                    assertFalse(layouts.single().isLineEllipsized(0), "$width: whole")
                    if (screenRecording) {
                        val recNode = nodes().first { "● REC 00:05" in it.texts() }
                        val rec = recNode.boundsInRoot
                        assertTrue(rec.right <= label.boundsInRoot.left, "$width: the screen recording label first, then the trace's")
                        assertTrue(rec.left >= 0f && rec.width >= 40f, "$width: REC inside, not squeezed: $rec")
                        val recLayouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                        recNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(recLayouts)
                        assertEquals(error, recLayouts.single().layoutInput.style.color, "$width: REC red")
                        assertFalse(recLayouts.single().isLineEllipsized(0), "$width: REC whole")
                    }
                    // The job ends: the label goes.
                    trace.value = null
                    frames(5)
                    assertTrue(nodes().none { "Recording trace 0:12" in it.texts() }, "$width: gone after recording")
                }
            }
        }
    }
}
