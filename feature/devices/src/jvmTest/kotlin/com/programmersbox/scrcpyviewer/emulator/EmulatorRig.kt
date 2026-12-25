package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.accept
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

const val GB: Long = 1024L * 1024 * 1024
private const val ABI = "x86_64"

/**
 * A real [EmulatorControl] on an SDK and AVD folder of its own, for its tests and those of the agent tools. Nothing is
 * started, downloaded or asked of adb. Call [deleteFiles] after each test.
 */
open class EmulatorRig {
    val tmp: Path = Files.createTempDirectory("emulator-control")
    val avdHome = tmp.resolve("avd")
    val sdkRoot = tmp.resolve("sdk")
    val env = mutableMapOf("ANDROID_HOME" to sdkRoot.toString(), "ANDROID_AVD_HOME" to avdHome.toString())
    val settings = AppSettings(tmp.resolve("settings.json"))
    val devices = MutableStateFlow<List<Device>>(emptyList())
    val requested = MutableSharedFlow<String>(replay = 16)
    private val adb = FakeAdb()
    val commands = CopyOnWriteArrayList<List<String>>()
    val processes = CopyOnWriteArrayList<FakeProcess>()
    val checks = CopyOnWriteArrayList<FakeProcess>()
    val license = License("android-sdk-license", "Terms")
    var freeBytes = 100 * GB
    var lists: Result<List<RemotePackage>> = Result.success(emptyList())

    /** Downloads wait for this. */
    var installGate = CompletableDeferred<Unit>()
    var step: InstallStep = InstallStep.Downloading(GB / 4, GB)

    /** What an emulator's delete waits for. */
    var deleteGate: CompletableDeferred<Unit>? = null

    /** By serial, the id of the AVD that an emulator the app didn't start runs. */
    val startedElsewhere = ConcurrentHashMap<String, String>()
    lateinit var launcher: EmulatorLauncher
    lateinit var downloads: EmulatorDownloads

    fun deleteFiles() {
        sdkRoot.toFile().setWritable(true)
        tmp.toFile().deleteRecursively()
    }

    class FakeProcess : EmulatorProcess {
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
            if (args.drop(2) == listOf("emu", "avd", "name")) return ProcessResult(0, "${startedElsewhere[args[1]].orEmpty()}\r\nOK\r\n", "")
            if (args.drop(2) == listOf("emu", "kill")) devices.value = devices.value.filterNot { it.serial == args[1] }
            return ProcessResult(0, "OK\n", "")
        }
    }

    fun newControl(
        scope: CoroutineScope,
        clock: () -> Long,
        os: OpenPlatform = OpenPlatform.Mac,
        arch: String = "amd64",
        io: CoroutineContext = EmptyCoroutineContext,
        launcherIo: CoroutineContext = EmptyCoroutineContext,
    ): EmulatorControl {
        launcher = EmulatorLauncher(
            adb = adb, devices = devices, settings = settings, mirrors = MirrorRequests(requested), logDir = tmp.resolve("logs"),
            scope = scope,
            starter = { command, _, _ ->
                commands += command
                FakeProcess().also { processes += it }
            },
            clock = clock, isPortFree = { true }, uiContext = EmptyCoroutineContext,
            deleteAvd = { avd, keep -> deleteGate?.await(); deleteAvdFiles(avd, keep) }, sizeOf = { GB }, ioContext = launcherIo, os = os,
            startCheck = { _, _ -> FakeProcess().also { checks += it } }, runElevated = { 0 }, arch = arch,
        )
        downloads = EmulatorDownloads(
            scope = scope,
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
            launcher, downloads, settings, EmulatorEnvironment(env::get, tmp.resolve("home"), { null }), { lists }, scope,
            // The tools below have the names they have on macOS and Linux.
            os = OpenPlatform.Mac, io = io, freeSpace = { freeBytes }, abis = listOf(ABI),
        )
    }

    fun putTool(tool: String, revision: String) {
        val dir = Files.createDirectories(sdkRoot.resolve(tool))
        Files.writeString(dir.resolve(if (tool == EMULATOR) "emulator" else "adb"), "bin")
        Files.writeString(dir.resolve("source.properties"), "Pkg.Revision=$revision\n")
    }

    fun sdk() {
        putTool(PLATFORM_TOOLS, "37.0.3")
        putTool(EMULATOR, "37.3.9")
        Files.createDirectories(avdHome)
    }

    fun imageDir(api: String, tag: String) = sdkRoot.resolve("system-images").resolve("android-$api").resolve(tag).resolve(ABI)

    fun putImage(dir: Path) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("system.img"), "img")
        Files.writeString(dir.resolve("source.properties"), "SystemImage.TagId=${dir.parent.fileName}\n")
    }

    fun installImage(api: String, tag: String = "google_apis_playstore"): Path = imageDir(api, tag).also(::putImage)

    fun remote(api: String, tag: String = "google_apis_playstore", minEmulator: Revision? = null, size: Long = GB) = RemotePackage(
        "system-images;android-$api;$tag;$ABI", Revision(1), "An image", license,
        "https://dl.google.com/$api.zip", size, "", minEmulator, "<remotePackage/>",
    )

    fun avd(id: String, name: String = id, api: String = "34", tag: String = "google_apis_playstore") {
        val dir = Files.createDirectories(avdHome.resolve("$id.avd"))
        Files.writeString(
            dir.resolve("config.ini"),
            "avd.ini.displayname=$name\nimage.sysdir.1=system-images/android-$api/$tag/$ABI/\ntag.id=$tag\n",
        )
        Files.writeString(avdHome.resolve("$id.ini"), "path=$dir\n")
    }

    fun emulator(serial: String) = Device(serial, DeviceState.Device, "device", null, null, 1, false, DeviceInfo("sdk_gphone64", "16", 36))

    /** Google's license is accepted, as after the user created an emulator with it. */
    fun acceptLicense() = accept(license, sdkRoot)
}
