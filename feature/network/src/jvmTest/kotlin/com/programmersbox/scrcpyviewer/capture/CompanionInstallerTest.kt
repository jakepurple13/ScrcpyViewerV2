package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.capture.protocol.companionVersionCode
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CompanionInstallerTest {
    private val apk = Path.of("/tools/scrcpy-vwr-capture.apk")

    private fun installer(
        bundled: Int,
        log: CommandLog = CommandLog(),
        listed: String = "",
        listing: ShellResult = ok(listed),
        dumpsys: String = "",
        install: (List<String>) -> ProcessResult? = { null },
    ) = CompanionInstaller(
        adb = FakeAdb(log, install),
        runner = FakeShell(log) {
            when {
                it.startsWith("cmd package list packages --show-versioncode") -> listing
                it.startsWith("dumpsys package") -> ok(dumpsys)
                else -> null
            }
        },
        serial = "R5CX",
        apk = apk,
        bundledCode = bundled,
    )

    /** `cmd package list packages --show-versioncode com.programmersbox.scrcpyviewer.capture` on R5CX12GDWPZ. */
    private val listed = "package:com.programmersbox.scrcpyviewer.capture versionCode:1028000\n"

    private val installed = """
        Packages:
          Package [com.programmersbox.scrcpyviewer.capture] (3c1a2b9):
            userId=10338
            pkg=Package{8f7e1d4 com.programmersbox.scrcpyviewer.capture}
            versionCode=1028000 minSdk=29 targetSdk=36
            versionName=1.28.0
    """.trimIndent()

    @Test
    fun bundledVersionCodeMatchesTheFormula() {
        assertEquals(companionVersionCode(APP_VERSION), BuildInfo.COMPANION_VERSION_CODE.toInt())
        assertEquals("com.programmersbox.scrcpyviewer.capture", BuildInfo.COMPANION_PACKAGE)
    }

    @Test
    fun olderInstalledIsOutdated() = runBlocking {
        assertEquals(CompanionStatus.Outdated, installer(1_029_000, listed = listed).status())
    }

    @Test
    fun newerInstalledIsNewer() = runBlocking {
        assertEquals(CompanionStatus.Newer, installer(1_027_000, listed = listed).status())
    }

    @Test
    fun sameVersionIsCurrent() = runBlocking {
        val log = CommandLog()
        assertEquals(CompanionStatus.Current, installer(1_028_000, log, listed = listed).status())
        // One quick listing; never the slow dumpsys.
        assertEquals(listOf("shell: cmd package list packages --show-versioncode com.programmersbox.scrcpyviewer.capture"), log.lines)
    }

    @Test
    fun unlistedPackageIsMissing() = runBlocking {
        // R5CX12GDWPZ lists nothing (exit 0) for a package that isn't installed.
        assertEquals(CompanionStatus.Missing, installer(1_029_000, listed = "").status())
    }

    @Test
    fun onlyTheCompanionsOwnLineCounts() = runBlocking {
        // The listing filters by substring: a package whose name extends the companion's is not the companion.
        val other = "package:com.programmersbox.scrcpyviewer.capture.debug versionCode:1028000\n"
        assertEquals(CompanionStatus.Missing, installer(1_028_000, listed = other).status())
    }

    @Test
    fun aListingWithoutVersionCodesFallsBackToDumpsys() = runBlocking {
        val log = CommandLog()
        val status = installer(1_029_000, log, listed = "package:com.programmersbox.scrcpyviewer.capture\n", dumpsys = installed).status()
        assertEquals(CompanionStatus.Outdated, status)
        assertEquals("shell: dumpsys package com.programmersbox.scrcpyviewer.capture", log.lines.last())
    }

    @Test
    fun aListingThatRejectsTheFlagFallsBackToDumpsys() = runBlocking {
        // A `cmd package` without --show-versioncode refuses the whole command; that is not "not installed" (M18).
        val log = CommandLog()
        val rejected = ShellResult("Error: Unknown option: --show-versioncode\n", 255, 0)
        val status = installer(1_028_000, log, listing = rejected, dumpsys = installed).status()
        assertEquals(CompanionStatus.Current, status)
        assertEquals("shell: dumpsys package com.programmersbox.scrcpyviewer.capture", log.lines.last())
    }

    @Test
    fun aRejectedListingAndNoPackageInDumpsysIsMissing() = runBlocking {
        val rejected = ShellResult("Error: Unknown option: --show-versioncode\n", 255, 0)
        val status = installer(1_028_000, listing = rejected, dumpsys = "Unable to find package: com.programmersbox.scrcpyviewer.capture\n").status()
        assertEquals(CompanionStatus.Missing, status)
    }

    @Test
    fun installRunsAdbInstall() = runBlocking {
        val log = CommandLog()
        val result = installer(1, log) { ProcessResult(0, "Performing Streamed Install\nSuccess\n", "") }.install()
        assertEquals(InstallResult.Ok, result)
        // It asks for the device's features first, to pick the edition (a phone here).
        assertEquals(listOf("shell: pm list features", "adb -s R5CX install -r -g $apk"), log.lines)
    }

    @Test
    fun incompatibleSignatureIsSignatureMismatch() = runBlocking {
        val result = installer(1) {
            ProcessResult(
                1, "Performing Streamed Install\n",
                "adb: failed to install $apk: Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package " +
                    "com.programmersbox.scrcpyviewer.capture signatures do not match newer version; ignoring!]\n",
            )
        }.install()
        assertEquals(InstallResult.SignatureMismatch, result)
    }

    @Test
    fun otherFailureCarriesTheMessage() = runBlocking {
        val result = installer(1) {
            ProcessResult(1, "", "adb: failed to install $apk: Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]\n")
        }.install()
        assertIs<InstallResult.Failed>(result)
        assertTrue("INSTALL_FAILED_INSUFFICIENT_STORAGE" in result.msg, result.msg)
    }

    @Test
    fun reinstallRemovesTheCaThenUninstallsThenInstalls() = runBlocking {
        val log = CommandLog()
        val result = installer(1, log) { if (it.contains("install")) ProcessResult(0, "Success\n", "") else null }
            .reinstall(RootAccess.Su(SuStyle.DashC))
        assertEquals(ReinstallResult(InstallResult.Ok, RootCaCleanup.Removed), result)
        val remove = log.lines.indexOfFirst { it.startsWith("shell: su -c ") && "umount /system/etc/security/cacerts" in it }
        val uninstall = log.lines.indexOf("adb -s R5CX uninstall com.programmersbox.scrcpyviewer.capture")
        val install = log.lines.indexOf("adb -s R5CX install -r -g $apk")
        assertTrue(remove in 0 until uninstall && uninstall < install, log.toString())
    }

    @Test
    fun uninstallOnRootedPhoneRemovesTheCaFirst() = runBlocking {
        val log = CommandLog()
        val cleanup = installer(1, log).uninstall(RootAccess.Su(SuStyle.Zero))
        assertEquals(RootCaCleanup.Removed, cleanup)
        val remove = log.lines.indexOfFirst { it.startsWith("shell: su 0 sh -c ") && "umount" in it }
        val uninstall = log.lines.indexOf("adb -s R5CX uninstall com.programmersbox.scrcpyviewer.capture")
        assertTrue(remove in 0 until uninstall, log.toString())
    }

    @Test
    fun uninstallAsAdbRootRunsTheRemoveScriptDirectly() = runBlocking {
        val log = CommandLog()
        assertEquals(RootCaCleanup.Removed, installer(1, log).uninstall(RootAccess.AdbRoot))
        assertTrue(log.lines.any { it.startsWith("shell: ") && "umount /system/etc/security/cacerts" in it && !it.startsWith("shell: su") }, log.toString())
    }

    @Test
    fun uninstallOnUnrootedPhoneRunsNoSu() = runBlocking {
        val log = CommandLog()
        assertEquals(RootCaCleanup.NotNeeded, installer(1, log).uninstall(RootAccess.None))
        assertTrue(log.lines.none { "su " in it || "cacerts" in it }, log.toString())
        assertEquals(listOf("adb -s R5CX uninstall com.programmersbox.scrcpyviewer.capture"), log.lines)
    }

    @Test
    fun deniedSuStillUninstallsAndFlagsTheCa() = runBlocking {
        val log = CommandLog()
        val installer = CompanionInstaller(
            adb = FakeAdb(log),
            runner = FakeShell(log) { if (it.startsWith("su ")) ShellResult("Permission denied", 1, 0) else null },
            serial = "R5CX",
            apk = apk,
            bundledCode = 1,
        )
        assertEquals(RootCaCleanup.MayRemain, installer.uninstall(RootAccess.Su(SuStyle.DashC)))
        assertTrue("adb -s R5CX uninstall com.programmersbox.scrcpyviewer.capture" in log.lines, log.toString())
    }

    @Test
    fun emptyOutputIsMissing() = runBlocking {
        // A phone that prints nothing for an unknown package.
        val runner = FakeShell { ShellResult("", 0, 0) }
        val result = CompanionInstaller(FakeAdb(), runner, "R5CX", apk, 1).status()
        assertEquals(CompanionStatus.Missing, result)
    }

    @Test
    fun reinstallKeepsTheInstalledEdition(): Unit = runBlocking {
        // A watch that reports itself as a phone, running the Wear edition: Reinstall must not swap in the phone APK.
        val log = CommandLog()
        val wear = Path.of("/tools/scrcpy-vwr-companion-wear.apk")
        val installer = CompanionInstaller(
            adb = FakeAdb(log) { if ("install" in it) ProcessResult(0, "Success\n", "") else null },
            runner = FakeShell(log) { if (it.startsWith("dumpsys package")) ok(installed.replace("versionName=1.28.0", "versionName=1.28.0-wear")) else null },
            serial = "R5CX", apk = apk, bundledCode = 1, wearApk = wear,
        )
        assertEquals(InstallResult.Ok, installer.reinstall(RootAccess.None).install)
        assertTrue("adb -s R5CX install -r -g $wear" in log.lines, log.toString())
    }
}
