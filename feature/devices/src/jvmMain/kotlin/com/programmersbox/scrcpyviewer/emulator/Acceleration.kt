package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path

// An emulator only runs where the computer's virtualization is on. Asking the emulator, and turning it on for Windows.

/** Why this computer can't run an emulator yet. [sentence] says it in the emulator's row. */
enum class AccelProblem(internal val sentence: String) {
    WindowsFeatureOff("Windows Hypervisor Platform is off."),
    KvmMissing("This computer can't use KVM."),
    KvmNoAccess("This computer can't use KVM."),
    FirmwareOff("Virtualization is off in this computer's BIOS."),
}

/**
 * What the exit code of `emulator -accel-check` says is wrong. Null when nothing is, and for a check that broke or a code
 * that isn't known: the emulator then says itself what it lacks. The codes are Android Studio's `AccelerationErrorCode`.
 */
fun accelProblem(exitCode: Int, os: OpenPlatform): AccelProblem? = when (os) {
    OpenPlatform.Mac -> null
    OpenPlatform.Windows -> when (exitCode) {
        9 -> AccelProblem.FirmwareOff
        6, 7, 8, 11, 12, 13, 14 -> AccelProblem.WindowsFeatureOff
        else -> null
    }
    OpenPlatform.Linux -> when (exitCode) {
        9 -> AccelProblem.FirmwareOff
        11 -> AccelProblem.KvmNoAccess
        6, 7, 8, 12, 13, 14 -> AccelProblem.KvmMissing
        else -> null
    }
}

internal const val ACCEL_CHECK_MS = 10_000L

/**
 * The exit code of [sdk]'s `emulator -accel-check`, or null when it can't start or takes longer than [ACCEL_CHECK_MS].
 * [start] starts it. It never outlives this call: a program in the SDK's folder keeps that from being replaced.
 */
internal suspend fun accelCheck(sdk: AndroidSdk, start: (List<String>, Map<String, String>) -> EmulatorProcess): Int? {
    val process = try {
        start(listOf(sdk.emulator.toString(), "-accel-check"), emulatorEnv(sdk))
    } catch (_: Exception) {
        return null
    }
    try {
        return withTimeoutOrNull(ACCEL_CHECK_MS) { process.exit.await() }
    } finally {
        if (!process.exit.isCompleted) process.destroyForcibly()
    }
}

/** How asking Windows to turn on Windows Hypervisor Platform ended. [Refused]: the user declined the permission. */
enum class TurnOn { RestartNeeded, Done, Refused, Failed }

/** Where turning it on is. [RestartNeeded] stays until the app is closed, [Failed] until the next try. */
enum class TurnOnStatus { NotAsked, Waiting, RestartNeeded, Failed }

/** What [hypervisorCommand] exits with when the permission is declined: Windows' own code for that, `ERROR_CANCELLED`. */
private const val DECLINED = 1223

/** What dism exits with when it is done, but Windows has to restart: `ERROR_SUCCESS_REBOOT_REQUIRED`. */
private const val RESTART_REQUIRED = 3010

/**
 * Turns on Windows Hypervisor Platform. Windows asks for administrator rights, so only call it once the user asked for
 * this. [run] runs a command to its end, which can take minutes, and gives its exit code. Never restarts the computer.
 */
suspend fun turnOnHypervisorPlatform(run: suspend (List<String>) -> Int): TurnOn = try {
    when (run(hypervisorCommand(windowsFolder(System::getenv)))) {
        0 -> TurnOn.Done
        RESTART_REQUIRED -> TurnOn.RestartNeeded
        DECLINED -> TurnOn.Refused
        else -> TurnOn.Failed
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    TurnOn.Failed
}

private const val DEFAULT_WINDOWS = """C:\Windows"""

/** Windows' folder as [env] has it. One that isn't absolute or has no dism in it isn't trusted with administrator rights. */
internal fun windowsFolder(env: (String) -> String?): String = runCatching {
    env("SystemRoot")?.let(Path::of)?.takeIf { it.isAbsolute && Files.isRegularFile(it.resolve("System32").resolve("dism.exe")) }
}.getOrNull()?.toString()?.trimEnd('\\') ?: DEFAULT_WINDOWS

/** PowerShell takes the curly ones for a single quote too. */
private val powerShellQuote = Regex("['\u2018\u2019\u201A\u201B]")

/**
 * The command that turns the feature on, with programs from the [windows] folder only. PowerShell is there to ask for
 * administrator rights, which a program can't get from Java. Without an exit code nothing says that it worked, so that
 * counts as a failure.
 */
internal fun hypervisorCommand(windows: String): List<String> {
    // Between single quotes PowerShell reads all but a quote as it is, and two of those as one.
    val dism = "$windows\\System32\\dism.exe".replace(powerShellQuote) { it.value + it.value }
    return listOf(
        "$windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
        "try { \$p = Start-Process -FilePath '$dism' " +
            "-ArgumentList '/Online','/Enable-Feature','/FeatureName:HypervisorPlatform','/All','/NoRestart' " +
            "-Verb RunAs -Wait -PassThru -ErrorAction Stop } catch { exit $DECLINED }; " +
            "if (\$null -eq \$p.ExitCode) { exit 1 }; exit \$p.ExitCode",
    )
}
