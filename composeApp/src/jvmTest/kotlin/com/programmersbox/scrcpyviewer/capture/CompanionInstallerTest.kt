package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.capture.protocol.companionVersionCode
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
        dumpsys: String = "",
        install: (List<String>) -> ProcessResult? = { null },
    ) = CompanionInstaller(
        adb = FakeAdb(log, install),
        runner = FakeShell(log) { if (it.startsWith("dumpsys package")) ok(dumpsys) else null },
        serial = "R5CX",
        apk = apk,
        bundledCode = bundled,
    )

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
        assertEquals(CompanionStatus.Outdated, installer(1_029_000, dumpsys = installed).status())
    }

    @Test
    fun newerInstalledIsNewer() = runBlocking {
        assertEquals(CompanionStatus.Newer, installer(1_027_000, dumpsys = installed).status())
    }

    @Test
    fun sameVersionIsCurrent() = runBlocking {
        val log = CommandLog()
        assertEquals(CompanionStatus.Current, installer(1_028_000, log, dumpsys = installed).status())
        assertEquals(listOf("shell: dumpsys package com.programmersbox.scrcpyviewer.capture"), log.lines)
    }

    @Test
    fun unknownPackageIsMissing() = runBlocking {
        val dumpsys = "Unable to find package: com.programmersbox.scrcpyviewer.capture"
        assertEquals(CompanionStatus.Missing, installer(1_029_000, dumpsys = dumpsys).status())
    }

    @Test
    fun installRunsAdbInstall() = runBlocking {
        val log = CommandLog()
        val result = installer(1, log) { ProcessResult(0, "Performing Streamed Install\nSuccess\n", "") }.install()
        assertEquals(InstallResult.Ok, result)
        assertEquals(listOf("adb -s R5CX install -r $apk"), log.lines)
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
    fun reinstallUninstallsFirst() = runBlocking {
        val log = CommandLog()
        val result = installer(1, log) { if (it.contains("install")) ProcessResult(0, "Success\n", "") else null }.reinstall()
        assertEquals(InstallResult.Ok, result)
        assertEquals(
            listOf(
                "adb -s R5CX uninstall com.programmersbox.scrcpyviewer.capture",
                "adb -s R5CX install -r $apk",
            ),
            log.lines,
        )
    }

    @Test
    fun emptyDumpsysIsMissing() = runBlocking {
        // dumpsys on an old build prints nothing useful for an unknown package.
        val runner = FakeShell { ShellResult("", 0, 0) }
        val result = CompanionInstaller(FakeAdb(), runner, "R5CX", apk, 1).status()
        assertEquals(CompanionStatus.Missing, result)
    }
}
