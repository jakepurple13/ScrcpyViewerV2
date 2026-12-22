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

    @Test
    fun aCompanionWithoutTheServiceNeedsAnUpdateWhateverItsVersion(): Unit = runBlocking {
        // A dev build with the same version code as an older companion: the version can't tell, the package can.
        val installer = FakeInstaller().apply { current = CompanionStatus.Current }
        var has = false
        val setup = InstallerCompanionSetup(hasLayoutService = { has }) { installer }
        assertEquals(CompanionLayoutStatus.Outdated, setup.status("S"))
        has = true
        assertEquals(CompanionLayoutStatus.Ready, setup.status("S"))
        installer.current = CompanionStatus.Missing
        assertEquals(CompanionLayoutStatus.Missing, setup.status("S"))
    }

    @Test
    fun theServiceIsFoundInThePackageDump() {
        assertTrue(listsLayoutService("    Service Resolver Table:\n      e2c8d6 com.programmersbox.scrcpyviewer.capture/.layout.LayoutService filter 544e757"))
        assertFalse(listsLayoutService("    Service Resolver Table:\n      123 com.programmersbox.scrcpyviewer.capture/.CaptureVpnService filter 1"))
        assertFalse(listsLayoutService(""))
    }
}
