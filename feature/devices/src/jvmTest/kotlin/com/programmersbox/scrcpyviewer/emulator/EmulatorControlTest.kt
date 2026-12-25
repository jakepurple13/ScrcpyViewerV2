package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.InstallException
import com.programmersbox.scrcpyviewer.emulator.packages.InstallProblem
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.accept
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GB = 1024L * 1024 * 1024
private const val ABI = "x86_64"

class EmulatorControlTest {
    private val tmp: Path = Files.createTempDirectory("emulator-control")
    private val avdHome = tmp.resolve("avd")
    private val sdkRoot = tmp.resolve("sdk")
    private val env = mutableMapOf("ANDROID_HOME" to sdkRoot.toString(), "ANDROID_AVD_HOME" to avdHome.toString())
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val requested = MutableSharedFlow<String>(replay = 16)
    private val adb = FakeAdb()
    private val commands = mutableListOf<List<String>>()
    private val processes = mutableListOf<FakeProcess>()
    private val checks = mutableListOf<FakeProcess>()
    private val license = License("android-sdk-license", "Terms")
    private var freeBytes = 100 * GB
    private var lists: Result<List<RemotePackage>> = Result.success(emptyList())

    /** Downloads wait for this. */
    private var installGate = CompletableDeferred<Unit>()
    private var step: InstallStep = InstallStep.Downloading(GB / 4, GB)

    /** What an emulator's delete waits for. */
    private var deleteGate: CompletableDeferred<Unit>? = null
    private lateinit var launcher: EmulatorLauncher
    private lateinit var downloads: EmulatorDownloads

    @AfterTest
    fun cleanUp() {
        sdkRoot.toFile().setWritable(true)
        tmp.toFile().deleteRecursively()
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

    private inner class FakeAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
        override suspend fun shell(serial: String, cmd: String): String = "1"
        override suspend fun exec(vararg args: String): ProcessResult {
            if (args.drop(2) == listOf("emu", "kill")) devices.value = devices.value.filterNot { it.serial == args[1] }
            return ProcessResult(0, "OK\n", "")
        }
    }

    private fun TestScope.control(
        os: OpenPlatform = OpenPlatform.Mac,
        arch: String = "amd64",
        io: CoroutineContext = EmptyCoroutineContext,
        launcherIo: CoroutineContext = EmptyCoroutineContext,
    ): EmulatorControl {
        launcher = EmulatorLauncher(
            adb = adb, devices = devices, settings = settings, mirrors = MirrorRequests(requested), logDir = tmp.resolve("logs"),
            scope = backgroundScope,
            starter = { command, _, _ ->
                commands += command
                FakeProcess().also { processes += it }
            },
            clock = { testScheduler.currentTime }, isPortFree = { true }, uiContext = EmptyCoroutineContext,
            deleteAvd = { avd, keep -> deleteGate?.await(); deleteAvdFiles(avd, keep) }, sizeOf = { GB }, ioContext = launcherIo, os = os,
            startCheck = { _, _ -> FakeProcess().also { checks += it } }, runElevated = { 0 }, arch = arch,
        )
        downloads = EmulatorDownloads(
            scope = backgroundScope,
            installPackage = { _, _, target, _, onStep ->
                onStep(step)
                installGate.await()
                putImage(target)
            },
            cleanSdk = { false },
            createAvd = { new, avdHome -> launcher.create(new, avdHome, failureNotice = false) },
            startAvd = launcher::start, whileNoneStarts = launcher::whileNoneStarts, awaitDeletes = launcher::awaitDeletes,
            isRunning = { false }, processAlive = launcher.processAlive, os = OpenPlatform.Mac, io = EmptyCoroutineContext,
        )
        return EmulatorControl(
            launcher, downloads, settings, EmulatorEnvironment(env::get, tmp.resolve("home"), { null }), { lists }, backgroundScope,
            // The tools below have the names they have on macOS and Linux.
            os = OpenPlatform.Mac, io = io, freeSpace = { freeBytes }, abis = listOf(ABI),
        )
    }

