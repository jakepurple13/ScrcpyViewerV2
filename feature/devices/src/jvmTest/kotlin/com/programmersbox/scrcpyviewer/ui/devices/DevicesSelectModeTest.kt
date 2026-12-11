package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.mirror.OpenMirrors
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyRequest
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Devices list's select mode, which picks phones for Run on many: the view model's ticks, the request it sends,
 * the rail badge's count, and the list's checkboxes, selection bar and Esc in a scene (1 px = 1 dp, motion on).
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class DevicesSelectModeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = Files.createTempDirectory("devices-select")
    private val presets = PresetStore(dir.resolve("presets.json"), scope)
    private val options = DeviceOptionsStore(dir.resolve("devices.json"), presets, scope)
    private val settings = AppSettings(dir.resolve("settings.json"))

    private val pixel = Device("39121FDJH004AB", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35))
    private val tablet = Device("R52W70ABCDE", DeviceState.Device, "device", "SM_X710", null, 2, false)
    private val galaxy = Device("R5CX12GDWPZ", DeviceState.Device, "device", "SM_A156U1", null, 3, false)
    private val pending = Device("ZY22H8KLMN", DeviceState.Unauthorized, "unauthorized", null, null, null, false)

    private val devices = MutableStateFlow(listOf(pixel, tablet, galaxy, pending))
    private val nav = RunManyNavigation()
    private val vm = DevicesViewModel(
        DeviceSelection(devices, MutableStateFlow(true), scope), options, presets, MirrorRequests(MutableSharedFlow(replay = 8)),
        FakeWirelessAdb(), OpenMirrors { emptySet() }, settings, FakeTelemetry(), nav, scope,
    )

    private fun key(device: Device) = linkDevices(listOf(device)).single().key

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    private lateinit var panes: ListDetailPanes

    /** The list alone (not pushed) in a [width] dp scene wired to the real view model. */
    private fun scene(width: Int, block: SceneDriver.() -> Unit) = onEdt {
        val driver = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false) {
                    Surface {
                        Box(Modifier.width(width.dp).fillMaxHeight()) {
                            panes = rememberListDetailPanes()
                            val state by vm.state.collectAsState()
                            DevicesContent(
                                state, onSelect = vm::select, onOpen = {}, onQuery = {}, onGroup = {}, onToggle = { _, _ -> },
                                onValue = { _, _ -> }, onSave = {}, onSaveAsNew = {}, onMirror = {}, panes = panes, motion = true,
                                onSelectEvent = vm::on,
                            )
                        }
                    }
                }
            }
        })
        try {
            driver.frames(150)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SceneDriver.text(label: String) = nodes().filter { label in it.texts() && it.boundsInRoot.width > 0f }

    private fun SemanticsNode.fullyShown(): Boolean {
        val layouts = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts.isNotEmpty() && layouts.none { l -> (0 until l.lineCount).any(l::isLineEllipsized) }
    }

    /** The rows that can be ticked: their toggle state, by whether they are enabled. */
    private fun SceneDriver.toggles() = nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }

    /** Clicks the clickable node that holds [label]. */
    private fun SceneDriver.clickText(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(60)
    }

    @Test
    fun selectModeShowsCheckboxes() = scene(1000) {
        assertTrue(toggles().isEmpty(), "no checkboxes before Select")
        clickText("Select")
        frames(100)
        assertEquals(emptySet(), vm.state.value.selection)
        assertTrue(text("0 selected").isNotEmpty(), "the header counts the ticks")
        val rows = toggles()
        assertEquals(4, rows.size, "one checkbox per row")
        assertTrue(rows.all { it.config[SemanticsProperties.ToggleableState] == ToggleableState.Off })
        assertEquals(1, rows.count { SemanticsProperties.Disabled in it.config }, "the unauthorized row can't be ticked")
    }

    @Test
    fun notReadyRowsCannotBeTicked() {
        vm.on(DevicesEvent.StartSelect)
        vm.on(DevicesEvent.ToggleSelect(key(pending)))
        assertEquals(emptySet(), vm.state.value.selection)
        // Before Select, a toggle does nothing either.
        vm.on(DevicesEvent.EndSelect)
        vm.on(DevicesEvent.ToggleSelect(key(pixel)))
        assertNull(vm.state.value.selection)
    }

    @Test
    fun clickTogglesInSelectMode() = scene(640) {
        val before = vm.state.value.selectedSerial
        vm.on(DevicesEvent.StartSelect)
        frames(100)
        clickText("SM X710")
        assertEquals(setOf(key(tablet)), vm.state.value.selection)
        assertFalse(panes.pushed, "the detail pane is not opened")
        assertEquals(before, vm.state.value.selectedSerial, "the selected device stays")
        clickText("SM X710")
        assertEquals(emptySet(), vm.state.value.selection, "a second click unticks")
    }

    @Test
    fun barAppearsWithTicks() = scene(360) {
        vm.on(DevicesEvent.StartSelect)
        frames(100)
        assertTrue(text("Run on 1 phone").isEmpty(), "no bar before a tick")
        vm.on(DevicesEvent.ToggleSelect(key(pixel)))
        frames(150)
        val button = assertNotNull(text("Run on 1 phone").firstOrNull(), "the bar's button shows")
        val r = button.boundsInRoot
        assertTrue(r.left >= 0f && r.right <= 360f && r.bottom <= 700f, "inside the window: $r")
        assertTrue(button.fullyShown(), "not cut short")
        for (mode in listOf("Shell", "adb", "Install", "Push", "Quick action")) {
            val icon = nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Run on 1 phone: $mode") == true }
            assertTrue(icon.any { it.boundsInRoot.left >= 0f && it.boundsInRoot.right <= 360f }, "$mode icon inside")
        }
    }

    @Test
    fun runOnSendsRequest() {
        val got = mutableListOf<RunManyRequest>()
        scope.launch { nav.requests.collect { got += it } }
        vm.on(DevicesEvent.StartSelect)
        vm.on(DevicesEvent.ToggleSelect(key(tablet)))
        vm.on(DevicesEvent.ToggleSelect(key(pixel)))
        vm.on(DevicesEvent.RunOn(RunMode.Install))
        // In list order, by each phone's primary serial.
        assertEquals(listOf(RunManyRequest(listOf(pixel.serial, tablet.serial), RunMode.Install)), got)
        assertNull(vm.state.value.selection)
    }

    @Test
    fun escapeEndsSelect() = scene(1000) {
        clickText("Select")
        frames(100)
        vm.on(DevicesEvent.ToggleSelect(key(pixel)))
        frames(30)
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            scene.sendKeyEvent(KeyEvent(key = Key.Escape, type = type))
            frame()
        }
        assertNull(vm.state.value.selection)
        frames(150)
        assertTrue(toggles().isEmpty(), "the checkboxes leave")
    }

    @Test
    fun selectingCountFeedsBadge() {
        assertEquals(0, nav.selectingCount.value)
        vm.on(DevicesEvent.StartSelect)
        vm.on(DevicesEvent.SelectAll)
        assertEquals(3, nav.selectingCount.value)
        // A ticked phone that leaves adb's list stops counting.
        devices.value = listOf(pixel, tablet, pending)
        assertEquals(2, nav.selectingCount.value)
        vm.on(DevicesEvent.EndSelect)
        assertEquals(0, nav.selectingCount.value)
    }
}
