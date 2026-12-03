package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.FakeAdb
import com.programmersbox.scrcpyviewer.capture.FakeShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** Reading a device's companion for the card: a failed read shows, and a forced read refreshes. */
class AppCompanionCardsTest {
    private val device = Device("3A28", DeviceState.Device, "device", "Pixel_8", null, 3, false, DeviceInfo("Pixel 8", "16", 36, "3A28HW"))

    /** [status] answers each read; a throw stands for a failed `pm` call. */
    private fun cards(scope: CoroutineScope, status: () -> CompanionStatus) = AppCompanionCards(
        installerFor = {
            object : CompanionInstaller(FakeAdb(), FakeShell(), "3A28", Path.of("c.apk"), 1) {
                override suspend fun status(): CompanionStatus = status()
                override suspend fun installedEdition() = null
            }
        },
        runnerFor = { FakeShell() },
        scope = scope,
    )

    @Test
    fun aFailedReadIsReportedThenAForcedReadRefreshes(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var answer: () -> CompanionStatus = { throw IOException("device offline") }
            val cards = cards(scope) { answer() }
            cards.load(device)
            withTimeout(5.seconds) { cards.failed.first { "3A28HW" in it } }
            answer = { CompanionStatus.Missing }
            cards.load(device, force = true)
            val info = withTimeout(5.seconds) { cards.infos.first { "3A28HW" in it } }["3A28HW"]
            assertEquals(CompanionStatus.Missing, info?.status)
            assertEquals(emptySet(), cards.failed.value)
        } finally {
            scope.cancel()
        }
    }
}
