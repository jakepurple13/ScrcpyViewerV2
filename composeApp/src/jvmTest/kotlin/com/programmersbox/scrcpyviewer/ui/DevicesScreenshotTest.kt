package com.programmersbox.scrcpyviewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.options.OptionCatalog
import com.programmersbox.scrcpyviewer.options.OptionGroup
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.presets.Preset
import com.programmersbox.scrcpyviewer.ui.devices.DevicesContent
import com.programmersbox.scrcpyviewer.ui.devices.DevicesUiState
import com.programmersbox.scrcpyviewer.ui.devices.PairingTab
import com.programmersbox.scrcpyviewer.ui.devices.DeviceMenu
import com.programmersbox.scrcpyviewer.ui.devices.linkOf
import kotlin.test.assertNotNull
import com.programmersbox.scrcpyviewer.ui.devices.RowActions
import com.programmersbox.scrcpyviewer.ui.devices.RestartAdbDialog
import com.programmersbox.scrcpyviewer.ui.devices.RestartAdbImpact
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.devices.WifiPairingActions
import com.programmersbox.scrcpyviewer.ui.devices.WifiPairingDialog
import com.programmersbox.scrcpyviewer.ui.devices.WifiPairingState
import com.programmersbox.scrcpyviewer.adb.MdnsService
import com.programmersbox.scrcpyviewer.adb.MdnsType
import com.programmersbox.scrcpyviewer.adb.WirelessParsers
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import androidx.compose.runtime.CompositionLocalProvider
import com.programmersbox.scrcpyviewer.info.BatteryHealth
import com.programmersbox.scrcpyviewer.info.BatteryInfo
import com.programmersbox.scrcpyviewer.info.ChargeStatus
import com.programmersbox.scrcpyviewer.info.DisplayInfo
import com.programmersbox.scrcpyviewer.info.LiveInfo
import com.programmersbox.scrcpyviewer.info.MemoryInfo
import com.programmersbox.scrcpyviewer.info.NetworkInfo
import com.programmersbox.scrcpyviewer.info.PowerSource
import com.programmersbox.scrcpyviewer.info.SoftwareInfo
import com.programmersbox.scrcpyviewer.info.StaticInfo
import com.programmersbox.scrcpyviewer.info.StorageBreakdown
import com.programmersbox.scrcpyviewer.info.StorageInfo
import com.programmersbox.scrcpyviewer.ui.devices.info.LocalInfoNow
import com.programmersbox.scrcpyviewer.ui.devices.info.DetailTab
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoUiState
import com.programmersbox.scrcpyviewer.ui.devices.info.Load
import com.programmersbox.scrcpyviewer.emulator.AndroidSdk
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AccelProblem
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.TurnOnStatus
import com.programmersbox.scrcpyviewer.emulator.BootStage
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorMenu
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorRow
import com.programmersbox.scrcpyviewer.ui.devices.emulators.AndroidVersionsDialog
import com.programmersbox.scrcpyviewer.ui.devices.emulators.InstalledVersion
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState
import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.ui.devices.emulators.DeleteEmulatorDialog
import com.programmersbox.scrcpyviewer.ui.devices.emulators.NewEmulatorDialog
import androidx.compose.runtime.Composable
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.devices.emulators.WipeDialog
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertTrue
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.ui.devices.emulators.LicenseDialog
import com.programmersbox.scrcpyviewer.ui.devices.emulators.AccelerationDialog
import com.programmersbox.scrcpyviewer.ui.devices.emulators.InstallEmulatorDialog
import com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorTools
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.ui.devices.emulators.RemoteState

