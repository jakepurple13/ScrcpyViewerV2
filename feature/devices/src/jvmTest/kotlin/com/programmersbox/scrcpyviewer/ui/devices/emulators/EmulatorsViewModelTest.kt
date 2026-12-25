package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.packages.accept
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.CreatePlan
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.Outcome
import com.programmersbox.scrcpyviewer.emulator.EmulatorDownloads
import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.emulator.BootStage
import com.programmersbox.scrcpyviewer.emulator.EmulatorEnvironment
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.emulator.EmulatorNotice
import com.programmersbox.scrcpyviewer.emulator.EmulatorProcess
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.ProcessStarter
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.avdFingerprint
import com.programmersbox.scrcpyviewer.emulator.deleteAvdFiles
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.hostAbis
import com.programmersbox.scrcpyviewer.emulator.installedImages
import com.programmersbox.scrcpyviewer.emulator.readAvds
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmulatorsViewModelTest {
    private val tmp: Path = Files.createTempDirectory("emulators-vm")
    private val home = tmp.resolve("home")
    private val avdHome = tmp.resolve("avd")
    private val sdkRoot = tmp.resolve("sdk")
    private val env = mutableMapOf<String, String>()
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val requested = MutableSharedFlow<String>(replay = 16)
    private val adb = FakeAdb()
    private val starter = FakeStarter()
    private val measured = mutableListOf<String>()
    private val hostAbi = hostAbis().first()

    /** Downloads of the queue wait for this. */
    private val installGate = CompletableDeferred<Unit>()

    /** Set to hold the queue's creates after their files are written. */
    private var createGate: CompletableDeferred<Unit>? = null
    private val installs = mutableListOf<Path>()
    private val cleaned = mutableListOf<Path>()

    /** What looking for leftovers finds in the SDK. */
    private var onClean: () -> Boolean = { false }
    private val license = License("android-sdk-license", "Terms")
    private var freeBytes = 100 * GB

    private val checks = mutableListOf<FakeProcess>()
    private val turnOnCode = CompletableDeferred<Int>()

    /** Set to hold the queue's tool downloads. */
    private var toolGate: CompletableDeferred<Unit>? = null

    init {
        Files.createDirectories(home)
    }

    private fun TestScope.downloads(launcher: EmulatorLauncher) = EmulatorDownloads(
        scope = backgroundScope,
        installPackage = { pkg, _, target, _, onStep ->
            installs.add(target)
            onStep(InstallStep.Downloading(1, pkg.size))
            if (pkg.path == EMULATOR || pkg.path == PLATFORM_TOOLS) {
                toolGate?.await()
                putTool(target, pkg.path, pkg.revision.label)
            } else {
                installGate.await()
                putImage(target)
            }
        },
        cleanSdk = { cleaned.add(it); onClean() },
        createAvd = { new, avdHome -> launcher.create(new, avdHome, failureNotice = false).also { createGate?.await() } },
        startAvd = launcher::start,
        whileNoneStarts = launcher::whileNoneStarts,
        awaitDeletes = launcher::awaitDeletes,
        isRunning = { false },
        processAlive = launcher.processAlive,
        os = OpenPlatform.Linux,
        io = EmptyCoroutineContext,
    )

    /** The files a tool needs to count as there. */
    private fun putTool(dir: Path, tool: String, revision: String) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve(if (tool == EMULATOR) "emulator" else "adb"), "bin")
        Files.writeString(dir.resolve("source.properties"), "Pkg.Revision=$revision\n")
    }

    private fun tool(path: String, revision: Revision = Revision(37, 3, 10), size: Long = GB / 4) =
        RemotePackage(path, revision, path, license, "https://dl.google.com/$path.zip", size, "", null, "<remotePackage/>")

    private val platformTools = tool(PLATFORM_TOOLS)
    private val emulatorTool = tool(EMULATOR)
    private val bothTools = listOf(platformTools, emulatorTool)

    /** Google's lists: the tools and the images of [apis]. */
    private fun lists(vararg apis: Int): suspend () -> Result<List<RemotePackage>> =
        { Result.success(bothTools + apis.map { remote(it) }) }

    private val defaultRoot = home.resolve("Android").resolve("Sdk")

    private fun EmulatorsViewModel.load() {
        onEvent(EmulatorEvent.LoadVersions)
    }

    private fun putImage(dir: Path) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("system.img"), "img")
        Files.writeString(dir.resolve("source.properties"), "SystemImage.TagId=google_apis\n")
    }

    private fun remote(api: Int, minEmulator: Revision? = null, size: Long = GB) = RemotePackage(
        "system-images;android-$api;google_apis;$hostAbi", Revision(1), "An image", license,
        "https://dl.google.com/$api.zip", size, "", minEmulator, "<remotePackage/>",
    )

    private fun download(api: Int, minEmulator: Revision? = null): SystemImage {
        val dir = sdkRoot.resolve("system-images").resolve("android-$api").resolve("google_apis").resolve(hostAbi)
        return SystemImage(ApiLevel(api), "google_apis", "google_apis", hostAbi, dir, remote(api, minEmulator))
    }

    private class FakeProcess : EmulatorProcess {
        override val exit = CompletableDeferred<Int>()
        override fun destroy() {
            exit.complete(143)
        }

        override fun destroyForcibly() {
            exit.complete(137)
        }
    }

    private class FakeStarter : ProcessStarter {
        val commands = mutableListOf<List<String>>()
        val processes = mutableListOf<FakeProcess>()
        override fun start(command: List<String>, env: Map<String, String>, log: Path): EmulatorProcess {
            commands += command
            return FakeProcess().also { processes += it }
        }
    }

    /** A slow disk: work waits for [release]. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
        }

        fun release() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    private inner class FakeAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
        val avdNames = mutableMapOf<String, String>()
        var kills = true
        override suspend fun shell(serial: String, cmd: String): String = ""
        override suspend fun exec(vararg args: String): ProcessResult {
            val serial = args[1]
            return when (args.drop(2)) {
                listOf("emu", "kill") -> {
                    if (kills) devices.value = devices.value.filterNot { it.serial == serial }
                    ProcessResult(0, "OK\n", "")
                }
                listOf("emu", "avd", "name") ->
                    avdNames[serial]?.let { ProcessResult(0, "$it\nOK\n", "") } ?: ProcessResult(1, "", "error")
                else -> ProcessResult(1, "", "unexpected")
            }
        }
    }

    private fun sdk(withEmulator: Boolean = true) {
        putTool(sdkRoot.resolve("platform-tools"), PLATFORM_TOOLS, "37.0.3")
        if (withEmulator) putTool(sdkRoot.resolve("emulator"), EMULATOR, "37.3.9")
        env["ANDROID_HOME"] = sdkRoot.toString()
    }

    /** Installs an Android version this computer can run, and returns it as the app reads it. */
    private fun installImage(api: Int): SystemImage {
        val dir = Files.createDirectories(sdkRoot.resolve("system-images").resolve("android-$api").resolve("google_apis").resolve(hostAbi))
        Files.writeString(dir.resolve("system.img"), "img")
        Files.writeString(dir.resolve("source.properties"), "SystemImage.TagId=google_apis\n")
        return installedImages(sdkRoot, hostAbis()).first { it.api.major == api }
    }

    private fun newAvd(image: SystemImage, name: String = "Pixel 9") = NewAvd(name, deviceProfiles.first(), image)

    private fun avd(id: String, name: String, api: Int = 36, abi: String = "arm64-v8a") {
        val dir = Files.createDirectories(avdHome.resolve("$id.avd"))
        Files.writeString(
            dir.resolve("config.ini"),
            "avd.ini.displayname=$name\nimage.sysdir.1=system-images/android-$api/google_apis/$abi/\ntag.id=google_apis\n",
        )
        Files.writeString(avdHome.resolve("$id.ini"), "path=$dir\n")
        env["ANDROID_AVD_HOME"] = avdHome.toString()
    }

    private fun emulator(serial: String) = Device(serial, DeviceState.Device, "device", null, null, 1, false, DeviceInfo("sdk_gphone64_arm64", "16", 36))

    private fun TestScope.launcher(
        wipeData: suspend (Path) -> Unit = { error("no wipe expected") },
        deleteAvd: suspend (Avd, List<Path>) -> Unit = { avd, keep -> deleteAvdFiles(avd, keep) },
        ioContext: CoroutineContext = EmptyCoroutineContext,
        // Never checked there, so that only the test of the check has one.
        os: OpenPlatform = OpenPlatform.Mac,
        arch: String = "amd64",
        realArch: suspend () -> String? = { null },
    ) = EmulatorLauncher(
        adb = adb, devices = devices, settings = settings, mirrors = MirrorRequests(requested),
        logDir = tmp.resolve("logs"), scope = backgroundScope, starter = starter,
        clock = { testScheduler.currentTime }, isPortFree = { true }, uiContext = EmptyCoroutineContext,
        wipeData = wipeData, deleteAvd = deleteAvd, sizeOf = { 1L shl 30 }, ioContext = ioContext, os = os,
        startCheck = { _, _ -> FakeProcess().also { checks += it } }, runElevated = { turnOnCode.await() },
        arch = arch, realArch = realArch,
    )

    private fun TestScope.notices(launcher: EmulatorLauncher): List<EmulatorNotice> {
        val list = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(list) }
        return list
    }

    private fun TestScope.control(
        launcher: EmulatorLauncher,
        downloads: EmulatorDownloads = downloads(launcher),
        versions: suspend () -> Result<List<RemotePackage>> = { Result.success(emptyList()) },
        io: CoroutineContext = UnconfinedTestDispatcher(testScheduler),
        freeSpace: (Path) -> Long = { freeBytes },
        os: OpenPlatform = OpenPlatform.Linux,
    ) = EmulatorControl(launcher, downloads, settings, EmulatorEnvironment(env::get, home, { 1L }), versions, backgroundScope, os, io, freeSpace)

    private fun TestScope.viewModel(
        launcher: EmulatorLauncher = launcher(),
        io: CoroutineContext = UnconfinedTestDispatcher(testScheduler),
        sizeOf: (Path) -> Long? = { measured += it.fileName.toString(); 8_804_682_956L },
        reveal: (Path) -> Unit = { error("no reveal expected") },
        fingerprintOf: (Path) -> Any? = ::avdFingerprint,
        scope: CoroutineScope = backgroundScope,
        downloads: EmulatorDownloads = downloads(launcher),
        versions: suspend () -> Result<List<RemotePackage>> = { Result.success(emptyList()) },
        freeSpace: (Path) -> Long = { freeBytes },
        os: OpenPlatform = OpenPlatform.Linux,
        control: EmulatorControl = control(launcher, downloads, versions, io, freeSpace, os),
    ) = EmulatorsViewModel(
        launcher, settings, EmulatorEnvironment(env::get, home, sizeOf), downloads, control, scope,
        os = os, io = io, reveal = reveal, fingerprintOf = fingerprintOf,
    ).also {
        it.onEvent(EmulatorEvent.Reload)
        runCurrent()
    }

    private fun TestScope.failedCheck() {
        checks.last().exit.complete(6)
        runCurrent()
    }

    @Test
    fun `turning virtualization on is said in its row, and starts it again`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        avd("Tablet", "Tablet")
        val vm = viewModel(launcher(os = OpenPlatform.Windows))
        vm.onEvent(EmulatorEvent.ColdBoot("Pixel_9"))
        runCurrent()
        failedCheck()
        vm.onEvent(EmulatorEvent.TurnOnVirtualization("Pixel_9"))
        runCurrent()
        assertEquals(TurnOnStatus.Waiting, vm.row("Pixel_9").turnOn)
        assertEquals(TurnOnStatus.NotAsked, vm.row("Tablet").turnOn, "it has no such problem")
        turnOnCode.complete(0)
        runCurrent()
        assertIs<AvdState.Booting>(vm.row("Pixel_9").state)
        checks.last().exit.complete(0)
        runCurrent()
        assertTrue("-no-snapshot-load" in starter.commands.single())
    }

    @Test
    fun `a needed restart stays in the row through a retry`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        val vm = viewModel(launcher(os = OpenPlatform.Windows))
        vm.onEvent(EmulatorEvent.Start("Pixel_9"))
        runCurrent()
        failedCheck()
        vm.onEvent(EmulatorEvent.TurnOnVirtualization("Pixel_9"))
        turnOnCode.complete(3010)
        runCurrent()
        assertEquals(TurnOnStatus.RestartNeeded, vm.row("Pixel_9").turnOn)
        vm.onEvent(EmulatorEvent.Retry("Pixel_9"))
        runCurrent()
        assertIs<AvdState.Booting>(vm.row("Pixel_9").state)
        failedCheck()
        assertEquals(TurnOnStatus.RestartNeeded, vm.row("Pixel_9").turnOn)
    }

    @Test
    fun `a start after its tools are installed is checked too`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        val vm = viewModel(launcher(os = OpenPlatform.Linux), versions = lists())
        vm.load()
        runCurrent()
        vm.onEvent(EmulatorEvent.InstallAndStart("Pixel_9", cold = false, acceptedLicenses = setOf(license)))
        runCurrent()
        assertEquals(1, checks.size)
        assertIs<AvdState.Booting>(vm.row("Pixel_9").state)
        assertEquals(emptyList(), starter.commands)
        checks.single().exit.complete(11)
        runCurrent()
        assertEquals(AccelProblem.KvmNoAccess, assertIs<AvdState.Failed>(vm.row("Pixel_9").state).problem)
    }

    private fun EmulatorsViewModel.row(id: String) = state.value.rows.first { it.avd.id == id }

    @Test
    fun `no sdk shows the platform default`() = runTest {
        val vm = viewModel()
        assertEquals(SdkLookup.NotFound("~/Android/Sdk", home.resolve("Android").resolve("Sdk")), vm.state.value.sdk)
        assertTrue(vm.state.value.rows.isEmpty())
    }

    @Test
    fun `an sdk without the emulator says so`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        assertEquals(SdkLookup.NoEmulator(sdkRoot), vm.state.value.sdk)
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
    }

    @Test
    fun `an sdk with no avds has no rows`() = runTest {
        sdk()
        val vm = viewModel()
        val found = assertIs<SdkLookup.Found>(vm.state.value.sdk)
        assertEquals("37.3.9", found.sdk.emulatorVersion)
        assertTrue(vm.state.value.rows.isEmpty())
    }

    @Test
    fun `rows are the catalog avds with their state, size and prefs`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        avd("heads_up_api34", "heads_up_api34", api = 34)
        settings.update { it.copy(emulatorPrefs = mapOf("Pixel_9_API_36" to EmulatorPrefs(mirrorWhenReady = true))) }
        val launcher = launcher()
        // One emulator of a catalog AVD, one of an AVD the catalog doesn't have (a Gradle managed device).
        adb.avdNames["emulator-5554"] = "Pixel_9_API_36"
        adb.avdNames["emulator-5556"] = "dev34_aosp_atd"
        devices.value = listOf(emulator("emulator-5554"), emulator("emulator-5556"))
        runCurrent()
        assertEquals(setOf("Pixel_9_API_36", "dev34_aosp_atd"), launcher.states.value.keys)

        val vm = viewModel(launcher)
        val rows = vm.state.value.rows
        assertEquals(listOf("heads_up_api34", "Pixel_9_API_36"), rows.map { it.avd.id })
        assertEquals(AvdState.Running("emulator-5554"), vm.row("Pixel_9_API_36").state)
        assertEquals(AvdState.Stopped, vm.row("heads_up_api34").state)
        assertEquals(8_804_682_956L, vm.row("heads_up_api34").size)
        assertTrue(vm.row("Pixel_9_API_36").prefs.mirrorWhenReady)
        assertEquals(listOf("heads_up_api34.avd", "Pixel_9_API_36.avd"), measured)
    }

    @Test
    fun `sizes are measured off the calling thread`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val io = Executors.newSingleThreadExecutor { Thread(it, "test-io") }
        try {
            val threads = mutableListOf<String>()
            val vm = viewModel(io = io.asCoroutineDispatcher(), sizeOf = { threads += Thread.currentThread().name.substringBefore(" @"); 1024L * 1024 * 512 })
            withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { s -> s.rows.any { it.size != null } } } }
            assertEquals(listOf("test-io"), threads)
            assertEquals("API 36 · Android 16 · 512.0 MB", subtitle(vm.row("Pixel_9_API_36")).text)
        } finally {
            io.shutdownNow()
        }
    }

    @Test
    fun `choosing an sdk folder saves it and reloads`() = runTest {
        val vm = viewModel()
        assertIs<SdkLookup.NotFound>(vm.state.value.sdk)
        sdk()
        env.remove("ANDROID_HOME")
        avd("Pixel_9_API_36", "Pixel 9")
        vm.onEvent(EmulatorEvent.SdkChosen(sdkRoot.toString()))
        runCurrent()
        assertEquals(sdkRoot.toString(), settings.settings.value.androidSdkPath)
        assertIs<SdkLookup.Found>(vm.state.value.sdk)
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })

        // A folder that isn't an SDK is still saved; the section says what it found there.
        val notSdk = Files.createDirectories(tmp.resolve("photos"))
        vm.onEvent(EmulatorEvent.SdkChosen(notSdk.toString()))
        runCurrent()
        assertEquals(notSdk.toString(), settings.settings.value.androidSdkPath)
        assertEquals(SdkLookup.NoEmulator(notSdk), vm.state.value.sdk)
    }

    @Test
    fun `toggles and expanded are saved`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        assertTrue(vm.state.value.expanded)
        vm.onEvent(EmulatorEvent.ToggleMirror("Pixel_9_API_36"))
        vm.onEvent(EmulatorEvent.ToggleWindow("Pixel_9_API_36"))
        vm.onEvent(EmulatorEvent.SetExpanded(false))
        runCurrent()
        assertEquals(EmulatorPrefs(mirrorWhenReady = true, showWindow = true), settings.settings.value.emulatorPrefs["Pixel_9_API_36"])
        assertEquals(false, settings.settings.value.emulatorsExpanded)
        assertEquals(EmulatorPrefs(mirrorWhenReady = true, showWindow = true), vm.row("Pixel_9_API_36").prefs)
        assertEquals(false, vm.state.value.expanded)
        vm.onEvent(EmulatorEvent.ToggleMirror("Pixel_9_API_36"))
        runCurrent()
        assertEquals(false, settings.settings.value.emulatorPrefs.getValue("Pixel_9_API_36").mirrorWhenReady)
    }

    @Test
    fun `booting serials are hidden from the connected rows until ready`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertEquals(listOf("-avd", "Pixel_9_API_36"), starter.commands.single().subList(1, 3))
        assertEquals(BootStage.Starting, assertIs<AvdState.Booting>(vm.row("Pixel_9_API_36").state).stage)
        assertEquals(setOf("emulator-5554"), vm.state.value.hiddenSerials)
        devices.value = listOf(emulator("emulator-5554").copy(state = DeviceState.Offline, rawState = "offline", info = null))
        runCurrent()
        assertEquals(setOf("emulator-5554"), vm.state.value.hiddenSerials)
    }

    @Test
    fun `stop names the row in its notice`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        adb.kills = false
        adb.avdNames["emulator-5554"] = "Pixel_9_API_36"
        devices.value = listOf(emulator("emulator-5554"))
        val launcher = launcher()
        val notices = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(notices) }
        val vm = viewModel(launcher)
        assertEquals(AvdState.Running("emulator-5554"), vm.row("Pixel_9_API_36").state)
        vm.onEvent(EmulatorEvent.Stop("Pixel_9_API_36"))
        runCurrent()
        assertEquals(AvdState.Stopping("emulator-5554"), vm.row("Pixel_9_API_36").state)
        advanceTimeBy(25_000)
        assertEquals(AvdState.Running("emulator-5554"), vm.row("Pixel_9_API_36").state)
        assertEquals(listOf(EmulatorNotice("Couldn't stop Pixel 9.")), notices)
    }

    @Test
    fun `retry repeats a cold boot cold`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.ColdBoot("Pixel_9_API_36"))
        runCurrent()
        assertTrue("-no-snapshot-load" in starter.commands.single())
        starter.processes.single().exit.complete(1)
        runCurrent()
        assertIs<AvdState.Failed>(vm.row("Pixel_9_API_36").state)
        vm.onEvent(EmulatorEvent.Retry("Pixel_9_API_36"))
        runCurrent()
        assertEquals(2, starter.commands.size)
        assertTrue("-no-snapshot-load" in starter.commands.last())
    }

    @Test
    fun `reopening the screen measures only folders that changed`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        avd("heads_up_api34", "heads_up_api34", api = 34)
        val vm = viewModel()
        assertEquals(listOf("heads_up_api34.avd", "Pixel_9_API_36.avd"), measured)
        measured.clear()
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(emptyList(), measured, "nothing changed: no du")
        assertEquals(8_804_682_956L, vm.row("Pixel_9_API_36").size, "the size already known stays")
        Files.writeString(avdHome.resolve("Pixel_9_API_36.avd").resolve("userdata.img"), "grown")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf("Pixel_9_API_36.avd"), measured)
    }

    @Test
    fun `a stop reads the catalog again`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        adb.avdNames["emulator-5554"] = "Pixel_9_API_36"
        devices.value = listOf(emulator("emulator-5554"))
        val vm = viewModel()
        assertEquals(1, measured.size)
        vm.onEvent(EmulatorEvent.Stop("Pixel_9_API_36"))
        runCurrent()
        assertEquals(AvdState.Stopped, vm.row("Pixel_9_API_36").state)
        assertEquals(2, measured.size)
    }

    @Test
    fun `a start reads the catalog without measuring sizes again, a stop measures`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        assertEquals(listOf("Pixel_9_API_36.avd"), measured)
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertIs<AvdState.Booting>(vm.row("Pixel_9_API_36").state)
        assertEquals(1, measured.size, "no du on Start")
        assertEquals(8_804_682_956L, vm.row("Pixel_9_API_36").size, "the size already known stays")
        vm.onEvent(EmulatorEvent.Stop("Pixel_9_API_36"))
        runCurrent()
        assertEquals(AvdState.Stopped, vm.row("Pixel_9_API_36").state)
        assertEquals(2, measured.size, "measured again after the Stop")
    }

    @Test
    fun `a start that replaces a measuring read still measures`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        // The first read's catalog step waits on a dispatcher that has not run yet.
        val io = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val launcher = launcher()
        val downloads = downloads(launcher)
        val vm = EmulatorsViewModel(
            launcher, settings, EmulatorEnvironment(env::get, home, { measured += it.fileName.toString(); 1L }),
            downloads, control(launcher, downloads, io = io), backgroundScope, os = OpenPlatform.Linux, io = io,
        )
        vm.onEvent(EmulatorEvent.Reload)
        vm.onEvent(EmulatorEvent.Reload) // the screen opened: its read is pending
        runCurrent()
        assertEquals(1, measured.size)
        measured.clear()
        // Changed on disk, so the read has something to measure (unchanged folders are skipped).
        Files.writeString(avdHome.resolve("Pixel_9_API_36.avd").resolve("userdata.img"), "grown")
        vm.onEvent(EmulatorEvent.SdkChosen(sdkRoot.toString()))
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertEquals(listOf("Pixel_9_API_36.avd"), measured, "the SDK change's read still measures")
    }

    @Test
    fun `avd names by serial for the connected rows, ours and matched ones`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        avd("heads_up_api34", "heads_up_api34", api = 34)
        adb.avdNames["emulator-5556"] = "heads_up_api34"
        devices.value = listOf(emulator("emulator-5556"))
        val vm = viewModel()
        // Started elsewhere, matched with `emu avd name`.
        assertEquals(mapOf("emulator-5556" to "heads_up_api34"), vm.state.value.avdNames)
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertEquals(mapOf("emulator-5556" to "heads_up_api34", "emulator-5554" to "Pixel 9"), vm.state.value.avdNames)
        // Not yet matched (or not in the catalog): no name, the row keeps its model title.
        devices.value = listOf(emulator("emulator-5556"), emulator("emulator-5558"))
        runCurrent()
        assertEquals(null, vm.state.value.avdNames["emulator-5558"])
    }

    @Test
    fun `reveal opens the avd folder`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val revealed = mutableListOf<Path>()
        val vm = viewModel(reveal = { revealed.add(it) })
        vm.onEvent(EmulatorEvent.Reveal("Pixel_9_API_36"))
        vm.onEvent(EmulatorEvent.Reveal("not_in_the_catalog"))
        assertEquals(listOf(avdHome.resolve("Pixel_9_API_36.avd")), revealed)
    }

    @Test
    fun `wipe marks the row wiping, holds off a start, then measures again`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val hold = CompletableDeferred<Unit>()
        val wiped = mutableListOf<Path>()
        val launcher = launcher(wipeData = { wiped.add(it); hold.await() })
        val notices = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(notices) }
        val vm = viewModel(launcher)
        measured.clear()

        vm.onEvent(EmulatorEvent.Wipe("Pixel_9_API_36"))
        runCurrent()
        assertEquals(listOf(avdHome.resolve("Pixel_9_API_36.avd")), wiped)
        assertTrue(vm.row("Pixel_9_API_36").wiping)
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertEquals(AvdState.Stopped, vm.row("Pixel_9_API_36").state)
        assertTrue(starter.commands.isEmpty())

        hold.complete(Unit)
        runCurrent()
        assertFalse(vm.row("Pixel_9_API_36").wiping)
        assertEquals(listOf("Pixel_9_API_36.avd"), measured, "the freed space shows in the size")
        assertEquals("Wiped Pixel 9. Next start is a cold boot.", notices.last().text)
    }

    @Test
    fun `a wipe still reports its result after the view model is cleared`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val hold = CompletableDeferred<Unit>()
        val launcher = launcher(wipeData = { hold.await() })
        val notices = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(notices) }
        val vmScope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.Job())
        val downloads = downloads(launcher)
        val vm = EmulatorsViewModel(
            launcher, settings, EmulatorEnvironment(env::get, home, { 1L }), downloads, control(launcher, downloads), vmScope,
            os = OpenPlatform.Linux, io = UnconfinedTestDispatcher(testScheduler), reveal = {},
        )
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        vm.onEvent(EmulatorEvent.Wipe("Pixel_9_API_36"))
        runCurrent()
        vmScope.cancel()
        hold.complete(Unit)
        runCurrent()
        assertEquals(listOf("Wiped Pixel 9. Next start is a cold boot."), notices.map { it.text })
    }

    @Test
    fun `a row whose emulator process is still exiting is marked`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Start("Pixel_9_API_36"))
        runCurrent()
        assertTrue(vm.row("Pixel_9_API_36").exiting)
        starter.processes.single().exit.complete(0)
        runCurrent()
        assertFalse(vm.row("Pixel_9_API_36").exiting)
    }

    @Test
    fun `wipe of a running avd is refused with a snackbar and deletes nothing`() = runTest {
        sdk()
        avd("Pixel_9_API_36", "Pixel 9")
        val launcher = launcher()
        val notices = mutableListOf<EmulatorNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launcher.notices.toList(notices) }
        adb.avdNames["emulator-5554"] = "Pixel_9_API_36"
        devices.value = listOf(emulator("emulator-5554"))
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Wipe("Pixel_9_API_36"))
        runCurrent()
        assertEquals(listOf("Couldn't wipe Pixel 9: it's running."), notices.map { it.text })
    }

    @Test
    fun `create lists the new avd and offers Start`() = runTest {
        sdk()
        avd("Zebra", "Zebra")
        val image = installImage(34)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        assertEquals(listOf("Pixel 9", "Zebra"), vm.state.value.rows.map { it.avd.name })
        assertEquals(listOf(EmulatorNotice("Pixel 9 was created.", startAvdId = "Pixel_9")), notices)
        assertEquals(mapOf("Pixel_9" to image), vm.state.value.deletableImages)
    }

    @Test
    fun `a new avd can start before the catalog is read again`() = runTest {
        sdk()
        val image = installImage(34)
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        val disk = HeldDispatcher()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, io = disk)
        disk.release()
        runCurrent()
        assertIs<SdkLookup.Found>(vm.state.value.sdk)

        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        vm.onEvent(EmulatorEvent.Start(notices.single().startAvdId!!))
        runCurrent()
        assertEquals(listOf("-avd", "Pixel_9"), starter.commands.single().subList(1, 3))
    }

    @Test
    fun `a new avd is listed once when a read found it before the create ended`() = runTest {
        sdk()
        val image = installImage(34)
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        val disk = HeldDispatcher()
        val vm = viewModel(launcher(ioContext = disk))
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { s -> seen += s.rows.map { it.avd.id } } }
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        // Queued before the create's result is, so it runs first and reads the files that are there by then.
        vm.onEvent(EmulatorEvent.Reload)
        disk.release()
        runCurrent()
        assertEquals(setOf(emptyList(), listOf("Pixel_9")), seen.toSet())
    }

    @Test
    fun `a failed create says why`() = runTest {
        sdk()
        val image = installImage(34)
        // A file where the AVD folder should be.
        Files.writeString(avdHome, "")
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        assertEquals(listOf(EmulatorNotice("Couldn't create Pixel 9: avd: already exists.")), notices)
        assertTrue(vm.state.value.rows.isEmpty())
    }

    @Test
    fun `delete removes the row and measures nothing it need not`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        avd("Tablet", "Tablet")
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        measured.clear()
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        assertEquals(listOf("Tablet"), vm.state.value.rows.map { it.avd.id })
        assertEquals(emptyList(), measured)
        assertEquals(listOf("Deleted Pixel 9. Freed 1.0 GB."), notices.map { it.text })
        assertFalse(Files.exists(avdHome.resolve("Pixel_9.avd")))
    }

    @Test
    fun `a refused delete keeps the row`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        adb.avdNames["emulator-5554"] = "Pixel_9"
        devices.value = listOf(emulator("emulator-5554"))
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        assertEquals(8_804_682_956L, vm.row("Pixel_9").size)
        assertEquals(listOf("Couldn't delete Pixel 9: it's running."), notices.map { it.text })
    }

    @Test
    fun `a row being deleted is marked`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        val hold = CompletableDeferred<Unit>()
        val vm = viewModel(launcher(deleteAvd = { _, _ -> hold.await() }))
        assertFalse(vm.row("Pixel_9").deleting)
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        assertTrue(vm.row("Pixel_9").deleting)
        hold.complete(Unit)
    }

    @Test
    fun `a new avd with a deleted one's id is measured again`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9", api = 30)
        val image = installImage(34)
        // Every folder looks the same: only forgetting the deleted one gets the new one measured.
        var size: Long? = 5L
        val vm = viewModel(fingerprintOf = { "same" }, sizeOf = { measured += it.fileName.toString(); size })
        assertEquals(5L, vm.row("Pixel_9").size)
        size = null
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        measured.clear()
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        assertEquals(null, vm.row("Pixel_9").size, "not the deleted one's")
        assertEquals(listOf("Pixel_9.avd"), measured)
    }

    @Test
    fun `delete with its image removes both`() = runTest {
        sdk()
        val image = installImage(34)
        val kept = installImage(35)
        avd("Pixel_9", "Pixel 9", api = 34, abi = hostAbi)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        assertEquals(listOf(kept, image), vm.state.value.images)
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = true))
        runCurrent()
        assertEquals(listOf(kept), vm.state.value.images)
        assertFalse(Files.exists(image.dir))
        assertEquals(listOf("Deleted Pixel 9. Freed 2.0 GB."), notices.map { it.text })
    }

    @Test
    fun `an image that was deleted is measured again once it is back`() = runTest {
        sdk()
        installImage(34)
        avd("Pixel_9", "Pixel 9", api = 34, abi = hostAbi)
        val vm = viewModel(fingerprintOf = { "same" })
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = true))
        runCurrent()
        measured.clear()
        installImage(34)
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf(hostAbi), measured)
    }

    @Test
    fun `an image another emulator uses by now is kept, and the notice says so`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Pixel_9", "Pixel 9", api = 34, abi = hostAbi)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        // Made while the delete dialog was open.
        avd("Tablet", "Tablet", api = 34, abi = hostAbi)
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(emptyMap(), vm.state.value.deletableImages)
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = true))
        runCurrent()
        assertEquals(listOf("Deleted Pixel 9. Android 14 was kept: another emulator uses it."), notices.map { it.text })
        assertEquals(listOf(image), vm.state.value.images)
    }

    @Test
    fun `a new avd's image is not deletable with another one, before the catalog is read again`() = runTest {
        sdk()
        val image = installImage(34)
        val other = installImage(35)
        avd("Alone", "Alone", api = 34, abi = hostAbi)
        avd("Other", "Other", api = 35, abi = hostAbi)
        val disk = HeldDispatcher()
        val vm = viewModel(io = disk)
        disk.release()
        runCurrent()
        assertEquals(mapOf("Alone" to image, "Other" to other), vm.state.value.deletableImages)
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        assertEquals(mapOf("Other" to other), vm.state.value.deletableImages)
    }

    @Test
    fun `a create and a delete finish after the view model is cleared`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Tablet", "Tablet")
        for ((event, notice) in listOf(
            EmulatorEvent.Create(newAvd(image)) to "Pixel 9 was created.",
            EmulatorEvent.Delete("Tablet", withImage = false) to "Deleted Tablet. Freed 1.0 GB.",
        )) {
            val disk = HeldDispatcher()
            val launcher = launcher(ioContext = disk)
            val notices = notices(launcher)
            val vmScope = CoroutineScope(backgroundScope.coroutineContext + Job())
            val vm = viewModel(launcher, scope = vmScope)
            vm.onEvent(event)
            runCurrent()
            vmScope.cancel()
            runCurrent()
            assertEquals(emptyList(), notices)
            disk.release()
            runCurrent()
            assertEquals(listOf(notice), notices.map { it.text })
        }
        assertTrue(Files.exists(avdHome.resolve("Pixel_9.ini")))
        assertFalse(Files.exists(avdHome.resolve("Tablet.ini")))
    }

    @Test
    fun `deletableImages leaves out shared and unknown ones`() = runTest {
        sdk()
        val android14 = installImage(34)
        installImage(36)
        avd("Alone", "Alone", api = 34, abi = hostAbi)
        avd("Shared_1", "Shared 1", abi = hostAbi)
        avd("Shared_2", "Shared 2", abi = hostAbi)
        avd("Not_installed", "Not installed", api = 30, abi = hostAbi)
        val vm = viewModel()
        assertEquals(mapOf("Alone" to android14), vm.state.value.deletableImages)

        // An AVD whose config can't be read could be on any Android version.
        Files.writeString(avdHome.resolve("Broken.ini"), "path=${tmp.resolve("nowhere")}\n")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(emptyMap(), vm.state.value.deletableImages)
    }

    @Test
    fun `deletableImages leaves out images behind a link`() = runTest {
        sdk()
        installImage(34)
        avd("Alone", "Alone", api = 34, abi = hostAbi)
        val images = sdkRoot.resolve("system-images")
        val real = Files.move(images, tmp.resolve("big-disk"))
        // Windows without developer mode has no right to make one.
        if (runCatching { Files.createSymbolicLink(images, real) }.isFailure) return@runTest
        val vm = viewModel()
        assertEquals(1, vm.state.value.images.size, "it can still be used")
        assertEquals(emptyMap(), vm.state.value.deletableImages)
    }

    @Test
    fun `image sizes come after the list, and unchanged images are not measured again`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Pixel_9", "Pixel 9")
        val vm = viewModel(sizeOf = { measured += it.fileName.toString(); if (it == image.dir) 3L else null })
        assertEquals(mapOf(image.sysdir to 3L), vm.state.value.imageSizes)
        assertEquals(listOf("Pixel_9.avd", hostAbi), measured)
        measured.clear()
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertFalse(hostAbi in measured)
    }

    @Test
    fun `opening the dialog loads the lists once`() = runTest {
        sdk()
        val here = installImage(34)
        var loads = 0
        val lists = CompletableDeferred<Result<List<RemotePackage>>>()
        val vm = viewModel(versions = { loads++; lists.await() })
        assertEquals(RemoteState.NotLoaded, vm.state.value.remote)
        assertEquals(listOf(here), vm.state.value.offers)
        vm.onEvent(EmulatorEvent.LoadVersions)
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        assertEquals(RemoteState.Loading, vm.state.value.remote)
        lists.complete(Result.success(listOf(remote(37), remote(34), remote(33))))
        runCurrent()
        assertEquals(1, loads)
        assertEquals(RemoteState.Loaded, vm.state.value.remote)
        assertEquals(listOf(download(37), here, download(33)), vm.state.value.offers)
        assertEquals(listOf(here), vm.state.value.images)
        assertEquals(mapOf(license.id to license), vm.state.value.licensesToAccept)

        // Opened again: it asks for the lists, which RemoteImages keeps, and reads again what may have changed.
        accept(license, sdkRoot)
        freeBytes = 7 * GB
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        assertEquals(2, loads)
        assertEquals(7 * GB, vm.state.value.freeSpace)
        assertEquals(emptyMap(), vm.state.value.licensesToAccept)
        assertEquals(RemoteState.Loaded, vm.state.value.remote)
    }

    @Test
    fun `offline keeps the installed ones, and Retry loads`() = runTest {
        sdk()
        val here = installImage(34)
        var answer = Result.failure<List<RemotePackage>>(IOException("offline"))
        val vm = viewModel(versions = { answer })
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        assertEquals(RemoteState.Failed, vm.state.value.remote)
        assertEquals(listOf(here), vm.state.value.offers)
        answer = Result.success(listOf(remote(37)))
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        assertEquals(RemoteState.Loaded, vm.state.value.remote)
        assertEquals(listOf(download(37), here), vm.state.value.offers)
    }

    @Test
    fun `the old lists stay while newer ones load, and when that fails`() = runTest {
        sdk()
        var answer = CompletableDeferred(Result.success(listOf(remote(36))))
        val vm = viewModel(versions = { answer.await() })
        fun offers() = vm.state.value.remote to vm.state.value.offers
        fun open() {
            vm.onEvent(EmulatorEvent.LoadVersions)
            runCurrent()
        }
        open()
        val old = RemoteState.Loaded to listOf(download(36))
        assertEquals(old, offers())
        answer = CompletableDeferred()
        open()
        assertEquals(old, offers())
        answer.complete(Result.failure(IOException("offline")))
        runCurrent()
        assertEquals(old, offers())
        answer = CompletableDeferred(Result.success(listOf(remote(37), remote(36))))
        open()
        assertEquals(RemoteState.Loaded to listOf(download(37), download(36)), offers())
    }

    @Test
    fun `free space is the smaller of the SDK's disk and the AVD home's`() = runTest {
        sdk()
        // The AVD home isn't there yet: the nearest folder that is counts.
        env["ANDROID_AVD_HOME"] = tmp.resolve("other").resolve("avd").toString()
        val asked = mutableListOf<Path>()
        val vm = viewModel(freeSpace = { asked.add(it); if (it == sdkRoot) 9 * GB else 5 * GB })
        assertEquals(5 * GB, vm.state.value.freeSpace)
        assertEquals(setOf(sdkRoot, tmp), asked.toSet())
    }

    @Test
    fun `free space that can't be read is unknown`() = runTest {
        sdk()
        val vm = viewModel(freeSpace = { throw IOException("no") })
        assertNull(vm.state.value.freeSpace)
    }

    @Test
    fun `the emulator's version is read from the SDK`() = runTest {
        sdk()
        val vm = viewModel()
        assertEquals(Revision(37, 3, 9), vm.state.value.emulatorVersion)
        Files.writeString(sdkRoot.resolve("emulator").resolve("source.properties"), "Pkg.Revision=soon\n")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertNull(vm.state.value.emulatorVersion)
    }

    @Test
    fun `leftovers of the SDK are deleted once`() = runTest {
        sdk()
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf(sdkRoot), cleaned)
    }

    @Test
    fun `Create with a download goes to the queue, without one straight to the launcher`() = runTest {
        sdk()
        val here = installImage(34)
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Create(newAvd(here, "Here")))
        runCurrent()
        assertEquals(listOf("Here"), vm.state.value.rows.map { it.avd.name })
        assertEquals(emptyList(), vm.state.value.pending)

        vm.onEvent(EmulatorEvent.Create(newAvd(download(37), "There")))
        runCurrent()
        assertEquals(listOf("There"), vm.state.value.pending.map { it.new.name })
        assertEquals(PendingState.Downloading(1, GB), vm.state.value.pending.single().state)
        assertEquals(listOf(download(37).dir), installs)
    }

    @Test
    fun `Create is ignored until the version's license was accepted`() = runTest {
        sdk()
        val vm = viewModel(versions = { Result.success(listOf(remote(37))) })
        vm.onEvent(EmulatorEvent.Reload)
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        assertEquals(mapOf(license.id to license), vm.state.value.licensesToAccept)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(License(license.id, "An older text"))))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(license)))
        runCurrent()
        assertEquals(listOf("Pixel 9"), vm.state.value.pending.map { it.new.name })
    }

    @Test
    fun `Create is ignored for too old an emulator or too little space`() = runTest {
        sdk()
        val here = installImage(34)
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37, minEmulator = Revision(99)))))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        freeBytes = 3 * GB
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        vm.onEvent(EmulatorEvent.Create(newAvd(here)))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(emptyList(), vm.state.value.rows)
    }

    @Test
    fun `pending names count as taken, failed ones too`() = runTest {
        sdk()
        avd("Zebra", "Zebra")
        installGate.completeExceptionally(IOException("broken"))
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37), "Failing")))
        runCurrent()
        assertIs<PendingState.Failed>(vm.state.value.pending.single().state)
        assertEquals(setOf("Zebra", "Failing"), vm.state.value.takenNames)
    }

    @Test
    fun `cancel and retry go to the queue`() = runTest {
        sdk()
        installGate.completeExceptionally(IOException("broken"))
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        val key = vm.state.value.pending.single().key
        vm.onEvent(EmulatorEvent.RetryPending(key))
        runCurrent()
        assertEquals(2, installs.size)
        vm.onEvent(EmulatorEvent.CancelPending(key))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
    }

    @Test
    fun `a canceled download says so, a deleted failed one doesn't`() = runTest {
        sdk()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        val key = vm.state.value.pending.single().key
        repeat(2) { vm.onEvent(EmulatorEvent.CancelPending(key)) }
        runCurrent()
        assertEquals(listOf(EmulatorNotice("Download canceled")), notices)
        installGate.completeExceptionally(IOException("broken"))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        vm.onEvent(EmulatorEvent.CancelPending(vm.state.value.pending.single().key))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(1, notices.size)
    }

    @Test
    fun `an image a pending emulator needs isn't deletable`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Old", "Old", api = 34, abi = hostAbi)
        createGate = CompletableDeferred()
        installGate.completeExceptionally(IOException("broken"))
        // Waits as failed, on the version that is installed by the time it is retried.
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        assertEquals(setOf("Old"), vm.state.value.deletableImages.keys)
        vm.onEvent(EmulatorEvent.Create(newAvd(image.copy(download = remote(34)), "Waiting")))
        runCurrent()
        assertEquals(emptyMap(), vm.state.value.deletableImages)
        vm.onEvent(EmulatorEvent.Delete("Old", withImage = true))
        runCurrent()
        assertTrue(Files.exists(image.dir.resolve("system.img")), "kept for the pending one")
        assertEquals(1, notices.size)
    }

    private val EmulatorsViewModel.unused get() = state.value.unused.map { it.image }

    private fun EmulatorsViewModel.deleteVersions(vararg images: SystemImage) =
        onEvent(EmulatorEvent.DeleteVersions(images.mapTo(mutableSetOf()) { it.sysdir }))

    @Test
    fun `versions say who uses them, newest first, and unused ones their size`() = runTest {
        sdk()
        val (old, new, both) = listOf(33, 36, 34).map(::installImage)
        avd("B", "tablet", api = 34, abi = hostAbi)
        avd("A", "Pixel", api = 34, abi = hostAbi)
        avd("C", "Pixel", api = 34, abi = hostAbi)
        val vm = viewModel(sizeOf = { 5L })
        assertEquals(
            listOf(
                InstalledVersion(new, emptyList(), 5),
                InstalledVersion(both, listOf("Pixel", "tablet"), 5),
                InstalledVersion(old, emptyList(), 5),
            ),
            vm.state.value.versions,
        )
        assertEquals(listOf(new, old), vm.unused)
    }

    @Test
    fun `no notice when an avd cannot be read`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val vm = viewModel()
        assertEquals(listOf(image), vm.unused)
        Files.writeString(avdHome.resolve("Broken.ini"), "path=${tmp.resolve("nowhere")}\n")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(emptyList(), vm.unused)
        assertEquals(listOf(image), vm.state.value.versions.map { it.image })
        // What could be read is still said.
        avd("Pixel", "Pixel", api = 34, abi = hostAbi)
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf("Pixel"), vm.state.value.versions.single().users)
    }

    @Test
    fun `a version that only an emulator in another avd home uses is not unused`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Studio", "Studio", api = 34, abi = hostAbi)
        // As in Android Studio, with the app's own emulators elsewhere.
        env["ANDROID_USER_HOME"] = Files.createDirectories(tmp.resolve("studio")).toString()
        Files.move(avdHome, tmp.resolve("studio").resolve("avd"))
        Files.writeString(tmp.resolve("studio").resolve("avd").resolve("Studio.ini"), "path=${tmp.resolve("studio").resolve("avd").resolve("Studio.avd")}\n")
        avd("Pixel", "Pixel", api = 34, abi = hostAbi)
        val vm = viewModel()
        assertEquals(listOf("Pixel"), vm.state.value.rows.map { it.avd.name })
        assertEquals(listOf("Pixel", "Studio"), vm.state.value.versions.single().users)
        assertEquals(emptyMap(), vm.state.value.deletableImages)
        avd("Pixel", "Pixel")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf("Studio"), vm.state.value.versions.single().users)
        assertEquals(emptyList(), vm.unused)
        vm.deleteVersions(image)
        runCurrent()
        assertTrue(Files.exists(image.dir.resolve("system.img")))
    }

    @Test
    fun `a gradle managed device counts as a user`() = runTest {
        sdk()
        installImage(34)
        avd("dev34_Pixel_6", "dev34_Pixel_6", api = 34, abi = hostAbi)
        Files.move(avdHome.resolve("dev34_Pixel_6.ini"), Files.createDirectories(avdHome.resolve("gradle-managed")).resolve("dev34_Pixel_6.ini"))
        val vm = viewModel()
        assertEquals(emptyList(), vm.state.value.rows)
        assertEquals(listOf("dev34_Pixel_6"), vm.state.value.versions.single().users)
        assertEquals(emptyList(), vm.unused)
    }

    @Test
    fun `a pending emulator keeps its version, also when it failed`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val vm = viewModel()
        assertEquals(listOf(image), vm.unused)
        vm.onEvent(EmulatorEvent.Create(newAvd(image.copy(download = remote(34)), "Waiting")))
        runCurrent()
        assertEquals(emptyList(), vm.unused)
        assertEquals(listOf("Waiting"), vm.state.value.versions.single().users)
        installGate.completeExceptionally(IOException("broken"))
        runCurrent()
        assertIs<PendingState.Failed>(vm.state.value.pending.single().state)
        assertEquals(emptyList(), vm.unused)
        vm.deleteVersions(image)
        runCurrent()
        assertTrue(Files.exists(image.dir.resolve("system.img")))
        vm.onEvent(EmulatorEvent.CancelPending(vm.state.value.pending.single().key))
        runCurrent()
        assertEquals(listOf(image), vm.unused)
    }

    @Test
    fun `a new emulator that comes just before the delete keeps its version`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val launcher = launcher(ioContext = disk)
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.deleteVersions(image)
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(image.copy(download = remote(34)), "Waiting")))
        disk.release()
        runCurrent()
        assertTrue(Files.exists(image.dir.resolve("system.img")))
        assertEquals(listOf("Kept Android 14: an emulator uses it now."), notices.map { it.text })
    }

    @Test
    fun `a version used since the review is kept, and the notice says so`() = runTest {
        sdk()
        val (used, unused) = listOf(34, 35).map(::installImage)
        avd("Other", "Other")
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        assertEquals(listOf(unused, used), vm.unused)
        avd("Studio", "Studio", api = 34, abi = hostAbi)
        vm.deleteVersions(used, unused)
        runCurrent()
        assertEquals(listOf("Deleted Android 15. Freed 1.0 GB. Kept Android 14: an emulator uses it now."), notices.map { it.text })
        assertEquals(listOf(used to listOf("Studio")), vm.state.value.versions.map { it.image to it.users })
        assertEquals(emptyList(), vm.unused)
    }

    @Test
    fun `a folder behind a link is never unused`() = runTest {
        sdk()
        installImage(34)
        avd("Other", "Other")
        val images = sdkRoot.resolve("system-images")
        val real = Files.move(images, tmp.resolve("big-disk"))
        // Windows needs a right for this that the test may not have.
        if (runCatching { Files.createSymbolicLink(images, real) }.isFailure) return@runTest
        val launcher = launcher()
        val vm = viewModel(launcher)
        assertEquals(1, vm.state.value.versions.size)
        assertEquals(emptyList(), vm.unused)
        vm.deleteVersions(vm.state.value.versions.single().image)
        runCurrent()
        assertTrue(Files.exists(real.resolve("android-34")))
    }

    @Test
    fun `nothing is unused in a folder that can't be written, or isn't an SDK`() = runTest {
        sdk(withEmulator = false)
        val image = installImage(34)
        avd("Other", "Other")
        val vm = viewModel()
        assertEquals(listOf(image), vm.unused)
        val mine = Files.createDirectories(sdkRoot.resolve("emulator")).resolve("mine.txt")
        Files.writeString(mine, "mine")
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertIs<InstallFolder.NotAnSdk>(vm.state.value.installFolder)
        assertEquals(listOf(image) to emptyList(), vm.state.value.versions.map { it.image } to vm.unused)
        Files.delete(mine)
        if (!sdkRoot.toFile().setWritable(false) || Files.isWritable(sdkRoot)) return@runTest
        try {
            vm.onEvent(EmulatorEvent.Reload)
            runCurrent()
            assertIs<InstallFolder.ReadOnly>(vm.state.value.installFolder)
            assertEquals(listOf(image) to emptyList(), vm.state.value.versions.map { it.image } to vm.unused)
        } finally {
            sdkRoot.toFile().setWritable(true)
        }
    }

    @Test
    fun `unused versions wait for all of their sizes, and are measured once`() = runTest {
        sdk()
        val (a, b, used) = listOf(34, 35, 33).map(::installImage)
        avd("Pixel", "Pixel", api = 33, abi = hostAbi)
        var known: Set<Path> = setOf(b.dir)
        val vm = viewModel(sizeOf = { dir -> 3L.takeIf { dir in known }?.also { measured += dir.toString() } })
        assertEquals(emptyList(), vm.unused)
        assertEquals(listOf(3L, null, null), vm.state.value.versions.map { it.size })
        // That a used one has no size doesn't matter.
        known = setOf(a.dir, b.dir)
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf(b, a), vm.unused)
        assertNull(vm.state.value.versions.single { it.image == used }.size)
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(listOf(b, a).map { it.dir.toString() }, measured)
    }

    @Test
    fun `versions being deleted are marked, then gone, and a second click does nothing`() = runTest {
        sdk()
        val (a, b) = listOf(34, 35).map(::installImage)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val launcher = launcher(ioContext = disk)
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        val seen = mutableListOf<Pair<Set<String>, List<SystemImage>>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { s -> seen += s.deletingVersions to s.unused.map { it.image } }
        }
        vm.deleteVersions(a)
        vm.deleteVersions(a)
        runCurrent()
        assertEquals(setOf(a.sysdir), vm.state.value.deletingVersions)
        assertEquals(listOf(b), vm.unused, "the one being deleted can't be asked for again")
        assertEquals(listOf(b, a), vm.state.value.versions.map { it.image })
        // A read in between doesn't bring it back.
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(setOf(a.sysdir), vm.state.value.deletingVersions)
        disk.release()
        runCurrent()
        assertFalse(Files.exists(a.dir))
        assertEquals(listOf(b), vm.state.value.versions.map { it.image })
        assertEquals(emptySet(), vm.state.value.deletingVersions)
        assertEquals(listOf("Deleted Android 14. Freed 1.0 GB."), notices.map { it.text })
        val since = seen.indexOfFirst { it.first.isNotEmpty() }
        assertTrue(seen.drop(since).all { it.second == listOf(b) }, "$seen")
    }

    @Test
    fun `DeleteVersions ignores what isn't unused`() = runTest {
        sdk()
        val (used, unused) = listOf(34, 35).map(::installImage)
        avd("Pixel", "Pixel", api = 34, abi = hostAbi)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.DeleteVersions(setOf(used.sysdir, "../..", "system-images/android-99/google_apis/$hostAbi/")))
        runCurrent()
        assertEquals(emptyList(), notices)
        assertTrue(Files.exists(used.dir) && Files.exists(unused.dir))
    }

    @Test
    fun `a delete that another view model asked for is followed to its end`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val launcher = launcher(ioContext = disk)
        val first = CoroutineScope(backgroundScope.coroutineContext + Job())
        viewModel(launcher, scope = first).deleteVersions(image)
        runCurrent()
        first.cancel()
        val vm = viewModel(launcher)
        assertEquals(setOf(image.sysdir), vm.state.value.deletingVersions)
        assertEquals(emptyList(), vm.unused)
        disk.release()
        runCurrent()
        assertEquals(emptyList(), vm.state.value.versions)
        assertEquals(emptySet(), vm.state.value.deletingVersions)
    }

    @Test
    fun `a version an emulator is being created on is in use, before and after the catalog is read`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val vm = viewModel(launcher(ioContext = disk))
        val seen = mutableListOf<List<SystemImage>>()
        vm.onEvent(EmulatorEvent.Create(newAvd(image)))
        runCurrent()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { s -> seen += s.unused.map { it.image } } }
        assertEquals(listOf("Pixel 9"), vm.state.value.versions.single().users)
        disk.release()
        runCurrent()
        assertEquals(listOf("Pixel 9"), vm.state.value.versions.single().users)
        assertTrue(seen.all { it.isEmpty() }, "$seen")
    }

    /** Gets [launcher]'s one look at the processor out of the way, so that [disk] only holds what comes after. */
    private suspend fun TestScope.checkSupported(launcher: EmulatorLauncher, disk: HeldDispatcher) {
        val checked = async { launcher.checkSupported() }
        runCurrent()
        disk.release()
        assertTrue(checked.await())
    }

    @Test
    fun `what an agent creates and deletes shows without a reload, and its version is in use meanwhile`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val launcher = launcher(ioContext = disk)
        val downloads = downloads(launcher)
        val control = control(launcher, downloads)
        checkSupported(launcher, disk)
        val vm = viewModel(launcher, downloads = downloads, control = control)
        assertEquals(listOf(image), vm.unused)
        val created = async { control.create(CreatePlan.Ready(newAvd(image), 0, null)) }
        runCurrent()
        val seen = mutableListOf<List<SystemImage>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { s -> seen += s.unused.map { it.image } } }
        assertEquals(listOf("Pixel 9"), vm.state.value.versions.single().users)
        disk.release()
        runCurrent()
        assertEquals(Outcome.Done, created.await())
        assertEquals(listOf("Other", "Pixel 9"), vm.state.value.rows.map { it.avd.name })
        assertEquals(listOf("Pixel 9"), vm.state.value.versions.single().users)
        assertTrue(seen.all { it.isEmpty() }, "$seen")

        val deleted = async { control.delete("Pixel_9") }
        runCurrent()
        disk.release()
        runCurrent()
        assertEquals(Outcome.Done, deleted.await())
        assertEquals(listOf("Other"), vm.state.value.rows.map { it.avd.name })
        assertEquals(listOf(image), vm.unused)
    }

    @Test
    fun `an agent's create that comes just before a delete keeps the version`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Old", "Old", api = 34, abi = hostAbi)
        val gate = CompletableDeferred<Unit>()
        val launcher = launcher(deleteAvd = { avd, keep -> gate.await(); deleteAvdFiles(avd, keep) })
        val notices = notices(launcher)
        val downloads = downloads(launcher)
        val control = control(launcher, downloads)
        val vm = viewModel(launcher, downloads = downloads, control = control)
        vm.onEvent(EmulatorEvent.Delete("Old", withImage = true))
        runCurrent()
        // The new one has no files until the delete is over, which only finds it because it asks again.
        val created = async { control.create(CreatePlan.Ready(newAvd(image), 0, null)) }
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(Outcome.Done, created.await())
        assertEquals(
            listOf("Deleted Old. Android 14 was kept: another emulator uses it.", "Pixel 9 was created."), notices.map { it.text },
        )
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
    }

    @Test
    fun `an unused version that an agent creates on is kept, with no view model for it`() = runTest {
        sdk()
        val image = installImage(34)
        avd("Other", "Other")
        val disk = HeldDispatcher()
        val launcher = launcher(ioContext = disk)
        val notices = notices(launcher)
        val downloads = downloads(launcher)
        val control = control(launcher, downloads)
        checkSupported(launcher, disk)
        // Claimed after the create was: the delete looks again just before it goes.
        val created = async { control.create(CreatePlan.Ready(newAvd(image), 0, null)) }
        runCurrent()
        control.launchDeleteImages(listOf(image), sdkRoot)
        // The delete waits for the create to let go.
        repeat(2) {
            runCurrent()
            disk.release()
        }
        runCurrent()
        assertEquals(Outcome.Done, created.await())
        assertTrue(Files.exists(image.dir.resolve("system.img")))
        assertEquals(setOf("Pixel 9 was created.", "Kept Android 14: an emulator uses it now."), notices.mapTo(mutableSetOf()) { it.text })

        // The other way round, the create is refused.
        val other = installImage(35)
        control.launchDeleteImages(listOf(other), sdkRoot)
        assertEquals(Outcome.Refused("Android 15 is being deleted."), control.create(CreatePlan.Ready(newAvd(other, "Late"), 0, null)))
        runCurrent()
        disk.release()
        runCurrent()
        assertFalse(Files.exists(other.dir))
        assertEquals(emptyList(), control.work.value.creating)
    }

    @Test
    fun `a finished one is listed once`() = runTest {
        sdk()
        val gate = CompletableDeferred<Unit>().also { createGate = it }
        val downloads = downloads(launcher())
        val vm = viewModel(downloads = downloads)
        vm.onEvent(EmulatorEvent.LoadVersions)
        val seen = mutableListOf<EmulatorsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { seen += it } }
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        val key = vm.state.value.pending.single().key
        val from = seen.lastIndex
        installGate.complete(Unit)
        runCurrent()
        // The files are written but the queue hasn't said so yet, and the catalog is read just then.
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertEquals(emptyList(), vm.state.value.rows)
        assertEquals(PendingState.Creating, vm.state.value.pending.single().state)
        assertNull(vm.state.value.offers.single { it.api.major == 37 }.download, "installed now")
        gate.complete(Unit)
        runCurrent()

        for (state in seen.drop(from)) {
            assertEquals(1, state.rows.size + state.pending.size, "$state")
        }
        assertEquals(listOf("Pixel_9"), vm.state.value.rows.map { it.avd.id })
        assertEquals(mapOf("Pixel_9" to key), vm.state.value.rowKeys)
        assertEquals(emptyList(), downloads.pending.value, "settled")
    }

    /** Another folder with an emulator, or without one. */
    private fun otherSdk(withEmulator: Boolean = true): Path {
        val root = Files.createDirectories(tmp.resolve("other-sdk"))
        if (withEmulator) putTool(root.resolve("emulator"), EMULATOR, "37.3.9")
        return root
    }

    private fun canceledFor(vararg names: String) = names.map { EmulatorNotice("Canceled $it: the SDK folder changed.") }

    @Test
    fun `another SDK folder drops what downloads or waits for the old one, and stops the download`() = runTest {
        sdk()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37), "Downloading")))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(36), "Waiting")))
        runCurrent()
        assertEquals(listOf(PendingState.Downloading(1, GB), PendingState.Waiting), vm.state.value.pending.map { it.state })
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk().toString()))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(canceledFor("Downloading", "Waiting"), notices)
        installGate.complete(Unit)
        runCurrent()
        assertFalse(Files.exists(download(37).dir), "the install was stopped")
        assertEquals(1, installs.size)
        assertEquals(emptyList(), readAvds(avdHome))
    }

    @Test
    fun `another SDK folder drops a failed one, so that Retry can't reach the old one`() = runTest {
        sdk()
        installGate.completeExceptionally(IOException("broken"))
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        val failed = vm.state.value.pending.single()
        assertIs<PendingState.Failed>(failed.state)
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk().toString()))
        runCurrent()
        vm.onEvent(EmulatorEvent.RetryPending(failed.key))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(1, installs.size)
        assertEquals(canceledFor("Pixel 9"), notices)
    }

    @Test
    fun `a folder without an emulator drops them too`() = runTest {
        sdk()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk(withEmulator = false).toString()))
        runCurrent()
        assertIs<SdkLookup.NoEmulator>(vm.state.value.sdk)
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(canceledFor("Pixel 9"), notices)
    }

    @Test
    fun `one that is being created finishes after the SDK folder changed`() = runTest {
        sdk()
        val gate = CompletableDeferred<Unit>().also { createGate = it }
        installGate.complete(Unit)
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        assertEquals(PendingState.Creating, vm.state.value.pending.single().state)
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk().toString()))
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
        assertEquals(listOf("Pixel 9 was created."), notices.map { it.text })
    }

    @Test
    fun `reading the same SDK folder drops nothing, however it is written`() = runTest {
        sdk()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        vm.onEvent(EmulatorEvent.SdkChosen(home.resolve("..").resolve("sdk").toString()))
        runCurrent()
        // Windows only lets some users make links.
        val link = runCatching { Files.createSymbolicLink(tmp.resolve("link"), sdkRoot) }.getOrNull()
        if (link != null) {
            vm.onEvent(EmulatorEvent.SdkChosen(link.toString()))
            runCurrent()
            assertEquals(link, assertIs<SdkLookup.Found>(vm.state.value.sdk).sdk.root)
        }
        assertEquals(listOf("Pixel 9"), vm.state.value.pending.map { it.new.name })
        assertEquals(emptyList(), notices)
    }

    @Test
    fun `nothing is dropped before the first read`() = runTest {
        sdk()
        val launcher = launcher()
        val downloads = downloads(launcher)
        downloads.add(newAvd(download(37)), sdkRoot, avdHome)
        val disk = HeldDispatcher()
        val vm = viewModel(launcher, io = disk, downloads = downloads)
        assertNull(vm.state.value.sdk)
        assertEquals(1, downloads.pending.value.size)
        disk.release()
        runCurrent()
        assertEquals(1, downloads.pending.value.size)
    }

    @Test
    fun `a created one that is gone from the AVD home is dropped by the next read`() = runTest {
        sdk()
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        installGate.complete(Unit)
        val disk = HeldDispatcher()
        val launcher = launcher()
        val downloads = downloads(launcher)
        val vm = viewModel(launcher, io = disk, downloads = downloads)
        disk.release()
        runCurrent()
        // This read has looked at the disk before the emulator is there, and is only shown after it.
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        disk.release()
        downloads.add(newAvd(download(37)), sdkRoot, avdHome)
        runCurrent()
        assertEquals("Pixel_9", downloads.pending.value.single().avdId)
        assertEquals(1, vm.state.value.pending.size, "too early a read says nothing")

        // Deleted elsewhere before a read found it.
        Files.delete(avdHome.resolve("Pixel_9.ini"))
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        disk.release()
        runCurrent()
        assertEquals(emptyList(), downloads.pending.value)
        assertEquals(emptySet(), vm.state.value.takenNames)
    }

    @Test
    fun `a version that downloads for one that didn't fail is marked, and takes no more room`() = runTest {
        sdk()
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37), "First")))
        runCurrent()
        assertEquals(setOf(download(37).dir), vm.state.value.downloading)
        freeBytes = 5 * GB
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(36), "Too big")))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37), "Second")))
        runCurrent()
        assertEquals(listOf("First", "Second"), vm.state.value.pending.map { it.new.name })
        installGate.completeExceptionally(IOException("broken"))
        runCurrent()
        assertTrue(vm.state.value.pending.all { it.state is PendingState.Failed })
        assertEquals(emptySet(), vm.state.value.downloading)
    }

    @Test
    fun `a refused Create says why`() = runTest {
        sdk()
        val here = installImage(34)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = { Result.success(listOf(remote(37))) })
        vm.onEvent(EmulatorEvent.LoadVersions)
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37, minEmulator = Revision(99, 1)))))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        freeBytes = 3 * GB
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(here)))
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk(withEmulator = false).toString()))
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(here)))
        runCurrent()
        assertEquals(
            listOf(
                "Couldn't create Pixel 9: Needs emulator 99.1.",
                "Couldn't create Pixel 9: the Android SDK License isn't accepted.",
                "Couldn't create Pixel 9: Needs about 4 GB free. This computer has 3.0 GB.",
                // Its version is in the SDK that was left.
                "Couldn't create Pixel 9: the SDK folder changed.",
            ),
            notices.map { it.text },
        )
    }

    @Test
    fun `with no SDK versions are offered, and Create downloads both tools into the default folder`() = runTest {
        env["ANDROID_AVD_HOME"] = avdHome.toString()
        val launcher = launcher()
        val notices = notices(launcher)
        val downloads = downloads(launcher)
        val vm = viewModel(launcher, downloads = downloads, versions = lists(37))
        vm.load()
        runCurrent()
        val state = vm.state.value
        assertIs<SdkLookup.NotFound>(state.sdk)
        assertEquals(InstallFolder.Ready(defaultRoot), state.installFolder)
        assertTrue(state.supported)
        val offer = state.offers.single()
        assertEquals(defaultRoot, offer.dir.parent.parent.parent.parent)
        assertEquals(bothTools, state.toolsNeeded)
        assertEquals(bothTools, state.toolsFor(offer))
        assertEquals(mapOf(license.id to license), state.licensesToAccept)
        assertFalse(Files.exists(defaultRoot), "reading creates nothing")

        vm.onEvent(EmulatorEvent.Create(newAvd(offer), setOf(license)))
        runCurrent()
        assertEquals(listOf(defaultRoot.resolve("platform-tools"), defaultRoot.resolve("emulator"), offer.dir), installs)

        // The tools are in, so there is an SDK now: the download is for it.
        vm.onEvent(EmulatorEvent.Reload)
        runCurrent()
        assertIs<SdkLookup.Found>(vm.state.value.sdk)
        assertEquals(listOf("Pixel 9"), vm.state.value.pending.map { it.new.name })
        installGate.complete(Unit)
        runCurrent()
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
        assertEquals(emptyList(), vm.state.value.toolsNeeded)
        assertEquals(listOf("Pixel 9 was created."), notices.map { it.text })
    }

    @Test
    fun `another folder cancels a first install`() = runTest {
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists(37))
        vm.load()
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(vm.state.value.offers.single()), setOf(license)))
        runCurrent()
        vm.onEvent(EmulatorEvent.SdkChosen(otherSdk(withEmulator = false).toString()))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.pending)
        assertEquals(canceledFor("Pixel 9"), notices)
    }

    @Test
    fun `an SDK without an emulator lists its AVDs, and they can be deleted`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        val vm = viewModel()
        assertIs<SdkLookup.NoEmulator>(vm.state.value.sdk)
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
        assertNull(vm.state.value.toolsNeeded, "missing, and no list to get it from")
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        assertEquals(emptyList(), vm.state.value.rows)
    }

    @Test
    fun `a version needs a newer emulator only when Google's is too old as well`() = runTest {
        sdk()
        val launcher = launcher()
        val notices = notices(launcher)
        var google = Revision(37, 3, 10)
        val wanted = Revision(37, 4)
        val vm = viewModel(launcher, versions = {
            Result.success(listOf(platformTools, tool(EMULATOR, google), remote(37, minEmulator = wanted)))
        })
        vm.load()
        runCurrent()
        val offer = vm.state.value.offers.single()
        assertNull(vm.state.value.toolsFor(offer))
        assertEquals(wanted, needsNewerEmulator(offer, vm.state.value.emulatorVersion, vm.state.value.tools))
        vm.onEvent(EmulatorEvent.Create(newAvd(offer), setOf(license)))
        runCurrent()
        assertEquals(listOf("Couldn't create Pixel 9: Needs emulator 37.4."), notices.map { it.text })

        google = Revision(37, 4)
        vm.load()
        runCurrent()
        assertEquals(listOf(tool(EMULATOR, google)), vm.state.value.toolsFor(offer))
        assertNull(needsNewerEmulator(offer, vm.state.value.emulatorVersion, vm.state.value.tools))
        assertEquals(emptyList(), vm.state.value.toolsNeeded, "it still starts what is there")
    }

    @Test
    fun `with no emulator, a version Google's is too old for says so`() = runTest {
        val wanted = Revision(99)
        val vm = viewModel(versions = { Result.success(bothTools + remote(37, minEmulator = wanted)) })
        vm.load()
        runCurrent()
        val offer = vm.state.value.offers.single()
        assertNull(vm.state.value.toolsFor(offer))
        assertEquals(wanted, needsNewerEmulator(offer, vm.state.value.emulatorVersion, vm.state.value.tools))
    }

    @Test
    fun `an installed version can't be created when the tools can't be listed`() = runTest {
        sdk(withEmulator = false)
        val here = installImage(34)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = { Result.failure(IOException("offline")) })
        vm.load()
        runCurrent()
        assertNull(vm.state.value.toolsFor(here))
        vm.onEvent(EmulatorEvent.Create(newAvd(here)))
        runCurrent()
        assertEquals(
            listOf("Couldn't create Pixel 9: couldn't load the list of downloads. Check your connection."),
            notices.map { it.text },
        )
        assertEquals(emptyList(), vm.state.value.pending)
    }

    @Test
    fun `an installed version still downloads the missing emulator, once its license is accepted`() = runTest {
        sdk(withEmulator = false)
        val here = installImage(34)
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists())
        vm.load()
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(here)))
        runCurrent()
        assertEquals(listOf("Couldn't create Pixel 9: the Android SDK License isn't accepted."), notices.map { it.text })
        vm.onEvent(EmulatorEvent.Create(newAvd(here), setOf(license)))
        runCurrent()
        assertEquals(listOf(sdkRoot.resolve("emulator")), installs)
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
    }

    @Test
    fun `Create is refused for a folder that can't be installed into`() = runTest {
        val documents = Files.createDirectories(tmp.resolve("Documents"))
        Files.createDirectories(documents.resolve("taxes"))
        env["ANDROID_HOME"] = documents.toString()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists(37))
        vm.load()
        runCurrent()
        assertEquals(InstallFolder.NotAnSdk(documents), vm.state.value.installFolder)
        assertEquals(emptyList(), vm.state.value.offers)
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(license)))
        runCurrent()

        // Windows without LOCALAPPDATA has no default folder.
        env.remove("ANDROID_HOME")
        val none = viewModel(launcher, os = OpenPlatform.Windows, versions = lists(37))
        none.load()
        runCurrent()
        assertEquals(InstallFolder.None, none.state.value.installFolder)
        assertNull(none.state.value.toolsNeeded)
        none.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(license)))
        runCurrent()

        assertEquals(
            listOf(
                "Couldn't create Pixel 9: $documents isn't an Android SDK.",
                "Couldn't create Pixel 9: No folder for the Android SDK.",
            ),
            notices.map { it.text },
        )
        assertEquals(emptyList(), installs)
        assertEquals(listOf("taxes"), documents.toFile().list()!!.toList())
    }

    @Test
    fun `nothing is downloaded over a folder of the user's own`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        val project = Files.createDirectories(sdkRoot.resolve("emulator"))
        Files.writeString(project.resolve("main.c"), "mine")
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists(37))
        vm.load()
        runCurrent()
        assertEquals(InstallFolder.NotAnSdk(project), vm.state.value.installFolder)
        assertEquals(emptyList(), vm.state.value.offers)
        vm.onEvent(EmulatorEvent.InstallAndStart("Pixel_9", cold = false, setOf(license)))
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(license)))
        runCurrent()
        assertEquals(2, notices.size)
        assertEquals(emptyList(), installs)
    }

    @Test
    fun `a version isn't offered where the user has other files`() = runTest {
        sdk()
        Files.writeString(Files.createDirectories(download(37).dir).resolve("notes.txt"), "mine")
        val vm = viewModel(versions = lists(37, 36))
        vm.load()
        runCurrent()
        assertEquals(listOf(36), vm.state.value.offers.map { it.api.major })
    }

    @Test
    fun `Create is refused for a read-only folder`() = runTest {
        sdk(withEmulator = false)
        // Where the OS can't take the right away, there is nothing to test.
        if (!sdkRoot.toFile().setWritable(false) || Files.isWritable(sdkRoot)) return@runTest
        try {
            val launcher = launcher()
            val notices = notices(launcher)
            val vm = viewModel(launcher, versions = lists(37))
            vm.load()
            runCurrent()
            assertEquals(InstallFolder.ReadOnly(sdkRoot), vm.state.value.installFolder)
            assertEquals(emptyList(), vm.state.value.offers)
            vm.onEvent(EmulatorEvent.Create(newAvd(download(37)), setOf(license)))
            runCurrent()
            assertEquals(listOf("Couldn't create Pixel 9: Scrcpy Vwr can't write to $sdkRoot."), notices.map { it.text })
        } finally {
            sdkRoot.toFile().setWritable(true)
        }
    }

    @Test
    fun `a read-only SDK with both tools offers only what is installed, which still works`() = runTest {
        sdk()
        val here = installImage(34)
        if (!sdkRoot.toFile().setWritable(false) || Files.isWritable(sdkRoot)) return@runTest
        try {
            val vm = viewModel(versions = lists(37))
            vm.load()
            runCurrent()
            assertEquals(InstallFolder.ReadOnly(sdkRoot), vm.state.value.installFolder)
            assertEquals(listOf(here), vm.state.value.offers)
            assertEquals(emptyMap(), vm.state.value.licensesToAccept)
            vm.onEvent(EmulatorEvent.Create(newAvd(here)))
            runCurrent()
            assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name })
        } finally {
            sdkRoot.toFile().setWritable(true)
        }
    }

    @Test
    fun `the real processor is found out after the first list, and once`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        val answer = CompletableDeferred<String?>()
        var asked = 0
        val launcher = launcher(os = OpenPlatform.Windows, realArch = { asked++; answer.await() })
        val vm = viewModel(launcher)
        assertEquals(listOf("Pixel 9"), vm.state.value.rows.map { it.avd.name }, "not held up")
        assertTrue(vm.state.value.supported)
        val seen = mutableListOf<EmulatorsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { seen += it } }
        answer.complete("ARM64")
        runCurrent()
        assertEquals(listOf(true, false), seen.map { it.supported })
        assertFalse(viewModel(launcher).state.value.supported)
        assertEquals(1, asked)
    }

    @Test
    fun `an answer that says nothing new changes nothing`() = runTest {
        sdk()
        val answer = CompletableDeferred<String?>()
        val vm = viewModel(launcher(os = OpenPlatform.Windows, realArch = { answer.await() }))
        val seen = mutableListOf<EmulatorsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { seen += it } }
        answer.complete("AMD64")
        runCurrent()
        assertEquals(1, seen.size)
    }

    @Test
    fun `an emulator that was put back after a kill is there without another visit`() = runTest {
        sdk(withEmulator = false)
        onClean = {
            putTool(sdkRoot.resolve("emulator"), EMULATOR, "37.3.9")
            true
        }
        // The read has looked for the emulator by the time it is put back.
        val queue = HeldDispatcher()
        val launcher = launcher()
        val downloads = EmulatorDownloads(
            scope = backgroundScope, installPackage = { _, _, _, _, _ -> error("nothing is installed") },
            cleanSdk = { onClean() }, createAvd = { _, _ -> error("nothing is created") }, startAvd = launcher::start,
            whileNoneStarts = launcher::whileNoneStarts, awaitDeletes = launcher::awaitDeletes, isRunning = { false },
            processAlive = launcher.processAlive,
            os = OpenPlatform.Linux, io = queue,
        )
        val vm = viewModel(launcher, downloads = downloads)
        assertIs<SdkLookup.NoEmulator>(vm.state.value.sdk)
        queue.release()
        runCurrent()
        assertIs<SdkLookup.Found>(vm.state.value.sdk)
    }

    @Test
    fun `a linked emulator that is too old says which one a version needs`() = runTest {
        sdk(withEmulator = false)
        val elsewhere = tmp.resolve("elsewhere")
        val wanted = Revision(37, 3, 10)
        for (revision in listOf("37.3.9", "unknown")) {
            putTool(elsewhere, EMULATOR, revision)
            val link = sdkRoot.resolve("emulator")
            if (!Files.exists(link) && runCatching { Files.createSymbolicLink(link, elsewhere) }.isFailure) return@runTest
            val vm = viewModel(versions = { Result.success(bothTools + remote(37, minEmulator = wanted) + remote(36)) })
            vm.load()
            runCurrent()
            val (new, old) = vm.state.value.offers
            assertEquals(wanted, needsNewerEmulator(new, vm.state.value.emulatorVersion, vm.state.value.tools), revision)
            assertEquals(emptyList(), vm.state.value.toolsFor(old))
        }
    }

    @Test
    fun `a computer without an emulator from Google says so`() = runTest {
        val launcher = launcher(os = OpenPlatform.Linux, arch = "aarch64")
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = { Result.success(listOf(platformTools, remote(37))) })
        vm.load()
        runCurrent()
        assertFalse(vm.state.value.supported)
        vm.onEvent(EmulatorEvent.Create(newAvd(vm.state.value.offers.single()), setOf(license)))
        runCurrent()
        assertEquals(listOf("Couldn't create Pixel 9: Google has no Android Emulator for this computer."), notices.map { it.text })
    }

    @Test
    fun `Start with tools missing does nothing, and InstallAndStart downloads them and starts`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        toolGate = CompletableDeferred()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists())
        vm.load()
        runCurrent()
        assertEquals(listOf(emulatorTool), vm.state.value.toolsNeeded)
        vm.onEvent(EmulatorEvent.Start("Pixel_9"))
        vm.onEvent(EmulatorEvent.ColdBoot("Pixel_9"))
        vm.onEvent(EmulatorEvent.Retry("Pixel_9"))
        runCurrent()
        assertEquals(emptyList(), starter.commands)
        assertEquals(emptyList(), installs)

        vm.onEvent(EmulatorEvent.InstallAndStart("Pixel_9", cold = true, acceptedLicenses = emptySet()))
        runCurrent()
        assertEquals(listOf("Couldn't start Pixel 9: the Android SDK License isn't accepted."), notices.map { it.text })
        vm.onEvent(EmulatorEvent.InstallAndStart("Pixel_9", cold = true, setOf(license)))
        runCurrent()
        assertEquals(PendingState.Downloading(1, GB / 4), vm.state.value.installing["Pixel_9"])

        toolGate!!.complete(Unit)
        runCurrent()
        assertTrue("-no-snapshot-load" in starter.commands.single())
        assertEquals(emptyMap(), vm.state.value.installing)
        assertEquals(emptyList(), vm.state.value.toolsNeeded, "read again")
        assertIs<SdkLookup.Found>(vm.state.value.sdk)
    }

    @Test
    fun `InstallAndStart needs the lists and four times the zips`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        val launcher = launcher()
        val notices = notices(launcher)
        var answer = Result.failure<List<RemotePackage>>(IOException("offline"))
        val vm = viewModel(launcher, versions = { answer })
        val start = EmulatorEvent.InstallAndStart("Pixel_9", cold = false, setOf(license))
        vm.load()
        runCurrent()
        vm.onEvent(start)
        answer = Result.success(bothTools)
        freeBytes = GB - 1
        vm.load()
        runCurrent()
        vm.onEvent(start)
        runCurrent()
        assertEquals(
            listOf(
                "Couldn't start Pixel 9: couldn't load the list of downloads. Check your connection.",
                "Couldn't start Pixel 9: Needs about 1 GB free. This computer has 1023.9 MB.",
            ),
            notices.map { it.text },
        )
        // No 4 GB on top: the emulator is there already.
        freeBytes = GB
        vm.load()
        runCurrent()
        vm.onEvent(start)
        runCurrent()
        assertEquals(listOf(sdkRoot.resolve("emulator")), installs)
    }

    @Test
    fun `InstallAndStart with nothing missing starts`() = runTest {
        sdk()
        avd("Pixel_9", "Pixel 9")
        val vm = viewModel()
        vm.onEvent(EmulatorEvent.InstallAndStart("Pixel_9", cold = false, emptySet()))
        runCurrent()
        assertEquals(1, starter.commands.size)
        assertEquals(emptyList(), installs)
    }

    @Test
    fun `an install for a start can be retried and canceled, and deleting the AVD cancels it`() = runTest {
        sdk(withEmulator = false)
        avd("Pixel_9", "Pixel 9")
        toolGate = CompletableDeferred<Unit>().also { it.completeExceptionally(IOException("broken")) }
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, versions = lists())
        vm.load()
        runCurrent()
        val start = EmulatorEvent.InstallAndStart("Pixel_9", cold = false, setOf(license))
        vm.onEvent(start)
        runCurrent()
        assertIs<PendingState.Failed>(vm.state.value.installing["Pixel_9"])
        toolGate = CompletableDeferred()
        vm.onEvent(EmulatorEvent.RetryInstall("Pixel_9"))
        runCurrent()
        assertIs<PendingState.Downloading>(vm.state.value.installing["Pixel_9"])
        vm.onEvent(EmulatorEvent.CancelInstall("Pixel_9"))
        runCurrent()
        assertEquals(emptyMap(), vm.state.value.installing)
        assertEquals(listOf("Download canceled"), notices.map { it.text })

        vm.onEvent(start)
        runCurrent()
        vm.onEvent(EmulatorEvent.Delete("Pixel_9", withImage = false))
        runCurrent()
        assertEquals(emptyMap(), vm.state.value.installing)
        assertEquals(emptyList(), vm.state.value.rows)
        assertEquals(emptyList(), starter.commands)
    }

    @Test
    fun `Start works before the catalog lists a queued one`() = runTest {
        sdk()
        installGate.complete(Unit)
        val disk = HeldDispatcher()
        val launcher = launcher()
        val notices = notices(launcher)
        val vm = viewModel(launcher, io = disk)
        disk.release()
        runCurrent()
        vm.onEvent(EmulatorEvent.Create(newAvd(download(37))))
        runCurrent()
        assertTrue(vm.state.value.rows.isEmpty())
        vm.onEvent(EmulatorEvent.Start(notices.single().startAvdId!!))
        runCurrent()
        disk.release()
        runCurrent()
        disk.release()
        runCurrent()
        assertEquals(listOf("-avd", "Pixel_9"), starter.commands.single().subList(1, 3))
    }
}

private const val GB = 1024L * 1024 * 1024
