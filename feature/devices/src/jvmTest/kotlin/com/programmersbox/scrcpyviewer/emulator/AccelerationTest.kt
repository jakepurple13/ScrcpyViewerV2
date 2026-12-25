package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.AccelProblem.FirmwareOff
import com.programmersbox.scrcpyviewer.emulator.AccelProblem.KvmMissing
import com.programmersbox.scrcpyviewer.emulator.AccelProblem.KvmNoAccess
import com.programmersbox.scrcpyviewer.emulator.AccelProblem.WindowsFeatureOff
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What `-accel-check` says, and turning Windows' feature on. Nothing here runs an emulator, PowerShell or dism. */
class AccelerationTest {
    private val sdk = AndroidSdk(Path.of("sdk"), Path.of("sdk", "emulator", "emulator"), "37.3.10")

    private class FakeCheck : EmulatorProcess {
        override val exit = CompletableDeferred<Int>()
        var killed = false
        override fun destroy() = destroyForcibly()
        override fun destroyForcibly() {
            killed = true
            exit.complete(137)
        }
    }

    @Test
    fun `each code means its problem, and the rest none`() {
        val windows = mapOf(9 to FirmwareOff) + listOf(6, 7, 8, 11, 12, 13, 14).associateWith { WindowsFeatureOff }
        val linux = mapOf(9 to FirmwareOff, 11 to KvmNoAccess) + listOf(6, 7, 8, 12, 13, 14).associateWith { KvmMissing }
        for (code in -1..300) {
            assertEquals(windows[code], accelProblem(code, OpenPlatform.Windows), "Windows $code")
            assertEquals(linux[code], accelProblem(code, OpenPlatform.Linux), "Linux $code")
            assertNull(accelProblem(code, OpenPlatform.Mac), "macOS $code")
        }
    }

    @Test
    fun `the check asks the emulator and gives its code`() = runTest {
        val process = FakeCheck()
        val asked = mutableListOf<Pair<List<String>, Map<String, String>>>()
        val code = async { accelCheck(sdk) { command, env -> asked += command to env; process } }
        runCurrent()
        assertEquals(listOf(listOf(sdk.emulator.toString(), "-accel-check") to emulatorEnv(sdk)), asked)
        process.exit.complete(6)
        assertEquals(6, code.await())
        assertFalse(process.killed)
    }

    @Test
    fun `a check that cannot start or takes too long says nothing, and none is left running`() = runTest {
        assertNull(accelCheck(sdk) { _, _ -> throw IOException("Permission denied") })
        val slow = FakeCheck()
        val code = async { accelCheck(sdk) { _, _ -> slow } }
        runCurrent()
        advanceTimeBy(9_999)
        assertFalse(slow.killed || code.isCompleted)
        advanceTimeBy(2)
        assertNull(code.await())
        assertTrue(slow.killed)

        val canceled = FakeCheck()
        val check = async { accelCheck(sdk) { _, _ -> canceled } }
        runCurrent()
        check.cancel()
        runCurrent()
        assertTrue(canceled.killed)
    }

    @Test
    fun `each exit code of dism says how it went`() = runTest {
        val expected = mapOf(
            0 to TurnOn.Done, 3010 to TurnOn.RestartNeeded, 1223 to TurnOn.Refused, 1 to TurnOn.Failed, 740 to TurnOn.Failed,
            -2146498548 to TurnOn.Failed,
        )
        for ((code, result) in expected) assertEquals(result, turnOnHypervisorPlatform { code }, "$code")
        assertEquals(TurnOn.Failed, turnOnHypervisorPlatform { throw IOException("no PowerShell") })
    }

    @Test
    fun `the command is fixed but for the Windows folder`() {
        assertEquals(
            listOf(
                """C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe""", "-NoProfile", "-NonInteractive", "-Command",
                """try { ${'$'}p = Start-Process -FilePath 'C:\Windows\System32\dism.exe' -ArgumentList '/Online',""" +
                    "'/Enable-Feature','/FeatureName:HypervisorPlatform','/All','/NoRestart' -Verb RunAs -Wait -PassThru " +
                    "-ErrorAction Stop } catch { exit 1223 }; if (\$null -eq \$p.ExitCode) { exit 1 }; exit \$p.ExitCode",
            ),
            hypervisorCommand("""C:\Windows"""),
        )
    }

    @Test
    fun `a quote or a space in the Windows folder stays inside its text`() {
        // PowerShell takes the curly ones for quotes too.
        for (quote in listOf("'", "\u2018", "\u2019", "\u201A", "\u201B")) {
            val command = hypervisorCommand("""D:\My Win${quote}; calc; ${quote}dows""")
            assertEquals("""D:\My Win${quote}; calc; ${quote}dows\System32\WindowsPowerShell\v1.0\powershell.exe""", command.first())
            val text = command.last()
            assertTrue("""-FilePath 'D:\My Win$quote$quote; calc; $quote${quote}dows\System32\dism.exe' -""" in text, text)
        }
    }

    @Test
    fun `only a real Windows folder is taken from the environment`() {
        val tmp = Files.createTempDirectory("windows-folder")
        fun folder(value: String?) = windowsFolder { name -> value.takeIf { name == "SystemRoot" } }
        val good = tmp.resolve("My Win'dows")
        Files.createDirectories(good.resolve("System32"))
        val fallback = """C:\Windows"""
        assertEquals(fallback, folder(good.toString()), "no dism.exe")
        Files.writeString(good.resolve("System32").resolve("dism.exe"), "exe")
        assertEquals(good.toString(), folder(good.toString()))
        assertEquals(good.toString(), folder("$good${java.io.File.separator}"))
        for (bad in listOf(null, "", "Windows", "..", tmp.toString(), tmp.resolve("missing").toString(), "bad\u0000name")) {
            assertEquals(fallback, folder(bad), "$bad")
        }
        val here = Path.of("").toAbsolutePath()
        if (here.root == good.root) assertEquals(fallback, folder(here.relativize(good).toString()), "relative")
    }
}
