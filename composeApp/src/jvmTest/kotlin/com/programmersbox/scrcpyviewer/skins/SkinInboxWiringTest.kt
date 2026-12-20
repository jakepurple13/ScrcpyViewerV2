package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app's Koin graph gives one SkinInbox, watching `<data dir>/skins-inbox` (the inbox itself is tested in :core:common). */
class SkinInboxWiringTest {
    @Test
    fun inboxIsBoundAtSkinsInbox() {
        val d = Files.createTempDirectory("skin-inbox-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            d,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(d),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            val inbox = koin.get<SkinInbox>()
            assertTrue(inbox === koin.get<SkinInbox>())
            koin.get<SkinRepository>().start()
            val dir = Files.createDirectories(d.resolve("skins-inbox"))
            Files.writeString(dir.resolve("wired.json"), """{"format":1,"name":"Wired"}""")
            inbox.processOnce()
            val picked = koin.get<AppSettings>().settings.value.customSkin
            assertEquals(koin.get<SkinRepository>().entries.value.single { it.name == "Wired" }.id.value, picked)
        } finally {
            koin.get<AppScope>().cancel()
            org.koin.core.context.stopKoin()
            d.toFile().deleteRecursively()
        }
    }
}
