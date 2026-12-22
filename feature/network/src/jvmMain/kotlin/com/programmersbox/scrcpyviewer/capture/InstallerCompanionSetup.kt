package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.CompanionSetup

/** Live layout's view of the companion installer: a companion older than the bundled one has no live layout. */
class InstallerCompanionSetup(private val installer: (serial: String) -> CompanionInstaller) : CompanionSetup {
    override suspend fun status(serial: String): CompanionLayoutStatus = when (installer(serial).status()) {
        CompanionStatus.Missing -> CompanionLayoutStatus.Missing
        CompanionStatus.Outdated -> CompanionLayoutStatus.Outdated
        CompanionStatus.Newer, CompanionStatus.Current -> CompanionLayoutStatus.Ready
    }

    override suspend fun install(serial: String): Boolean = installer(serial).install() == InstallResult.Ok
}
