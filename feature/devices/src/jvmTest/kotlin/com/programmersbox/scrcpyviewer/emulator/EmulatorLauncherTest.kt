package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent.EmulatorStarted
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorOrigins
import java.awt.Rectangle
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmulatorLauncherTest {
    private val dir: Path = Files.createTempDirectory("emulator-launcher")
    private val sdkRoot = dir.resolve("sdk")
    private val sdk = AndroidSdk(sdkRoot, sdkRoot.resolve("emulator").resolve("emulator"), "37.3.9")
    private val pixel = Avd("Pixel_9_API_36", "Pixel 9", 36, "16", AvdKind.Phone, dir.resolve("Pixel_9_API_36.avd"))
    private val tablet = Avd("Tablet_API_35", "Tablet", 35, "15", AvdKind.Tablet, dir.resolve("Tablet_API_35.avd"))
    private val logDir = dir.resolve("emulator-logs")
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val settings = AppSettings(dir.resolve("settings.json"))
    private val requested = MutableSharedFlow<String>(replay = 16)
    private val adb = FakeAdb()
    private val starter = FakeStarter()
    private var busyPorts = emptySet<Int>()
    private var uiContext: CoroutineContext = EmptyCoroutineContext
    private val telemetry = FakeTelemetry()

    private class FakeProcess(var exitOnDestroy: Boolean = true) : EmulatorProcess {
        override val exit = CompletableDeferred<Int>()
        var destroyed = false
        var forced = false
        override fun destroy() {
            destroyed = true
            if (exitOnDestroy) exit.complete(143)
        }

        override fun destroyForcibly() {
            forced = true
            exit.complete(137)
        }
    }

    private class Started(val command: List<String>, val env: Map<String, String>, val log: Path, val process: FakeProcess)

    private class FakeStarter : ProcessStarter {
        val started = mutableListOf<Started>()
        var logText: String? = null
        /** False: a destroyed process keeps running until it is killed forcibly. */
        var exitOnDestroy = true
        override fun start(command: List<String>, env: Map<String, String>, log: Path): EmulatorProcess {
            logText?.let { Files.writeString(log, it) }
            return FakeProcess(exitOnDestroy).also { started += Started(command, env, log, it) }
        }
    }

    private inner class FakeAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
        val bootCompleted = mutableMapOf<String, String>()
        val avdNames = mutableMapOf<String, String>()
        val execs = mutableListOf<List<String>>()
        var shellCalls = 0
        /** What `emu kill` does; by default the emulator leaves the device list. */
        var onKill: (String) -> Unit = { serial -> devices.value = devices.value.filterNot { it.serial == serial } }

        override suspend fun shell(serial: String, cmd: String): String {
            shellCalls++
            return if (cmd == "getprop sys.boot_completed") bootCompleted[serial].orEmpty() else ""
        }

        override suspend fun exec(vararg args: String): ProcessResult {
            execs += args.toList()
            val serial = args[1]
            return when (args.drop(2)) {
                listOf("emu", "kill") -> {
                    onKill(serial)
                    ProcessResult(0, "OK: killing emulator, bye bye\nOK\n", "")
                }
                listOf("emu", "avd", "name") ->
                    avdNames[serial]?.let { ProcessResult(0, "$it\r\nOK\r\n", "") } ?: ProcessResult(1, "", "error")
                else -> ProcessResult(1, "", "unexpected")
            }
        }
    }

    private fun emulator(serial: String, state: DeviceState = DeviceState.Device, info: Boolean = true, transportId: Long = 1) =
        Device(
            serial, state, if (state == DeviceState.Device) "device" else "offline", null, null, transportId, false,
            if (info) DeviceInfo("sdk_gphone64_arm64", "16", 36) else null,
        )

    /** The checks for virtualization that were made, and what makes one. */
    private val checks = mutableListOf<Pair<List<String>, FakeProcess>>()
    private var startCheck: (List<String>, Map<String, String>) -> EmulatorProcess =
        { command, _ -> FakeProcess().also { checks += command to it } }
    private var runElevated: suspend (List<String>) -> Int = { error("nothing asks for administrator rights") }

    /** What the launcher measures: 3 GB for each folder that exists, unless a test says otherwise. */
    private var sizeOf: (Path) -> Long? = { if (Files.isDirectory(it)) 3L shl 30 else null }

    private fun TestScope.launcher(
        wipeData: (suspend (Path) -> Unit)? = null,
        deleteAvd: suspend (Avd, List<Path>) -> Unit = { avd, keep -> deleteAvdFiles(avd, keep) },
        deleteImage: (SystemImage, Path, List<Path>) -> Unit = { image, root, keep -> deleteSystemImage(image, root, keep) },
        ioContext: CoroutineContext = EmptyCoroutineContext,
        // Never checked there, so that only the tests of the check have one.
        os: OpenPlatform = OpenPlatform.Mac,
        arch: String = "amd64",
        realArch: suspend () -> String? = { null },
    ) = EmulatorLauncher(
        adb = adb,
        devices = devices,
        settings = settings,
        mirrors = MirrorRequests(requested),
        logDir = logDir,
        scope = backgroundScope,
        starter = starter,
        clock = { testScheduler.currentTime },
        isPortFree = { it !in busyPorts },
        uiContext = uiContext,
        // The real deletion, on the test thread (temp folders only).
        wipeData = wipeData ?: { wipeAvdData(it) },
        telemetry = telemetry,
        deleteAvd = deleteAvd,
        deleteImage = deleteImage,
        sizeOf = { sizeOf(it) },
        ioContext = ioContext,
        os = os,
        startCheck = { command, env -> startCheck(command, env) },
        runElevated = { runElevated(it) },
        arch = arch,
        realArch = realArch,
    ).also { runCurrent() }

    private fun TestScope.notices(launcher: EmulatorLauncher): List<EmulatorNotice> {
        val list = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(list) }
        return list
    }

    /** Starts [pixel] and brings it to Running after [bootMs]. */
    private fun TestScope.bootPixel(launcher: EmulatorLauncher, bootMs: Long = 12_000) {
        launcher.start(pixel, sdk)
        runCurrent()
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        adb.bootCompleted["emulator-5554"] = "1\n"
        runCurrent()
        advanceTimeBy(bootMs)
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
    }

    @Test
    fun `start builds the command and env`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        val started = starter.started.single()
        assertEquals(
            listOf(sdk.emulator.toString(), "-avd", "Pixel_9_API_36", "-port", "5554", "-no-window"),
            started.command,
        )
        val avdHome = pixel.ini.toAbsolutePath().parent.toString()
        assertEquals(
            mapOf("ANDROID_SDK_ROOT" to sdkRoot.toString(), "ANDROID_HOME" to sdkRoot.toString(), "ANDROID_AVD_HOME" to avdHome),
            started.env,
        )
        assertEquals(logDir.resolve("Pixel_9_API_36.log"), started.log)
        assertTrue(Files.isDirectory(logDir))
        assertEquals(AvdState.Booting("emulator-5554", BootStage.Starting, 0, cold = false), launcher.stateOf(pixel.id))
        assertEquals(setOf("emulator-5554"), launcher.bootingSerials.value)
    }

    @Test
    fun `cold boot adds no-snapshot-load and show window drops no-window`() = runTest {
        assertEquals(
            listOf(sdk.emulator.toString(), "-avd", "Pixel_9_API_36", "-port", "5556", "-no-window", "-no-snapshot-load"),
            emulatorCommand(sdk, pixel, 5556, showWindow = false, cold = true),
        )
        settings.update { it.copy(emulatorPrefs = mapOf(pixel.id to EmulatorPrefs(showWindow = true))) }
        val launcher = launcher()
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(
            listOf(sdk.emulator.toString(), "-avd", "Pixel_9_API_36", "-port", "5554", "-no-snapshot-load"),
            starter.started.single().command,
        )
        assertEquals(true, (launcher.stateOf(pixel.id) as AvdState.Booting).cold)
    }

    @Test
    fun `port skips connected and bound ports`() = runTest {
        assertEquals(5554, pickPort(emptySet()) { true })
        // 5554 is connected, 5556's console is free but its adb port 5557 is bound.
        assertEquals(5558, pickPort(setOf("emulator-5554")) { it != 5557 })
        assertNull(pickPort(emptySet()) { false })

        devices.value = listOf(emulator("emulator-5554"))
        busyPorts = setOf(5556)
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        assertEquals("5558", starter.started.single().command[4])
    }

    @Test
    fun `two starts get different ports`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        launcher.start(tablet, sdk)
        launcher.start(pixel, sdk) // already booting: ignored
        runCurrent()
        assertEquals(listOf("5554", "5556"), starter.started.map { it.command[4] })
        assertEquals(setOf("emulator-5554", "emulator-5556"), launcher.bootingSerials.value)
    }

    @Test
    fun `stages go starting booting waiting then running`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        assertEquals(BootStage.Starting, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)

        advanceTimeBy(5_000)
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        runCurrent()
        assertEquals(BootStage.Booting, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)

        advanceTimeBy(3_000)
        assertEquals(BootStage.Booting, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)
        adb.bootCompleted["emulator-5554"] = "1\n"
        advanceTimeBy(1_001)
        assertEquals(BootStage.WaitingForAdb, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)

        // Listed as a device, but its info is not read yet.
        devices.value = listOf(emulator("emulator-5554", info = false))
        runCurrent()
        assertEquals(BootStage.WaitingForAdb, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)
        assertEquals(setOf("emulator-5554"), launcher.bootingSerials.value)

        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(pixel.id))
        assertEquals(emptySet(), launcher.bootingSerials.value)
        assertFalse(starter.started.single().process.destroyed)
        // Ours: never asked for its AVD name.
        assertTrue(adb.execs.none { "avd" in it })
    }

    @Test
    fun `ready saves last boot time and says ready`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        bootPixel(launcher, bootMs = 12_000)
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(pixel.id))
        assertEquals(12_000, settings.settings.value.emulatorPrefs.getValue(pixel.id).lastBootMillis)
        assertEquals(listOf(EmulatorNotice("Pixel 9 is ready.")), notices)
        assertTrue(requested.replayCache.isEmpty())
        assertEquals(listOf<TelemetryEvent>(EmulatorStarted(coldBoot = false, success = true, bootSeconds = 12)), telemetry.events)
    }

    @Test
    fun `mirror when ready requests a mirror`() = runTest {
        settings.update { it.copy(emulatorPrefs = mapOf(pixel.id to EmulatorPrefs(mirrorWhenReady = true))) }
        val launcher = launcher()
        val notices = notices(launcher)
        bootPixel(launcher)
        assertEquals(listOf("emulator-5554"), requested.replayCache)
        assertEquals(
            listOf(EmulatorNotice("Pixel 9 is ready. Opening its mirror window…", mirrorSerial = "emulator-5554")),
            notices,
        )
        // The saved boot time keeps the mirror preference.
        assertTrue(settings.settings.value.emulatorPrefs.getValue(pixel.id).mirrorWhenReady)
    }

    @Test
    fun `mirror when ready finds the row and requests the mirror on the ui thread`() = runTest {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "test-ui") }
        try {
            uiContext = ui.asCoroutineDispatcher()
            settings.update { it.copy(emulatorPrefs = mapOf(pixel.id to EmulatorPrefs(mirrorWhenReady = true))) }
            val row = Rectangle(40, 300, 220, 56)
            val located = mutableListOf<String>()
            val locate: () -> Rectangle? = { located += Thread.currentThread().name.substringBefore(" @"); row }
            MirrorOrigins.take()
            // The row registers its bounds while Booting, so they are there when the boot ends.
            MirrorOrigins.registerButton("emulator-5554", locate)
            try {
                val launcher = launcher()
                bootPixel(launcher)
                val serial = withContext(Dispatchers.Default) { withTimeout(5_000) { requested.first() } }
                assertEquals("emulator-5554", serial)
                assertEquals(listOf("test-ui"), located)
                // The row's bounds are where the mirror window grows from.
                assertEquals(row, MirrorOrigins.take())
            } finally {
                MirrorOrigins.unregisterButton("emulator-5554", locate)
            }
        } finally {
            ui.shutdownNow()
        }
    }

    @Test
    fun `process exit fails with the log reason`() = runTest {
        starter.logText = "INFO    | Android emulator version 37.3.9\n" +
            "ERROR   | Not enough disk space for the data image.\n" +
            "INFO    | Shutting down\n"
        val launcher = launcher()
        val notices = notices(launcher)
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        advanceTimeBy(3_000)
        val started = starter.started.single()
        started.process.exit.complete(1)
        runCurrent()
        assertEquals(
            AvdState.Failed("Emulator exited (code 1). Not enough disk space for the data image.", cold = true),
            launcher.stateOf(pixel.id),
        )
        assertEquals(listOf(EmulatorNotice("Pixel 9 didn't start.", logFile = started.log)), notices)
        assertEquals(listOf<TelemetryEvent>(EmulatorStarted(coldBoot = true, success = false, bootSeconds = 3)), telemetry.events)
        assertEquals(emptySet(), launcher.bootingSerials.value)
        // No polling outlives the failure.
        val calls = adb.shellCalls
        advanceTimeBy(30_000)
        assertEquals(calls, adb.shellCalls)

        // Retry is allowed from Failed.
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(2, starter.started.size)
    }

    @Test
    fun `failure reason reads the last error line`() {
        val log = dir.resolve("x.log")
        Files.writeString(log, "ERROR   | first\nFATAL   | Running multiple emulators with the same AVD\nINFO | ok\n")
        assertEquals("Running multiple emulators with the same AVD", failureReason(log))
        Files.writeString(log, "PANIC: Missing emulator engine program for 'x86' CPU.\n")
        assertEquals("Missing emulator engine program for 'x86' CPU.", failureReason(log))
        Files.writeString(log, "INFO | nothing wrong\n")
        assertNull(failureReason(log))
        assertNull(failureReason(dir.resolve("missing.log")))
    }

    @Test
    fun `a process that cannot start fails`() = runTest {
        val launcher = EmulatorLauncher(
            adb, devices, settings, MirrorRequests(requested), logDir, backgroundScope,
            starter = { _, _, _ -> throw java.io.IOException("Permission denied") },
            clock = { testScheduler.currentTime }, isPortFree = { true }, telemetry = telemetry, os = OpenPlatform.Mac,
        )
        launcher.start(pixel, sdk)
        assertEquals(AvdState.Failed("Couldn't start the emulator: Permission denied", cold = false), launcher.stateOf(pixel.id))
        assertEquals(listOf<TelemetryEvent>(EmulatorStarted(coldBoot = false, success = false, bootSeconds = 0)), telemetry.events)
    }

    @Test
    fun `nothing starts while the emulator is being replaced`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val moved = CompletableDeferred<Unit>()
        val replacing = backgroundScope.launch { launcher.whileNoneStarts { moved.await() } }
        runCurrent()
        launcher.start(pixel, sdk)
        assertEquals(emptyList(), starter.started)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(listOf(EmulatorNotice("Android Emulator is being updated. Try again in a moment.")), notices)
        moved.complete(Unit)
        replacing.join()
        launcher.start(pixel, sdk)
        assertEquals(1, starter.started.size)
        assertEquals(1, notices.size)
    }

    @Test
    fun `starts are allowed again after a replacement that failed or was canceled, but not before the last ended`() = runTest {
        val launcher = launcher()
        assertTrue(runCatching { launcher.whileNoneStarts { throw java.io.IOException("Full") } }.isFailure)
        val canceled = backgroundScope.launch { launcher.whileNoneStarts { awaitCancellation() } }
        runCurrent()
        canceled.cancel()
        runCurrent()
        launcher.start(pixel, sdk)
        assertEquals(1, starter.started.size)
        launcher.whileNoneStarts {
            launcher.whileNoneStarts { }
            launcher.start(tablet, sdk)
        }
        assertEquals(1, starter.started.size)
    }

    // --- Computers that can't run it yet ----------------------------------------------------------------------------

    private fun EmulatorLauncher.isBooting(avd: Avd) = stateOf(avd.id) is AvdState.Booting

    /** Answers the last check. */
    private fun TestScope.answer(code: Int) {
        checks.last().second.exit.complete(code)
        runCurrent()
    }

    private val featureOff = AvdState.Failed("Windows Hypervisor Platform is off.", cold = false, AccelProblem.WindowsFeatureOff)

    @Test
    fun `the first start checks first, and a pass is kept for that emulator`() = runTest {
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk)
        assertEquals(AvdState.Booting("emulator-5554", BootStage.Starting, 0, cold = false), launcher.stateOf(pixel.id))
        runCurrent()
        assertEquals(listOf(sdk.emulator.toString(), "-accel-check"), checks.single().first)
        assertEquals(emptyList(), starter.started)
        advanceTimeBy(3_000)
        answer(0)
        assertEquals("5554", starter.started.single().command[4])
        // The seconds in the row go on.
        assertEquals(AvdState.Booting("emulator-5554", BootStage.Starting, 0, cold = false), launcher.stateOf(pixel.id))

        launcher.start(tablet, sdk)
        assertEquals(2, starter.started.size)
        assertEquals(1, checks.size)
        launcher.start(watch, sdk.copy(emulator = dir.resolve("other").resolve("emulator")))
        runCurrent()
        assertEquals(2, checks.size)
        assertEquals(2, starter.started.size)
    }

    @Test
    fun `macOS is never checked`() = runTest {
        launcher(os = OpenPlatform.Mac).start(pixel, sdk)
        assertEquals(1, starter.started.size)
        runCurrent()
        assertEquals(emptyList(), checks)
    }

    @Test
    fun `a check that knows nothing lets the start go ahead, but is made again`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux)
        launcher.start(pixel, sdk)
        runCurrent()
        answer(138)
        assertEquals(1, starter.started.size)
        launcher.start(tablet, sdk)
        runCurrent()
        assertEquals(2, checks.size)
        advanceTimeBy(9_999)
        assertEquals(1, starter.started.size)
        advanceTimeBy(2)
        assertEquals(2, starter.started.size)
        assertTrue(checks.last().second.forced)
        startCheck = { _, _ -> throw java.io.IOException("Permission denied") }
        launcher.start(watch, sdk)
        runCurrent()
        assertEquals(3, starter.started.size)
        assertTrue(listOf(pixel, tablet, watch).all { launcher.isBooting(it) })
    }

    @Test
    fun `a problem fails the start, and a retry checks again`() = runTest {
        val launcher = launcher(os = OpenPlatform.Windows)
        val notices = notices(launcher)
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        answer(6)
        assertEquals(featureOff.copy(cold = true), launcher.stateOf(pixel.id))
        assertEquals(emptyList(), starter.started)
        assertEquals(emptySet(), launcher.bootingSerials.value)
        assertEquals(listOf<TelemetryEvent>(EmulatorStarted(coldBoot = true, success = false, bootSeconds = 0)), telemetry.events)
        // No log: no emulator ran.
        assertEquals(listOf(EmulatorNotice("Pixel 9 didn't start.")), notices)

        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(2, checks.size)
        answer(0)
        assertTrue("-no-snapshot-load" in starter.started.single().command)
    }

    @Test
    fun `each problem has its sentence`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux)
        val sentences = mapOf(
            11 to AvdState.Failed("This computer can't use KVM.", false, AccelProblem.KvmNoAccess),
            8 to AvdState.Failed("This computer can't use KVM.", false, AccelProblem.KvmMissing),
            9 to AvdState.Failed("Virtualization is off in this computer's BIOS.", false, AccelProblem.FirmwareOff),
        )
        for ((code, failed) in sentences) {
            launcher.start(pixel, sdk)
            runCurrent()
            answer(code)
            assertEquals(failed, launcher.stateOf(pixel.id))
        }
    }

    @Test
    fun `a stop during the check ends it, and nothing starts`() = runTest {
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk)
        runCurrent()
        launcher.stop(pixel.id)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        runCurrent()
        assertTrue(checks.single().second.forced)

        // Its answer is there already, only not read yet.
        launcher.start(pixel, sdk)
        runCurrent()
        checks.last().second.exit.complete(0)
        launcher.stop(pixel.id)
        runCurrent()
        // Before the check itself began.
        launcher.start(pixel, sdk)
        launcher.stop(pixel.id)
        advanceTimeBy(20_000)
        assertEquals(emptyList(), starter.started)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(emptyList(), telemetry.events)
        assertEquals(emptyList(), adb.execs)
    }

    @Test
    fun `an old check does not start the one that came after a stop`() = runTest {
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk)
        runCurrent()
        checks.single().second.exit.complete(0)
        launcher.stop(pixel.id)
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(emptyList(), starter.started)
        answer(0)
        assertTrue("-no-snapshot-load" in starter.started.single().command)
    }

    @Test
    fun `starts at once neither start twice nor share a port`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux)
        repeat(2) { launcher.start(pixel, sdk) }
        launcher.start(tablet, sdk)
        runCurrent()
        launcher.start(pixel, sdk)
        assertEquals(setOf("emulator-5554", "emulator-5556"), launcher.bootingSerials.value)
        assertEquals(2, checks.size)
        checks.forEach { it.second.exit.complete(0) }
        runCurrent()
        assertEquals(setOf("Pixel_9_API_36" to "5554", "Tablet_API_35" to "5556"), starter.started.map { it.command[2] to it.command[4] }.toSet())
        assertEquals(2, starter.started.size)
    }

    @Test
    fun `a port taken during the check is left to the other`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux)
        launcher.start(pixel, sdk)
        runCurrent()
        adb.avdNames["emulator-5554"] = tablet.id
        devices.value = listOf(emulator("emulator-5554"))
        busyPorts = setOf(5554, 5555, 5557)
        runCurrent()
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(tablet.id))
        answer(0)
        assertEquals("5558", starter.started.single().command[4])
        assertEquals("emulator-5558", (launcher.stateOf(pixel.id) as AvdState.Booting).serial)
    }

    @Test
    fun `a stop during the check leaves the emulator that took its port alone`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux)
        launcher.start(pixel, sdk)
        runCurrent()
        adb.avdNames["emulator-5554"] = tablet.id
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        launcher.stop(pixel.id)
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(tablet.id))
        assertTrue(adb.execs.none { "kill" in it })
    }

    @Test
    fun `an emulator of the same avd is matched once the check ends its start`() = runTest {
        adb.avdNames["emulator-5560"] = pixel.id
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk)
        runCurrent()
        devices.value = listOf(emulator("emulator-5560"))
        runCurrent()
        assertTrue(launcher.isBooting(pixel))
        answer(6)
        assertEquals(AvdState.Running("emulator-5560"), launcher.stateOf(pixel.id))
    }

    @Test
    fun `an update refuses the starts that are still being checked`() = runTest {
        for (answered in listOf(false, true)) {
            val launcher = launcher(os = OpenPlatform.Windows)
            val notices = notices(launcher)
            launcher.start(pixel, sdk)
            launcher.start(tablet, sdk)
            runCurrent()
            val running = checks.takeLast(2).map { it.second }
            if (answered) running.forEach { it.exit.complete(0) }
            val moved = CompletableDeferred<Unit>()
            var gone = false
            // At once, so before an answer that is there has been read.
            val update = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                launcher.whileNoneStarts {
                    gone = running.all { it.exit.isCompleted }
                    moved.await()
                }
            }
            runCurrent()
            assertTrue(gone, "the checks were still running when the files moved")
            assertEquals(emptyMap(), launcher.states.value)
            moved.complete(Unit)
            update.join()
            advanceTimeBy(20_000)
            assertEquals(emptyList(), starter.started)
            assertEquals(emptyMap(), launcher.states.value)
            assertEquals(listOf(EmulatorNotice("Android Emulator is being updated. Try again in a moment.")), notices)
        }
    }

    @Test
    fun `an update waits for the check of a start that was just stopped`() = runTest {
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk)
        runCurrent()
        launcher.stop(pixel.id)
        var killed: Boolean? = null
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            launcher.whileNoneStarts { killed = checks.single().second.forced }
        }
        runCurrent()
        assertEquals(true, killed)
    }

    @Test
    fun `an emulator that is being checked cannot be wiped or deleted`() = runTest {
        val folder = avdFolder(pixel)
        val launcher = launcher(os = OpenPlatform.Linux)
        launcher.start(pixel, sdk)
        assertEquals("it's running", launcher.wipe(pixel).exceptionOrNull()?.message)
        runCurrent()
        assertEquals("it's running", launcher.wipe(pixel).exceptionOrNull()?.message)
        assertEquals("it's running", launcher.delete(pixel, null, sdkRoot, listOf(dir)).exceptionOrNull()?.message)
        assertTrue(exists(folder.resolve("userdata-qemu.img")))
        answer(0)
        assertEquals(1, starter.started.size)
    }

    /** On real threads, where a stop or an update can land between any two steps of a check. */
    @Test
    fun `after a stop nothing runs, and nothing starts during an update`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val processes = ConcurrentLinkedQueue<FakeProcess>()
        val launcher = EmulatorLauncher(
            adb, devices, settings, MirrorRequests(requested), logDir, scope,
            starter = { _, _, _ -> FakeProcess().also { processes += it } }, isPortFree = { true }, uiContext = EmptyCoroutineContext,
            os = OpenPlatform.Linux, arch = "amd64",
            // Not a pass, which would be kept.
            startCheck = { _, _ -> FakeProcess().also { scope.launch { it.exit.complete(138) } } },
        )
        var startedInUpdate = 0
        try {
            withContext(Dispatchers.Default) {
                val update = launch {
                    while (true) {
                        launcher.whileNoneStarts {
                            val before = processes.size
                            repeat(20) { yield() }
                            if (processes.size != before) startedInUpdate++
                        }
                        yield()
                    }
                }
                List(4) { n ->
                    launch {
                        repeat(200) { i ->
                            val avd = pixel.copy(id = "A$n")
                            launcher.start(avd, sdk)
                            repeat(i % 7) { yield() }
                            launcher.stop(avd.id)
                            assertEquals(AvdState.Stopped, launcher.stateOf(avd.id))
                        }
                    }
                }.joinAll()
                update.cancelAndJoin()
                withTimeout(10_000) {
                    // On a slow computer an update or a stop can end every check above before it gets a process.
                    launcher.start(pixel, sdk)
                    launcher.processAlive.first { pixel.id in it }
                    launcher.stop(pixel.id)
                    launcher.processAlive.first { it.isEmpty() }
                }
            }
        } finally {
            scope.cancel()
        }
        assertEquals(0, startedInUpdate)
        assertTrue(processes.isNotEmpty() && processes.all { it.destroyed })
    }

    @Test
    fun `an ARM computer that Java takes for x64 has no emulator, and isn't checked`() = runTest {
        var asked = 0
        val answer = CompletableDeferred<String?>()
        val launcher = launcher(os = OpenPlatform.Windows, realArch = { asked++; answer.await() })
        assertTrue(launcher.supported.value, "as Java says")
        assertEquals(0, asked)
        launcher.start(pixel, sdk)
        runCurrent()
        assertEquals(BootStage.Starting, (launcher.stateOf(pixel.id) as AvdState.Booting).stage)
        answer.complete("ARM64")
        runCurrent()
        assertFalse(launcher.supported.value)
        assertEquals(1, starter.started.size)
        launcher.start(tablet, sdk)
        runCurrent()
        assertEquals(2, starter.started.size)
        assertEquals(1, asked, "once")
        assertEquals(emptyList(), checks)
    }

    @Test
    fun `the processor is only looked up on Windows, where Java can be wrong`() = runTest {
        for (real in listOf("AMD64", null)) {
            assertTrue(launcher(os = OpenPlatform.Windows, realArch = { real }).checkSupported())
        }
        val unasked: suspend () -> String? = { error("not asked") }
        assertTrue(launcher(os = OpenPlatform.Mac, arch = "aarch64", realArch = unasked).checkSupported())
        assertTrue(launcher(os = OpenPlatform.Linux, realArch = unasked).checkSupported())
        assertFalse(launcher(os = OpenPlatform.Linux, arch = "aarch64", realArch = unasked).checkSupported())
        assertFalse(launcher(os = OpenPlatform.Windows, arch = "aarch64", realArch = unasked).checkSupported())
    }

    // --- Turning on Windows Hypervisor Platform ---------------------------------------------------------------------

    /** [pixel], cold, and [tablet] failed for want of the feature. */
    private fun TestScope.withFeatureOff(): EmulatorLauncher {
        val launcher = launcher(os = OpenPlatform.Windows)
        launcher.start(pixel, sdk, cold = true)
        launcher.start(tablet, sdk)
        runCurrent()
        checks.forEach { it.second.exit.complete(6) }
        runCurrent()
        assertEquals(mapOf(pixel.id to featureOff.copy(cold = true), tablet.id to featureOff), launcher.states.value)
        return launcher
    }

    @Test
    fun `once the feature is on, the start that asked is tried again`() = runTest {
        val code = CompletableDeferred<Int>()
        val commands = mutableListOf<List<String>>()
        runElevated = { commands += it; code.await() }
        val launcher = withFeatureOff()
        assertEquals(emptyList(), commands)
        assertEquals(TurnOnStatus.NotAsked, launcher.turnOnStatus.value)
        launcher.launchTurnOn(pixel, sdk)
        assertEquals(TurnOnStatus.Waiting, launcher.turnOnStatus.value)
        launcher.launchTurnOn(pixel, sdk)
        launcher.launchTurnOn(tablet, sdk)
        advanceTimeBy(20 * 60_000)
        assertEquals(1, commands.size)
        code.complete(0)
        runCurrent()
        assertEquals(TurnOnStatus.NotAsked, launcher.turnOnStatus.value)
        // Checked again. The other one is no longer said to have the problem.
        assertEquals(setOf(pixel.id), launcher.states.value.keys)
        assertEquals(3, checks.size)
        answer(0)
        assertTrue("-no-snapshot-load" in starter.started.single().command)
    }

    @Test
    fun `a feature turned on starts nothing that has moved on`() = runTest {
        val code = CompletableDeferred<Int>()
        runElevated = { code.await() }
        val launcher = withFeatureOff()
        launcher.launchTurnOn(pixel, sdk)
        runCurrent()
        launcher.start(pixel, sdk)
        runCurrent()
        launcher.stop(pixel.id)
        code.complete(0)
        advanceTimeBy(1_000)
        assertEquals(emptyMap(), launcher.states.value)
        assertEquals(emptyList(), starter.started)
    }

    @Test
    fun `a needed restart is kept, and a retry still checks`() = runTest {
        var asked = 0
        runElevated = { asked++; 3010 }
        val launcher = withFeatureOff()
        repeat(2) {
            launcher.launchTurnOn(pixel, sdk)
            runCurrent()
            assertEquals(TurnOnStatus.RestartNeeded, launcher.turnOnStatus.value)
        }
        assertEquals(1, asked)
        assertEquals(featureOff.copy(cold = true), launcher.stateOf(pixel.id))
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(3, checks.size)
        answer(6)
        assertEquals(featureOff.copy(cold = true), launcher.stateOf(pixel.id))
        assertEquals(TurnOnStatus.RestartNeeded, launcher.turnOnStatus.value)
    }

    @Test
    fun `a declined permission asks again, and a failure is said until the next try`() = runTest {
        var code = 1223
        runElevated = { code }
        val launcher = withFeatureOff()
        val states = launcher.states.value
        launcher.launchTurnOn(pixel, sdk)
        runCurrent()
        assertEquals(TurnOnStatus.NotAsked, launcher.turnOnStatus.value)
        code = 1
        launcher.launchTurnOn(pixel, sdk)
        runCurrent()
        assertEquals(TurnOnStatus.Failed, launcher.turnOnStatus.value)
        launcher.launchTurnOn(pixel, sdk)
        assertEquals(TurnOnStatus.Waiting, launcher.turnOnStatus.value)
        runCurrent()
        assertEquals(states, launcher.states.value)
    }

    @Test
    fun `boot timeout kills and fails`() = runTest {
        adb.onKill = {} // emu kill does nothing: the process has to be destroyed
        val launcher = launcher()
        val notices = notices(launcher)
        launcher.start(pixel, sdk)
        runCurrent()
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        advanceTimeBy(BOOT_TIMEOUT_MS - 1)
        assertTrue(launcher.stateOf(pixel.id) is AvdState.Booting)
        advanceTimeBy(2)
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        assertEquals(listOf("-s", "emulator-5554", "emu", "kill"), adb.execs.single())
        val process = starter.started.single().process
        assertFalse(process.destroyed)

        advanceTimeBy(STOP_WAIT_MS + 1)
        assertTrue(process.destroyed)
        assertEquals(AvdState.Failed(BOOT_TIMEOUT_REASON, cold = false), launcher.stateOf(pixel.id))
        assertEquals(false, (telemetry.events.single() as EmulatorStarted).success)
        assertEquals("Android didn't finish booting in 4 minutes.", BOOT_TIMEOUT_REASON)
        assertEquals(listOf(EmulatorNotice("Pixel 9 didn't start.", logFile = logDir.resolve("Pixel_9_API_36.log"))), notices)
        val calls = adb.shellCalls
        advanceTimeBy(30_000)
        assertEquals(calls, adb.shellCalls)
    }

    @Test
    fun `boot timeout before adb lists it destroys the process`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        advanceTimeBy(BOOT_TIMEOUT_MS + 1)
        assertTrue(starter.started.single().process.destroyed)
        assertTrue(adb.execs.isEmpty())
        assertEquals(AvdState.Failed(BOOT_TIMEOUT_REASON, cold = false), launcher.stateOf(pixel.id))
    }

    @Test
    fun `stop before adb lists it destroys the process`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        val process = starter.started.single().process
        process.exitOnDestroy = false
        launcher.stop(pixel.id)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(emptyMap(), launcher.states.value)
        assertEquals(emptySet(), launcher.bootingSerials.value)
        runCurrent()
        assertTrue(process.destroyed)
        assertFalse(process.forced)
        advanceTimeBy(5_001)
        assertTrue(process.forced)
        assertTrue(adb.execs.isEmpty())
        // The cancelled boot never reports a failure later.
        advanceTimeBy(BOOT_TIMEOUT_MS)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
    }

    @Test
    fun `stop sends emu kill and waits for the serial to leave`() = runTest {
        adb.onKill = {}
        val launcher = launcher()
        bootPixel(launcher)
        launcher.stop(pixel.id)
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        runCurrent()
        assertEquals(listOf("-s", "emulator-5554", "emu", "kill"), adb.execs.single())
        advanceTimeBy(3_000)
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        devices.value = emptyList()
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertFalse(starter.started.single().process.destroyed)
    }

    @Test
    fun `stop that never finishes returns to running`() = runTest {
        adb.onKill = {}
        val launcher = launcher()
        val notices = notices(launcher)
        // Started elsewhere: back to Running with a notice.
        adb.avdNames["emulator-5556"] = tablet.id
        devices.value = listOf(emulator("emulator-5556"))
        runCurrent()
        launcher.stop(tablet.id, tablet.name)
        runCurrent()
        advanceTimeBy(STOP_WAIT_MS - 1)
        assertEquals(AvdState.Stopping("emulator-5556"), launcher.stateOf(tablet.id))
        advanceTimeBy(2)
        assertEquals(AvdState.Running("emulator-5556"), launcher.stateOf(tablet.id))
        assertEquals(listOf(EmulatorNotice("Couldn't stop Tablet.")), notices)

        // Ours: the process is destroyed instead.
        bootPixel(launcher)
        devices.value = listOf(emulator("emulator-5554"), emulator("emulator-5556"))
        runCurrent()
        val before = notices.size
        launcher.stop(pixel.id)
        advanceTimeBy(STOP_WAIT_MS + 1)
        assertTrue(starter.started.single().process.destroyed)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(before, notices.size)
    }

    @Test
    fun `external emulator is matched by emu avd name and can be stopped`() = runTest {
        adb.avdNames["emulator-5554"] = pixel.id
        // Already running when the app starts (left running by the last quit).
        devices.value = listOf(emulator("emulator-5554"), emulator("emulator-5560"))
        val launcher = launcher()
        assertEquals(mapOf(pixel.id to AvdState.Running("emulator-5554")), launcher.states.value)
        assertEquals(listOf("-s", "emulator-5554", "emu", "avd", "name"), adb.execs.first())
        // Asked once per connection, also when the list changes.
        devices.value = devices.value + emulator("39121FDJH004AB")
        runCurrent()
        assertEquals(1, adb.execs.count { it[1] == "emulator-5554" })
        // A started-elsewhere emulator is not ours to boot: Start is not offered (ignored).
        launcher.start(pixel, sdk)
        assertTrue(starter.started.isEmpty())

        launcher.stop(pixel.id)
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        runCurrent()
        assertTrue(listOf("-s", "emulator-5554", "emu", "kill") in adb.execs)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))

        // Started and stopped elsewhere: follows the tracker.
        devices.value = listOf(emulator("emulator-5554", transportId = 7))
        runCurrent()
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(pixel.id))
        devices.value = emptyList()
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
    }

    @Test
    fun `stop during the ready handoff ends stopped`() = runTest {
        adb.onKill = {}
        settings.update { it.copy(emulatorPrefs = mapOf(pixel.id to EmulatorPrefs(mirrorWhenReady = true))) }
        val launcher = launcher()
        val notices = notices(launcher)
        launcher.start(pixel, sdk)
        runCurrent()
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        adb.bootCompleted["emulator-5554"] = "1\n"
        runCurrent()
        // Ready arrives, and Stop is pressed before the boot coroutine runs.
        devices.value = listOf(emulator("emulator-5554"))
        launcher.stop(pixel.id)
        runCurrent()
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        // Even when the boot gets to ready or exit after the Stop (another thread), the Stop wins.
        launcher.onReady(pixel.id)
        launcher.onExited(pixel.id, 1)
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        devices.value = emptyList()
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertTrue(notices.isEmpty())
        assertTrue(telemetry.events.isEmpty(), "a stopped boot is neither a success nor a failure")
        assertTrue(requested.replayCache.isEmpty())
        assertNull(settings.settings.value.emulatorPrefs.getValue(pixel.id).lastBootMillis)
    }

    @Test
    fun `cold boot does not save the boot time`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        devices.value = listOf(emulator("emulator-5554", DeviceState.Offline, info = false))
        adb.bootCompleted["emulator-5554"] = "1\n"
        runCurrent()
        advanceTimeBy(40_000)
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(pixel.id))
        assertNull(settings.settings.value.emulatorPrefs[pixel.id]?.lastBootMillis)
        assertEquals(listOf<TelemetryEvent>(EmulatorStarted(coldBoot = true, success = true, bootSeconds = 40)), telemetry.events)
    }

    @Test
    fun `a stopped port stays taken until its process exits`() = runTest {
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        val first = starter.started.single().process
        first.exitOnDestroy = false
        launcher.stop(pixel.id)
        runCurrent()
        launcher.start(tablet, sdk)
        runCurrent()
        assertEquals("5556", starter.started[1].command[4])
        // Forced after the grace period: the exit frees 5554.
        advanceTimeBy(5_001)
        assertTrue(first.forced)
        launcher.start(pixel, sdk)
        runCurrent()
        assertEquals("5554", starter.started[2].command[4])
    }

    @Test
    fun `an emulator of the same avd is matched once our start fails`() = runTest {
        adb.avdNames["emulator-5556"] = pixel.id
        val launcher = launcher()
        launcher.start(pixel, sdk)
        runCurrent()
        // The AVD was already running elsewhere; adb lists it while ours boots.
        devices.value = listOf(emulator("emulator-5556"))
        runCurrent()
        assertTrue(launcher.stateOf(pixel.id) is AvdState.Booting)
        starter.started.single().process.exit.complete(1)
        runCurrent()
        assertEquals(AvdState.Running("emulator-5556"), launcher.stateOf(pixel.id))
        assertEquals(2, adb.execs.count { it == listOf("-s", "emulator-5556", "emu", "avd", "name") })
    }

    // --- Wipe data --------------------------------------------------------------------------------------------------

    private val watch = Avd("Watch_API_34", "Watch", 34, "14", AvdKind.Watch, dir.resolve("Watch_API_34.avd"))

    /** What a wipe leaves in an AVD folder. */
    private val kept = listOf("config.ini", "hardware-qemu.ini", "userdata.img", "sdcard.img", "encryptionkey.img")

    /** [avd]'s folder with what an emulator writes there: the five wipe entries and the files a wipe keeps. */
    private fun avdFolder(avd: Avd): Path {
        val d = Files.createDirectories(avd.dir)
        for (f in kept + WIPE_ENTRIES.filter { it != "snapshots" }) Files.writeString(d.resolve(f), f)
        val snap = Files.createDirectories(d.resolve("snapshots").resolve("default_boot"))
        Files.writeString(snap.resolve("snapshot.pb"), "pb")
        Files.writeString(snap.resolve("ram.bin"), "ram")
        return d
    }

    /** False where symbolic links need rights the test does not have (Windows without developer mode). */
    private fun symlink(link: Path, target: Path): Boolean = try {
        Files.createSymbolicLink(link, target)
        true
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: java.io.IOException) {
        false
    }

    private fun exists(p: Path) = Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)

    @Test
    fun `wipe deletes only data files`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        val other = avdFolder(tablet)
        assertTrue(launcher.wipe(pixel).isSuccess)
        WIPE_ENTRIES.forEach { assertFalse(exists(d.resolve(it)), "$it is deleted") }
        kept.forEach { assertEquals(it, Files.readString(d.resolve(it)), "$it is kept") }
        // Another AVD's folder is untouched.
        (kept + WIPE_ENTRIES).forEach { assertTrue(exists(other.resolve(it)), "the tablet's $it is kept") }
        assertEquals("pb", Files.readString(other.resolve("snapshots").resolve("default_boot").resolve("snapshot.pb")))
        assertEquals(listOf("Wiped Pixel 9. Next start is a cold boot."), notices.map { it.text })
        assertEquals(emptySet(), launcher.wiping.value)
        // Missing entries are fine: a second wipe has nothing to delete and still works.
        assertTrue(launcher.wipe(pixel).isSuccess)
        assertTrue(starter.started.isEmpty(), "a wipe never starts an emulator")
    }

    @Test
    fun `wipe refuses while running or listed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        suspend fun refused(reason: String) {
            val from = notices.size
            assertTrue(launcher.wipe(pixel).isFailure, reason)
            assertEquals(listOf("Couldn't wipe Pixel 9: $reason"), notices.drop(from).map { it.text })
            assertTrue(exists(d.resolve("userdata-qemu.img")) && exists(d.resolve("snapshots")), "nothing deleted ($reason)")
        }

        // Ours, booting and then running.
        launcher.start(pixel, sdk)
        runCurrent()
        refused("it's running.")
        launcher.stop(pixel.id)
        runCurrent()
        bootPixel(launcher)
        assertEquals(AvdState.Running("emulator-5554"), launcher.stateOf(pixel.id))
        refused("it's running.")
        // Stopping: the emulator is still listed.
        adb.onKill = {}
        launcher.stop(pixel.id, pixel.name)
        runCurrent()
        assertEquals(AvdState.Stopping("emulator-5554"), launcher.stateOf(pixel.id))
        refused("it's still stopping.")
        devices.value = emptyList()
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        // Unlisted but still saving its snapshot: refused until the process exits.
        refused("it's still stopping.")
        starter.started.last().process.exit.complete(0)
        runCurrent()

        // Started elsewhere and matched by `emu avd name`.
        adb.avdNames["emulator-5556"] = pixel.id
        devices.value = listOf(emulator("emulator-5556"))
        runCurrent()
        assertEquals(AvdState.Running("emulator-5556"), launcher.stateOf(pixel.id))
        refused("it's running.")
        devices.value = emptyList()
        runCurrent()

        // Listed but not matched yet (offline, so not asked): the wipe asks it.
        adb.avdNames["emulator-5558"] = pixel.id
        devices.value = listOf(emulator("emulator-5558", DeviceState.Offline, info = false))
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        refused("it's running.")
        // One that cannot say which AVD it runs refuses too.
        devices.value = listOf(emulator("emulator-5560", DeviceState.Offline, info = false))
        runCurrent()
        refused("couldn't tell which AVD emulator-5560 runs.")

        // Another AVD's emulator does not stop the wipe.
        adb.avdNames["emulator-5562"] = tablet.id
        devices.value = listOf(emulator("emulator-5562", DeviceState.Offline, info = false))
        runCurrent()
        assertTrue(launcher.wipe(pixel).isSuccess)
        assertFalse(exists(d.resolve("userdata-qemu.img")))
    }

    @Test
    fun `wipe never follows a symlink out of the avd dir`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val outside = Files.createDirectories(dir.resolve("outside"))
        Files.writeString(outside.resolve("precious.img"), "keep")
        Files.createDirectories(outside.resolve("folder"))
        Files.writeString(outside.resolve("folder").resolve("inner.bin"), "keep")

        // A data image linked to a file outside: refused before anything is deleted.
        val p = avdFolder(pixel)
        Files.delete(p.resolve("userdata-qemu.img"))
        if (!symlink(p.resolve("userdata-qemu.img"), outside.resolve("precious.img"))) return@runTest
        assertTrue(launcher.wipe(pixel).isFailure)
        assertEquals(
            "Couldn't wipe Pixel 9: userdata-qemu.img points outside its AVD folder. Nothing was deleted.",
            notices.last().text,
        )
        assertTrue(Files.isSymbolicLink(p.resolve("userdata-qemu.img")))
        assertTrue(exists(p.resolve("cache.img")) && exists(p.resolve("snapshots")), "nothing deleted")

        // The snapshots folder linked to a folder outside: refused.
        val t = avdFolder(tablet)
        Files.walk(t.resolve("snapshots")).use { s -> s.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        assertTrue(symlink(t.resolve("snapshots"), outside.resolve("folder")))
        assertTrue(launcher.wipe(tablet).isFailure)
        assertTrue(exists(t.resolve("cache.img")))

        // Links inside snapshots, and a data image linked to a file inside the folder: only the links go.
        val w = avdFolder(watch)
        val boot = w.resolve("snapshots").resolve("default_boot")
        assertTrue(symlink(boot.resolve("linked-dir"), outside.resolve("folder")))
        assertTrue(symlink(boot.resolve("linked-file"), outside.resolve("precious.img")))
        Files.delete(w.resolve("cache.img"))
        assertTrue(symlink(w.resolve("cache.img"), w.resolve("sdcard.img")))
        assertTrue(launcher.wipe(watch).isSuccess, notices.last().text)
        WIPE_ENTRIES.forEach { assertFalse(exists(w.resolve(it)), "$it is deleted") }
        assertEquals("sdcard.img", Files.readString(w.resolve("sdcard.img")))

        // Nothing outside was touched.
        assertEquals("keep", Files.readString(outside.resolve("precious.img")))
        assertEquals("keep", Files.readString(outside.resolve("folder").resolve("inner.bin")))
    }

    @Test
    fun `wipe waits for our emulator process to exit after a stop while unlisted`() = runTest {
        starter.exitOnDestroy = false
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        launcher.start(pixel, sdk)
        runCurrent()
        launcher.stop(pixel.id)
        runCurrent()
        // The row is Stopped at once, but the process is still going down.
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertEquals(setOf(pixel.id), launcher.processAlive.value)
        assertTrue(launcher.wipe(pixel).isFailure)
        assertEquals("Couldn't wipe Pixel 9: it's still stopping.", notices.last().text)
        assertTrue(exists(d.resolve("userdata-qemu.img")) && exists(d.resolve("snapshots")))

        // Killed after the grace period: now it can be wiped.
        advanceTimeBy(6_000)
        runCurrent()
        assertTrue(starter.started.single().process.forced)
        assertEquals(emptySet(), launcher.processAlive.value)
        assertTrue(launcher.wipe(pixel).isSuccess)
        assertFalse(exists(d.resolve("userdata-qemu.img")))
    }

    @Test
    fun `stale lock files left by an exited emulator do not stop a wipe`() = runTest {
        val launcher = launcher()
        // Every AVD that ever booted keeps an empty multiinstance.lock; a crash leaves the pid lock behind.
        for (pid in listOf(Long.MAX_VALUE.toString(), "not a pid", "")) {
            val d = avdFolder(pixel)
            Files.writeString(d.resolve(INSTANCE_LOCK), "")
            Files.writeString(d.resolve(PID_LOCK), pid)
            assertTrue(launcher.wipe(pixel).isSuccess, "pid '$pid'")
            assertFalse(exists(d.resolve("userdata-qemu.img")))
            // The lock files are not the wipe's to delete.
            assertTrue(exists(d.resolve(INSTANCE_LOCK)) && exists(d.resolve(PID_LOCK)))
        }
    }

    @Test
    fun `a pid lock of a live process refuses a wipe`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        val live = ProcessHandle.current().pid().toString()
        Files.writeString(d.resolve(PID_LOCK), live)
        assertTrue(launcher.wipe(pixel).isFailure)
        assertEquals("Couldn't wipe Pixel 9: it's running (hardware-qemu.ini.lock is held).", notices.last().text)
        assertTrue(exists(d.resolve("userdata-qemu.img")) && exists(d.resolve("snapshots")), "nothing deleted")
        // Windows writes it as a folder holding a pid file.
        Files.delete(d.resolve(PID_LOCK))
        Files.writeString(Files.createDirectories(d.resolve(PID_LOCK)).resolve("pid"), live)
        assertTrue(launcher.wipe(pixel).isFailure)
        assertEquals(null, heldAvdLock(d) { false })
    }

    @Test
    fun `a held multiinstance lock refuses a wipe`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        Files.writeString(d.resolve(INSTANCE_LOCK), "")
        java.nio.channels.FileChannel.open(d.resolve(INSTANCE_LOCK), java.nio.file.StandardOpenOption.WRITE).use { channel ->
            val lock = channel.lock()
            assertTrue(launcher.wipe(pixel).isFailure)
            assertEquals("Couldn't wipe Pixel 9: it's running (multiinstance.lock is held).", notices.last().text)
            assertTrue(exists(d.resolve("userdata-qemu.img")), "nothing deleted")
            lock.release()
        }
        // Released: the wipe goes ahead.
        assertTrue(launcher.wipe(pixel).isSuccess)
        assertFalse(exists(d.resolve("userdata-qemu.img")))
    }

    @Test
    fun `wipe refuses a folder without config ini`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = avdFolder(pixel)
        Files.delete(d.resolve("config.ini"))
        assertTrue(launcher.wipe(pixel).isFailure)
        assertEquals("Couldn't wipe Pixel 9: its folder has no config.ini. Nothing was deleted.", notices.last().text)
        assertTrue(exists(d.resolve("cache.img")) && exists(d.resolve("snapshots")))
    }

    @Test
    fun `wipe deletes the snapshots first`() {
        assertEquals("snapshots", WIPE_ENTRIES.first())
    }

    @Test
    fun `start during a wipe is refused`() = runTest {
        val hold = CompletableDeferred<Unit>()
        val wiped = mutableListOf<Path>()
        val launcher = launcher(wipeData = { wiped.add(it); hold.await() })
        val notices = notices(launcher)
        val wipe = async { launcher.wipe(pixel) }
        runCurrent()
        assertEquals(listOf(pixel.dir), wiped)
        assertEquals(setOf(pixel.id), launcher.wiping.value)

        // Start and Cold boot are refused while the files are being deleted; another AVD starts.
        launcher.start(pixel, sdk)
        launcher.start(pixel, sdk, cold = true)
        runCurrent()
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
        assertTrue(starter.started.isEmpty())
        launcher.start(tablet, sdk)
        runCurrent()
        assertEquals(1, starter.started.size)
        // A second wipe of the same AVD is refused.
        assertTrue(launcher.wipe(pixel).isFailure)

        hold.complete(Unit)
        runCurrent()
        assertTrue(wipe.await().isSuccess)
        assertEquals(emptySet(), launcher.wiping.value)
        assertEquals(
            listOf(
                "Pixel 9 is still being wiped. Start it once that finishes.",
                "Pixel 9 is still being wiped. Start it once that finishes.",
                "Couldn't wipe Pixel 9: it's already being wiped.",
                "Wiped Pixel 9. Next start is a cold boot.",
            ),
            notices.map { it.text },
        )
        // Once wiped it starts.
        launcher.start(pixel, sdk)
        runCurrent()
        assertTrue(launcher.stateOf(pixel.id) is AvdState.Booting)
    }

    private val sysdir34 = "system-images/android-34/google_apis/arm64-v8a/"
    private val android14 = SystemImage(
        ApiLevel(34), "google_apis", "Google APIs", "arm64-v8a",
        sdkRoot.resolve("system-images").resolve("android-34").resolve("google_apis").resolve("arm64-v8a"),
    )

    /** [avd]'s folder and `.ini`, on the Android 14 image. */
    private fun savedAvd(avd: Avd): Path {
        val d = avdFolder(avd)
        Files.writeString(d.resolve("config.ini"), "image.sysdir.1=$sysdir34\n")
        Files.writeString(avd.ini, "path=$d\n")
        return d
    }

    private fun installAndroid14() {
        Files.createDirectories(android14.dir)
        Files.writeString(android14.dir.resolve("system.img"), "img")
        Files.writeString(android14.dir.resolve("source.properties"), "SystemImage.TagId=google_apis\n")
    }

    private suspend fun EmulatorLauncher.deletePixel(image: SystemImage? = null) = delete(pixel, image, sdkRoot, listOf(dir))

    @Test
    fun `delete removes the emulator and says what it freed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        val other = savedAvd(tablet)
        installAndroid14()
        assertEquals(Result.success(3L shl 30), launcher.deletePixel())
        assertFalse(exists(d) || exists(pixel.ini))
        assertTrue(exists(other.resolve("userdata-qemu.img")) && exists(tablet.ini))
        assertTrue(exists(android14.dir.resolve("system.img")), "the image was not asked for")
        assertEquals(listOf("Deleted Pixel 9. Freed 3.0 GB."), notices.map { it.text })
        assertEquals(emptySet(), launcher.deleting.value)
    }

    @Test
    fun `delete takes the image only this emulator used`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        savedAvd(pixel)
        installAndroid14()
        assertEquals(Result.success(6L shl 30), launcher.launchDelete(pixel, android14, sdkRoot, listOf(dir)).await())
        assertFalse(exists(android14.dir))
        assertEquals(listOf("Deleted Pixel 9. Freed 6.0 GB."), notices.map { it.text })
    }

    @Test
    fun `an unknown size counts as nothing and leaves out what was freed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        savedAvd(pixel)
        installAndroid14()
        sizeOf = { if (it.endsWith("arm64-v8a")) null else 1024 }
        assertEquals(Result.success(1024L), launcher.deletePixel(android14))
        assertEquals(listOf("Deleted Pixel 9."), notices.map { it.text })
    }

    @Test
    fun `delete refuses while running or listed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        installAndroid14()
        suspend fun refused(reason: String) {
            val from = notices.size
            assertTrue(launcher.deletePixel(android14).isFailure, reason)
            assertEquals(listOf("Couldn't delete Pixel 9: $reason"), notices.drop(from).map { it.text })
            assertTrue(exists(d.resolve("userdata-qemu.img")) && exists(pixel.ini), "nothing deleted ($reason)")
            assertTrue(exists(android14.dir.resolve("system.img")), "the image is kept ($reason)")
        }

        // Ours, booting and then running.
        launcher.start(pixel, sdk)
        runCurrent()
        refused("it's running.")
        launcher.stop(pixel.id)
        runCurrent()
        bootPixel(launcher)
        refused("it's running.")
        // Stopping: the emulator is still listed.
        adb.onKill = {}
        launcher.stop(pixel.id, pixel.name)
        runCurrent()
        refused("it's still stopping.")
        devices.value = emptyList()
        runCurrent()
        // Unlisted but still saving its snapshot: refused until the process exits.
        refused("it's still stopping.")
        starter.started.last().process.exit.complete(0)
        runCurrent()

        // Started elsewhere and matched by `emu avd name`.
        adb.avdNames["emulator-5556"] = pixel.id
        devices.value = listOf(emulator("emulator-5556"))
        runCurrent()
        refused("it's running.")
        devices.value = emptyList()
        runCurrent()

        // Listed but not matched yet (offline, so not asked): the delete asks it.
        adb.avdNames["emulator-5558"] = pixel.id
        devices.value = listOf(emulator("emulator-5558", DeviceState.Offline, info = false))
        runCurrent()
        refused("it's running.")
        // One that cannot say which AVD it runs refuses too.
        devices.value = listOf(emulator("emulator-5560", DeviceState.Offline, info = false))
        runCurrent()
        refused("couldn't tell which AVD emulator-5560 runs.")

        // Another AVD's emulator does not stop the delete.
        adb.avdNames["emulator-5562"] = tablet.id
        devices.value = listOf(emulator("emulator-5562", DeviceState.Offline, info = false))
        runCurrent()
        assertTrue(launcher.deletePixel().isSuccess)
        assertFalse(exists(d))
    }

    @Test
    fun `start and wipe are refused while deleting`() = runTest {
        val hold = CompletableDeferred<Unit>()
        val launcher = launcher(deleteAvd = { _, _ -> hold.await() })
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        val delete = async { launcher.deletePixel() }
        runCurrent()
        assertEquals(setOf(pixel.id), launcher.deleting.value)

        launcher.start(pixel, sdk)
        runCurrent()
        assertTrue(starter.started.isEmpty())
        assertTrue(launcher.wipe(pixel).isFailure)
        assertTrue(launcher.deletePixel().isFailure)
        assertTrue(exists(d.resolve("userdata-qemu.img")))
        // Another AVD starts.
        launcher.start(tablet, sdk)
        runCurrent()
        assertEquals(1, starter.started.size)

        hold.complete(Unit)
        assertTrue(delete.await().isSuccess)
        assertEquals(emptySet(), launcher.deleting.value)
        assertEquals(
            listOf(
                "Pixel 9 is being deleted.",
                "Couldn't wipe Pixel 9: it's being deleted.",
                "Couldn't delete Pixel 9: it's already being deleted.",
                "Deleted Pixel 9. Freed 3.0 GB.",
            ),
            notices.map { it.text },
        )
    }

    @Test
    fun `delete is refused during a wipe`() = runTest {
        val hold = CompletableDeferred<Unit>()
        val launcher = launcher(wipeData = { hold.await() })
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        val wipe = async { launcher.wipe(pixel) }
        runCurrent()
        assertTrue(launcher.deletePixel().isFailure)
        assertEquals("Couldn't delete Pixel 9: it's still being wiped.", notices.last().text)
        assertTrue(exists(d))
        hold.complete(Unit)
        assertTrue(wipe.await().isSuccess)
    }

    @Test
    fun `an avd that is already gone says so`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        installAndroid14()
        assertTrue(launcher.deletePixel(android14).isFailure)
        assertEquals(listOf("Couldn't delete Pixel 9: it's already gone."), notices.map { it.text })
        assertTrue(exists(android14.dir.resolve("system.img")))
        assertEquals(emptySet(), launcher.deleting.value)
    }

    @Test
    fun `the image is checked again before it goes`() = runTest {
        // Another emulator that uses it appears while this one is deleted, long after the dialog looked.
        val launcher = launcher(deleteAvd = { avd, keep -> savedAvd(tablet); deleteAvdFiles(avd, keep) })
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        installAndroid14()
        assertEquals(ImageUse.OnlyThis, imageUse(pixel, android14, listOf(dir)))
        assertEquals(Result.success(3L shl 30), launcher.deletePixel(android14))
        assertFalse(exists(d))
        assertTrue(exists(android14.dir.resolve("system.img")))
        assertEquals(listOf("Deleted Pixel 9. Android 14 was kept: another emulator uses it."), notices.map { it.text })
    }

    @Test
    fun `a create of the same name during a delete does not lose its image unnoticed`() = runTest {
        lateinit var launcher: EmulatorLauncher
        lateinit var created: Deferred<Result<Avd>>
        val new = NewAvd("Pixel 9 API 36", deviceProfiles.first(), android14)
        // The id is free here, and the image not deleted yet.
        launcher = launcher(deleteAvd = { avd, keep ->
            deleteAvdFiles(avd, keep)
            created = launcher.launchCreate(new, dir)
            yield()
        })
        val notices = notices(launcher)
        savedAvd(pixel)
        installAndroid14()
        assertTrue(launcher.deletePixel(android14).isSuccess)
        assertTrue(created.await().isFailure)
        assertEquals(emptyList(), readAvds(dir))
        assertFalse(exists(android14.dir))
        assertEquals("Couldn't create Pixel 9 API 36: Android 14 is no longer on this computer.", notices.last().text)
    }

    @Test
    fun `an image nobody can vouch for is kept`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        savedAvd(pixel)
        installAndroid14()
        Files.writeString(dir.resolve("Broken.ini"), "path=${dir.resolve("nowhere")}\n")
        assertTrue(launcher.deletePixel(android14).isSuccess)
        assertTrue(exists(android14.dir.resolve("system.img")))
        assertEquals(
            listOf("Deleted Pixel 9. Android 14 was kept: couldn't tell if another emulator uses it."),
            notices.map { it.text },
        )
    }

    @Test
    fun `an image that cannot be deleted does not undo the delete`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        savedAvd(pixel)
        val outside = Files.createDirectories(dir.resolve("a/b/c/d"))
        assertEquals(Result.success(3L shl 30), launcher.deletePixel(android14.copy(dir = outside)))
        assertTrue(exists(outside))
        assertEquals(
            listOf("Deleted Pixel 9. Couldn't delete Android 14: it isn't an Android version of this SDK."),
            notices.map { it.text },
        )
    }

    @Test
    fun `a half deleted image says what is left and where`() = runTest {
        val launcher = launcher(
            deleteImage = { image, root, keep ->
                deleteSystemImage(image, root, keep) {
                    if (it.endsWith("system.img")) throw java.io.IOException("system.img is in use") else Files.delete(it)
                }
            },
        )
        val notices = notices(launcher)
        savedAvd(pixel)
        installAndroid14()
        assertEquals(Result.success(3L shl 30), launcher.deletePixel(android14))
        assertFalse(exists(pixel.dir))
        assertEquals(
            listOf("Deleted Pixel 9. Android 14 wasn't fully removed: system.img is in use. What's left is in ${android14.dir}."),
            notices.map { it.text },
        )
    }

    private fun installed(api: Int): SystemImage {
        val folder = sdkRoot.resolve("system-images").resolve("android-$api").resolve("google_apis").resolve("arm64-v8a")
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("system.img"), "img")
        Files.writeString(folder.resolve("source.properties"), "SystemImage.TagId=google_apis\n")
        return android14.copy(api = ApiLevel(api), dir = folder)
    }

    private fun EmulatorLauncher.deleteImages(vararg images: SystemImage, isNeeded: (SystemImage) -> Boolean = { false }) =
        launchDeleteImages(images.toList(), sdkRoot, listOf(dir), isNeeded)

    @Test
    fun `deleting unused versions says in one notice what was freed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val (a, b, c) = listOf(34, 35, 36).map(::installed)
        assertEquals(listOf(a), launcher.deleteImages(a).await())
        assertEquals(listOf(b, c), launcher.deleteImages(b, c).await())
        assertTrue(listOf(a, b, c).none { exists(it.dir) })
        assertEquals(listOf("Deleted Android 14. Freed 3.0 GB.", "Deleted 2 versions. Freed 6.0 GB."), notices.map { it.text })
        assertEquals(emptySet(), launcher.deletingImages.value)
    }

    @Test
    fun `an unmeasured version leaves out what was freed`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val (a, b) = listOf(34, 35).map(::installed)
        val unmeasured = a.dir.toRealPath()
        sizeOf = { if (it == unmeasured) null else 1024 }
        launcher.deleteImages(a, b).await()
        assertEquals(listOf("Deleted 2 versions."), notices.map { it.text })
    }

    @Test
    fun `a version used since the review is kept`() = runTest {
        val launcher = launcher(
            // As if made in Android Studio while the first one is deleted.
            deleteImage = { image, root, keep -> savedAvd(pixel); deleteSystemImage(image, root, keep) },
        )
        val notices = notices(launcher)
        val (used, unused) = listOf(34, 35).map(::installed)
        assertEquals(listOf(unused), launcher.deleteImages(unused, used).await())
        assertTrue(exists(used.dir.resolve("system.img")) && exists(used.dir.resolve("source.properties")))
        assertEquals(listOf("Deleted Android 15. Freed 3.0 GB. Kept Android 14: an emulator uses it now."), notices.map { it.text })
    }

    @Test
    fun `a version used in another avd home since the review is kept`() = runTest {
        val other = Files.createDirectories(sdkRoot.resolveSibling("studio"))
        val launcher = launcher(
            deleteImage = { image, root, keep ->
                val d = Files.createDirectories(other.resolve("Studio.avd"))
                Files.writeString(d.resolve("config.ini"), "image.sysdir.1=$sysdir34\n")
                Files.writeString(other.resolve("Studio.ini"), "path=$d\n")
                deleteSystemImage(image, root, keep)
            },
        )
        val notices = notices(launcher)
        val (used, unused) = listOf(34, 35).map(::installed)
        assertEquals(listOf(unused), launcher.launchDeleteImages(listOf(unused, used), sdkRoot, listOf(dir, other)) { false }.await())
        assertTrue(exists(used.dir.resolve("system.img")))
        // Nor with an emulator that is deleted.
        savedAvd(pixel)
        assertTrue(launcher.delete(pixel, used, sdkRoot, listOf(dir, other)).isSuccess)
        assertTrue(exists(used.dir.resolve("system.img")))
        assertEquals("Deleted Pixel 9. Android 14 was kept: another emulator uses it.", notices.last().text)
    }

    @Test
    fun `nothing that holds another avd home is deleted`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val image = installed(34)
        val inImage = Files.createDirectories(image.dir.resolve("avd"))
        assertEquals(emptyList(), launcher.launchDeleteImages(listOf(image), sdkRoot, listOf(dir, inImage)) { false }.await())
        assertEquals("Couldn't delete Android 14: it isn't an Android version of this SDK.", notices.last().text)
        val inAvd = Files.createDirectories(savedAvd(pixel).resolve("avd"))
        assertTrue(launcher.delete(pixel, null, sdkRoot, listOf(dir, inAvd)).isFailure)
        assertTrue("holds more than this emulator" in notices.last().text, notices.last().text)
        assertTrue(exists(inImage) && exists(inAvd))
    }

    @Test
    fun `what was freed is left out when it is next to nothing`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val (a, b) = listOf(34, 35).map(::installed)
        sizeOf = { 52_428 }
        launcher.deleteImages(a).await()
        sizeOf = { 52_429 }
        launcher.deleteImages(b).await()
        savedAvd(pixel)
        sizeOf = { 1024 }
        launcher.deletePixel()
        assertEquals(listOf("Deleted Android 14.", "Deleted Android 15. Freed 0.1 MB.", "Deleted Pixel 9."), notices.map { it.text })
    }

    @Test
    fun `a version that a new emulator waits for is kept, asked right before the delete`() = runTest {
        val needed = mutableSetOf<SystemImage>()
        val (a, b, c) = listOf(34, 35, 36).map(::installed)
        val launcher = launcher(deleteImage = { image, root, keep -> needed += listOf(b, c); deleteSystemImage(image, root, keep) })
        val notices = notices(launcher)
        assertEquals(listOf(a), launcher.deleteImages(a, b, c) { it in needed }.await())
        assertTrue(exists(b.dir.resolve("system.img")) && exists(c.dir.resolve("system.img")))
        assertEquals(listOf("Deleted Android 14. Freed 3.0 GB. Kept 2 versions: emulators use them now."), notices.map { it.text })
    }

    @Test
    fun `no version is deleted while an avd cannot be read`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val image = installed(34)
        Files.writeString(dir.resolve("Broken.ini"), "path=${dir.resolve("nowhere")}\n")
        assertEquals(emptyList(), launcher.deleteImages(image).await())
        assertTrue(exists(image.dir.resolve("system.img")))
        assertEquals(listOf("Kept Android 14: couldn't tell if an emulator uses it."), notices.map { it.text })
    }

    @Test
    fun `a version that cannot be deleted says why, and the others still go`() = runTest {
        val (a, b, c) = listOf(34, 35, 36).map(::installed)
        val launcher = launcher(
            deleteImage = { image, root, keep ->
                deleteSystemImage(image, root, keep) {
                    if (it == a.dir.toRealPath().resolve("system.img")) throw java.io.IOException("system.img is in use") else Files.delete(it)
                }
            },
        )
        val notices = notices(launcher)
        val outside = c.copy(dir = Files.createDirectories(dir.resolve("a/b/c/d")))
        c.dir.toFile().deleteRecursively()
        assertEquals(listOf(b), launcher.deleteImages(a, outside, c, b).await())
        assertTrue(exists(outside.dir))
        assertEquals(
            listOf(
                "Deleted Android 15. Freed 3.0 GB. " +
                    "Android 14 wasn't fully removed: system.img is in use. What's left is in ${a.dir}. " +
                    "Couldn't delete Android 16: it isn't an Android version of this SDK. " +
                    "Couldn't delete Android 16: it's already gone.",
            ),
            notices.map { it.text },
        )
        assertEquals(emptySet(), launcher.deletingImages.value)
    }

    @Test
    fun `a version is deleted once, however often it is asked`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val (a, b) = listOf(34, 35).map(::installed)
        val first = launcher.deleteImages(a, a)
        assertEquals(setOf(a.dir), launcher.deletingImages.value)
        val second = launcher.deleteImages(a, b)
        val third = launcher.deleteImages(a, b)
        assertEquals(listOf(listOf(a), listOf(b), emptyList()), listOf(first, second, third).map { it.await() })
        assertEquals(listOf("Deleted Android 14. Freed 3.0 GB.", "Deleted Android 15. Freed 3.0 GB."), notices.map { it.text })
    }

    @Test
    fun `a create and an install wait for a version that is being deleted`() = runTest {
        lateinit var launcher: EmulatorLauncher
        lateinit var created: Deferred<Result<Avd>>
        lateinit var installs: Deferred<Boolean>
        launcher = launcher(deleteImage = { image, root, keep ->
            // Both come after the last check, with the version still whole.
            created = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) {
                launcher.create(NewAvd("New", deviceProfiles.first(), image), dir)
            }
            installs = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) {
                launcher.awaitDeletes()
                exists(image.dir)
            }
            deleteSystemImage(image, root, keep)
        })
        val image = installed(34)
        launcher.deleteImages(image).await()
        assertEquals("Android 14 is no longer on this computer", created.await().exceptionOrNull()?.message)
        assertEquals(emptyList(), readAvds(dir))
        assertFalse(installs.await(), "an install would find it, or be emptied with it")
    }

    @Test
    fun `an emulator that starts while the size is measured is not deleted`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val d = savedAvd(pixel)
        sizeOf = { Files.writeString(d.resolve(PID_LOCK), ProcessHandle.current().pid().toString()); 1024 }
        assertTrue(launcher.deletePixel().isFailure)
        assertEquals("Couldn't delete Pixel 9: it's running (hardware-qemu.ini.lock is held).", notices.last().text)
        assertTrue(exists(d.resolve("userdata-qemu.img")) && exists(pixel.ini))
    }

    @Test
    fun `a corrupt ini cannot delete the sdk or the avd home`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        installAndroid14()
        val measured = mutableListOf<Path>()
        sizeOf = { measured.add(it); 1024 }
        for (folder in listOf(dir, sdkRoot, sdkRoot.resolve("system-images"))) {
            Files.writeString(folder.resolve("config.ini"), "")
            assertTrue(launcher.delete(pixel.copy(dir = folder, ini = pixel.ini), null, sdkRoot, listOf(dir)).isFailure)
            assertTrue("holds more than this emulator" in notices.last().text, notices.last().text)
        }
        assertEquals(emptyList(), measured, "a corrupt path could be the whole disk")
        assertTrue(exists(android14.dir.resolve("system.img")))
    }

    @Test
    fun `delete forgets the saved prefs`() = runTest {
        val launcher = launcher()
        settings.update {
            it.copy(emulatorPrefs = mapOf(pixel.id to EmulatorPrefs(showWindow = true), tablet.id to EmulatorPrefs(showWindow = true)))
        }
        // A failed delete keeps them.
        assertTrue(launcher.deletePixel().isFailure)
        assertEquals(setOf(pixel.id, tablet.id), settings.settings.value.emulatorPrefs.keys)
        savedAvd(pixel)
        assertTrue(launcher.deletePixel().isSuccess)
        assertEquals(setOf(tablet.id), settings.settings.value.emulatorPrefs.keys)
    }

    @Test
    fun `delete forgets a failed start`() = runTest {
        val launcher = launcher()
        savedAvd(pixel)
        launcher.start(pixel, sdk)
        runCurrent()
        starter.started.single().process.exit.complete(1)
        runCurrent()
        assertTrue(launcher.stateOf(pixel.id) is AvdState.Failed)
        // A new emulator can get the same id, and would show the old failure.
        assertTrue(launcher.deletePixel().isSuccess)
        assertEquals(AvdState.Stopped, launcher.stateOf(pixel.id))
    }

    @Test
    fun `creates of the same name at once each get their own files`() = runTest {
        installAndroid14()
        val home = dir.resolve("new-avds")
        val launcher = launcher(ioContext = Dispatchers.IO)
        val new = NewAvd("Pixel 9", deviceProfiles.first(), android14)
        val results = withContext(Dispatchers.Default) { List(8) { launcher.launchCreate(new, home) }.awaitAll() }
        assertEquals(8, results.map { it.getOrThrow().id }.toSet().size)
        assertEquals(8, readAvds(home).size)
    }

    @Test
    fun `create forgets an emulator with the same id that was deleted elsewhere`() = runTest {
        installAndroid14()
        val launcher = launcher()
        val old = pixel.copy(id = "Pixel_9")
        settings.update {
            it.copy(emulatorPrefs = mapOf(old.id to EmulatorPrefs(showWindow = true), tablet.id to EmulatorPrefs(showWindow = true)))
        }
        launcher.start(old, sdk)
        runCurrent()
        starter.started.single().process.exit.complete(1)
        runCurrent()
        val new = NewAvd("Pixel 9", deviceProfiles.first(), android14)
        // A create that fails forgets nothing.
        assertTrue(launcher.create(new.copy(image = android14.copy(dir = dir.resolve("gone"))), dir.resolve("new-avds")).isFailure)
        assertTrue(launcher.stateOf(old.id) is AvdState.Failed)
        assertEquals(setOf(old.id, tablet.id), settings.settings.value.emulatorPrefs.keys)

        assertEquals(old.id, launcher.create(new, dir.resolve("new-avds")).getOrThrow().id)
        assertEquals(AvdState.Stopped, launcher.stateOf(old.id))
        assertEquals(setOf(tablet.id), settings.settings.value.emulatorPrefs.keys)
    }

    @Test
    fun `create can leave its failure to the caller, but always says it succeeded`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val home = dir.resolve("new-avds")
        val new = NewAvd("Pixel 9", deviceProfiles.first(), android14)
        assertTrue(launcher.create(new, home, failureNotice = false).isFailure)
        assertEquals(emptyList(), notices)
        installAndroid14()
        assertTrue(launcher.create(new, home, failureNotice = false).isSuccess)
        assertEquals(listOf("Pixel 9 was created."), notices.map { it.text })
    }

    @Test
    fun `a downloaded version writes the same files as an installed one`() = runTest {
        installAndroid14()
        val launcher = launcher()
        val installed = installedImages(sdkRoot, listOf(android14.abi)).single()
        // Google's lists name some tags otherwise than the image itself does.
        val offered = installed.copy(
            tagDisplay = "From the list",
            download = RemotePackage("", Revision(1), "", License("", ""), "", 1, "", null, ""),
        )
        fun configOf(avd: Avd) = Files.readString(avd.dir.resolve("config.ini"))
        val fromInstalled = launcher.create(NewAvd("Pixel 9", deviceProfiles.first(), installed), dir.resolve("a")).getOrThrow()
        val fromOffered = launcher.create(NewAvd("Pixel 9", deviceProfiles.first(), offered), dir.resolve("b")).getOrThrow()
        assertEquals(configOf(fromInstalled), configOf(fromOffered))
    }

    @Test
    fun `create refuses an android version that is gone`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val home = dir.resolve("new-avds")
        // Never installed, as after a delete that took it while the dialog was open.
        assertTrue(launcher.create(NewAvd("Pixel 9", deviceProfiles.first(), android14), home).isFailure)
        assertEquals(listOf("Couldn't create Pixel 9: Android 14 is no longer on this computer."), notices.map { it.text })
        assertFalse(Files.exists(home))
    }

    @Test
    fun `system process destroy reaches its children`() {
        if (com.programmersbox.scrcpyviewer.Os.isWindows) return
        val raw = ProcessBuilder("sh", "-c", "sleep 30 & sleep 30").start()
        val process = SystemEmulatorProcess(raw)
        var children = emptyList<ProcessHandle>()
        val deadline = System.currentTimeMillis() + 5_000
        while (children.size < 2 && System.currentTimeMillis() < deadline) {
            children = raw.descendants().toList()
            Thread.sleep(20)
        }
        assertTrue(children.isNotEmpty(), "sh started no child")
        process.destroy()
        children.forEach { it.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS) }
        assertTrue(children.none { it.isAlive })
        raw.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS)
    }
}
