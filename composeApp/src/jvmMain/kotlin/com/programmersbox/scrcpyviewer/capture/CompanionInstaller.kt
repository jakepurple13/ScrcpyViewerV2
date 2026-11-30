package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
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

    /** Removes the installed companion, then installs the bundled one (for [InstallResult.SignatureMismatch]). */
    suspend fun reinstall(): InstallResult {
        uninstall()
        return install()
    }

    /** `adb uninstall`. Stop capture first: the session's root certificate mounts outlive the app. */
    suspend fun uninstall() {
        adb.exec("-s", serial, "uninstall", COMPANION_PACKAGE)
    }

    private fun failure(text: String): String =
        FAILURE.find(text)?.groupValues?.get(1) ?: text.lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb install failed"

    private companion object {
        val VERSION_CODE = Regex("""versionCode=(\d+)""")
        val FAILURE = Regex("""Failure \[([^\]]+)]""")
    }
}
