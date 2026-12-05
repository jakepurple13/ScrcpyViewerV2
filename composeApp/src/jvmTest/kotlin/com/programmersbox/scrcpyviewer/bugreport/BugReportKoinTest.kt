package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The app's Koin graph provides the feature's singletons (the feature itself is tested in its module). */
class BugReportKoinTest {
    @Test
    fun koinProvidesJobsAndSaveDir() {
        val dir = Files.createTempDirectory("bugreport-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            dir,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(dir),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertEquals(
                Path.of(System.getProperty("user.home"), "Downloads", "Scrcpy Vwr", "Bug reports"),
                koin.get<BugReportSaveDir>().path,
            )
            assertTrue(koin.get<BugReportJobs>() === koin.get<BugReportJobs>())
        } finally {
            koin.get<AppScope>().cancel()
            org.koin.core.context.stopKoin()
        }
    }

    @Test
    fun koinCreatesWindowsAtStartAndProvidesTheCacheDir() {
        val home = createTempDirectory("bugreport-windows-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            home,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(home),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertEquals(home.resolve("bugreports-cache"), koin.get<BugReportCacheDir>().path)
            assertTrue(koin.get<BugReportWindows>() === koin.get<BugReportWindows>())
        } finally {
            koin.get<com.programmersbox.scrcpyviewer.di.AppScope>().cancel()
            org.koin.core.context.stopKoin()
        }
    }
}
