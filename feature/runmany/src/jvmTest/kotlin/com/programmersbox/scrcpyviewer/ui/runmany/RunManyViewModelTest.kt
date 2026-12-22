package com.programmersbox.scrcpyviewer.ui.runmany

import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.runmany.FakeJobs
import com.programmersbox.scrcpyviewer.runmany.JobEvent
import com.programmersbox.scrcpyviewer.runmany.PhoneRun
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.runmany.RunManyEngine
import com.programmersbox.scrcpyviewer.runmany.RunManyStore
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.runmany.RunState
import com.programmersbox.scrcpyviewer.runmany.RunTask
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RunManyViewModelTest {
    private val tmp = Files.createTempDirectory("runmany-vm")
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val jobs = FakeJobs()
    private val store = RunManyStore(tmp.resolve("run-many.json"))
    private val actions = ActionStore(tmp.resolve("actions.json"))
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val nav = RunManyNavigation()
    private val telemetry = FakeTelemetry()
    private val packages = object : PhonePackages {
        override suspend fun list(serial: String, includeSystem: Boolean) = listOf("com.a", "com.b")
    }

    /** A ready phone named [name]; with [serialNo] (a Wi-Fi entry's hardware serial) its info has loaded. */
    private fun device(serial: String, name: String = "Model_$serial", tcp: Boolean = false, serialNo: String? = null) =
        Device(serial, DeviceState.Device, "device", name, null, null, tcp, serialNo?.let { DeviceInfo(name, "15", 35, it) })

    private fun TestScope.viewModel(vararg phones: Device): Pair<RunManyViewModel, RunManyEngine> {
        devices.value = phones.toList()
        val engine = RunManyEngine(devices, MutableStateFlow(emptySet()), jobs, backgroundScope, clock = { testScheduler.currentTime })
        return RunManyViewModel(engine, store, actions, settings, nav, packages, telemetry, backgroundScope) to engine
    }

    /** Lets the engine's batched publish through. */
    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(FRAME + 1)
        runCurrent()
    }

    private fun RunManyViewModel.shell(text: String) {
        on(RunManyEvent.SetMode(RunMode.Shell))
        on(RunManyEvent.SetShell(text))
        on(RunManyEvent.Run)
    }

    @Test
    fun requestFromDevicesSetsPicksAndMode() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("B"))
        nav.open(listOf("A"), RunMode.Install)
        assertEquals(setOf("A"), vm.state.value.picks)
        assertEquals(RunMode.Install, vm.state.value.mode)
    }

    @Test
    fun requestDuringRunWaits() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        vm.shell("id")
        settle()
        nav.open(listOf("B"), RunMode.Install)
        assertEquals("Finish or stop this run first", vm.state.value.message)
        assertEquals(setOf("A", "B"), vm.state.value.picks)
        assertEquals(RunMode.Shell, vm.state.value.mode)

        jobs.send("A", JobEvent.Exit(0))
        jobs.send("B", JobEvent.Exit(0))
        settle()
        assertEquals(setOf("B"), vm.state.value.picks)
        assertEquals(RunMode.Install, vm.state.value.mode)
    }

    @Test
    fun useFileSwitchesModeAndFillsTheFileWithoutTouchingPicks() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        val picks = vm.state.value.picks
        val apk = java.nio.file.Files.createTempFile("app", ".apk")
        val file = java.nio.file.Files.createTempFile("note", ".txt")
        try {
            vm.on(RunManyEvent.UseFile(RunMode.Install, apk))
            assertEquals(RunMode.Install, vm.state.value.mode)
            assertEquals(listOf(apk), vm.state.value.apks)
            vm.on(RunManyEvent.UseFile(RunMode.Push, file))
            assertEquals(RunMode.Push, vm.state.value.mode)
            assertEquals(file, vm.state.value.pushSource)
            assertEquals(picks, vm.state.value.picks, "picks stay as they were")
            assertEquals(null, vm.state.value.run, "nothing runs")
        } finally {
            java.nio.file.Files.delete(apk)
            java.nio.file.Files.delete(file)
        }
    }

    @Test
    fun useFileDuringARunIsIgnoredWithAMessage() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        vm.shell("id")
        settle()
        vm.on(RunManyEvent.UseFile(RunMode.Install, java.nio.file.Paths.get("/tmp/app.apk")))
        assertEquals("Finish or stop this run first", vm.state.value.message)
        assertEquals(RunMode.Shell, vm.state.value.mode)
        assertTrue(vm.state.value.apks.isEmpty())
    }

    @Test
    fun newPhonesJoinUnticked() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        devices.value = listOf(device("A"), device("B"))
        assertEquals(listOf("A", "B"), vm.state.value.phones.map { it.key })
        assertEquals(setOf("A"), vm.state.value.picks)
    }

    @Test
    fun shellPrefixInAdbMovesToShell() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Adb))
        vm.on(RunManyEvent.SetAdb("shell ls"))
        vm.on(RunManyEvent.Run)
        val s = vm.state.value
        assertEquals(RunMode.Shell, s.mode)
        assertEquals("ls", s.shellText)
        assertEquals("Moved to the Shell tab.", s.message)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun adbRefusalBlocksRun() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Adb))
        vm.on(RunManyEvent.SetAdb("-s X reboot"))
        assertEquals("Scrcpy Vwr fills in each phone. Leave out -s.", vm.state.value.adbProblem)
        assertFalse(vm.state.value.canRun)
        vm.on(RunManyEvent.SetAdb("  "))
        assertNull(vm.state.value.adbProblem)
        assertFalse(vm.state.value.canRun)
    }

    @Test
    fun riskyAsksFirst() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetShell("reboot"))
        assertTrue(vm.state.value.risky)
        vm.on(RunManyEvent.Run)
        assertIs<Confirm.Risky>(vm.state.value.confirm)
        assertTrue(jobs.started.isEmpty())
        vm.on(RunManyEvent.ConfirmRun)
        assertNull(vm.state.value.confirm)
        assertEquals(listOf("A" to RunTask.Shell("reboot")), jobs.started.toList())
    }

    @Test
    fun confirmRefusesWhenPicksChangedUnderIt() = runTest(UnconfinedTestDispatcher()) {
        val (vm, engine) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetShell("reboot"))
        vm.on(RunManyEvent.Run)
        assertIs<Confirm.Risky>(vm.state.value.confirm)
        nav.open(listOf("B"), null) // a drop or a Devices request replaces the picks
        assertEquals(setOf("B"), engine.picks.value)
        vm.on(RunManyEvent.ConfirmRun)
        assertTrue(jobs.started.isEmpty())
        assertNull(vm.state.value.confirm)
        assertEquals("The picked phones changed. Press Run again.", vm.state.value.message)
    }

    @Test
    fun pickedCountSkipsPhonesThatCannotRun() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetShell("id"))
        assertEquals(2, vm.state.value.pickedCount)
        assertEquals("Run on 2", vm.state.value.runLabel)
        devices.value = listOf(device("A").copy(state = DeviceState.Offline), device("B"))
        assertEquals(setOf("A", "B"), vm.state.value.picks)
        assertEquals(1, vm.state.value.pickedCount)
        assertEquals("Run on 1", vm.state.value.runLabel)
        devices.value = listOf(device("A").copy(state = DeviceState.Offline), device("B").copy(state = DeviceState.Unauthorized))
        assertEquals(0, vm.state.value.pickedCount)
        assertFalse(vm.state.value.canRun)
        assertEquals("Pick phones", vm.state.value.runLabel)
    }

    @Test
    fun cutsWifiAsksForWifiOnly() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(
            device("U", name = "Pixel 8"),
            device("1.2.3.4:5555", name = "Pixel 8", tcp = true, serialNo = "U"),
            device("5.6.7.8:5555", name = "Galaxy A15", tcp = true, serialNo = "G"),
        )
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Action))
        vm.on(RunManyEvent.PickTile("builtin:WiFi"))
        vm.on(RunManyEvent.SetToggleOn(false))
        vm.on(RunManyEvent.Run)
        assertEquals(Confirm.CutsWifi(listOf("Galaxy A15")), vm.state.value.confirm)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun variablesPromptOnce() = runTest(UnconfinedTestDispatcher()) {
        actions.upsert(RunOnceAction(id = "stop", name = "Stop app", command = "am force-stop {pkg}"))
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Action))
        vm.on(RunManyEvent.PickTile("stop"))
        vm.on(RunManyEvent.Run)
        assertNotNull(vm.state.value.variables)
        assertTrue(jobs.started.isEmpty())

        vm.on(RunManyEvent.LoadPackages(includeSystem = false))
        assertEquals(listOf("com.a", "com.b"), vm.state.value.packages)

        vm.on(RunManyEvent.Values(mapOf("pkg" to "com.a")))
        assertNull(vm.state.value.variables)
        val tasks = jobs.started.map { it.second }
        assertEquals(2, tasks.size)
        val task = assertIs<RunTask.Action>(tasks.distinct().single())
        assertTrue("com.a" in task.command && "{pkg}" !in task.command, task.command)
    }

    @Test
    fun runRemembersHistoryAndRecent() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.ScreenShown)
        vm.shell("id")
        assertEquals("id", store.data.value.shellHistory[0])
        jobs.send("A", JobEvent.Exit(0))
        settle()

        vm.on(RunManyEvent.SetMode(RunMode.Action))
        vm.on(RunManyEvent.PickTile("builtin:DarkMode"))
        vm.on(RunManyEvent.Run)
        assertEquals("builtin:DarkMode", store.data.value.recentActions[0])
    }

    @Test
    fun orderPersists() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"))
        vm.on(RunManyEvent.SetOrder(RunOrder.OneByOne))
        assertTrue(settings.settings.value.runManyOneByOne)
        assertEquals(RunOrder.OneByOne, vm.state.value.order)
    }

    @Test
    fun allShownOnlyTouchesFiltered() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("1.2.3.4:5555", tcp = true, serialNo = "W"), device("emulator-5554"))
        vm.on(RunManyEvent.TogglePhone("A"))
        vm.on(RunManyEvent.ToggleLink(Connection.Wifi))
        assertEquals(listOf("W"), vm.state.value.shown.map { it.key })

        vm.on(RunManyEvent.ToggleAllShown)
        assertEquals(setOf("A", "W"), vm.state.value.picks)
        vm.on(RunManyEvent.ToggleAllShown)
        assertEquals(setOf("A"), vm.state.value.picks)
    }

    @Test
    fun groupByOutputLargestFirst() {
        val run = run(phone("a", "15"), phone("b", "14"), phone("c", "15"), phone("d"))
        assertEquals(
            listOf("15" to 2, "14" to 1, "(no output)" to 1),
            groupByOutput(run).map { (line, phones) -> line to phones.size },
        )
    }

    @Test
    fun copyAllLabelsPhones() {
        val run = run(
            phone("p", "15", name = "Pixel 8 Pro", serial = "38251FDJH00ABC"),
            phone("g", "14", name = "Galaxy A15 5G", serial = "R5CX12GDWPZ"),
        )
        assertEquals(
            "== Pixel 8 Pro · 38251FDJH00ABC ==\n15\n== Galaxy A15 5G · R5CX12GDWPZ ==\n14\n",
            copyText(run, null),
        )
        assertEquals("14\n", copyText(run, "g"))
    }

    @Test
    fun telemetryHasNoCommandText() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("SERIAL123"))
        vm.on(RunManyEvent.ScreenShown)
        vm.shell("rm secret")
        vm.on(RunManyEvent.ConfirmRun)
        jobs.send("SERIAL123", JobEvent.Output("secret\n"))
        jobs.send("SERIAL123", JobEvent.Exit(0))
        settle()

        val event = assertIs<TelemetryEvent.RunMany>(telemetry.events.single())
        val values = event.props().values.map { it.toString() }
        assertTrue(values.none { "secret" in it || "SERIAL123" in it }, values.toString())
        assertEquals("shell", event.props()["mode"])
        assertEquals("1-2", event.props()["ok"])

        // A retry or a later publish of the same run sends nothing more.
        settle()
        assertEquals(1, telemetry.events.size)
    }

    @Test
    fun runLabelCopy() = runTest(UnconfinedTestDispatcher()) {
        val (vm, _) = viewModel(device("A"), device("B"), device("C"), device("D"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Shell))
        assertEquals("Run on 4", vm.state.value.runLabel)
        vm.on(RunManyEvent.SetMode(RunMode.Install))
        assertEquals("Install on 4", vm.state.value.runLabel)
        vm.on(RunManyEvent.SetMode(RunMode.Push))
        assertEquals("Push to 4", vm.state.value.runLabel)
        vm.on(RunManyEvent.ToggleAllShown)
        assertEquals("Pick phones", vm.state.value.runLabel)
        assertFalse(vm.state.value.canRun)
    }

    private fun phone(key: String, vararg lines: String, name: String = key, serial: String = key) =
        PhoneRun(key, serial, name, PhoneStatus.Ok, lines.toList(), dropped = false, millis = 0)

    private fun run(vararg phones: PhoneRun) = RunState(1, RunTask.Shell("x"), "adb shell x", RunOrder.AllAtOnce, phones.toList())

    private companion object {
        const val FRAME = 16L
    }

    @Test
    fun macroWithTextLeftOutAsksOnceThenRuns() = runTest(UnconfinedTestDispatcher()) {
        val steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Key(4), com.programmersbox.scrcpyviewer.actions.macros.Type(null))
        actions.upsert(com.programmersbox.scrcpyviewer.actions.StepsAction("m", "Login", steps = steps))
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        vm.on(RunManyEvent.SetMode(RunMode.Action))
        vm.on(RunManyEvent.PickTile("m"))
        vm.on(RunManyEvent.Run)
        assertEquals(MacroTextPrompt("m", "Login", listOf(2)), vm.state.value.macroTexts)
        assertTrue(jobs.started.isEmpty())

        vm.on(RunManyEvent.DismissMacroTexts)
        assertNull(vm.state.value.macroTexts)
        assertTrue(jobs.started.isEmpty(), "cancelling runs nothing")

        vm.on(RunManyEvent.Run)
        vm.on(RunManyEvent.MacroTexts(mapOf(2 to "pw")))
        assertNull(vm.state.value.macroTexts)
        assertEquals(listOf("A", "B"), jobs.startedSerials.sorted())
        val task = assertIs<RunTask.Macro>(jobs.started.map { it.second }.distinct().single())
        assertEquals(mapOf(2 to "pw"), task.texts)
        assertEquals(steps, task.steps)
    }

    @Test
    fun requestPicksTheMacroTile() = runTest(UnconfinedTestDispatcher()) {
        actions.upsert(com.programmersbox.scrcpyviewer.actions.StepsAction("m", "Login", steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Key(4))))
        val (vm, _) = viewModel(device("A"), device("B"))
        vm.on(RunManyEvent.ScreenShown)
        nav.open(listOf("A"), RunMode.Action, actionId = "m")
        settle()
        assertEquals(RunMode.Action, vm.state.value.mode)
        assertEquals("m", vm.state.value.tileId)
        assertEquals(setOf("A"), vm.state.value.picks)
    }
}
