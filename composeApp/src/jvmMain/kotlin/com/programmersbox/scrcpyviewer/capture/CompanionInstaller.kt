package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path

/** The capture companion's package on the phone. */
const val COMPANION_PACKAGE = BuildInfo.COMPANION_PACKAGE

/** How the phone's companion compares with the one this app bundles. */
enum class CompanionStatus { Missing, Outdated, Newer, Current }

sealed interface InstallResult {
    data object Ok : InstallResult

    /** The installed companion was signed with another key (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`): reinstall it. */
    data object SignatureMismatch : InstallResult

    data class Failed(val msg: String) : InstallResult
}

/** What happened to the system CA on an uninstall. */
enum class RootCaCleanup {
    /** Not rooted: the CA can only have been installed with root, so there is nothing to remove. */
    NotNeeded,

    /** The remove script ran (a no-op when nothing was mounted). */
    Removed,

    /** Root was there but the remove failed (su denied, timed out): the phone may trust our CA until it reboots. */
    MayRemain,
}

data class ReinstallResult(val install: InstallResult, val rootCa: RootCaCleanup)

/**
 * Installs, updates and removes the capture companion on one phone. The Network tab offers Install or Update from
 * [status]; nothing here runs without the user asking.
 */
class CompanionInstaller(
    private val adb: AdbClient,
    private val runner: ShellRunner,
    private val serial: String,
    private val apk: Path,
    private val bundledCode: Int,
    private val setup: PhoneSetup = PhoneSetup(runner, serial),
) {
    /** Compares the installed versionCode (from `dumpsys package`) with [bundledCode]. */
    suspend fun status(): CompanionStatus {
        val out = runner.run("dumpsys package $COMPANION_PACKAGE").output
        if ("Unable to find package" in out) return CompanionStatus.Missing
        val installed = VERSION_CODE.find(out)?.groupValues?.get(1)?.toLongOrNull() ?: return CompanionStatus.Missing
        return when {
            installed < bundledCode -> CompanionStatus.Outdated
            installed > bundledCode -> CompanionStatus.Newer
            else -> CompanionStatus.Current
        }
    }

    /** `adb install -r`: installs, or updates in place keeping the companion's data. */
    suspend fun install(): InstallResult {
        val r = adb.exec("-s", serial, "install", "-r", apk.toString())
        val text = (r.stdout + "\n" + r.stderr).trim()
        return when {
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in text -> InstallResult.SignatureMismatch
            r.exitCode == 0 && "Success" in text -> InstallResult.Ok
            else -> InstallResult.Failed(failure(text))
        }
    }

    /** Removes the installed companion (and the system CA, see [uninstall]), then installs the bundled one. */
    suspend fun reinstall(root: RootAccess = RootAccess.None): ReinstallResult {
        val rootCa = uninstall(root)
        return ReinstallResult(install(), rootCa)
    }

    /**
     * Removes our system CA mounts on a rooted phone, then `adb uninstall`. The mounts outlive the app (a crashed
     * desktop or an uninstall without Stop leaves them), so this always runs the idempotent remove script when [root]
     * allows. The uninstall goes ahead even when that fails; the result says the CA may remain until reboot.
     */
    suspend fun uninstall(root: RootAccess = RootAccess.None): RootCaCleanup {
        val rootCa = when (root) {
            RootAccess.None -> RootCaCleanup.NotNeeded
            else -> {
                val su = (root as? RootAccess.Su)?.style
                val removed = try {
                    withTimeoutOrNull(ROOT_CLEANUP_MS) { setup.removeRootCa(su) } != null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (removed) RootCaCleanup.Removed else RootCaCleanup.MayRemain
            }
        }
        adb.exec("-s", serial, "uninstall", COMPANION_PACKAGE)
        return rootCa
    }

    private fun failure(text: String): String =
        FAILURE.find(text)?.groupValues?.get(1) ?: text.lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb install failed"

    private companion object {
        val VERSION_CODE = Regex("""versionCode=(\d+)""")
        const val ROOT_CLEANUP_MS = 30_000L
        val FAILURE = Regex("""Failure \[([^\]]+)]""")
    }
}
