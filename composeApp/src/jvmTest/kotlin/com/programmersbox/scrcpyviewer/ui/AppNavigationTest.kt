package com.programmersbox.scrcpyviewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.ui.actions.ActionsViewModel
import com.programmersbox.scrcpyviewer.ui.actions.ActionsRequest
import com.programmersbox.scrcpyviewer.ui.devices.DevicesViewModel
import com.programmersbox.scrcpyviewer.ui.devices.WifiNotice
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelNavigator
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelRoute
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.navigation.railRoutes
import com.programmersbox.scrcpyviewer.ui.agents.AGENTS_WAITING
import com.programmersbox.scrcpyviewer.ui.agents.AgentsSelection
import com.programmersbox.scrcpyviewer.agent.BoardState
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import com.programmersbox.scrcpyviewer.withFakeAppKoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.koin.compose.viewmodel.koinViewModel
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.adb.DeviceTracker
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.ui.bugreport.CANCELLED_MESSAGE
import com.programmersbox.scrcpyviewer.ui.bugreport.finishedMessage
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportZipDropTarget
import com.programmersbox.scrcpyviewer.ui.devices.DevicesEvent
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.runmany.RunManyViewModel

/** The whole App on a fake adb: switching rail tabs keeps the device selection, the ViewModel and the dragged divider. */
@OptIn(ExperimentalComposeUiApi::class)
class AppNavigationTest {
    @Test
    fun `selection and divider survive switching to Presets and back`() = withFakeAppKoin {
        val navigator = TopLevelNavigator()
        var devicesPanes: ListDetailPanes? = null
        val viewModels = mutableListOf<DevicesViewModel>()
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                val panes = rememberListDetailPanes().also { devicesPanes = it }
                val devicesViewModel = koinViewModel<DevicesViewModel>().also { viewModels += it }
                App(navigator = navigator, devicesPanes = panes, devicesViewModel = devicesViewModel)
            })
            try {
                driver.frames(10)
                val vm = viewModels.first()
                vm.select("39121FDJH004AB")
                driver.frames(5)
                val panes = assertNotNull(devicesPanes)
                val before = assertNotNull(panes.listWidthPx, "two-pane layout at 1280 px")
                // The rail is 80 px wide; the handle is centred in the 16 px gap after the list.
                val handleX = 80f + before + 8f
                driver.drag(fromX = handleX, toX = handleX + 150f, y = 400f)
                val dragged = assertNotNull(panes.listWidthPx)
                assertTrue(dragged > before + 100, "divider moved: $before -> $dragged")
                // The dragged width is kept in dp; the px read-out can differ by rounding once the drag ends.
                val draggedWidth = assertNotNull(panes.listWidth)

                navigator.select(TopLevelRoute.Presets)
                driver.frames(40)
                assertEquals(TopLevelRoute.Presets, navigator.current)
                navigator.select(TopLevelRoute.Devices)
                driver.frames(40)

                assertSame(vm, viewModels.last(), "same ViewModel after switching tabs")
                assertEquals("39121FDJH004AB", vm.selectedSerial.value)
                assertEquals(draggedWidth, panes.listWidth)
                assertTrue(kotlin.math.abs(dragged - assertNotNull(panes.listWidthPx)) <= 1, "laid out at the dragged width")
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `an Actions request from a mirror window selects the Actions tab and opens the action`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val actionsNavigation = koin.get<ActionsNavigation>()
        koin.get<ActionStore>().upsert(RunOnceAction("id", "Reboot", command = "reboot"))
        // Built here, not with koinViewModel(): the test window's ViewModelStore outlives a test's Koin graph.
        val vm = ActionsViewModel(koin.get(), koin.get(), koin.get())
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                App(navigator = navigator, actionsViewModel = vm, actionsNavigation = actionsNavigation)
            })
        }
        try {
            onEdt {
                driver.frames(10)
                assertEquals(TopLevelRoute.Devices, navigator.current)
                actionsNavigation.open("id")
                driver.frames(10)
                assertEquals(TopLevelRoute.Actions, navigator.current)
            }
            // The view model's state is derived on the main (EDT) dispatcher, so it updates once the EDT is free.
            runBlocking { withTimeout(5_000) { vm.state.first { it.selectedId == "id" } } }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    @Test
    fun `Wi-Fi notices and Actions messages show while another tab is up`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val snackbar = SnackbarHostState()
        // Built here, not with koinViewModel(): the test window's ViewModelStore outlives a test's Koin graph.
        val actionsVm = ActionsViewModel(koin.get(), koin.get(), koin.get())
        lateinit var devicesVm: DevicesViewModel
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                devicesVm = koinViewModel<DevicesViewModel>()
                App(navigator = navigator, devicesViewModel = devicesVm, actionsViewModel = actionsVm, snackbar = snackbar)
            })
        }
        try {
            onEdt {
                driver.frames(10)
                navigator.select(TopLevelRoute.Presets)
                driver.frames(40)
                devicesVm.notify(WifiNotice("Connected to Pixel", mirrorSerial = "10.0.0.5:5555"))
                driver.frames(5)
                val shown = snackbar.currentSnackbarData
                assertEquals("Connected to Pixel", shown?.visuals?.message)
                assertEquals("Mirror", shown?.visuals?.actionLabel)
                shown?.dismiss()
                driver.frames(5)
            }
            // Deleting the open action from elsewhere (a mirror tile) says so, even with Actions not showing.
            val store = koin.get<ActionStore>()
            store.upsert(RunOnceAction("gone", "Reboot", command = "reboot"))
            actionsVm.handle(ActionsRequest("gone", false))
            runBlocking { withTimeout(5_000) { actionsVm.state.first { it.selectedId == "gone" } } }
            store.delete("gone")
            runBlocking {
                withTimeout(5_000) {
                    var message: String? = null
                    while (message != "Reboot was deleted") {
                        delay(20)
                        onEdt {
                            driver.frame()
                            message = snackbar.currentSnackbarData?.visuals?.message
                        }
                    }
                }
            }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    @Test
    fun `the Reports rail item sits between Actions and Traces and shows the Bug reports screen`() = withFakeAppKoin {
        assertEquals(
            listOf(
                TopLevelRoute.Devices, TopLevelRoute.Presets, TopLevelRoute.Actions, TopLevelRoute.RunMany, TopLevelRoute.Agents,
                TopLevelRoute.Reports,
                TopLevelRoute.Traces,
                TopLevelRoute.Repros,
                TopLevelRoute.Settings,
            ),
            TopLevelRoute.all,
        )
        assertEquals(TopLevelRoute.all - TopLevelRoute.Agents, railRoutes(agentsShown = false))
        assertEquals(TopLevelRoute.all, railRoutes(agentsShown = true))
        val navigator = TopLevelNavigator()
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator) })
            try {
                driver.frames(10)
                navigator.select(TopLevelRoute.Reports)
                driver.frames(40)
                val texts = driver.texts()
                assertTrue("Bug reports" in texts, "Reports screen in $texts")
                assertTrue("Open file…" in texts, "Open file… in $texts")
            } finally {
                driver.scene.close()
            }
        }
    }

    /** A Run on many view model on [koin]'s graph; built here, as the test window's ViewModelStore outlives a graph. */
    private fun runManyViewModel(koin: org.koin.core.Koin) = RunManyViewModel(
        koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(),
    )

    @Test
    fun `the Run on many rail item sits after Actions and shows the Run on many screen`() = withFakeAppKoin { koin ->
        assertEquals(TopLevelRoute.all.indexOf(TopLevelRoute.Actions) + 1, TopLevelRoute.all.indexOf(TopLevelRoute.RunMany))
        val navigator = TopLevelNavigator()
        val vm = runManyViewModel(koin)
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator, runManyViewModel = vm) })
        }
        try {
            onEdt {
                driver.frames(10)
                val actions = assertNotNull(driver.described("Actions").firstOrNull(), "the Actions item").boundsInRoot
                val runMany = assertNotNull(driver.described("Many").firstOrNull(), "the Run on many item").boundsInRoot
                assertTrue(runMany.top > actions.top, "Run on many under Actions: $actions, $runMany")
                driver.clickDescribed("Many")
                driver.frames(40)
                assertEquals(TopLevelRoute.RunMany, navigator.current)
            }
            // The first open picks every ready phone of the fake adb.
            awaitTrue(driver, "the Run button names the phones") { driver.texts().any { it.startsWith("Run on ") } }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    @Test
    fun `phones sent from Devices select mode open Run on many, and the rail badge counts them while ticked`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val vm = runManyViewModel(koin)
        val nav = koin.get<RunManyNavigation>()
        // Built here too: a view model the test window kept from an earlier test would talk to that test's graph.
        val devicesVm = DevicesViewModel(koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), nav)
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                App(navigator = navigator, devicesViewModel = devicesVm, runManyViewModel = vm, runManyNavigation = nav)
            })
            driver.frames(10)
        }
        try {
            onEdt {
                devicesVm.on(DevicesEvent.StartSelect)
                devicesVm.on(DevicesEvent.SelectAll)
            }
            awaitTrue(driver, "the badge") { driver.described("phones selected").isNotEmpty() || driver.described("phone selected").isNotEmpty() }
            onEdt { devicesVm.on(DevicesEvent.RunOn(RunMode.Shell)) }
            awaitTrue(driver, "Run on many shows") { navigator.current == TopLevelRoute.RunMany }
            awaitTrue(driver, "the badge gone") { driver.described("selected").isEmpty() }
            runBlocking { withTimeout(5_000) { vm.state.first { it.mode == RunMode.Shell && it.picks.isNotEmpty() } } }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    @Test
    fun `dropping an apk on Many fills Install with the file and keeps the picks`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator(TopLevelRoute.RunMany)
        val vm = runManyViewModel(koin)
        val dir = Files.createTempDirectory("drop")
        val apk = dir.resolve("app-debug.apk").also { Files.write(it, byteArrayOf(1)) }
        var target: ReportZipDropTarget? = null
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                App(
                    navigator = navigator, runManyViewModel = vm,
                    dropTarget = { zips, traces, others ->
                        ReportZipDropTarget(zips, traces, others) { filesOf(apk) }.also { target = it }
                    },
                )
            })
        }
        try {
            awaitTrue(driver, "phones are picked") { vm.state.value.picks.isNotEmpty() }
            val picks = vm.state.value.picks
            onEdt {
                driver.frames(10)
                val drop = assertNotNull(target, "the window's drop target")
                drop.onEntered(dragAt(Offset(640f, 400f)))
                driver.frames(40)
                assertTrue(driver.texts().any { it.startsWith("Drop to install on ") }, "the overlay offers to install: ${driver.texts()}")
                assertTrue(drop.onDrop(dragAt(Offset(640f, 400f))), "the drop is taken")
                driver.frames(40)
            }
            val state = runBlocking { withTimeout(5_000) { vm.state.first { it.mode == RunMode.Install && it.apks.isNotEmpty() } } }
            assertEquals(listOf(apk), state.apks)
            assertEquals(picks, state.picks, "the picks stay")
            assertTrue(state.run == null, "nothing runs until Run is pressed")
        } finally {
            onEdt { driver.scene.close() }
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `dropping an apk on Devices does nothing`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val vm = runManyViewModel(koin)
        val dir = Files.createTempDirectory("drop")
        val apk = dir.resolve("app-debug.apk").also { Files.write(it, byteArrayOf(1)) }
        var target: ReportZipDropTarget? = null
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                App(
                    navigator = navigator, runManyViewModel = vm,
                    dropTarget = { zips, traces, others ->
                        ReportZipDropTarget(zips, traces, others) { filesOf(apk) }.also { target = it }
                    },
                )
            })
        }
        try {
            onEdt {
                driver.frames(10)
                val drop = assertNotNull(target, "the window's drop target")
                drop.onEntered(dragAt(Offset(640f, 400f)))
                driver.frames(40)
                assertTrue(driver.texts().none { it.startsWith("Drop to install") }, "no overlay on Devices: ${driver.texts()}")
                drop.onDrop(dragAt(Offset(640f, 400f)))
                driver.frames(40)
                assertEquals(TopLevelRoute.Devices, navigator.current)
                assertTrue(vm.state.value.apks.isEmpty(), "no file reached Many")
            }
        } finally {
            onEdt { driver.scene.close() }
            dir.toFile().deleteRecursively()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun dragAt(position: Offset) = DragAndDropEvent(DragAndDropTransferAction.Copy, null, position)

    @OptIn(ExperimentalComposeUiApi::class)
    private fun filesOf(vararg paths: Path): DragData = object : DragData.FilesList {
        override fun readFiles() = paths.map { it.toUri().toString() }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.textNodes(label: String): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            if (node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.clickDescribed(label: String) {
        fun SemanticsNode.has(): Boolean = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true || children.any { it.has() }
        val nodes = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            nodes += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        val node = assertNotNull(
            nodes.lastOrNull { it.layoutInfo.isPlaced && androidx.compose.ui.semantics.SemanticsActions.OnClick in it.config && it.has() },
            "no $label to click",
        )
        node.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke()
    }

    @Test
    fun `the Traces rail item sits after Reports and shows the Traces screen`() = withFakeAppKoin {
        assertEquals(TopLevelRoute.all.indexOf(TopLevelRoute.Reports) + 1, TopLevelRoute.all.indexOf(TopLevelRoute.Traces))
        val navigator = TopLevelNavigator()
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator) })
            try {
                driver.frames(10)
                assertTrue("Traces" in driver.texts(), "the rail names Traces")
                navigator.select(TopLevelRoute.Traces)
                driver.frames(40)
                val texts = driver.texts()
                assertTrue(com.programmersbox.scrcpyviewer.ui.traces.OpenTraceFileText in texts, "Open file… in $texts")
                assertTrue(com.programmersbox.scrcpyviewer.ui.traces.DropTracesHint in texts, "drop hint in $texts")
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `the Repros rail item sits after Traces and shows the Repros screen`() = withFakeAppKoin {
        assertEquals(TopLevelRoute.all.indexOf(TopLevelRoute.Traces) + 1, TopLevelRoute.all.indexOf(TopLevelRoute.Repros))
        val navigator = TopLevelNavigator()
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator) })
            try {
                driver.frames(10)
                assertTrue("Repros" in driver.texts(), "the rail names Repros")
                navigator.select(TopLevelRoute.Repros)
                driver.frames(40)
                val texts = driver.texts()
                // The list's Open… is an icon at the list's width here; its search field shows the screen is up.
                assertTrue("Search notes and phones" in texts, "the Repros screen in $texts")
            } finally {
                driver.scene.close()
            }
        }
    }

    @Test
    fun `Record trace opens the record dialog from Traces and from the title bar menu, and a landed trace shows in Traces`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val requests = koin.get<com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests>()
        val recordTitle = com.programmersbox.scrcpyviewer.ui.traces.record.RecordTitle
        val recordTrace = com.programmersbox.scrcpyviewer.ui.traces.RecordTraceText
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator) })
            try {
                driver.frames(10)
                navigator.select(TopLevelRoute.Traces)
                driver.frames(40)
                assertTrue(recordTrace in driver.texts(), "Record trace in ${driver.texts()}")
                assertTrue(recordTitle !in driver.texts())
                driver.clickText(recordTrace)
                driver.frames(40)
                assertTrue(recordTitle in driver.texts(), "the record dialog opened: ${driver.texts()}")
            } finally {
                driver.scene.close()
            }
        }
        // The ⋮ menu's "Record trace on" a phone: the dialog opens over whichever screen is up, for that phone.
        val other = TopLevelNavigator()
        val landed = Files.createTempDirectory("landed")
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = other) })
            try {
                driver.frames(10)
                requests.showRecordTraceDialog("39121FDJH004AB")
                driver.frames(40)
                assertTrue(recordTitle in driver.texts(), "the record dialog opened: ${driver.texts()}")
                assertTrue(driver.texts().any { "Pixel 8 Pro" in it }, "for that phone: ${driver.texts()}")
                assertEquals(TopLevelRoute.Devices, other.current, "the screen stays")
                // A trace recorded from another window (a mirror's dialog) lands in Traces.
                val file = landed.resolve("x.perfetto-trace").also { Files.write(it, byteArrayOf(1)) }
                requests.landRecordedTrace(file)
                driver.frames(40)
                assertEquals(TopLevelRoute.Traces, other.current)
            } finally {
                driver.scene.close()
                landed.toFile().deleteRecursively()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.clickText(label: String) {
        fun SemanticsNode.has(): Boolean = config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true || children.any { it.has() }
        val nodes = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            nodes += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        val node = assertNotNull(
            nodes.filter { it.layoutInfo.isPlaced && androidx.compose.ui.semantics.SemanticsActions.OnClick in it.config && it.has() }.lastOrNull(),
            "no $label to click",
        )
        node.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke()
    }

    @Test
    fun `report open errors and failed jobs show as snackbars on any tab`() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val snackbar = SnackbarHostState()
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) { App(navigator = navigator, snackbar = snackbar) })
            driver.frames(10)
        }
        try {
            val missing = Files.createTempDirectory("reports").resolve("gone.zip")
            koin.get<BugReportWindows>().open(missing)
            assertEquals("gone.zip is no longer there.", awaitSnackbar(driver, snackbar) { it.endsWith("no longer there.") })
            onEdt {
                snackbar.currentSnackbarData?.dismiss()
                driver.frames(5)
            }
            // The fake adb can't stream, so the job fails at once as a disconnect.
            val device = koin.get<DeviceTracker>().devices.value.first { it.serial == "39121FDJH004AB" }
            koin.get<BugReportJobs>().start(device)
            awaitSnackbar(driver, snackbar) { it.endsWith("disconnected. The bug report stopped.") }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    @Test
    fun railShowsAgentsOnlyWhileAccessIsOn() = withFakeAppKoin { koin ->
        val navigator = TopLevelNavigator()
        val board = MutableStateFlow(BoardState())
        val selection = AgentsSelection()
        val settings = koin.get<AppSettings>()
        lateinit var driver: SceneDriver
        onEdt {
            driver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                App(navigator = navigator, agentBoardState = board, agentsSelection = selection)
            })
            driver.frames(10)
        }
        try {
            onEdt { assertTrue(driver.described("Agents").isEmpty(), "no Agents item while access is off") }
            settings.update { it.copy(agent = it.agent.copy(enabled = true)) }
            awaitTrue(driver, "the Agents item") { driver.described("Agents").isNotEmpty() }
            onEdt { assertTrue(driver.described(AGENTS_WAITING).isEmpty(), "no badge while nothing asks") }

            // A background question waits: the badge shows until it is answered.
            board.value = BoardState(asking = setOf("R5CX12GDWPZ"))
            awaitTrue(driver, "the badge") { driver.described(AGENTS_WAITING).isNotEmpty() }
            board.value = BoardState()
            awaitTrue(driver, "the badge gone") { driver.described(AGENTS_WAITING).isEmpty() }

            // The notice body: Agents with that phone selected.
            koin.get<MainWindowRequests>().showAgents("R5CX12GDWPZ")
            awaitTrue(driver, "the Agents screen") { navigator.current == TopLevelRoute.Agents }
            assertEquals("R5CX12GDWPZ", selection.pendingSerial)

            // Access off while Agents is up: the item leaves and Devices shows.
            settings.update { it.copy(agent = it.agent.copy(enabled = false)) }
            awaitTrue(driver, "back on Devices") { navigator.current == TopLevelRoute.Devices }
            awaitTrue(driver, "the Agents item gone") { driver.described("Agents").isEmpty() }
        } finally {
            onEdt { driver.scene.close() }
        }
    }

    private fun awaitTrue(driver: SceneDriver, what: String, check: () -> Boolean) = runBlocking {
        try {
            withTimeout(5_000) {
                var ok = false
                while (!ok) {
                    delay(20)
                    onEdt {
                        driver.frames(5)
                        ok = check()
                    }
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("timed out waiting for $what", e)
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.described(label: String): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            if (node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { label in it } == true) out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    @Test
    fun `finished jobs say where the report went or why it failed`() {
        val done = BugReportJob("s", "Galaxy A15 5G", JobState.Done(Path.of("x.zip")))
        assertEquals("Saved to Downloads › Scrcpy Vwr › Bug reports", finishedMessage(done))
        val failed = done.copy(state = JobState.Failed("The phone couldn't make a bug report: x"))
        assertEquals("The phone couldn't make a bug report: x", finishedMessage(failed))
        assertEquals("Bug report cancelled. Nothing was saved.", CANCELLED_MESSAGE)
    }

    private fun awaitSnackbar(driver: SceneDriver, snackbar: SnackbarHostState, match: (String) -> Boolean): String = runBlocking {
        withTimeout(5_000) {
            var message: String? = null
            while (message?.let(match) != true) {
                delay(20)
                onEdt {
                    driver.frame()
                    message = snackbar.currentSnackbarData?.visuals?.message
                }
            }
            message.orEmpty()
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun SceneDriver.texts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    @Test
    fun `open emits a request with the action id and the new flag`() {
        val nav = ActionsNavigation()
        val got = mutableListOf<ActionsRequest>()
        runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { nav.requests.collect { got += it } }
            nav.open("a")
            nav.open(null, new = true)
            nav.open(null)
            job.cancel()
        }
        assertEquals(listOf(ActionsRequest("a", false), ActionsRequest(null, true), ActionsRequest(null, false)), got)
    }

    @Test
    fun `openNew emits a new action request from the template without the banner`() {
        val nav = ActionsNavigation()
        val got = mutableListOf<ActionsRequest>()
        val t = com.programmersbox.scrcpyviewer.actions.ActionTemplates.all.first()
        runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { nav.requests.collect { got += it } }
            nav.openNew(t)
            job.cancel()
        }
        assertEquals(listOf(ActionsRequest(null, new = true, template = t, banner = false)), got)
    }
}
