package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which companion edition a device gets, and which one it has. */
class CompanionEditionTest {
    private val phoneApk = Path.of("/tools/scrcpy-vwr-capture.apk")
    private val wearApk = Path.of("/tools/scrcpy-vwr-companion-wear.apk")

    private val features = """
        feature:android.hardware.bluetooth
        feature:android.hardware.type.watch
        feature:android.software.webview
    """.trimIndent()

    @Test
    fun watchFeatureDetectsWear(): Unit = runBlocking {
        assertEquals(CompanionEdition.Wear, detectEdition(FakeShell { if (it == "pm list features") ok(features) else null }))
    }

    @Test
    fun noWatchFeatureIsPhone(): Unit = runBlocking {
        val phone = features.lines().filterNot { "watch" in it }.joinToString("\n")
        assertEquals(CompanionEdition.PhoneTablet, detectEdition(FakeShell { if (it == "pm list features") ok(phone) else null }))
    }

    private fun installer(
        dumpsys: () -> String,
        log: CommandLog = CommandLog(),
        wear: Path? = wearApk,
        install: (List<String>) -> ProcessResult? = { null },
    ) = CompanionInstaller(
        FakeAdb(log, install), FakeShell(log) { if (it.startsWith("dumpsys package")) ok(dumpsys()) else null },
        "R5CX", phoneApk, 1, wearApk = wear,
    )

    @Test
    fun installedEditionFromVersionName(): Unit = runBlocking {
        assertEquals(CompanionEdition.Wear, installer({ "    versionCode=1030000 minSdk=30\n    versionName=1.30.0-wear\n" }).installedEdition())
        assertEquals(CompanionEdition.PhoneTablet, installer({ "    versionName=1.30.0\n" }).installedEdition())
        assertNull(installer({ "Unable to find package: com.programmersbox.scrcpyviewer.capture" }).installedEdition())
    }

    @Test
    fun otherEditionReplacesInstalled(): Unit = runBlocking {
        var name = "1.30.0"
        val log = CommandLog()
        val i = installer({ "    versionName=$name\n" }, log) { args ->
            if ("install" in args) { name = "1.30.0-wear"; ProcessResult(0, "Success", "") } else null
        }
        assertEquals(InstallResult.Ok, i.install(CompanionEdition.Wear))
        assertEquals(listOf("-s R5CX install -r -g $wearApk"), log.lines.filter { it.startsWith("adb ") }.map { it.removePrefix("adb ") })
        assertEquals(CompanionEdition.Wear, i.installedEdition())
    }

    @Test
    fun missingWearApkFails(): Unit = runBlocking {
        assertEquals(
            InstallResult.Failed("The Wear OS companion isn't bundled with this build."),
            installer({ "" }, wear = null).install(CompanionEdition.Wear),
        )
    }
}
