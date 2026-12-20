package com.programmersbox.scrcpyviewer.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.programmersbox.scrcpyviewer.skins.withSkin
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.theme.AssistChip
import com.programmersbox.scrcpyviewer.ui.theme.FilterChip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.options.OptionCatalog
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.presets.Preset
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.state.appTheme
import com.programmersbox.scrcpyviewer.ui.devices.DevicesContent
import com.programmersbox.scrcpyviewer.ui.devices.DevicesUiState
import com.programmersbox.scrcpyviewer.ui.settings.SettingsActions
import com.programmersbox.scrcpyviewer.ui.settings.skinRows
import com.programmersbox.scrcpyviewer.ui.settings.SettingsCategoryId
import com.programmersbox.scrcpyviewer.ui.settings.SettingsContent
import com.programmersbox.scrcpyviewer.ui.settings.SettingsNav
import com.programmersbox.scrcpyviewer.ui.settings.SettingsUiState
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import com.programmersbox.scrcpyviewer.update.UpdateState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.SegmentedButtonDefaults
import com.programmersbox.scrcpyviewer.ui.theme.Badge
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenu
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import com.programmersbox.scrcpyviewer.ui.theme.PrimaryScrollableTabRow
import com.programmersbox.scrcpyviewer.ui.theme.RadioButton
import com.programmersbox.scrcpyviewer.ui.theme.SegmentedButton
import com.programmersbox.scrcpyviewer.ui.theme.SingleChoiceSegmentedButtonRow
import com.programmersbox.scrcpyviewer.ui.theme.SkinnedSnackbar
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.Tab
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertTrue

