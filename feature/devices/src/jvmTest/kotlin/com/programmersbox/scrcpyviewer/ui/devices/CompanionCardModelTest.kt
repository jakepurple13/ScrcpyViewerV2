package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.remote.SetupProgress
import com.programmersbox.scrcpyviewer.remote.SetupStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which state the Simple view's companion card shows for the selected device. */
class CompanionCardModelTest {
    private val info = DeviceInfo("Pixel 8", "16", 36, "3A28HW")
    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", null, 3, false, info)
    private val remote = Device("127.0.0.1:41000", DeviceState.Device, "device", null, null, 9, true, info, remote = remoteInfo(hardwareSerial = "3A28HW"))
    private val installed = CompanionInfo(CompanionEdition.PhoneTablet, KindWord.Phone, CompanionEdition.PhoneTablet, CompanionStatus.Current)

    private fun card(
        device: Device? = usb,
        devices: List<Device> = listOfNotNull(device),
        infos: Map<String, CompanionInfo> = mapOf("3A28HW" to installed),
        installing: Map<String, CompanionEdition> = emptyMap(),
        progress: Map<String, SetupProgress> = emptyMap(),
        linked: Map<String, Boolean> = emptyMap(),
        failed: Set<String> = emptySet(),
    ) = companionCard(device, devices, infos, installing, progress, linked, failed)

    @Test
    fun aFailedReadIsUnreadableNotLoading() =
        assertEquals(CompanionCardState.Unreadable, card(infos = emptyMap(), failed = setOf("3A28HW")))

    @Test
    fun noCardWithoutAReadyDevice() {
        assertNull(card(device = null))
        assertNull(card(device = usb.copy(state = DeviceState.Unauthorized)))
        assertNull(card(device = usb.copy(state = DeviceState.Offline)))
    }

    @Test
    fun loadingUntilInfoArrives() = assertEquals(CompanionCardState.Loading, card(infos = emptyMap()))

    @Test
    fun missingCompanionIsNotInstalled() {
        val missing = installed.copy(edition = null, status = CompanionStatus.Missing, detected = CompanionEdition.Wear, kind = KindWord.Watch)
        assertEquals(CompanionCardState.NotInstalled(CompanionEdition.Wear, KindWord.Watch), card(infos = mapOf("3A28HW" to missing)))
    }

    @Test
    fun installingWins() = assertEquals(
        CompanionCardState.Installing(CompanionEdition.Wear, KindWord.Phone),
        card(installing = mapOf("3A28HW" to CompanionEdition.Wear)),
    )

    @Test
    fun remoteRowFollowsSetupAndLink() {
        assertEquals(RemoteRow.Available, (card() as CompanionCardState.Installed).remote)
        val running = SetupProgress.Running(SetupStep.Linking, false)
        assertEquals(RemoteRow.SettingUp(running), (card(progress = mapOf("3A28HW" to running)) as CompanionCardState.Installed).remote)
        val failed = SetupProgress.Failed(SetupStep.Testing, "relay unreachable")
        assertEquals(RemoteRow.SettingUp(failed), (card(progress = mapOf("3A28HW" to failed)) as CompanionCardState.Installed).remote)
        assertEquals(RemoteRow.On(unplugged = false), (card(linked = mapOf("3A28HW" to true)) as CompanionCardState.Installed).remote)
        assertEquals(RemoteRow.Off(canTurnOn = true), (card(linked = mapOf("3A28HW" to false)) as CompanionCardState.Installed).remote)
    }

    @Test
    fun remoteOnlySelectionIsUnplugged() {
        val c = card(device = remote, linked = mapOf("3A28HW" to true)) as CompanionCardState.Installed
        assertEquals(RemoteRow.On(unplugged = true), c.remote)
        val off = card(device = remote, linked = mapOf("3A28HW" to false)) as CompanionCardState.Installed
        assertEquals(RemoteRow.Off(canTurnOn = false), off.remote)
    }

    @Test
    fun emulatorHasNoRemoteRow() {
        val emu = Device("emulator-5554", DeviceState.Device, "device", "sdk", null, 5, false, DeviceInfo("sdk", "14", 34, "EMU1"))
        val c = card(device = emu, infos = mapOf("EMU1" to installed)) as CompanionCardState.Installed
        assertEquals(RemoteRow.None, c.remote)
    }

    @Test
    fun kindFromScreen() {
        assertEquals(KindWord.Phone, kindFromWm("Physical size: 1080x2340", "Physical density: 420"))
        assertEquals(KindWord.Tablet, kindFromWm("Physical size: 1600x2560\nOverride size: 1200x1920", "Physical density: 320"))
        assertEquals(KindWord.Watch, kindFromWm("Physical size: 384x384", "Physical density: 320", watch = true))
        assertEquals(KindWord.Phone, kindFromWm("", ""))
    }
}
