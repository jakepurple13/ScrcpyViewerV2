package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RunManyEngineTest {
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val hidden = MutableStateFlow<Set<String>>(emptySet())
    private val jobs = FakeJobs()

    private fun device(serial: String, state: DeviceState = DeviceState.Device, tcp: Boolean = false, serialNo: String? = null) =
        Device(serial, state, state.name.lowercase(), "Model_$serial", null, null, tcp, serialNo?.let { DeviceInfo("M", "15", 35, it) })

    private fun TestScope.engine(vararg serials: String): RunManyEngine {
        devices.value = serials.map { device(it) }
        return RunManyEngine(devices, hidden, jobs, backgroundScope, clock = { testScheduler.currentTime })
    }

    /** Runs what is due, then lets one batched publish through. */
    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(FRAME + 1)
        runCurrent()
    }

    private fun RunManyEngine.status(key: String) = run.value!!.phones.single { it.key == key }.status

    @Test
    fun openPicksAllReadyOnce() = runTest {
        devices.value = listOf(device("a"), device("b"), device("c", DeviceState.Unauthorized))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        engine.open()
        assertEquals(setOf("a", "b"), engine.picks.value)
        engine.setPicked(setOf("a"))
        engine.open()
        assertEquals(setOf("a"), engine.picks.value)
    }

    @Test
    fun notReadyPhonesListLast() = runTest {
        devices.value = listOf(device("c", DeviceState.Unauthorized), device("a"), device("b"))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        assertEquals(listOf("a", "b", "c"), engine.phones.value.map { it.key })
    }

    @Test
    fun readyPhonesListByGroupAndRunInThatOrder() = runTest {
        devices.value = listOf(
            device("1.2.3.4:5555", tcp = true),
            device("emulator-5554"),
            device("a"),
            device("c", DeviceState.Unauthorized),
            device("b"),
            device("5.6.7.8:5555", tcp = true, serialNo = "b"),
        )
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        assertEquals(listOf("a", "b", "1.2.3.4:5555", "emulator-5554", "c"), engine.phones.value.map { it.key })
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.OneByOne)
        runCurrent()
        assertEquals(listOf("a", "b", "1.2.3.4:5555", "emulator-5554"), engine.run.value!!.phones.map { it.key })
        assertEquals(listOf("a"), jobs.startedSerials)
        jobs.send("a", JobEvent.Exit(0))
        runCurrent()
        assertEquals(listOf("a", "b"), jobs.startedSerials)
    }

    @Test
    fun hiddenPhonesLeftOut() = runTest {
        val engine = engine("a", "emulator-5554")
        hidden.value = setOf("emulator-5554")
        runCurrent()
        assertEquals(listOf("a"), engine.phones.value.map { it.key })
    }

    @Test
    fun usbAndWifiPhoneRunsOnce() = runTest {
        devices.value = listOf(device("U"), device("1.2.3.4:5555", tcp = true, serialNo = "U"))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        assertEquals(1, engine.phones.value.size)
        engine.open()
        assertTrue(engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce))
        runCurrent()
        assertEquals(listOf("U"), jobs.startedSerials)
    }

    @Test
    fun onePhoneListedTwiceOverWifiIsOneRow() = runTest {
        devices.value = listOf(
            device("a"),
            device("adb-A-xyz._adb-tls-connect._tcp", tcp = true, serialNo = "a"),
            device("1.2.3.4:5555", tcp = true, serialNo = "a"),
        )
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        assertEquals(listOf("a"), engine.phones.value.map { it.key })
        engine.open()
        assertTrue(engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce))
        runCurrent()
        assertEquals(listOf("a"), jobs.startedSerials)
    }

    @Test
    fun twoWifiOnlyEntriesOfOnePhoneRunOnce() = runTest {
        devices.value = listOf(
            device("adb-A-xyz._adb-tls-connect._tcp", tcp = true, serialNo = "a"),
            device("1.2.3.4:5555", tcp = true, serialNo = "a"),
        )
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        assertEquals(1, engine.phones.value.size)
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        assertEquals(1, jobs.started.size)
    }

    @Test
    fun wifiPhoneKeepsItsPickWhenItsInfoLoads() = runTest {
        devices.value = listOf(device("1.2.3.4:5555", tcp = true))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope)
        engine.open()
        assertEquals(setOf("1.2.3.4:5555"), engine.picks.value)
        devices.value = listOf(device("1.2.3.4:5555", tcp = true, serialNo = "HW1"))
        runCurrent()
        assertEquals(listOf("HW1"), engine.phones.value.map { it.key })
        assertEquals(setOf("HW1"), engine.picks.value)
        assertTrue(engine.gone.value.isEmpty())
    }

    @Test
    fun retryFindsAPhoneWhoseKeyChanged() = runTest {
        devices.value = listOf(device("1.2.3.4:5555", tcp = true))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope, clock = { testScheduler.currentTime })
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("1.2.3.4:5555", JobEvent.Exit(null))
        settle()
        devices.value = listOf(device("1.2.3.4:5555", tcp = true, serialNo = "HW1"))
        runCurrent()
        engine.retryFailed()
        runCurrent()
        assertEquals(listOf("1.2.3.4:5555", "1.2.3.4:5555"), jobs.startedSerials)
        assertEquals("HW1", engine.run.value!!.phones.single().key)
    }

    @Test
    fun retryNeverGivesTwoRunRowsOneKey() = runTest {
        // The Wi-Fi entry had no info when the run started, so the phone ran as two rows.
        devices.value = listOf(device("HW1"), device("1.2.3.4:5555", tcp = true))
        val engine = RunManyEngine(devices, hidden, jobs, backgroundScope, clock = { testScheduler.currentTime })
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("HW1", JobEvent.Exit(0))
        jobs.send("1.2.3.4:5555", JobEvent.Failure("boom"))
        settle()
        devices.value = listOf(device("HW1"), device("1.2.3.4:5555", tcp = true, serialNo = "HW1"))
        runCurrent()
        engine.retryFailed()
        runCurrent()
        assertEquals(listOf("HW1", "1.2.3.4:5555"), jobs.startedSerials)
        val keys = engine.run.value!!.phones.map { it.key }
        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun aLineThatNeverEndsIsCutIntoBoundedLines() = runTest {
        val engine = engine("a")
        engine.open()
        engine.start(RunTask.Shell("cat"), "cat", RunOrder.AllAtOnce)
        runCurrent()
        repeat(25) { jobs.send("a", JobEvent.Output("x".repeat(8_192))) } // 200 KB, no newline
        jobs.send("a", JobEvent.Exit(0))
        settle()
        val lines = engine.run.value!!.phones.single().lines
        assertTrue(lines.size >= 3, "${lines.size} lines")
        assertTrue(lines.all { it.length <= 8_193 }, "longest ${lines.maxOf { it.length }}")
    }

    @Test
    fun newPhonesJoinUnticked() = runTest {
        val engine = engine("a")
        engine.open()
        devices.value += device("d")
        runCurrent()
        assertTrue(engine.phones.value.any { it.key == "d" })
        assertEquals(setOf("a"), engine.picks.value)
    }

    @Test
    fun allAtOnceStartsEveryPhone() = runTest {
        val engine = engine(*Array(20) { "p$it" })
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        assertEquals(20, jobs.started.size)
    }

    @Test
    fun oneByOneWaitsForEach() = runTest {
        val engine = engine("a", "b", "c")
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.OneByOne)
        settle()
        assertEquals(listOf("a"), jobs.startedSerials)
        assertEquals(PhoneStatus.Waiting, engine.status("b"))
        jobs.send("a", JobEvent.Exit(0))
        settle()
        assertEquals(listOf("a", "b"), jobs.startedSerials)
        assertEquals(PhoneStatus.Ok, engine.status("a"))
        assertTrue(engine.status("b") is PhoneStatus.Running)
    }

    @Test
    fun exitCodesMapToStatus() = runTest {
        val engine = engine("a", "b", "c", "d")
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Exit(0))
        jobs.send("b", JobEvent.Exit(2))
        jobs.send("c", JobEvent.Failure("x"))
        jobs.send("d", JobEvent.Exit(null))
        settle()
        assertEquals(PhoneStatus.Ok, engine.status("a"))
        assertEquals(PhoneStatus.ExitNonZero(2), engine.status("b"))
        assertEquals(PhoneStatus.Failed("x"), engine.status("c"))
        assertEquals(PhoneStatus.Failed("Ended without an exit code"), engine.status("d"))
        assertFalse(engine.running)
        assertTrue(engine.run.value!!.finished)
    }

    @Test
    fun stopMarksUnfinishedStopped() = runTest {
        val engine = engine("a", "b")
        engine.open()
        engine.start(RunTask.Shell("logcat"), "logcat", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Exit(0))
        settle()
        engine.stop()
        runCurrent()
        assertEquals(PhoneStatus.Ok, engine.status("a"))
        assertEquals(PhoneStatus.Stopped, engine.status("b"))
        assertEquals(listOf("b"), jobs.cancelled.toList())
        assertFalse(engine.running)
    }

    @Test
    fun retryFailedRerunsOnlyFailed() = runTest {
        val engine = engine("a", "b")
        engine.open()
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Exit(0))
        jobs.send("b", JobEvent.Failure("boom"))
        settle()
        val id = engine.run.value!!.id
        engine.retryFailed()
        runCurrent()
        assertEquals(listOf("a", "b", "b"), jobs.startedSerials)
        assertEquals(id, engine.run.value!!.id)
        assertEquals(PhoneStatus.Ok, engine.status("a"))
        assertTrue(engine.status("b") is PhoneStatus.Running)
    }

    @Test
    fun retryWithDowngradeAddsFlag() = runTest {
        val engine = engine("a", "b")
        engine.open()
        val install = RunTask.Install(listOf(Path.of("app.apk")), setOf(InstallFlag.Replace), split = false)
        engine.start(install, "app.apk", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Exit(0))
        jobs.send("b", JobEvent.Failure("INSTALL_FAILED_VERSION_DOWNGRADE", Fix.Downgrade))
        settle()
        engine.retryWithDowngrade("b")
        runCurrent()
        val (serial, task) = jobs.started.last()
        assertEquals("b", serial)
        assertEquals(setOf(InstallFlag.Replace, InstallFlag.Downgrade), (task as RunTask.Install).flags)
        assertEquals(3, jobs.started.size)
    }

    @Test
    fun exitWithoutCodeFromAGonePhoneIsDisconnected() = runTest {
        val engine = engine("a", "b")
        engine.open()
        engine.start(RunTask.Shell("logcat"), "logcat", RunOrder.AllAtOnce)
        runCurrent()
        // The job sees the link drop before the device list's update reaches the engine.
        jobs.send("b", JobEvent.Exit(null))
        devices.value = listOf(device("a"))
        settle()
        assertEquals(PhoneStatus.Failed("Disconnected"), engine.status("b"))
        assertTrue(engine.status("a") is PhoneStatus.Running)
    }

    @Test
    fun exitWithoutCodeFromAListedPhoneEndedWithoutCode() = runTest {
        val engine = engine("a")
        engine.open()
        engine.start(RunTask.Shell("exit 3"), "exit 3", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Exit(null))
        settle()
        assertEquals(PhoneStatus.Failed("Ended without an exit code"), engine.status("a"))
        assertFalse(engine.running)
    }

    @Test
    fun disconnectFailsOnlyThatPhone() = runTest {
        val engine = engine("a", "b")
        engine.open()
        engine.start(RunTask.Shell("logcat"), "logcat", RunOrder.AllAtOnce)
        runCurrent()
        devices.value = listOf(device("a"))
        settle()
        assertEquals(PhoneStatus.Failed("Disconnected"), engine.status("b"))
        assertTrue(engine.status("a") is PhoneStatus.Running)
        assertEquals(listOf("b"), jobs.cancelled.toList())
        assertTrue(engine.running)
    }

    @Test
    fun outputCapKeepsLast5000Lines() = runTest {
        val engine = engine("a")
        engine.open()
        engine.start(RunTask.Shell("seq"), "seq", RunOrder.AllAtOnce)
        runCurrent()
        repeat(6000) { jobs.send("a", JobEvent.Output("line$it\n")) }
        jobs.send("a", JobEvent.Exit(0))
        settle()
        val phone = engine.run.value!!.phones.single()
        assertEquals(5000, phone.lines.size)
        assertTrue(phone.dropped)
        assertEquals("line5999", phone.lines.last())
    }

    @Test
    fun partialLinesWaitForTheirEnd() = runTest {
        val engine = engine("a")
        engine.open()
        engine.start(RunTask.Shell("x"), "x", RunOrder.AllAtOnce)
        runCurrent()
        jobs.send("a", JobEvent.Output("one\ntw"))
        settle()
        assertEquals(listOf("one"), engine.run.value!!.phones.single().lines)
        jobs.send("a", JobEvent.Output("o\nthr"))
        jobs.send("a", JobEvent.Exit(0))
        settle()
        assertEquals(listOf("one", "two", "thr"), engine.run.value!!.phones.single().lines)
    }

    @Test
    fun updatesAreBatched() = runTest {
        val engine = engine("a")
        engine.open()
        engine.start(RunTask.Shell("logcat"), "logcat", RunOrder.AllAtOnce)
        settle()
        var emissions = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.run.collect { emissions++ } }
        val before = emissions
        repeat(1000) { jobs.send("a", JobEvent.Output("line$it\n")) }
        runCurrent()
        advanceTimeBy(FRAME - 1)
        runCurrent()
        assertTrue(emissions - before <= 2, "emitted ${emissions - before} times")
        settle()
        assertEquals(1000, engine.run.value!!.phones.single().lines.size)
    }

    @Test
    fun requestDuringRunWaits() = runTest {
        val engine = engine("a", "b", "c")
        engine.open()
        engine.setPicked(setOf("a"))
        engine.start(RunTask.Shell("id"), "id", RunOrder.AllAtOnce)
        runCurrent()
        engine.request(RunManyRequest(listOf("c")))
        assertEquals(setOf("a"), engine.picks.value)
        jobs.send("a", JobEvent.Exit(0))
        runCurrent()
        assertEquals(setOf("c"), engine.picks.value)
    }

    @Test
    fun requestAppliesAtOnceWhenIdle() = runTest {
        val engine = engine("a", "b", "c")
        engine.open()
        engine.request(RunManyRequest(listOf("b", "c")))
        assertEquals(setOf("b", "c"), engine.picks.value)
    }

    @Test
    fun disconnectedPickStaysDimmed() = runTest {
        val engine = engine("a", "b")
        engine.open()
        devices.value = listOf(device("a"))
        runCurrent()
        assertEquals(setOf("b"), engine.gone.value.keys)
        assertEquals("b", engine.gone.value.getValue("b").primary.serial)
        assertEquals(setOf("a"), engine.picks.value)
        devices.value = listOf(device("a"), device("b"))
        runCurrent()
        assertTrue(engine.gone.value.isEmpty())
        assertEquals(setOf("a"), engine.picks.value)
    }

    @Test
    fun closeClearsGone() = runTest {
        val engine = engine("a", "b")
        engine.open()
        devices.value = listOf(device("a"))
        runCurrent()
        engine.close()
        assertTrue(engine.gone.value.isEmpty())
    }

    @Test
    fun picksFrozenWhileRunning() = runTest {
        val engine = engine("a", "b")
        engine.open()
        engine.setPicked(setOf("a"))
        engine.start(RunTask.Shell("logcat"), "logcat", RunOrder.AllAtOnce)
        runCurrent()
        assertFalse(engine.toggle("b"))
        assertFalse(engine.setPicked(setOf("a", "b")))
        assertEquals(setOf("a"), engine.picks.value)
        engine.stop()
        assertTrue(engine.toggle("b"))
        assertEquals(setOf("a", "b"), engine.picks.value)
    }

    private companion object {
        const val FRAME = 16L
    }
}
