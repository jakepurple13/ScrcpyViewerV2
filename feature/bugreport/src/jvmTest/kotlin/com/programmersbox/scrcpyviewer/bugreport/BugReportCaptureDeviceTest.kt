package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.di.AppScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Takes a real bug report and opens it, waiting up to 15 minutes (a Samsung SM-A156U1 takes about 10.5). Excluded
 * from the default `jvmTest` run. Run with
 * `./gradlew :composeApp:jvmTest -PdeviceTests --tests '*BugReportCaptureDeviceTest' -PdeviceSerials=SERIAL`.
 * Set `-Dscrcpyviewer.keepBugReport=PATH` (or the `SCRCPYVWR_KEEP_BUGREPORT` env var) to keep a copy of the zip.
 */
class BugReportCaptureDeviceTest {
    private val adbPath: Path = System.getenv("PATH").split(java.io.File.pathSeparator)
        .map { Paths.get(it, "adb") }.first { Files.isExecutable(it) }
    private val adb = AdbClient(adbPath = { adbPath })
    private val serial: String = System.getProperty("scrcpyviewer.deviceSerials")?.split(',')?.first() ?: "R5CX12GDWPZ"

    @Test
    fun `a real bug report is taken, pulled and opens`() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("bugreport-device")
        val scope = AppScope()
        try {
            val jobs = BugReportJobs(adb, scope, BugReportSaveDir(dir.resolve("Bug reports")))
            val device = Device(serial, DeviceState.Device, "device", null, null, null, isTcp = false)
            val finished = async { jobs.finished.first() }
            val started = System.currentTimeMillis()
            assertEquals(StartResult.Started, jobs.start(device))
            val job = withTimeout(15 * 60_000) { finished.await() }
            val seconds = (System.currentTimeMillis() - started) / 1000
            val done = assertIs<JobState.Done>(job.state, job.toString())
            println("Bug report took ${seconds}s, ${Files.size(done.zip)} bytes: ${done.zip.fileName}")
            BugReportFile.open(done.zip, dir.resolve("cache")).use { report ->
                println("Opened ${report.mainName}: ${report.sections.size} sections")
                assertTrue(report.sections.isNotEmpty())
            }
            (System.getProperty("scrcpyviewer.keepBugReport") ?: System.getenv("SCRCPYVWR_KEEP_BUGREPORT"))
                ?.let { Files.copy(done.zip, Path.of(it), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            // The job leaves `jobs` just after `finished` emits.
            withTimeout(30_000) { jobs.jobs.first { it.isEmpty() } }
        } finally {
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }
}