    private fun putTool(tool: String, revision: String) {
        val dir = Files.createDirectories(sdkRoot.resolve(tool))
        Files.writeString(dir.resolve(if (tool == EMULATOR) "emulator" else "adb"), "bin")
        Files.writeString(dir.resolve("source.properties"), "Pkg.Revision=$revision\n")
    }

    private fun sdk() {
        putTool(PLATFORM_TOOLS, "37.0.3")
        putTool(EMULATOR, "37.3.9")
        Files.createDirectories(avdHome)
    }

    private fun imageDir(api: String, tag: String) = sdkRoot.resolve("system-images").resolve("android-$api").resolve(tag).resolve(ABI)

    private fun putImage(dir: Path) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("system.img"), "img")
        Files.writeString(dir.resolve("source.properties"), "SystemImage.TagId=${dir.parent.fileName}\n")
    }

    private fun installImage(api: String, tag: String = "google_apis_playstore"): Path = imageDir(api, tag).also(::putImage)

    private fun remote(api: String, tag: String = "google_apis_playstore", minEmulator: Revision? = null, size: Long = GB) = RemotePackage(
        "system-images;android-$api;$tag;$ABI", Revision(1), "An image", license,
        "https://dl.google.com/$api.zip", size, "", minEmulator, "<remotePackage/>",
    )

    private fun avd(id: String, name: String = id, api: String = "34", tag: String = "google_apis_playstore") {
        val dir = Files.createDirectories(avdHome.resolve("$id.avd"))
        Files.writeString(
            dir.resolve("config.ini"),
            "avd.ini.displayname=$name\nimage.sysdir.1=system-images/android-$api/$tag/$ABI/\ntag.id=$tag\n",
        )
        Files.writeString(avdHome.resolve("$id.ini"), "path=$dir\n")
    }

    private fun emulator(serial: String) = Device(serial, DeviceState.Device, "device", null, null, 1, false, DeviceInfo("sdk_gphone64", "16", 36))

    private suspend fun EmulatorControl.ready(request: CreateRequest = CreateRequest(AvdKind.Phone)): CreatePlan.Ready =
        assertIs<CreatePlan.Ready>(plan(request))

    private suspend fun EmulatorControl.refusal(request: CreateRequest = CreateRequest(AvdKind.Phone)): String =
        assertIs<CreatePlan.Refused>(plan(request)).reason

    private suspend fun EmulatorControl.only(): EmulatorInfo = emulators().emulators.single()

    /** Every file under the test's folder but the settings and logs. */
    private fun files(): Set<Path> = listOf(sdkRoot, avdHome).filter(Files::exists)
        .flatMapTo(mutableSetOf()) { dir -> Files.walk(dir).use { it.toList() } }

    private val installEmulator = "The user has to create an emulator in Scrcpy Vwr once, so that it can install the Android Emulator."

    @Test
    fun `works with no view model`() = runTest {
        sdk()
        val image = installImage("34")
        val control = control()
        assertEquals(EmulatorList(emptyList()), control.emulators())
        val plan = control.ready()
        assertEquals("Pixel 9 Android 14", plan.new.name)
        assertEquals(0L to null, plan.downloadBytes to plan.downloadName)
        assertEquals(Outcome.Done, control.create(plan))
        runCurrent()
        val id = "Pixel_9_Android_14"
        assertEquals(EmulatorInfo(id, "Pixel 9 Android 14", AvdKind.Phone, "Android 14", "34", AvdState.Stopped), control.only())

        assertEquals(Outcome.Done, control.start(id, quiet = true))
        runCurrent()
        assertEquals(AvdState.Booting("emulator-5554", BootStage.Starting, 0, cold = false), control.only().state)
        assertEquals("emulator-5554", control.only().serial)
        assertEquals(Outcome.Refused("Pixel 9 Android 14 is already starting."), control.start(id, quiet = true))
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        assertEquals(AvdState.Running("emulator-5554"), control.only().state)

        assertEquals(Outcome.Done, control.stop(id))
        runCurrent()
        processes.single().exit.complete(0)
        runCurrent()
        assertEquals(AvdState.Stopped, control.only().state)
        assertEquals(Outcome.Refused("Pixel 9 Android 14 isn't running."), control.stop(id))

        assertEquals(Outcome.Done, control.delete(id))
        assertEquals(emptyList(), control.emulators().emulators)
        assertTrue(Files.exists(image.resolve("system.img")), "its version stays")
        for (outcome in listOf(control.delete(id), control.start(id, quiet = true), control.stop(id))) {
            assertEquals(Outcome.Refused("There is no emulator with the id $id."), outcome)
        }
    }

    @Test
    fun `a version is downloaded once its license was accepted, and the create can be followed`() = runTest {
        sdk()
        accept(license, sdkRoot)
        lists = Result.success(listOf(remote("35")))
        val control = control()
        val before = files()
        val plan = control.ready(CreateRequest(AvdKind.Phone, name = "  Mine\ntwo "))
        assertEquals(Triple("Mine two", GB, "Android 15"), Triple(plan.new.name, plan.downloadBytes, plan.downloadName))
        assertEquals(before, files(), "a plan changes nothing")
        assertEquals(emptyList(), downloads.pending.value)

        assertEquals(Outcome.Done, control.create(plan))
        runCurrent()
        val new = control.only()
        assertEquals(Triple(null, "Android 15", "35"), Triple(new.id, new.version, new.api))
        assertEquals(PendingState.Downloading(GB / 4, GB), new.install)
        installGate.complete(Unit)
        runCurrent()
        val real = control.only()
        assertEquals(null to AvdState.Stopped, real.install to real.state)
        // Nobody shows it, so nobody took it off the queue's list. It must not come back from there.
        assertEquals(Outcome.Done, control.delete(real.id!!))
        assertEquals(emptyList(), control.emulators().emulators)
        assertEquals(plan.new.name, control.ready(CreateRequest(AvdKind.Phone, name = plan.new.name)).new.name)
    }

    @Test
    fun `a failed download says why`() = runTest {
        sdk()
        accept(license, sdkRoot)
        lists = Result.success(listOf(remote("35")))
        installGate.completeExceptionally(InstallException(InstallProblem.Offline, IOException()))
        val control = control()
        control.create(control.ready())
        runCurrent()
        assertEquals(PendingState.Failed("Download stopped. Check your connection."), control.only().install)
        // Its name stays taken, as in the dialog.
        assertEquals("Pixel 9 Android 15 (2)", control.ready().new.name)
    }

    @Test
    fun `an emulator that waits for its tools says so`() = runTest {
        sdk()
        avd("Pixel")
        val control = control()
        downloads.installTools(Avd("Pixel", "Pixel", 34, "14", AvdKind.Phone, avdHome.resolve("Pixel.avd")), sdkRoot, listOf(remote("35").copy(path = EMULATOR)), cold = false)
        runCurrent()
        assertEquals("Pixel" to PendingState.Downloading(GB / 4, GB), control.only().let { it.id to it.install })
        assertEquals(Outcome.Done, control.delete("Pixel"))
        assertEquals(emptyMap(), downloads.installing.value, "it must not start any more")
    }

    /** Plans, lets [change] happen while the user is asked, and expects [reason]. */
    private suspend fun TestScope.refusedAfter(control: EmulatorControl, plan: CreatePlan.Ready, reason: String, change: () -> Unit) {
        change()
        val before = files()
        assertEquals(Outcome.Refused(reason), control.create(plan))
        runCurrent()
        assertEquals(before, files())
        assertEquals(emptyList(), downloads.pending.value)
        assertEquals(emptyList(), control.work.value.creating)
    }

    @Test
    fun `create checks again after the plan`() = runTest {
        sdk()
        val image = installImage("34")
        val control = control()
        val plan = control.ready()
        refusedAfter(control, plan, "Needs about 4 GB free. This computer has 1.0 GB.") { freeBytes = GB }
        freeBytes = 100 * GB
        refusedAfter(control, plan, "You already have an emulator with this name.") { avd("Other", plan.new.name.uppercase()) }
        avdHome.resolve("Other.ini").toFile().delete()
        refusedAfter(control, plan, "Android 14 is no longer on this computer.") { Files.delete(image.resolve("source.properties")) }
        putImage(image)
        refusedAfter(control, plan, installEmulator) { Files.delete(sdkRoot.resolve(EMULATOR).resolve("emulator")) }
        putTool(EMULATOR, "37.3.9")
        val other = tmp.resolve("other")
        refusedAfter(control, plan, "The SDK folder changed.") {
            settings.update { it.copy(androidSdkPath = Files.createDirectories(other).toString()) }
        }
        settings.update { it.copy(androidSdkPath = null) }
        assertEquals(Outcome.Done, control.create(plan), "all is as it was planned")
    }

    @Test
    fun `create downloads only what was planned`() = runTest {
        sdk()
        accept(license, sdkRoot)
        val planned = Result.success(listOf(remote("35")))
        lists = planned
        val control = control()
        val plan = control.ready()
        refusedAfter(control, plan, "Google changed the download of Android 15. Try again.") {
            lists = Result.success(listOf(remote("35", size = 3 * GB)))
        }
        refusedAfter(control, plan, "Android 15 can't be downloaded any more.") { lists = Result.success(emptyList()) }
        refusedAfter(control, plan, "Couldn't load the list of downloads. Check your connection.") { lists = Result.failure(IOException()) }
        lists = planned
        val licenses = sdkRoot.resolve("licenses").toFile()
        val notAccepted = "Google's license for Android 15 isn't accepted yet. The user has to create an emulator with it in Scrcpy Vwr once."
        refusedAfter(control, plan, notAccepted) { licenses.deleteRecursively() }
        assertFalse(licenses.exists())
        // Installed by now, for another emulator: nothing is left to download.
        installImage("35")
        assertEquals(Outcome.Done, control.create(plan))
        assertEquals(emptyList(), downloads.pending.value)
    }

    @Test
    fun `an unaccepted license is refused`() = runTest {
        sdk()
        installImage("34")
        lists = Result.success(listOf(remote("35")))
        val control = control()
        assertEquals(
            "Google's license for Android 15 isn't accepted yet. The user has to create an emulator with it in Scrcpy Vwr once.",
            control.refusal(),
        )
        assertEquals("Android 14", control.ready(CreateRequest(AvdKind.Phone, api = "34")).new.image.title)
        assertFalse(Files.exists(sdkRoot.resolve("licenses")))
    }

    @Test
    fun `a missing or old emulator is refused`() = runTest {
        sdk()
        accept(license, sdkRoot)
        installImage("34")
        avd("Pixel")
        val tools = listOf(PLATFORM_TOOLS, EMULATOR).map { remote("35").copy(path = it, revision = Revision(38)) }
        lists = Result.success(tools + remote("35", minEmulator = Revision(37, 4)))
        val control = control()
        assertEquals(installEmulator, control.refusal(), "Google has one that would do, but only the user can get it")
        assertEquals("34", control.ready(CreateRequest(AvdKind.Phone, api = "34")).new.image.api.label)
        for (tool in listOf(PLATFORM_TOOLS, EMULATOR)) {
            val folder = sdkRoot.resolve(tool).toFile()
            folder.deleteRecursively()
            for (offered in listOf(lists, Result.failure(IOException()))) {
                lists = offered
                assertEquals(installEmulator, control.refusal(CreateRequest(AvdKind.Phone, api = "34")), tool)
            }
            assertEquals(Outcome.Refused(installEmulator), control.start("Pixel", quiet = true), tool)
            putTool(tool, "37.3.9")
        }
        assertEquals(emptyList(), commands)
        assertEquals(emptyList(), downloads.pending.value)
        assertEquals(emptyMap(), downloads.installing.value)
    }

    @Test
    fun `a computer or folder that won't do is refused with its own reason`() = runTest {
        // An SDK, but with no tools in it.
        installImage("34")
        avd("Pixel")
        val phone = CreateRequest(AvdKind.Phone)
        val unsupported = control(os = OpenPlatform.Linux, arch = "aarch64")
        assertEquals("Google has no Android Emulator for this computer.", unsupported.refusal(phone))
        assertEquals(Outcome.Refused("Google has no Android Emulator for this computer."), unsupported.start("Pixel", quiet = true))

        val control = control()
        if (sdkRoot.toFile().setWritable(false) && !Files.isWritable(sdkRoot)) {
            assertEquals("Scrcpy Vwr can't write to $sdkRoot.", control.refusal(phone))
            assertEquals(Outcome.Refused("Scrcpy Vwr can't write to $sdkRoot."), control.start("Pixel", quiet = true))
            assertEquals("Scrcpy Vwr can't write to $sdkRoot.", control.versions().problem)
        }
        sdkRoot.toFile().setWritable(true)

        val documents = Files.createDirectories(tmp.resolve("Documents"))
        Files.writeString(documents.resolve("taxes.txt"), "mine")
        env["ANDROID_HOME"] = documents.toString()
        assertEquals("$documents isn't an Android SDK.", control.refusal(phone))
        assertEquals(Outcome.Refused("$documents isn't an Android SDK."), control.start("Pixel", quiet = true))
    }

    @Test
    fun `a read-only SDK with everything in it still works`() = runTest {
        sdk()
        installImage("34")
        if (!sdkRoot.toFile().setWritable(false) || Files.isWritable(sdkRoot)) return@runTest
        val control = control()
        assertEquals(Outcome.Done, control.create(control.ready()))
        runCurrent()
        assertEquals(Outcome.Done, control.start(control.only().id!!, quiet = true))
    }

    @Test
    fun `a quiet start keeps the saved choices`() = runTest {
        sdk()
        avd("Pixel")
        val saved = mapOf("Pixel" to EmulatorPrefs(mirrorWhenReady = true, showWindow = true, lastBootMillis = 5))
        settings.update { it.copy(emulatorPrefs = saved) }
        val control = control()
        control.start("Pixel", quiet = true)
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        assertIs<AvdState.Running>(control.only().state)
        assertTrue("-no-window" in commands.single())
        assertEquals(emptyList(), requested.replayCache)
        assertEquals(saved, settings.settings.value.emulatorPrefs)

        control.stop("Pixel")
        runCurrent()
        processes.single().exit.complete(0)
        runCurrent()
        assertEquals(Outcome.Done, control.start("Pixel", quiet = false))
        val serial = control.only().serial!!
        devices.value = listOf(emulator(serial))
        runCurrent()
        assertFalse("-no-window" in commands.last())
        assertEquals(listOf(serial), requested.replayCache)
    }

    @Test
    fun `a quiet start that fails says why, and the user's next one isn't quiet`() = runTest {
        sdk()
        avd("Pixel")
        settings.update { it.copy(emulatorPrefs = mapOf("Pixel" to EmulatorPrefs(showWindow = true))) }
        val control = control(os = OpenPlatform.Windows)
        val avd = readAvds(avdHome).single()
        val sdk = sdkIn(sdkRoot, OpenPlatform.Mac)!!
        // Try again, and then turning on virtualization.
        for (again in listOf({ launcher.start(avd, sdk) }, { launcher.launchTurnOn(avd, sdk) })) {
            assertEquals(Outcome.Done, control.start("Pixel", quiet = true))
            runCurrent()
            assertIs<AvdState.Booting>(control.only().state, "still being checked")
            checks.last().exit.complete(6)
            runCurrent()
            val failed = assertIs<AvdState.Failed>(control.only().state)
            assertEquals("Windows Hypervisor Platform is off.", failed.reason)
            assertNull(control.only().serial)
            again()
            runCurrent()
            assertIs<AvdState.Booting>(control.only().state)
            // As if it can run after all, but only this once.
            checks.last().exit.complete(-1)
            runCurrent()
            assertFalse("-no-window" in commands.last())
            launcher.stop("Pixel")
            runCurrent()
        }
        assertEquals(2, commands.size)
    }

    @Test
    fun `delete of a running one is refused`() = runTest {
        sdk()
        avd("Pixel", "My Pixel")
        val control = control()
        control.start("Pixel", quiet = true)
        val refused = Outcome.Refused("Couldn't delete My Pixel: it's running.")
        assertEquals(refused, control.delete("Pixel"), "booting")
        devices.value = listOf(emulator("emulator-5554"))
        runCurrent()
        assertEquals(refused, control.delete("Pixel"))
        control.stop("Pixel")
        runCurrent()
        assertEquals(Outcome.Refused("Couldn't delete My Pixel: it's still stopping."), control.delete("Pixel"), "its process is there")
        processes.single().exit.complete(0)
        runCurrent()
        deleteGate = CompletableDeferred()
        val first = async { control.delete("Pixel") }
        runCurrent()
        assertTrue(control.only().deleting)
        assertEquals(Outcome.Refused("Couldn't delete My Pixel: it's already being deleted."), control.delete("Pixel"))
        assertEquals(Outcome.Refused("My Pixel is being deleted."), control.start("Pixel", quiet = true))
        deleteGate!!.complete(Unit)
        assertEquals(Outcome.Done, first.await())
        assertFalse(Files.exists(avdHome.resolve("Pixel.avd")))
    }

    @Test
    fun `of two that create the same at once one is refused`() = runTest {
        sdk()
        installImage("34")
        val control = control(io = Dispatchers.IO)
        val plan = control.ready()
        val outcomes = List(8) { async(Dispatchers.Default) { control.create(plan) } }.awaitAll()
        assertEquals(1, outcomes.count { it == Outcome.Done }, "$outcomes")
        assertEquals(setOf(Outcome.Done, Outcome.Refused("You already have an emulator with this name.")), outcomes.toSet())
    }

    @Test
    fun `an emulator being created is listed once, before and after its files are there`() = runTest {
        sdk()
        installImage("34")
        val held = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val control = control(launcherIo = held)
        val plan = control.ready()
        control.create(plan)
        assertEquals(null to PendingState.Creating, control.only().let { it.id to it.install })
        assertEquals("Pixel 9 Android 14 (2)", control.ready().new.name)
        // The files are there before the launcher says so.
        createAvd(plan.new, avdHome)
        assertEquals(1, control.emulators().emulators.size)
    }

    @Test
    fun `an AVD folder that can't be read is said`() = runTest {
        sdk()
        installImage("34")
        Files.delete(avdHome)
        Files.writeString(avdHome, "a file")
        val control = control()
        val problem = "Couldn't read the emulators in $avdHome."
        assertEquals(EmulatorList(emptyList(), problem), control.emulators())
        assertEquals(problem, control.refusal())
        assertEquals(Outcome.Refused(problem), control.start("Pixel", quiet = true))
        assertEquals(Outcome.Refused(problem), control.delete("Pixel"))
    }

    @Test
    fun `an unfinished folder or none at all is no problem`() = runTest {
        val control = control()
        assertEquals(EmulatorList(emptyList()), control.emulators())
        assertEquals(installEmulator, control.refusal())
    }

    @Test
    fun `emulators are in the order of the rows, with the version they are on`() = runTest {
        sdk()
        installImage("36.1")
        avd("b", "beta", api = "36.1")
        avd("a", "Alpha", api = "30")
        avd("w", "Watch", api = "33", tag = "android-wear")
        val all = control().emulators().emulators
        assertEquals(
            listOf(
                listOf("Alpha", AvdKind.Phone, "Android 11", "30"),
                listOf("beta", AvdKind.Phone, "Android 16", "36.1"),
                listOf("Watch", AvdKind.Watch, "Wear OS", "33"),
            ),
            all.map { listOf(it.name, it.kind, it.version, it.api) },
        )
    }

    @Test
    fun `versions are those the dialog offers`() = runTest {
        sdk()
        installImage("34", "google_apis")
        installImage("34", "default")
        installImage("33", "android-wear")
        lists = Result.success(listOf(remote("37.2"), remote("34"), remote("34", "android-tv", size = 5)))
        val control = control()
        val all = control.versions()
        assertTrue(all.listLoaded)
        assertNull(all.problem)
        val handheld = setOf(AvdKind.Phone, AvdKind.Tablet)
        assertEquals(
            setOf(
                AndroidVersionInfo("37.2", "Android 17", handheld, playStore = true, installed = false, GB, licenseAccepted = false),
                AndroidVersionInfo("34", "Android 14", handheld, playStore = true, installed = false, GB, licenseAccepted = false),
                AndroidVersionInfo("34", "Android 14", handheld, playStore = false, installed = true, 0, licenseAccepted = true),
                AndroidVersionInfo("34", "Android TV 14", setOf(AvdKind.Tv), playStore = false, installed = false, 5, licenseAccepted = false),
                AndroidVersionInfo("33", "Wear OS", setOf(AvdKind.Watch), playStore = false, installed = true, 0, licenseAccepted = true),
            ),
            all.versions.toSet(),
        )
        assertEquals(listOf("37.2", "33"), listOf(all.versions.first().api, all.versions.last().api))
        assertEquals(listOf("Android TV 14"), control.versions(AvdKind.Tv).versions.map { it.title })
        accept(license, sdkRoot)
        assertTrue(control.versions().versions.all { it.licenseAccepted })

        lists = Result.failure(IOException("offline"))
        val offline = control.versions()
        assertFalse(offline.listLoaded)
        assertEquals(listOf("34", "33"), offline.versions.map { it.api })
    }

    @Test
    fun `what isn't asked for is as in the dialog, and what is asked for is kept to`() = runTest {
        sdk()
        installImage("37.2")
        installImage("36.1")
        installImage("36", "google_apis")
        installImage("36", "android-tv")
        val control = control()
        val plain = control.ready().new
        assertEquals(listOf("Pixel 9 Android 17", "pixel_9", "37.2", 6, 4096), listOf(plain.name, plain.device.id, plain.image.api.label, plain.storageGb, plain.memoryMb))
        val chosen = control.ready(
            CreateRequest(AvdKind.Tablet, device = "medium tablet", api = "36", playStore = false, name = "T", storageGb = 32, memoryGb = 8),
        ).new
        assertEquals(
            listOf("T", "medium_tablet", "google_apis", 32, 8192),
            listOf(chosen.name, chosen.device.id, chosen.image.tag, chosen.storageGb, chosen.memoryMb),
        )
        assertEquals("36.1", control.ready(CreateRequest(AvdKind.Phone, api = "36")).new.image.api.label, "the newest Android 16")
        assertEquals("TV 1080p Android TV 16", control.ready(CreateRequest(AvdKind.Tv)).new.name)
    }

    @Test
    fun `what there isn't is refused with what there is`() = runTest {
        sdk()
        installImage("37.2")
        installImage("34")
        avd("Old", "Taken")
        val control = control()
        suspend fun refused(change: CreateRequest.() -> CreateRequest) = control.refusal(CreateRequest(AvdKind.Phone).change())
        assertEquals(
            "There is no such phone. Choose one of: Pixel 9, Pixel 9 Pro, Pixel 9 Pro Fold, Pixel 8a, Medium phone, Small phone.",
            refused { copy(device = "tv_4k") },
        )
        assertEquals(
            "There is no Android version API 35 for a phone with the Play Store. Choose one of: 37.2, 34.",
            refused { copy(api = "35") },
        )
        assertEquals("There is no Android version for a phone without the Play Store.", refused { copy(playStore = false) })
        assertEquals("Only phones and tablets can have the Play Store.", control.refusal(CreateRequest(AvdKind.Tv, playStore = true)))
        assertEquals("There is no Android version for a watch.", control.refusal(CreateRequest(AvdKind.Watch)))
        assertEquals("Storage is 6, 16 or 32 GB.", refused { copy(storageGb = 7) })
        assertEquals("Memory is 4 or 8 GB for Android 17.", refused { copy(memoryGb = 2) })
        assertEquals(2048, control.ready(CreateRequest(AvdKind.Phone, api = "34", memoryGb = 2)).new.memoryMb)
        assertEquals("Memory is 2, 4 or 8 GB for Android 14.", refused { copy(api = "34", memoryGb = Int.MAX_VALUE) })
        assertEquals("You already have an emulator with this name.", refused { copy(name = " taken ") })
        assertEquals("Give it a name.", refused { copy(name = " \n") })
        lists = Result.failure(IOException())
        assertEquals("Couldn't load the list of downloads. Check your connection.", control.refusal(CreateRequest(AvdKind.Watch)))
    }
}
