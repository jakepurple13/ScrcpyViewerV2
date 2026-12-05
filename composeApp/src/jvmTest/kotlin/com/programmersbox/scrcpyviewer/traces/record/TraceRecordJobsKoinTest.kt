package com.programmersbox.scrcpyviewer.traces.record

import com.programmersbox.scrcpyviewer.di.AppScope
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** The app's Koin graph gives one TraceRecordJobs (the jobs themselves are tested in :feature:traces). */
class TraceRecordJobsKoinTest {
    @Test
    fun koinProvidesTheJobs() {
        val d = Files.createTempDirectory("trace-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            d,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(d),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertTrue(koin.get<TraceRecordJobs>() === koin.get<TraceRecordJobs>())
        } finally {
            koin.get<AppScope>().cancel()
            org.koin.core.context.stopKoin()
            d.toFile().deleteRecursively()
        }
    }
}
