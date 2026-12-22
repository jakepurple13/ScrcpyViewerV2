package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallerCompanionSetupTest {
    @Test
    fun mapsStatuses(): Unit = runBlocking {
        val installer = FakeInstaller()
        val setup = InstallerCompanionSetup { installer }
        val got = CompanionStatus.entries.associateWith { installer.current = it; setup.status("S") }
        assertEquals(
            mapOf(
                CompanionStatus.Missing to CompanionLayoutStatus.Missing,
                CompanionStatus.Outdated to CompanionLayoutStatus.Outdated,
                CompanionStatus.Newer to CompanionLayoutStatus.Ready,
                CompanionStatus.Current to CompanionLayoutStatus.Ready,
            ),
            got,
        )
    }

    @Test
    fun installSucceedsOnlyOnOk(): Unit = runBlocking {
        val installer = FakeInstaller()
        val setup = InstallerCompanionSetup { installer }
        assertTrue(setup.install("S"))
        installer.installResult = InstallResult.SignatureMismatch
        assertFalse(setup.install("S"))
        installer.installResult = InstallResult.Failed("no space")
        assertFalse(setup.install("S"))
    }
}