/** Each style on the Devices and Appearance screens. Excluded from the default `jvmTest` run; run with `-Pscreenshots`. */
class StylesScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")

    private val values = OptionValues(mapOf("max-size" to "1920", "show-touches" to null, "stay-awake" to null))

    private val devices = DevicesUiState(
        devices = listOf(
            Device("39121FDJH004AB", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35)),
            Device("adb-R5CT90ABCDE-xK2fPq._adb-tls-connect._tcp", DeviceState.Device, "device", "SM_X710", null, 2, true),
            Device("ZY22H8KLMN", DeviceState.Unauthorized, "unauthorized", null, null, null, false),
        ),
        selectedSerial = "39121FDJH004AB",
        visibleOptions = OptionCatalog.all,
        values = values,
        presetLabel = "QA default",
        command = "scrcpy -s 39121FDJH004AB --max-size=1920 --show-touches --stay-awake",
        canMirror = true,
        adbConnected = true,
        hasBasePreset = true,
        presets = listOf(Preset("qa", "QA default", "Stay awake, show touches", OptionValues(emptyMap()))),
        basePresetId = "qa",
        advanced = false,
    )

    private fun settings(style: ThemeStyle, mode: ThemeMode, retroPalette: Boolean, skin: String? = null) = Settings(
        themeMode = mode, themePalette = ThemePalette.Indigo.name, themeStyle = style.name, retroPalette = retroPalette,
        customSkin = skin,
    )

    /** The sample skins, from a repository on an empty folder. */
    private val skins by lazy {
        SkinRepository(Files.createTempDirectory("skins"), CoroutineScope(Dispatchers.Unconfined)) { emptySet() }.also { it.rescan() }
    }

    /** File-name part for a sample [skin] id (`builtin:candy` → `-candy`). */
    private fun skinPart(skin: String?) = skin?.let { "-" + it.substringAfter(':') } ?: ""

    @androidx.compose.runtime.Composable
    private fun shell(s: Settings, content: @androidx.compose.runtime.Composable () -> Unit) {
        ScrcpyViewerTheme(s.appTheme.withSkin(skins, s.customSkin)) {
            Box(Modifier.fillMaxSize().styleBackdrop()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() }
            }
        }
    }

    private fun devices(
        style: ThemeStyle, mode: ThemeMode, retroPalette: Boolean = false, advanced: Boolean = false,
        skin: String? = null, width: Int = 1280,
    ) {
        val narrow = if (width < 1280) "-$width" else ""
        val name = "styles-devices-${style.name.lowercase()}${skinPart(skin)}${if (retroPalette) "-palette" else ""}${if (advanced) "-advanced" else ""}$narrow-${mode.name.lowercase()}.png"
        val out = outDir.resolve(name)
        renderToPng(width, 760, out, settleMillis = 1_000) {
            shell(settings(style, mode, retroPalette, skin)) {
                DevicesContent(
                    devices.copy(advanced = advanced), {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                    panes = screenshotPanes(),
                )
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    private fun appearance(style: ThemeStyle, mode: ThemeMode, retroPalette: Boolean = false, skin: String? = null) {
        val name = "styles-settings-${style.name.lowercase()}${skinPart(skin)}${if (retroPalette) "-palette" else ""}-${mode.name.lowercase()}.png"
        val out = outDir.resolve(name)
        val s = settings(style, mode, retroPalette, skin)
        renderToPng(1280, 900, out, settleMillis = 1_000) {
            shell(s) {
                SettingsContent(
                    SettingsUiState(settings = s, skins = skinRows(skins.entries.value, s.customSkin, skins::resolve)), UpdateUiState(state = UpdateState.Idle, currentVersion = "1.12.0", lastChecked = Instant.EPOCH),
                    SettingsNav(selected = SettingsCategoryId.Appearance), SettingsActions(),
                )
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    /** The styled chips: Logcat's toggles, the Apps filter with counts, and a row of assist chips. */
    private fun chips(style: ThemeStyle, mode: ThemeMode) {
        val name = "styles-chips-${style.name.lowercase()}-${mode.name.lowercase()}.png"
        val out = outDir.resolve(name)
        renderToPng(720, 230, out, settleMillis = 1_000) {
            shell(settings(style, mode, retroPalette = false)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(true, {}, label = { Text("Picked app") })
                        FilterChip(false, {}, label = { Text("Warnings and up") })
                        FilterChip(false, {}, label = { Text("Crashes") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(true, {}, label = { Text("All") }, trailing = { Text("142") })
                        FilterChip(false, {}, label = { Text("User") }, trailing = { Text("38") })
                        FilterChip(false, {}, label = { Text("System") }, trailing = { Text("104") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip({}, label = { Text("Grant permission") }, leadingIcon = { Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)) })
                        AssistChip({}, label = { Text("Set as default") })
                        AssistChip({}, label = { Text("Preset: QA default") }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) })
                        AssistChip({}, label = { Text("Disabled") }, enabled = false)
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 5_000, "$name should not be blank")
    }

    @Test fun `glass devices light`() = devices(ThemeStyle.Glass, ThemeMode.Light)
    @Test fun `glass devices dark`() = devices(ThemeStyle.Glass, ThemeMode.Dark)
    @Test fun `glass devices advanced dark`() = devices(ThemeStyle.Glass, ThemeMode.Dark, advanced = true)
    @Test fun `soft devices light`() = devices(ThemeStyle.Soft, ThemeMode.Light)
    @Test fun `soft devices dark`() = devices(ThemeStyle.Soft, ThemeMode.Dark)
    @Test fun `soft devices advanced light`() = devices(ThemeStyle.Soft, ThemeMode.Light, advanced = true)
    @Test fun `retro devices light`() = devices(ThemeStyle.Retro, ThemeMode.Light)
    @Test fun `retro devices dark`() = devices(ThemeStyle.Retro, ThemeMode.Dark)
    @Test fun `retro devices advanced light`() = devices(ThemeStyle.Retro, ThemeMode.Light, advanced = true)
    @Test fun `retro palette devices light`() = devices(ThemeStyle.Retro, ThemeMode.Light, retroPalette = true)
    @Test fun `retro palette devices dark`() = devices(ThemeStyle.Retro, ThemeMode.Dark, retroPalette = true)
    @Test fun `glass settings light`() = appearance(ThemeStyle.Glass, ThemeMode.Light)
    @Test fun `soft settings light`() = appearance(ThemeStyle.Soft, ThemeMode.Light)
    @Test fun `retro settings light`() = appearance(ThemeStyle.Retro, ThemeMode.Light)
    @Test fun `material settings dark`() = appearance(ThemeStyle.Material, ThemeMode.Dark)
    @Test fun `material chips light`() = chips(ThemeStyle.Material, ThemeMode.Light)
    @Test fun `material chips dark`() = chips(ThemeStyle.Material, ThemeMode.Dark)
    @Test fun `glass chips light`() = chips(ThemeStyle.Glass, ThemeMode.Light)
    @Test fun `glass chips dark`() = chips(ThemeStyle.Glass, ThemeMode.Dark)
    @Test fun `soft chips light`() = chips(ThemeStyle.Soft, ThemeMode.Light)
    @Test fun `soft chips dark`() = chips(ThemeStyle.Soft, ThemeMode.Dark)
    @Test fun `retro chips light`() = chips(ThemeStyle.Retro, ThemeMode.Light)
    @Test fun `retro chips dark`() = chips(ThemeStyle.Retro, ThemeMode.Dark)

    @Test fun `equalizer devices light`() = devices(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:equalizer")
    @Test fun `equalizer devices dark`() = devices(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:equalizer")
    @Test fun `equalizer devices narrow light`() = devices(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:equalizer", width = 360)
    @Test fun `brutal devices light`() = devices(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:brutal")
    @Test fun `brutal devices dark`() = devices(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:brutal")
    @Test fun `candy devices light`() = devices(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:candy")
    @Test fun `candy devices dark`() = devices(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:candy")
    @Test fun `mainframe devices`() = devices(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:mainframe")
    @Test fun `equalizer settings light`() = appearance(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:equalizer")
    @Test fun `equalizer settings dark`() = appearance(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:equalizer")
    @Test fun `brutal settings light`() = appearance(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:brutal")
    @Test fun `brutal settings dark`() = appearance(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:brutal")
    @Test fun `candy settings light`() = appearance(ThemeStyle.Custom, ThemeMode.Light, skin = "builtin:candy")
    @Test fun `candy settings dark`() = appearance(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:candy")
    @Test fun `mainframe settings`() = appearance(ThemeStyle.Custom, ThemeMode.Dark, skin = "builtin:mainframe")

    private val snackData = object : SnackbarData {
        override val visuals = object : SnackbarVisuals {
            override val message = "Copied /sdcard/DCIM/shot.png"
            override val actionLabel: String? = "Open"
            override val withDismissAction = true
            override val duration = SnackbarDuration.Indefinite
        }
        override fun performAction() {}
        override fun dismiss() {}
    }

    @androidx.compose.runtime.Composable
    private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelSmall)

    /** One of every skinned part: normal, selected/checked and disabled, plus an open menu, a tooltip, a snackbar and progress. */
    @androidx.compose.runtime.Composable
    @OptIn(ExperimentalLayoutApi::class)
    private fun allParts() {
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Buttons: normal, disabled")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({}) { Text("Button") }
                Button({}, enabled = false) { Text("Disabled") }
                FilledTonalButton({}) { Text("Tonal") }
                OutlinedButton({}) { Text("Outlined") }
                TextButton({}) { Text("Text") }
                IconButton({}) { Icon(Icons.Filled.Lock, "lock") }
                IconButton({}, enabled = false) { Icon(Icons.Filled.Lock, "lock") }
                IconButton({}) { Icon(Icons.Filled.Delete, "delete", tint = Color(0xFFD32F2F)) }
            }
            Label("Switch, checkbox, radio: off, on, disabled")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Switch(false, {}); Switch(true, {}); Switch(true, {}, enabled = false)
                Checkbox(false, {}); Checkbox(true, {}); Checkbox(true, {}, enabled = false)
                RadioButton(false, {}); RadioButton(true, {}); RadioButton(true, {}, enabled = false)
            }
            Label("Tabs (second selected)")
            PrimaryScrollableTabRow(selectedTabIndex = 1, edgePadding = 0.dp) {
                Tab(false, {}, text = { Text("Logcat") })
                Tab(true, {}, text = { Text("Files") })
                Tab(false, {}, text = { Text("Network") })
                Tab(false, {}, enabled = false, text = { Text("Off") })
            }
            Label("Segmented (middle selected, last disabled)")
            SingleChoiceSegmentedButtonRow {
                val labels = listOf("Light", "Dark", "System", "Off")
                labels.forEachIndexed { i, l ->
                    SegmentedButton(i == 1, {}, SegmentedButtonDefaults.itemShape(i, labels.size), enabled = i != 3) { Text(l) }
                }
            }
            Label("Slider: 30%, disabled; progress: bar 60%, spinner")
            Slider(0.3f, {}, Modifier.width(300.dp))
            Slider(0.6f, {}, Modifier.width(300.dp), enabled = false)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                LinearProgressIndicator({ 0.6f }, Modifier.width(220.dp))
                CircularProgressIndicator({ 0.6f }, Modifier.size(28.dp))
                Badge { Text("3") }
                Badge()
            }
            Label("Tooltip")
            LabelTooltip("Mirror this phone")
            Label("Snackbar")
            SkinnedSnackbar(snackData)
            Spacer(Modifier.height(380.dp)) // taller than the window so the scrollbar thumb shows
        }
        // The menu is a popup anchored here, beside the tooltip and progress rows (wide) or lower down (narrow).
        Box(Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 330.dp, end = 60.dp)) {
            DropdownMenu(expanded = true, onDismissRequest = {}) {
                DropdownMenuItem({ Text("Mirror") }, {})
                DropdownMenuItem({ Text("Selected item") }, {}, leadingIcon = { Icon(Icons.Filled.Check, null) })
                DropdownMenuItem({ Text("Disabled") }, {}, enabled = false)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight())
        }
    }

    private fun allParts(style: ThemeStyle, mode: ThemeMode, skin: String? = null, width: Int = 1000) {
        val name = "styles-allparts-${style.name.lowercase()}${skinPart(skin)}${if (width < 1000) "-$width" else ""}-${mode.name.lowercase()}.png"
        val out = outDir.resolve(name)
        renderToPng(width, 900, out, settleMillis = 1_000) {
            shell(settings(style, mode, retroPalette = false, skin = skin)) { allParts() }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test fun `allparts material light`() = allParts(ThemeStyle.Material, ThemeMode.Light)
    @Test fun `allparts glass light`() = allParts(ThemeStyle.Glass, ThemeMode.Light)
    @Test fun `allparts soft light`() = allParts(ThemeStyle.Soft, ThemeMode.Light)
    @Test fun `allparts retro light`() = allParts(ThemeStyle.Retro, ThemeMode.Light)
    @Test fun `allparts equalizer light`() = allParts(ThemeStyle.Custom, ThemeMode.Light, "builtin:equalizer")
    @Test fun `allparts equalizer dark`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:equalizer")
    @Test fun `allparts equalizer narrow`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:equalizer", width = 360)
    @Test fun `allparts brutal light`() = allParts(ThemeStyle.Custom, ThemeMode.Light, "builtin:brutal")
    @Test fun `allparts brutal dark`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:brutal")
    @Test fun `allparts brutal narrow`() = allParts(ThemeStyle.Custom, ThemeMode.Light, "builtin:brutal", width = 360)
    @Test fun `allparts candy light`() = allParts(ThemeStyle.Custom, ThemeMode.Light, "builtin:candy")
    @Test fun `allparts candy dark`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:candy")
    @Test fun `allparts candy narrow`() = allParts(ThemeStyle.Custom, ThemeMode.Light, "builtin:candy", width = 360)
    @Test fun `allparts mainframe`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:mainframe")
    @Test fun `allparts mainframe narrow`() = allParts(ThemeStyle.Custom, ThemeMode.Dark, "builtin:mainframe", width = 360)
}
