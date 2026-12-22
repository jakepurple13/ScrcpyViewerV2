package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.CompanionSetup

/**
 * Live layout's view of the companion installer: a companion older than the bundled one has no live layout, and
 * neither has one whose package lacks the service, whatever its version (a dev build sharing an older version code).
 */
class InstallerCompanionSetup(
    private val hasLayoutService: suspend (serial: String) -> Boolean = { true },
    private val installer: (serial: String) -> CompanionInstaller,
) : CompanionSetup {
    override suspend fun status(serial: String): CompanionLayoutStatus = when (installer(serial).status()) {
        CompanionStatus.Missing -> CompanionLayoutStatus.Missing
        CompanionStatus.Outdated -> CompanionLayoutStatus.Outdated
        CompanionStatus.Newer, CompanionStatus.Current ->
            if (hasLayoutService(serial)) CompanionLayoutStatus.Ready else CompanionLayoutStatus.Outdated
    }

    override suspend fun install(serial: String): Boolean = installer(serial).install() == InstallResult.Ok
}

/** `dumpsys package` of the companion lists the live layout service. */
fun listsLayoutService(dump: String): Boolean = dump.contains("$COMPANION_PACKAGE/.layout.LayoutService")