/** Excluded from the default `jvmTest` run; run with `./gradlew :composeApp:jvmTest -Pscreenshots`. */
class DevicesScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")

    private val values = OptionValues(
        mapOf("max-size" to "1920", "no-audio" to null, "show-touches" to null, "stay-awake" to null, "video-codec" to "h265", "record" to ""),
    )

    private val state = DevicesUiState(
        devices = listOf(
            Device("39121FDJH004AB", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35)),
            Device("adb-R5CT90ABCDE-xK2fPq._adb-tls-connect._tcp", DeviceState.Device, "device", "SM_X710", null, 2, true),
            Device("ZY22H8KLMN", DeviceState.Unauthorized, "unauthorized", null, null, null, false),
        ),
        selectedSerial = "39121FDJH004AB",
        visibleOptions = OptionCatalog.all,
        values = values,
        errors = values.validate(),
        presetLabel = "QA default (modified)",
        command = "scrcpy -s 39121FDJH004AB --max-size=1920 --video-codec=h265 --no-audio --show-touches --stay-awake --record",
        canMirror = false,
        adbConnected = true,
        hasBasePreset = true,
        presets = listOf(Preset("qa", "QA default", "Stay awake, H.265, no audio", OptionValues(emptyMap()))),
        basePresetId = "qa",
        advanced = true,
    )

    private val simple = state.copy(advanced = false, canMirror = true, errors = emptyMap())

    private fun render(
        name: String,
        mode: ThemeMode,
        state: DevicesUiState = this.state,
        width: Int = 1280,
        listWidthPx: Int? = null,
        pushed: Boolean = false,
        detailTab: DetailTab = DetailTab.Options,
        info: DeviceInfoUiState = DeviceInfoUiState(),
        settleMillis: Long = 1_000,
        emulators: EmulatorsUiState? = null,
    ) {
        val out = outDir.resolve(name)
        renderToPng(width, 800, out, settleMillis = settleMillis) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    CompositionLocalProvider(LocalInfoNow provides { infoNow }) {
                        DevicesContent(
                            state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                            panes = screenshotPanes(listWidthPx, pushed),
                            detailTab = detailTab, info = info,
                            emulators = { emulators }, motion = true, emulatorNow = { emulatorNow },
                        )
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `devices light wide divider`() = render("devices-light-divider.png", ThemeMode.Light, listWidthPx = 460)

    @Test
    fun `devices dark wide divider`() = render("devices-dark-divider.png", ThemeMode.Dark, listWidthPx = 460)

    @Test
    fun `devices narrow list`() = render("devices-light-narrow-list.png", ThemeMode.Light, width = 640)

    @Test
    fun `devices narrow detail`() = render("devices-light-narrow-detail.png", ThemeMode.Light, width = 640, pushed = true)

    @Test
    fun `devices dark narrow detail`() = render("devices-dark-narrow-detail.png", ThemeMode.Dark, width = 640, pushed = true)

    @Test
    fun `devices phone width advanced`() = render("devices-light-phone-advanced.png", ThemeMode.Light, width = 360, pushed = true)

    @Test
    fun `devices phone width simple`() =
        render("devices-light-phone-simple.png", ThemeMode.Light, simple, width = 360, pushed = true)

    private val samsungStatic = StaticInfo(
        software = SoftwareInfo(
            androidVersion = "16", sdk = 36, securityPatch = "2026-07-05", buildId = "BP4A.251205.006.A156U1UESCEZG1",
            abi = "arm64-v8a", manufacturer = "samsung", model = "SM-A156U1", oneUiVersion = "8.5",
            kernel = "5.15.189-android13-8-33641424",
        ),
        display = DisplayInfo(1080, 2340, 450, null, null, null, 90.0),
        storage = StorageInfo(
            110534640L * 1024, 18165728L * 1024,
            // Real Samsung values; System is the system partition, which is not part of the used total.
            StorageBreakdown(10329260032 + 4519657306, 8888320 + 773464064, 24251482112, 1679273984),
        ),
        network = NetworkInfo("Office-5G", "192.168.1.36", 351),
    )

    private val samsungLive = LiveInfo(
        BatteryInfo(100, ChargeStatus.Full, PowerSource.Usb, 29.2, 4334, BatteryHealth.Good),
        MemoryInfo(3644192, 931408),
    )

    private val infoNow = 1_800_000_000_000L

    private fun infoState(
        static: Load<StaticInfo> = Load.Ready(samsungStatic),
        live: Load<LiveInfo> = Load.Ready(samsungLive),
        notReady: String? = null,
    ) = DeviceInfoUiState(
        serial = "R5CX12GDWPZ", title = "Galaxy A15 5G", notReady = notReady, static = static, live = live,
        liveUpdatedAt = if (live is Load.Ready) infoNow - 12_000 else null,
    )

    private fun infoDevices(deviceState: DeviceState = DeviceState.Device) = DevicesUiState(
        devices = listOf(
            Device("R5CX12GDWPZ", deviceState, deviceState.name.lowercase(), "SM_A156U1", null, 1, false, DeviceInfo("Galaxy A15 5G", "16", 36)),
        ),
        selectedSerial = "R5CX12GDWPZ", adbConnected = true, canMirror = deviceState == DeviceState.Device,
    )

    private val infoFailed = Load.Failed("Couldn't reach the device")

    private fun renderInfo(name: String, mode: ThemeMode, info: DeviceInfoUiState, deviceState: DeviceState = DeviceState.Device) =
        render(name, mode, infoDevices(deviceState), detailTab = DetailTab.Info, info = info, settleMillis = 3_000)

    @Test
    fun `devices info light`() = renderInfo("devices-info-light.png", ThemeMode.Light, infoState())

    @Test
    fun `devices info dark`() = renderInfo("devices-info-dark.png", ThemeMode.Dark, infoState())

    @Test
    fun `devices info loading`() =
        renderInfo("devices-info-loading.png", ThemeMode.Light, infoState(Load.Loading, Load.Loading))

    @Test
    fun `devices info failed`() = renderInfo("devices-info-failed.png", ThemeMode.Dark, infoState(infoFailed, infoFailed))

    @Test
    fun `devices info not ready`() = renderInfo(
        "devices-info-not-ready.png", ThemeMode.Light,
        infoState(Load.Loading, Load.Loading, notReady = "Device is offline"), DeviceState.Offline,
    )

    @Test
    fun `devices light`() = render("devices-light.png", ThemeMode.Light)

    @Test
    fun `devices dark`() = render("devices-dark.png", ThemeMode.Dark)

    @Test
    fun `devices simple light`() = render("devices-simple-light.png", ThemeMode.Light, simple)

    @Test
    fun `devices simple dark`() = render("devices-simple-dark.png", ThemeMode.Dark, simple)

    @Test
    fun `devices simple narrow detail`() =
        render("devices-simple-light-narrow-detail.png", ThemeMode.Light, simple, width = 640, pushed = true)

    /** The Pixel on USB and Wi-Fi: one row with its IP badge, a split Mirror, and both links in the details. */
    private val bothLinks = simple.copy(
        devices = listOf(
            Device("39121FDJH004AB", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35, "39121FDJH004AB")),
            Device("192.168.1.42:5555", DeviceState.Device, "device", "Pixel_8_Pro", null, 4, true, DeviceInfo("Pixel 8 Pro", "15", 35, "39121FDJH004AB")),
        ) + simple.devices.drop(1),
    )

    @Test
    fun `devices both links light`() = render("devices-both-links-light.png", ThemeMode.Light, bothLinks)

    @Test
    fun `devices both links dark advanced`() = render("devices-both-links-dark-advanced.png", ThemeMode.Dark, bothLinks.copy(advanced = true))

    @Test
    fun `devices both links phone width`() =
        render("devices-both-links-phone.png", ThemeMode.Light, bothLinks, width = 360, pushed = true)

    @Test
    fun `devices simple wifi device`() = render(
        "devices-simple-light-wifi.png", ThemeMode.Light,
        simple.copy(selectedSerial = "adb-R5CT90ABCDE-xK2fPq._adb-tls-connect._tcp", basePresetId = null, presetLabel = "No preset"),
    )

    @Test
    fun `devices simple unauthorized`() = render(
        "devices-simple-light-unauthorized.png", ThemeMode.Light, simple.copy(selectedSerial = "ZY22H8KLMN", canMirror = false),
    )

    @Test
    fun `devices light filtered`() = render(
        "devices-light-audio.png", ThemeMode.Light,
        state.copy(groupFilter = OptionGroup.Audio, visibleOptions = OptionCatalog.all.filter { it.group == OptionGroup.Audio }),
    )

    @Test
    fun `devices persistence error`() = render(
        "devices-light-persistence-error.png", ThemeMode.Light,
        state.copy(persistenceError = "Could not save devices.json: Permission denied"),
    )

    @Test
    fun `devices light preset menu`() {
        val out = outDir.resolve("devices-light-preset-menu.png")
        renderToPng(1280, 800, out) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        state.copy(
                            presets = listOf(
                                Preset("n", "New preset", options = OptionValues(emptyMap())),
                                Preset("r", "recording", options = values),
                            ),
                            basePresetId = "r",
                            presetLabel = "recording",
                        ),
                        {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        presetMenuOpen = true,
                    )
                }
            }
        }
        assertTrue(Files.size(out) > 10_000)
    }

    /** Popups do not render offscreen, so the menu's items are drawn on a menu-like surface instead. */
    private fun renderMenu(name: String, mode: ThemeMode, serial: String, state: DevicesUiState = this.state) {
        val out = outDir.resolve(name)
        val device = assertNotNull(linkOf(serial, state.devices), serial)
        val actions = RowActions(onOpen = {}, onConnectWifi = {}, onDisconnect = {}, canMirror = { it == "39121FDJH004AB" })
        renderToPng(400, 200, out, settleMillis = 500) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Surface(
                        Modifier.padding(24.dp).width(260.dp),
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shadowElevation = 3.dp,
                    ) {
                        Column(Modifier.padding(vertical = 8.dp)) { DeviceMenu(device, state, actions, onDismiss = {}) }
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 3_000, "$name should not be blank")
    }

    @Test
    fun `devices context menu usb`() = renderMenu("devices-light-menu-usb.png", ThemeMode.Light, "39121FDJH004AB")

    @Test
    fun `devices context menu usb switching dark`() =
        renderMenu("devices-dark-menu-switching.png", ThemeMode.Dark, "39121FDJH004AB", state.copy(switching = setOf("39121FDJH004AB")))

    @Test
    fun `devices context menu wifi`() =
        renderMenu("devices-light-menu-wifi.png", ThemeMode.Light, "adb-R5CT90ABCDE-xK2fPq._adb-tls-connect._tcp")

    // --- Emulators section ------------------------------------------------------------------------------------------

    private val emulatorNow = 1_800_000_000_000L
    private val sdkRoot = Paths.get(System.getProperty("user.home"), "Library", "Android", "sdk")
    private val foundSdk = SdkLookup.Found(AndroidSdk(sdkRoot, sdkRoot.resolve("emulator").resolve("emulator"), "37.3.9"))

    private fun avd(id: String, name: String, api: Int, version: String, kind: AvdKind) =
        Avd(id, name, api, version, kind, sdkRoot.resolve("$id.avd"))

    private val pixel9 = avd("Pixel_9_API_36", "Pixel 9", 36, "16", AvdKind.Phone)
    private val pixelTablet = avd("Pixel_Tablet_API_35", "Pixel Tablet", 35, "15", AvdKind.Tablet)
    private val headsUp = avd("heads_up_api34", "heads_up_api34", 34, "14", AvdKind.Phone)
    private val wear = avd("Wear_OS_Large_Round_API_34", "Wear OS Large Round", 34, "14", AvdKind.Watch)
    private val tv = avd("Television_1080p_API_34", "Television (1080p)", 34, "14", AvdKind.Tv)

    private fun emuRow(avd: Avd, state: AvdState, size: Long = 8_804_682_956L) =
        EmulatorRow(avd, state, size, EmulatorPrefs(lastBootMillis = 22_000))

    private val allStates = EmulatorsUiState(
        sdk = foundSdk,
        installFolder = InstallFolder.Ready(sdkRoot),
        rows = listOf(
            emuRow(headsUp, AvdState.Booting("emulator-5556", BootStage.Booting, emulatorNow - 12_000, cold = false), 5_476_083_302),
            emuRow(pixel9, AvdState.Running("emulator-5554")),
            emuRow(pixelTablet, AvdState.Stopped, 7_408_903_782),
            emuRow(tv, AvdState.Stopping("emulator-5558"), 4_101_002_100),
            emuRow(wear, AvdState.Failed("Emulator exited (code 1). Not enough disk space for the data image.", cold = false), 3_650_722_201),
        ),
        hiddenSerials = setOf("emulator-5556"),
        home = Paths.get(System.getProperty("user.home")),
        images = listOf(37, 36, 35, 34, 33).map { image(it, "google_apis_playstore") } + image(34, "android-wear", "Wear OS 5"),
    )

    private fun image(major: Int, tag: String, display: String = tag) = ApiLevel(major).let {
        SystemImage(it, tag, display, "arm64-v8a", sdkRoot.resolve("system-images").resolve(it.folder).resolve(tag).resolve("arm64-v8a"))
    }

    /** The running Pixel 9 shows in the connected rows with its Emulator tag; the booting one does not show yet. */
    private val withEmulators = state.copy(
        devices = state.devices.take(1) + listOf(
            Device("emulator-5554", DeviceState.Device, "device", "sdk_gphone64_arm64", null, 7, false, DeviceInfo("Pixel 9", "16", 36)),
            Device("emulator-5556", DeviceState.Offline, "offline", null, null, 8, false),
        ),
    )

    private fun renderEmulators(name: String, mode: ThemeMode, emulators: EmulatorsUiState, listWidthPx: Int = 460, width: Int = 1280) =
        render(name, mode, withEmulators, width = width, listWidthPx = listWidthPx, emulators = emulators.copy(hiddenSerials = setOf("emulator-5556")))

    /** A narrow window's full list (nothing pushed): the devices, the running Pixel 9, and the Emulators section. */
    @Test
    fun `emulators narrow list`() = render(
        "emulators-light-narrow-list.png", ThemeMode.Light, withEmulators.copy(advanced = false, canMirror = true, errors = emptyMap()),
        width = 640, emulators = allStates,
    )

    /** An emulator's right-click menu: Mirror only, no Wi-Fi item. */
    @Test
    fun `devices context menu emulator`() =
        renderMenu("devices-light-menu-emulator.png", ThemeMode.Light, "emulator-5554", withEmulators)

    /** A selected emulator's simple and advanced views: Mirror, no Connect over Wi-Fi. */
    @Test
    fun `emulator selected has no wifi button`() {
        val selected = withEmulators.copy(selectedSerial = "emulator-5554", canMirror = true, errors = emptyMap())
        render("emulators-light-selected-simple.png", ThemeMode.Light, selected.copy(advanced = false), emulators = allStates)
        render("emulators-light-selected-advanced.png", ThemeMode.Light, selected, emulators = allStates)
    }

    /**
     * heads_up_api34 running on emulator-5554 is titled with its AVD name, not its system model; an offline emulator
     * (emulator-5560) says to stop and start it again instead of the cable hint, beside the real devices' rows.
     */
    @Test
    fun `emulators avd name and offline hint`() = render(
        "emulators-light-avd-name-offline.png", ThemeMode.Light,
        state.copy(
            devices = state.devices + listOf(
                Device("emulator-5554", DeviceState.Device, "device", "sdk_gphone64_arm64", null, 7, false, DeviceInfo("sdk_gphone64_arm64", "14", 34)),
                Device("emulator-5560", DeviceState.Offline, "offline", null, null, 9, false),
                Device("R5CX12GDWPZ", DeviceState.Offline, "offline", "SM_A156U1", null, 10, false),
            ),
        ),
        listWidthPx = 460,
        emulators = allStates.copy(
            rows = listOf(emuRow(headsUp, AvdState.Running("emulator-5554")), emuRow(pixel9, AvdState.Stopped)),
            hiddenSerials = emptySet(),
        ),
    )

    @Test
    fun `emulators every state light`() = renderEmulators("emulators-light.png", ThemeMode.Light, allStates)

    @Test
    fun `emulators every state dark`() = renderEmulators("emulators-dark.png", ThemeMode.Dark, allStates)

    @Test
    fun `emulators collapsed`() = renderEmulators("emulators-light-collapsed.png", ThemeMode.Light, allStates.copy(expanded = false))

    @Test
    fun `emulators no sdk`() = renderEmulators(
        "emulators-light-no-sdk.png", ThemeMode.Light,
        noSdk(),
    )

    @Test
    fun `emulators no emulator dark`() = renderEmulators(
        "emulators-dark-no-emulator.png", ThemeMode.Dark,
        EmulatorsUiState(
            sdk = SdkLookup.NoEmulator(sdkRoot), installFolder = InstallFolder.Ready(sdkRoot), tools = EmulatorTools(needed = null),
            home = allStates.home,
        ),
    )

    private val documents = Paths.get(System.getProperty("user.home"), "Documents")

    private fun noSdk(folder: InstallFolder = InstallFolder.Ready(sdkRoot), supported: Boolean = true) = EmulatorsUiState(
        sdk = SdkLookup.NotFound("~/Library/Android/sdk", sdkRoot), installFolder = folder,
        tools = EmulatorTools(needed = null, emulatorInstalled = false), supported = supported, home = Paths.get(System.getProperty("user.home")),
    )

    private val tool = RemotePackage(
        "emulator", Revision(37, 3, 10), "Android Emulator", License("android-sdk-license", "Terms"), "https://dl.google.com/e.zip",
        420L shl 20, "", null, "",
    )

    /** The section's states on a computer that lacks something, at a phone's width and a wide one. */
    @Test
    fun `emulators setup states`() {
        val wrong = noSdk(InstallFolder.NotAnSdk(documents)).copy(sdk = SdkLookup.NoEmulator(documents))
        val rows = allStates.copy(
            sdk = SdkLookup.NoEmulator(sdkRoot), rows = listOf(emuRow(pixel9, AvdState.Stopped), emuRow(pixelTablet, AvdState.Stopped)),
            tools = EmulatorTools(needed = listOf(tool), emulatorInstalled = false),
        )
        fun installing(state: PendingState) = rows.copy(installing = mapOf(pixel9.id to state))
        val cases = mapOf(
            "empty" to noSdk(),
            "wrong-folder" to wrong,
            "read-only" to noSdk(InstallFolder.ReadOnly(sdkRoot)),
            "unsupported" to noSdk(supported = false),
            "rows-wrong-folder" to rows.copy(installFolder = InstallFolder.NotAnSdk(documents)),
            "rows-read-only" to rows.copy(installFolder = InstallFolder.ReadOnly(sdkRoot)),
            "tool-download" to installing(PendingState.Downloading(210L shl 20, 420L shl 20)),
            "tool-install" to installing(PendingState.Unpacking(tool = true)),
            "tool-wait" to installing(PendingState.WaitingForStop),
        )
        val one = state.copy(devices = state.devices.take(1), advanced = false, errors = emptyMap(), canMirror = true)
        for ((name, emulators) in cases) for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            render(
                "emulators-${mode.name.lowercase()}-$name-$width.png", mode, one, width = width,
                listWidthPx = 460.takeIf { width == 1000 }, emulators = emulators,
            )
        }
    }

    @Test
    fun `emulators install dialog`() {
        val arm = License("android-sdk-arm-dbt-license", "Arm terms")
        val two = listOf(tool.copy(path = "platform-tools", size = 10L shl 20), tool.copy(license = arm))
        val cases = mapOf<String, Pair<List<RemotePackage>?, RemoteState>>(
            "install" to (two to RemoteState.Loaded),
            "install-loading" to (null to RemoteState.Loading),
            "install-failed" to (null to RemoteState.Failed),
        )
        for ((name, case) in cases) for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-$name-$width.png", mode, width, 640) {
                InstallEmulatorDialog(
                    true, "Pixel 9", case.first, case.first.orEmpty().map { it.license }.associateBy { it.id }, case.second,
                    InstallFolder.Ready(sdkRoot), supported = true, freeSpace = 100 * gib, home = null,
                    onLoad = {}, onStart = {}, onDismiss = {}, motion = true,
                )
            }
        }
    }

    /** Computers that can't run an emulator yet: each problem's row, and the dialog behind Fix…. */
    @Test
    fun `emulators without virtualization`() {
        fun failed(problem: AccelProblem, reason: String) = AvdState.Failed(reason, cold = false, problem)
        val featureOff = failed(AccelProblem.WindowsFeatureOff, "Windows Hypervisor Platform is off.")
        val rows = allStates.copy(
            rows = listOf(
                emuRow(headsUp, featureOff),
                emuRow(pixel9, featureOff).copy(turnOn = TurnOnStatus.RestartNeeded),
                emuRow(pixelTablet, failed(AccelProblem.KvmMissing, "This computer can't use KVM.")),
                emuRow(tv, failed(AccelProblem.FirmwareOff, "Virtualization is off in this computer's BIOS.")),
                emuRow(wear, AvdState.Stopped),
            ),
        )
        val dialogs = mapOf(
            "turn-on" to (AccelProblem.WindowsFeatureOff to TurnOnStatus.NotAsked),
            "waiting" to (AccelProblem.WindowsFeatureOff to TurnOnStatus.Waiting),
            "failed" to (AccelProblem.WindowsFeatureOff to TurnOnStatus.Failed),
            "restart" to (AccelProblem.WindowsFeatureOff to TurnOnStatus.RestartNeeded),
            "kvm-access" to (AccelProblem.KvmNoAccess to TurnOnStatus.NotAsked),
            "kvm-missing" to (AccelProblem.KvmMissing to TurnOnStatus.NotAsked),
        )
        val one = state.copy(devices = state.devices.take(1), advanced = false, errors = emptyMap(), canMirror = true)
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            val theme = mode.name.lowercase()
            render("accel-$theme-rows-$width.png", mode, one, width = width, listWidthPx = 460.takeIf { width == 1000 }, emulators = rows)
            for ((name, shown) in dialogs) renderEmulatorDialog("accel-$theme-$name-$width.png", mode, width, 640) {
                AccelerationDialog(true, shown.first, shown.second, onTurnOn = {}, onDismiss = {}, motion = true, openLink = {})
            }
        }
    }

    @Test
    fun `emulators new dialog with two licenses`() {
        val sdkTerms = License("android-sdk-license", "Terms")
        val tools = EmulatorTools(needed = listOf(tool), emulatorInstalled = false)
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-new-two-licenses-$width.png", mode, width, 820) {
                NewEmulatorDialog(
                    true, offers(), setOf("Pixel 9"), onCreate = { _, _ -> }, onDismiss = {}, motion = true, tools = tools,
                    licensesToAccept = mapOf(license.id to license, sdkTerms.id to sdkTerms),
                )
            }
        }
    }

    @Test
    fun `emulators no avds`() = renderEmulators(
        "emulators-light-no-avds.png", ThemeMode.Light, EmulatorsUiState(sdk = foundSdk, installFolder = InstallFolder.Ready(sdkRoot), home = allStates.home),
    )

    @Test
    fun `emulators narrow list with a long name`() = renderEmulators(
        "emulators-light-narrow-240.png", ThemeMode.Light,
        allStates.copy(
            rows = listOf(
                emuRow(
                    avd("Pixel_9_Pro_Fold_API_36_Google_Play", "Pixel 9 Pro Fold API 36 Google Play Large Screen", 36, "16", AvdKind.Tablet),
                    AvdState.Stopped,
                ),
            ) + allStates.rows,
        ),
        listWidthPx = 240,
    )

    @Test
    fun `emulators narrow list dark`() = renderEmulators("emulators-dark-narrow-240.png", ThemeMode.Dark, allStates, listWidthPx = 240)

    /** Popups do not render offscreen, so the More menu's items are drawn on a menu-like surface instead. */
    private fun renderEmulatorMenu(name: String, mode: ThemeMode, row: EmulatorRow, platform: OpenPlatform = OpenPlatform.Mac) {
        val out = outDir.resolve(name)
        renderToPng(400, 430, out, settleMillis = 500) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Surface(
                        Modifier.padding(24.dp).width(260.dp),
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shadowElevation = 3.dp,
                    ) {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            EmulatorMenu(row, onEvent = {}, onDismiss = {}, motion = true, platform = platform)
                        }
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 3_000, "$name should not be blank")
    }

    @Test
    fun `emulators more menu stopped`() = renderEmulatorMenu(
        "emulators-light-menu.png", ThemeMode.Light,
        EmulatorRow(pixel9, AvdState.Stopped, null, EmulatorPrefs(mirrorWhenReady = true)),
    )

    @Test
    fun `emulators more menu running dark`() = renderEmulatorMenu(
        "emulators-dark-menu-running.png", ThemeMode.Dark,
        EmulatorRow(pixel9, AvdState.Running("emulator-5554"), null, EmulatorPrefs(showWindow = true)),
    )

    /** Windows and Linux say Show in folder; a failed AVD can be wiped. */
    @Test
    fun `emulators more menu failed windows`() = renderEmulatorMenu(
        "emulators-light-menu-failed-windows.png", ThemeMode.Light,
        EmulatorRow(pixel9, AvdState.Failed("Emulator exited (code 1).", cold = false), null, EmulatorPrefs()),
        platform = OpenPlatform.Windows,
    )

    @Test
    fun `emulators no avds but Android versions`() = renderEmulators(
        "emulators-light-no-avds-new.png", ThemeMode.Light, allStates.copy(rows = emptyList(), hiddenSerials = emptySet()),
    )

    @Test
    fun `emulators row being deleted`() = renderEmulators(
        "emulators-light-deleting.png", ThemeMode.Light,
        allStates.copy(rows = listOf(emuRow(pixelTablet, AvdState.Stopped).copy(deleting = true), emuRow(pixel9, AvdState.Running("emulator-5554")))),
    )

    /** [dialog] over the Devices screen, at [width] x [height]. */
    private fun renderEmulatorDialog(name: String, mode: ThemeMode, width: Int, height: Int, style: ThemeStyle = ThemeStyle.Material, dialog: @Composable () -> Unit) {
        val out = outDir.resolve(name)
        renderToPng(width, height, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(AppTheme(mode, style = style)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        withEmulators, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(460, false), emulators = { allStates }, motion = true, emulatorNow = { emulatorNow },
                    )
                    dialog()
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `emulators new dialog`() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 520, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-new-$width.png", mode, width, 760) {
                NewEmulatorDialog(true, allStates.images, setOf("Pixel 9"), onCreate = { _, _ -> }, onDismiss = {}, motion = true)
            }
        }
        for (style in listOf(ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)) {
            renderEmulatorDialog("emulators-light-new-${style.name.lowercase()}.png", ThemeMode.Light, 520, 760, style) {
                NewEmulatorDialog(true, allStates.images, setOf("Pixel 9"), onCreate = { _, _ -> }, onDismiss = {}, motion = true)
            }
        }
    }

    private val gib = 1L shl 30
    private val license = License("android-sdk-arm-dbt-license", licenseText)
    private val licenseText get() = List(40) {
        "${it + 1}. The Android Software Development Kit is licensed to you subject to the terms of the License Agreement. " +
            "The License Agreement forms a legally binding contract between you and Google in relation to your use of the SDK."
    }.joinToString("\n\n", prefix = "Terms and Conditions\n\n")

    private fun download(major: Int, bytes: Long, minEmulator: Revision? = null) = image(major, "google_apis_playstore").let {
        it.copy(download = RemotePackage(it.sysdir, Revision(1), it.title, license, "https://dl.google.com/image.zip", bytes, "", minEmulator, ""))
    }

    private fun offers(minEmulator: Revision? = null) = listOf(
        download(37, 2_326_003_186, minEmulator), image(36, "google_apis_playstore"), download(35, 1_932_735_283), download(34, 1_610_612_736),
    )

    /** The dialog with versions to download: with a license, too little space, a version that needs a newer emulator, and lists that load or failed. */
    @Test
    fun `emulators new dialog with downloads`() {
        class Case(
            val name: String, val images: List<SystemImage> = offers(), val remote: RemoteState = RemoteState.Loaded,
            val freeSpace: Long = 100 * gib, val licenses: Map<String, License> = mapOf(license.id to license), val emulator: Revision? = null,
        )
        val installed = listOf(image(36, "google_apis_playstore"), image(34, "google_apis_playstore"))
        val cases = listOf(
            Case("license"), Case("accepted", licenses = emptyMap()), Case("space", freeSpace = 4_402_341_478),
            Case("old-emulator", offers(Revision(36, 5, 11)), emulator = Revision(36, 1)),
            Case("loading", installed, RemoteState.Loading), Case("failed", installed, RemoteState.Failed),
            Case("failed-none", emptyList(), RemoteState.Failed),
        )
        for (case in cases) for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-new-${case.name}-$width.png", mode, width, 820) {
                NewEmulatorDialog(
                    true, case.images, setOf("Pixel 9"), onCreate = { _, _ -> }, onDismiss = {}, motion = true, emulator = case.emulator,
                    remote = case.remote, freeSpace = case.freeSpace, licensesToAccept = case.licenses,
                )
            }
        }
        for (style in listOf(ThemeStyle.Glass, ThemeStyle.Soft, ThemeStyle.Retro)) {
            renderEmulatorDialog("emulators-light-new-license-${style.name.lowercase()}.png", ThemeMode.Light, 520, 820, style) {
                NewEmulatorDialog(
                    true, offers(), setOf("Pixel 9"), onCreate = { _, _ -> }, onDismiss = {}, motion = true, licensesToAccept = mapOf(license.id to license),
                )
            }
        }
    }

    @Test
    fun `emulators license text`() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-license-$width.png", mode, width, 640) {
                LicenseDialog(true, license, motion = true, onDismiss = {})
            }
        }
    }

    /** New emulators in every state, between real ones. */
    @Test
    fun `emulators pending rows`() {
        fun pending(key: Long, name: String, state: PendingState, major: Int = 37, device: String = "Pixel 9") =
            PendingEmulator(key, NewAvd(name, deviceProfiles.first { it.name == device }, download(major, 2_326_003_186)), state)
        val states = allStates.copy(
            rows = listOf(emuRow(pixel9, AvdState.Running("emulator-5554")), emuRow(wear, AvdState.Stopped, 3_650_722_201)),
            pending = listOf(
                pending(1, "Pixel 9 Android 17", PendingState.Downloading(1_131_000_000, 2_326_003_186)),
                pending(2, "Pixel Tablet Android 15", PendingState.Waiting, 35, "Pixel Tablet"),
                pending(3, "Pixel 8a Android 14", PendingState.Failed("Download stopped. Check your connection."), 34),
                pending(4, "Pixel 9 Pro Android 17", PendingState.Creating),
            ),
        )
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            renderEmulators("emulators-${mode.name.lowercase()}-pending.png", mode, states)
            render(
                "emulators-${mode.name.lowercase()}-pending-360.png", mode, withEmulators.copy(advanced = false, errors = emptyMap()),
                width = 360, emulators = states,
            )
        }
    }

    @Test
    fun `emulators delete dialog`() {
        val image = allStates.images.first { it.api.major == 35 }
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (width in listOf(360, 1000)) {
            renderEmulatorDialog("emulators-${mode.name.lowercase()}-delete-$width.png", mode, width, 600) {
                DeleteEmulatorDialog(true, emuRow(pixelTablet, AvdState.Stopped), image, 3_328_599_654, onDelete = {}, onDismiss = {}, motion = true)
            }
        }
    }

    /** The line under the rows while versions are unused, and the list behind its Review. */
    @Test
    fun `emulators unused versions`() {
        val users = mapOf(36 to listOf("Pixel 9"), 35 to listOf("Pixel Tablet"), 34 to listOf("Television (1080p)", "heads_up_api34"))
        val versions = allStates.images.map { image ->
            val names = if (image.tag == "android-wear") listOf("Wear OS Large Round") else users[image.api.major].orEmpty()
            InstalledVersion(image, names, 3_328_599_654)
        }
        val unused = versions.filter { it.users.isEmpty() }
        val states = allStates.copy(rows = allStates.rows.filter { it.avd.id == pixelTablet.id }, versions = versions, unused = unused)
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val name = "emulators-${mode.name.lowercase()}-unused"
            renderEmulators("$name-1000.png", mode, states, listWidthPx = 420, width = 1000)
            render("$name-360.png", mode, withEmulators.copy(advanced = false, errors = emptyMap()), width = 360, emulators = states)
            for (width in listOf(360, 1000)) {
                renderEmulatorDialog("emulators-${mode.name.lowercase()}-versions-$width.png", mode, width, 640) {
                    AndroidVersionsDialog(true, versions, unused, emptySet(), onDelete = {}, onDismiss = {}, motion = true)
                }
            }
        }
    }

    private fun renderWipeDialog(name: String, mode: ThemeMode) {
        val out = outDir.resolve(name)
        renderToPng(1280, 800, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        withEmulators, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(460, false),
                        emulators = { allStates.copy(hiddenSerials = setOf("emulator-5556")) }, motion = true,
                        emulatorNow = { emulatorNow },
                    )
                    // Pixel Tablet is the stopped one in [allStates].
                    WipeDialog(visible = true, name = "Pixel Tablet", onConfirm = {}, onDismiss = {}, motion = true)
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `emulators wipe dialog light`() = renderWipeDialog("emulators-light-wipe-dialog.png", ThemeMode.Light)

    @Test
    fun `emulators wipe dialog dark`() = renderWipeDialog("emulators-dark-wipe-dialog.png", ThemeMode.Dark)

    private val pairing = WifiPairingState(
        qrName = "scrcpy-viewer-7QK2ab",
        qrPassword = "9Xc4mT28aa",
        qrPayload = WirelessParsers.qrPayload("scrcpy-viewer-7QK2ab", "9Xc4mT28aa"),
        pairingServices = listOf(
            MdnsService("adb-3A111FDJG0029S-AbCdEf", MdnsType.Pairing, "192.168.1.31:41877"),
            MdnsService("adb-27KX1A2B3C-QwErTy", MdnsType.Pairing, "192.168.1.52:38211"),
        ),
        chosen = "192.168.1.31:41877",
        code = "482",
        ip = "192.168.1.31",
        pairPort = "41877",
        pairCode = "482913",
    )

    private fun renderDialog(name: String, mode: ThemeMode, state: WifiPairingState) {
        val out = outDir.resolve(name)
        renderToPng(1280, 800, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    WifiPairingDialog(state, WifiPairingActions(), onDismiss = {})
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    private fun renderRestart(name: String, mode: ThemeMode, impact: RestartAdbImpact) {
        val out = outDir.resolve(name)
        renderToPng(1280, 800, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(null, false),
                    )
                    RestartAdbDialog(impact, onConfirm = {}, onDismiss = {})
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `restart adb dialog with mirrors`() = renderRestart(
        "restart-adb-light-mirrors.png", ThemeMode.Light,
        RestartAdbImpact(mirrors = listOf("Pixel 8 Pro", "SM X710"), wifiDevices = listOf("SM X710")),
    )

    @Test
    fun `restart adb dialog wifi only dark`() = renderRestart(
        "restart-adb-dark-wifi.png", ThemeMode.Dark,
        RestartAdbImpact(mirrors = emptyList(), wifiDevices = listOf("SM X710")),
    )

    @Test
    fun `devices restarting adb`() = render("devices-light-restarting.png", ThemeMode.Light, state.copy(restartingAdb = true))

    @Test
    fun `wifi pairing dialog qr`() = renderDialog("wifi-light-qr.png", ThemeMode.Light, pairing)

    @Test
    fun `wifi pairing dialog qr dark`() = renderDialog("wifi-dark-qr.png", ThemeMode.Dark, pairing)

    @Test
    fun `wifi pairing dialog code`() = renderDialog("wifi-light-code.png", ThemeMode.Light, pairing.copy(tab = PairingTab.Code))

    @Test
    fun `wifi pairing dialog ip`() = renderDialog(
        "wifi-dark-ip.png", ThemeMode.Dark,
        pairing.copy(tab = PairingTab.Ip, error = "Wrong pairing code. Check the code on the phone and try again."),
    )

    /**
     * Renders [content] at each of [steps] (frame time in ms, then an action run before that frame), writing
     * `<prefix>-<ms>.png` per step, so mid-animation frames can be inspected.
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun renderFrames(
        prefix: String,
        width: Int,
        height: Int,
        steps: List<Pair<Long, () -> Unit>>,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        javax.swing.SwingUtilities.invokeAndWait {
            val scene = androidx.compose.ui.ImageComposeScene(width, height, androidx.compose.ui.unit.Density(1f), content = content)
            try {
                scene.render(0)
                steps.forEach { (ms, action) ->
                    action()
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    val image = scene.render(ms * 1_000_000)
                    val out = outDir.resolve("motion/$prefix-${ms.toString().padStart(5, '0')}.png")
                    Files.createDirectories(out.parent)
                    Files.write(out, image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
                }
            } finally {
                scene.close()
            }
        }
    }

    private fun frames(vararg ms: Long, at: Map<Long, () -> Unit> = emptyMap()): List<Pair<Long, () -> Unit>> =
        ms.map { it to (at[it] ?: {}) }

    @Test
    fun `motion simple to advanced and back`() {
        var advanced by androidx.compose.runtime.mutableStateOf(false)
        renderFrames(
            "view-switch", 1280, 800,
            frames(
                100, 150, 200, 250, 300, 350, 400, 500, 700, 1000, 1050, 1100, 1150, 1200, 1250, 1300, 1400, 1600,
                at = mapOf(100L to { advanced = true }, 1000L to { advanced = false }),
            ),
        ) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        simple.copy(advanced = advanced), {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(null, false),
                    )
                }
            }
        }
    }

    @Test
    fun `motion emulator start, ready and fold`() {
        val stopped = EmulatorsUiState(sdk = foundSdk, rows = listOf(emuRow(pixel9, AvdState.Stopped)), home = allStates.home)
        var emulators by androidx.compose.runtime.mutableStateOf(stopped)
        val booting = AvdState.Booting("emulator-5554", BootStage.Starting, 0, cold = false)
        renderFrames(
            "emulator", 560, 420,
            frames(
                100, 150, 200, 300, 450, 600, 1100, 1150, 1200, 1300, 1500, 1800, 2000, 2050, 2100, 2200, 2400, 2700,
                at = mapOf(
                    100L to { emulators = stopped.copy(rows = listOf(emuRow(pixel9, booting))) },
                    1100L to { emulators = stopped.copy(rows = listOf(emuRow(pixel9, booting.copy(stage = BootStage.Booting)))) },
                    1500L to { emulators = stopped.copy(rows = listOf(emuRow(pixel9, AvdState.Running("emulator-5554")))) },
                    2000L to { emulators = emulators.copy(expanded = false) },
                ),
            ),
        ) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        state.copy(devices = state.devices.take(1)), {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(560, false),
                        emulators = { emulators }, motion = true, emulatorNow = { 9_000 },
                    )
                }
            }
        }
    }

    @Test
    fun `motion pairing dialog grows from its button`() {
        val anchor = com.programmersbox.scrcpyviewer.ui.devices.PairDialogAnchor()
        var open by androidx.compose.runtime.mutableStateOf(false)
        renderFrames(
            "pairing", 1280, 800,
            frames(
                100, 116, 132, 148, 160, 220, 300, 400, 560, 900, 1000, 1050, 1100, 1150, 1200, 1300, 1500,
                at = mapOf(100L to { open = true }, 1000L to { open = false }),
            ),
        ) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(null, false),
                        pairAnchor = anchor,
                    )
                    anchor.visibility.targetState = open
                    if (anchor.showing) {
                        WifiPairingDialog(pairing, WifiPairingActions(), onDismiss = {}, visibleState = anchor.visibility, anchor = anchor)
                    }
                }
            }
        }
    }

    @Test
    fun `motion device list arrival, chip and restart`() {
        val usb = state.devices[0]
        var devices by androidx.compose.runtime.mutableStateOf(state.devices.take(2))
        var switching by androidx.compose.runtime.mutableStateOf(emptySet<String>())
        var restarting by androidx.compose.runtime.mutableStateOf(false)
        val wifi = Device("192.168.1.31:5555", DeviceState.Device, "device", "Pixel_8_Pro", null, 9, true)
        renderFrames(
            "list", 560, 420,
            frames(
                50, 800, 860, 950, 1100, 1300, 1700, 2300, 2400, 2460, 2560, 2700, 3000, 3150, 3300, 3450, 3800,
                4000, 4350, 4700, 5000, 5200, 5400, 5600, 5800, 6000, 6200, 6300, 6400, 6500, 6600, 6800, 7000, 7500,
                9000,
                at = mapOf(
                    // Past the first-load grace (wall clock), so the new device counts as an arrival.
                    800L to { Thread.sleep(700); devices = state.devices },
                    2400L to { devices = state.devices.take(2) },
                    3000L to { switching = setOf(usb.serial) },
                    3800L to { switching = emptySet(); devices = state.devices.take(2) + wifi },
                    4000L to { restarting = true },
                    5000L to { restarting = false },
                ),
            ),
        ) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    DevicesContent(
                        state.copy(devices = devices, switching = switching, restartingAdb = restarting),
                        {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        panes = screenshotPanes(560, false),
                    )
                }
            }
        }
    }
}
