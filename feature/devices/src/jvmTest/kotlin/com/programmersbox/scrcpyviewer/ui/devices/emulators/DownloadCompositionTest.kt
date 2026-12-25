package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.EmulatorDownloads
import com.programmersbox.scrcpyviewer.emulator.EmulatorEnvironment
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.devices.DeviceSelection
import com.programmersbox.scrcpyviewer.ui.devices.DevicesScreen
import com.programmersbox.scrcpyviewer.ui.devices.DevicesViewModel
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.mirror.OpenMirrors
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** A download reports about ten times a second for minutes: only its own row may be composed again. */
class DownloadCompositionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val tmp = Files.createTempDirectory("download-composition")

    @AfterTest
    fun close() = scope.cancel()

    /** How often each composable was run while [block] ran, by its simple name. Skipped ones don't count. */
    @OptIn(InternalComposeTracingApi::class)
    private fun compositions(block: () -> Unit): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                counts.merge(info.substringBefore(" (").substringAfterLast('.'), 1, Int::plus)
            }

            override fun traceEventEnd() = Unit
            override fun isTraceInProgress() = true
        })
        try {
            block()
        } finally {
            Composer.setTracer(null)
        }
        return counts
    }

    private fun avd(home: Path, id: String) {
        val dir = Files.createDirectories(home.resolve("$id.avd"))
        Files.writeString(dir.resolve("config.ini"), "avd.ini.displayname=$id\nimage.sysdir.1=system-images/android-36/google_apis/x86_64/\n")
        Files.writeString(home.resolve("$id.ini"), "path=$dir\n")
    }

    @Test
    fun `a step of a download composes its own row and nothing else`() = onEdt {
        val sdk = tmp.resolve("sdk")
        val emulator = Files.createDirectories(sdk.resolve("emulator"))
        Files.writeString(emulator.resolve("emulator"), "bin")
        Files.writeString(emulator.resolve("source.properties"), "Pkg.Revision=37.3.9\n")
        // With a tool missing, and no list to get it from, nothing could be created.
        val platformTools = Files.createDirectories(sdk.resolve("platform-tools"))
        Files.writeString(platformTools.resolve("adb"), "bin")
        Files.writeString(platformTools.resolve("source.properties"), "Pkg.Revision=37.0.3\n")
        val avds = Files.createDirectories(tmp.resolve("avd"))
        avd(avds, "Alpha")
        avd(avds, "Zulu")
        val env = mapOf("ANDROID_HOME" to sdk.toString(), "ANDROID_AVD_HOME" to avds.toString())

        val devices = MutableStateFlow(listOf(Device("R1", DeviceState.Device, "device", "Pixel", null, null, false, null)))
        val settings = AppSettings(tmp.resolve("settings.json"))
        val requests = MirrorRequests(MutableSharedFlow(replay = 1))
        val launcher = EmulatorLauncher(
            adb = AdbClient(adbPath = { error("no adb in tests") }), devices = devices, settings = settings, mirrors = requests,
            logDir = tmp.resolve("logs"), scope = scope, isPortFree = { true }, uiContext = EmptyCoroutineContext,
            os = OpenPlatform.Mac,
        )
        var report: (InstallStep) -> Unit = { error("not downloading") }
        val downloads = EmulatorDownloads(
            scope = scope, installPackage = { _, _, _, _, onStep -> report = onStep; awaitCancellation() }, cleanSdk = { false },
            createAvd = { _, _ -> error("not reached") }, startAvd = launcher::start, whileNoneStarts = launcher::whileNoneStarts,
            awaitDeletes = launcher::awaitDeletes, isRunning = { false }, processAlive = launcher.processAlive, io = EmptyCoroutineContext,
        )
        val environment = EmulatorEnvironment(env::get, tmp, { 1L })
        // The SDK above has the emulator's name on macOS and Linux; Windows would look for emulator.exe.
        val os = OpenPlatform.Mac
        val control = EmulatorControl(
            launcher, downloads, settings, environment, { error("no network in tests") }, scope, os,
            io = EmptyCoroutineContext, freeSpace = { 1L shl 40 },
        )
        val emulators = EmulatorsViewModel(
            launcher, settings, environment, downloads, control, scope, os = os, io = EmptyCoroutineContext, reveal = {},
        )
        val presets = PresetStore(tmp.resolve("presets.json"), scope)
        val page = DevicesViewModel(
            DeviceSelection(devices, MutableStateFlow(true), scope), DeviceOptionsStore(tmp.resolve("devices.json"), presets, scope), presets,
            requests, FakeWirelessAdb(), OpenMirrors { emptySet() }, settings, FakeTelemetry(), RunManyNavigation(), scope,
        )
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val outside = listOf("DeviceRow", "DeviceColumn", "SimpleDevicePane", "SectionHeader")
        val d = SceneDriver(ImageComposeScene(1000, 800, Density(1f)) {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalReduceMotion provides false) {
                ScrcpyViewerTheme(ThemeMode.Light) { DevicesScreen(page, emulators, chooseSdkFolder = { null }) }
            }
        })
        try {
            // Shows that each of these is on the screen, and so could be composed again.
            val opening = compositions { d.frames(20) }
            for (name in outside) assertNotNull(opening[name], "$name: $opening")
            val version = testDownload(37).let { it.copy(dir = sdk.resolve(it.sysdir)) }
            emulators.onEvent(EmulatorEvent.Create(NewAvd("Mine", deviceProfiles.first(), version)))
            val size = version.download!!.size
            report(InstallStep.Downloading(0, size))
            d.frames(90)
            for (name in listOf("Alpha", "Mine", "Zulu")) assertNotNull(d.node(name), "$name is listed")
            val steps = 5
            val counts = compositions {
                for (step in 1..steps) {
                    report(InstallStep.Downloading(size * step / 10, size))
                    d.frames(12)
                }
            }
            assertNotNull(d.node("50%") ?: d.node("Downloading 1.1 of 2.2 GB"))
            assertEquals(steps, counts["EmulatorRowItem"], "only the row that downloads: $counts")
            for (name in outside) assertNull(counts[name], "$name: $counts")
        } finally {
            d.scene.close()
        }
    }
}
