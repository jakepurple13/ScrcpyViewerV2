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
open class CompanionInstaller(
    private val adb: AdbClient,
    private val runner: ShellRunner,
    private val serial: String,
    private val apk: Path,
    private val bundledCode: Int,
    private val setup: PhoneSetup = PhoneSetup(runner, serial),
    /** The Wear OS edition's APK ([apk] is the phone & tablet one); null when this build doesn't bundle it. */
    private val wearApk: Path? = null,
) {
    /**
     * Compares the installed versionCode with [bundledCode]. It reads `cmd package list packages --show-versioncode`,
     * about 0.1 s on a Galaxy A15, where `dumpsys package <pkg>` takes 0.7 s of the phone's system_server. The listing
     * filters by substring, so only the companion's own line counts. A phone whose listing has no version code falls
     * back to `dumpsys package`, as does one whose `cmd package` rejects the flag (an error, not an empty listing).
     */
    open suspend fun status(): CompanionStatus {
        val listing = runner.run("cmd package list packages --show-versioncode $COMPANION_PACKAGE")
        val listed = listing.output
        val rejected = (listing.exitCode ?: 0) != 0 || listed.lineSequence().any { it.trim().startsWith("Error:") }
        if (rejected) return compare(dumpsysVersionCode() ?: return CompanionStatus.Missing)
        val line = listed.lineSequence().map { it.trim() }
            .firstOrNull { it == "package:$COMPANION_PACKAGE" || it.startsWith("package:$COMPANION_PACKAGE ") }
            ?: return CompanionStatus.Missing
        val installed = LISTED_VERSION_CODE.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: dumpsysVersionCode()
            ?: return CompanionStatus.Missing
        return compare(installed)
    }

    private fun compare(installed: Long): CompanionStatus = when {
        installed < bundledCode -> CompanionStatus.Outdated
        installed > bundledCode -> CompanionStatus.Newer
        else -> CompanionStatus.Current
    }

    /** The edition on the phone, from its versionName; null when the companion is missing. */
    open suspend fun installedEdition(): CompanionEdition? {
        val out = runner.run("dumpsys package $COMPANION_PACKAGE").output
        if ("Unable to find package" in out) return null
        val name = VERSION_NAME.find(out)?.groupValues?.get(1) ?: return null
        return if (name.endsWith(WEAR_VERSION_SUFFIX)) CompanionEdition.Wear else CompanionEdition.PhoneTablet
    }

    /** The edition this phone should get: Wear OS when it reports itself as a watch ([detectEdition]). */
    open suspend fun detectedEdition(): CompanionEdition = detectEdition(runner)

    /** Installs the edition the phone should get ([detectedEdition]). */
    open suspend fun install(): InstallResult = install(detectedEdition())

    /**
     * `adb install -r -g` of [edition]: installs, or updates in place keeping the companion's data. Both editions share
     * the package and key, so one replaces the other. `-g` grants POST_NOTIFICATIONS, so the remote-access session
     * notification shows on Android 13+ without the owner being asked.
     */
    open suspend fun install(edition: CompanionEdition): InstallResult {
        val file = when (edition) {
            CompanionEdition.PhoneTablet -> apk
            CompanionEdition.Wear -> wearApk ?: return InstallResult.Failed("The Wear OS companion isn't bundled with this build.")
        }
        val r = adb.exec("-s", serial, "install", "-r", "-g", file.toString())
        val text = (r.stdout + "\n" + r.stderr).trim()
        return when {
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in text -> InstallResult.SignatureMismatch
            r.exitCode == 0 && "Success" in text -> InstallResult.Ok
            else -> InstallResult.Failed(failure(text))
        }
    }

    /**
     * Removes the installed companion (and the system CA, see [uninstall]), then installs the bundled one of the same
     * edition (the detected one when it can't be read), so a watch running the Wear edition keeps it.
     */
    open suspend fun reinstall(root: RootAccess): ReinstallResult {
        val edition = installedEdition() ?: detectedEdition()
        val rootCa = uninstall(root)
        return ReinstallResult(install(edition), rootCa)
    }

    /**
     * Removes our system CA mounts on a rooted phone, then `adb uninstall`. The mounts outlive the app (a crashed
     * desktop or an uninstall without Stop leaves them), so this always runs the idempotent remove script when [root]
     * allows. The uninstall goes ahead even when that fails; the result says the CA may remain until reboot.
     */
    open suspend fun uninstall(root: RootAccess): RootCaCleanup {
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

    private suspend fun dumpsysVersionCode(): Long? {
        val out = runner.run("dumpsys package $COMPANION_PACKAGE").output
        if ("Unable to find package" in out) return null
        return VERSION_CODE.find(out)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun failure(text: String): String =
        FAILURE.find(text)?.groupValues?.get(1) ?: text.lines().lastOrNull { it.isNotBlank() }?.trim() ?: "adb install failed"

    private companion object {
        val VERSION_CODE = Regex("""versionCode=(\d+)""")
        val VERSION_NAME = Regex("""versionName=(\S+)""")
        val LISTED_VERSION_CODE = Regex("""versionCode:(\d+)""")
        const val ROOT_CLEANUP_MS = 30_000L
        val FAILURE = Regex("""Failure \[([^\]]+)]""")
    }
}
