package com.programmersbox.scrcpyviewer.ui

import com.programmersbox.scrcpyviewer.ui.mirror.logcat.WithLogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.*
import com.programmersbox.scrcpyviewer.ui.mirror.files.*
import com.programmersbox.scrcpyviewer.ui.mirror.links.*
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.*
import com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.*
import com.programmersbox.scrcpyviewer.ui.devices.*
import com.programmersbox.scrcpyviewer.ui.presets.*
import com.programmersbox.scrcpyviewer.ui.actions.*
import com.programmersbox.scrcpyviewer.ui.settings.*
import com.programmersbox.scrcpyviewer.ui.navigation.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.actions.MatchMode
import com.programmersbox.scrcpyviewer.actions.OnWhen
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ShellEvent
import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.bugreport.sections.EntryKind
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineData
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.TimelineLane
import com.programmersbox.scrcpyviewer.bugreport.sections.ReportEntry
import com.programmersbox.scrcpyviewer.files.DeviceEntry
import com.programmersbox.scrcpyviewer.files.DeviceFiles
import com.programmersbox.scrcpyviewer.files.DeviceSpace
import com.programmersbox.scrcpyviewer.files.JobState
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.SearchHit
import com.programmersbox.scrcpyviewer.files.TransferJob
import com.programmersbox.scrcpyviewer.files.TransferKind
import com.programmersbox.scrcpyviewer.files.TransferRequest
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.links.LinkStore
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatSource
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.media.GifExporter
import com.programmersbox.scrcpyviewer.media.GifExportException
import com.programmersbox.scrcpyviewer.media.GifOptions
import com.programmersbox.scrcpyviewer.media.RecordingInfo
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.options.OptionCatalog
import com.programmersbox.scrcpyviewer.options.OptionType
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.presets.Preset
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.state.LaunchQuitAnimation
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.plainText
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.mirror.AppsUiState
import com.programmersbox.scrcpyviewer.ui.mirror.FileTransfers
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsMemory
import com.programmersbox.scrcpyviewer.ui.mirror.shots.clipLength
import com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.gifPreviewWidth
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.Rail
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.skins.withSkin
import com.programmersbox.scrcpyviewer.ui.tray.popup.PopupDevice
import com.programmersbox.scrcpyviewer.ui.tray.popup.PopupStatus
import com.programmersbox.scrcpyviewer.ui.tray.popup.TrayPopupContent
import com.programmersbox.scrcpyviewer.ui.tray.popup.TrayPopupUiState
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateDialog
import com.programmersbox.scrcpyviewer.ui.update.UpdatesContent
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import com.programmersbox.scrcpyviewer.update.Release
import com.programmersbox.scrcpyviewer.update.UpdateState
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.deleteRecursively
import kotlin.io.path.ExperimentalPathApi
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.test.Test
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.jetbrains.skia.Bitmap

/** Nov 8, 2:32 PM UTC. */
private val MATRIX_TIME = LocalDateTime.of(2026, 11, 8, 14, 32).toInstant(ZoneOffset.UTC).toEpochMilli()
private const val MATRIX_PHOTO = "IMG_20261108_143212.jpg"

/** The nav rail (60 dp) and its divider (1 dp) beside a screen hosted in App at a narrow window. */
private const val RAIL = 61

private class MatrixFiles : DeviceFiles(ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "serial"), {}) {
    val dirs = mutableMapOf<String, Listing>()
    override suspend fun list(dir: String): Listing = dirs[dir] ?: Listing.Failed("ls: $dir: No such file or directory")
    override suspend fun counts(dir: String, folders: List<String>): Map<String, Int> = folders.associateWith { 3 }
    override suspend fun freeSpace() = DeviceSpace(44_236_955_648, 122_880_000_000)
    override fun search(query: String, includeHidden: Boolean): Flow<List<SearchHit>> = flowOf(emptyList())
}

private class MatrixSource : LogcatSource(object : AdbClient(adbPath = { error("no adb") }) {}, "SER") {
    val streams = mutableListOf<Channel<LogcatLine>>()
    override fun lines(since: String?): Flow<LogcatLine> {
        val ch = Channel<LogcatLine>(Channel.UNLIMITED)
        streams += ch
        return ch.consumeAsFlow()
    }

    override suspend fun processes(): Map<Int, String> = mapOf(1234 to "com.example.notes")
}

@OptIn(ExperimentalComposeUiApi::class)
private class MatrixClipboard : Clipboard {
    override suspend fun getClipEntry(): ClipEntry? = null
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override val nativeClipboard: Any get() = this
}

private class MatrixRunner : ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "s") {
    override suspend fun run(cmd: String, timeoutMs: Long) = ShellResult("Status: ok\nComplete", 0, 1)
}

/**
 * Every screen at four window widths (and the mirror sheet's tabs at four sheet widths), at rest: the screen's primary
 * action is displayed and inside the width, and no text longer than 3 characters is squeezed under 40 px (the
 * letter-per-line wrap). Window widths are the ones LocalWindowInfo reports; a screen hosted in App also gives up the
 * 60 dp rail and its 1 dp divider. Devices, Presets and Actions push at narrow widths, so an item is opened first; at
 * 1000 they show two panes. Settings keeps its sidebar at every width. Motion is passed explicitly: CI runners report
 * reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class NarrowWidthsTest {
    private val windows = listOf(360, 520, 700, 1000)

    // The semantics walk and the two checks.

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            // A cleared subtree (the list covered by a pushed detail) is out of the semantics tree.
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    private fun SemanticsNode.unclipped() = Rect(positionInRoot, size.toSize())

    /** Displayed: a size, visible (not clipped away), and laid out inside 0..[width]. */
    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = unclipped()
        return laid.width > 0f && laid.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    private fun SceneDriver.text(label: String) = nodes().filter { label in it.texts() }
    private fun SceneDriver.described(label: String) = nodes().filter { it.described(label) }

    /** [label] is on screen as a text or as a description, inside 0..[width]. */
    private fun SceneDriver.assertPrimary(label: String, width: Int, where: String) {
        val found = (text(label) + described(label)).filter { it.displayed(width) }
        assertTrue(found.isNotEmpty(), "$where: \"$label\" is displayed inside $width (texts ${nodes().flatMap { it.texts() }.distinct().take(40)})")
    }

    /**
     * No Text longer than 3 characters squeezed into under 40 px: a text that wraps (or is cut) in that width breaks
     * mid-word, one letter a line. A short word laid out whole on one line (Save, Info) is not squeezed. Hidden
     * (zero-size) nodes are left aside.
     */
    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = nodes().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            // No layout to read: a squeezed node cannot be told from a short word, so it counts as squeezed.
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    private fun SceneDriver.clickText(label: String, width: Int) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.displayed(width) && it.has() }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(150)
    }

    /**
     * Clicks the trace viewer's [label] tab. The tab row scrolls sideways when narrow, so it first scrolls until the
     * whole tab (its label and 16 dp padding, the click target) is inside [width]. Checking the label alone passes
     * while the tab's padding still sticks out past the edge, as wider glyphs (DejaVu on Linux CI) bring about.
     */
    private fun SceneDriver.clickTraceTab(label: String, width: Int) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        repeat(80) {
            val tab = assertNotNull(
                nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && it.has() },
                "no $label tab",
            )
            if (tab.displayed(width)) {
                tab.config[SemanticsActions.OnClick].action?.invoke()
                framesUntilStill(150)
                return
            }
            scene.sendPointerEvent(
                PointerEventType.Scroll,
                Offset(width / 2f, tab.boundsInRoot.center.y),
                scrollDelta = Offset(5f, 0f),
                type = androidx.compose.ui.input.pointer.PointerType.Mouse,
            )
            frames(5)
        }
        fail("the $label tab never came inside $width")
    }

    private fun check(scene: SceneDriver, label: String, width: Int, where: String) {
        scene.assertPrimary(label, width, where)
        scene.assertNoShortTexts(where)
    }

    // Devices.

    private val pixel = Device("39121FDJH004AB", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35))
    private val tablet = Device("R52W70ABCDE", DeviceState.Device, "device", "SM_X710", null, 2, false)
    private val unauthorized = Device("ZY22H8KLMN", DeviceState.Unauthorized, "unauthorized", null, null, null, false)

    private val devices = DevicesUiState(
        devices = listOf(pixel, tablet, unauthorized),
        selectedSerial = pixel.serial,
        visibleOptions = OptionCatalog.all,
        values = OptionValues(mapOf("max-size" to "1920", "no-audio" to null, "video-codec" to "h265")),
        presetLabel = "QA default (modified)",
        command = "scrcpy -s 39121FDJH004AB --max-size=1920",
        canMirror = true,
        adbConnected = true,
        hasBasePreset = true,
        isModified = true,
        advanced = false,
    )

    @Test
    fun `Devices - Mirror at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            var state by mutableStateOf(devices)
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                val panes = rememberListDetailPanes()
                                DevicesContent(
                                    state, onSelect = { state = state.copy(selectedSerial = it) }, onOpen = {}, onQuery = {}, onGroup = {}, onToggle = { _, _ -> }, onValue = { _, _ -> },
                                    onSave = {}, onSaveAsNew = {}, onMirror = {}, panes = panes, motion = false,
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                if (window < 840) d.clickText("SM X710", content)
                check(d, "Mirror", content, "Devices at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Presets.

    private val qa = Preset("qa", "QA default", "Sharp video, no audio.", OptionValues(mapOf("max-size" to "1920", "max-fps" to "60", "no-audio" to null, "show-touches" to null)))
    private val low = Preset("low", "Low bandwidth", options = OptionValues(mapOf("max-size" to "800", "no-audio" to null)))
    private val demo = Preset("demo", "Record demo", options = OptionValues(mapOf("record" to "demo.mp4")))

    @Test
    fun `Presets - Apply at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            var state by mutableStateOf(PresetsUiState(presets = listOf(qa, low, demo), defaultId = "qa", selected = qa, selectedJson = "{}", canApply = true))
            val d = SceneDriver(ImageComposeScene(window, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                val panes = rememberListDetailPanes()
                                PresetsContent(
                                    state, onSelect = { id -> state = state.copy(selected = state.presets.first { it.id == id }) }, onNew = { qa }, onEdit = { _, _, _, _ -> }, onDuplicate = {},
                                    onDelete = {}, onSetDefault = {}, onApply = {}, onExport = {}, onExportAll = {}, onImportFile = {}, onImportPaste = {},
                                    panes = panes,
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                if (window < 840) d.clickText("Low bandwidth", content)
                check(d, "Apply", content, "Presets at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Actions.

    private val awake = ToggleAction(
        "awake", "Stay awake", icon = "battery_full", on = "svc power stayon true", off = "svc power stayon false",
        read = "settings get global stay_on_while_plugged_in", onWhen = OnWhen(MatchMode.Equals, "7"),
    )
    private val logcatAction = RunOnceAction("logcat", "Logcat errors", icon = "terminal", command = "logcat *:E")

    @Test
    fun `Actions - Save at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            var state by mutableStateOf(
                ActionsUiState(
                    actions = listOf(awake, logcatAction), selectedId = "awake",
                    draft = ActionDraft(
                        id = "awake", type = ActionType.Toggle, name = "Stay awake", icon = "battery_full",
                        on = awake.on, off = awake.off, read = awake.read.orEmpty(), matchValue = "7",
                    ),
                    editorKey = 1, devices = listOf("R5CT123ABC"), testDevice = "R5CT123ABC",
                ),
            )
            val d = SceneDriver(ImageComposeScene(window, 900, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                val panes = rememberListDetailPanes()
                                ActionsContent(
                                    state,
                                    onEvent = { event ->
                                        if (event is ActionsEvent.Select) {
                                            val action = state.actions.first { it.id == event.id }
                                            state = state.copy(
                                                selectedId = action.id,
                                                draft = ActionDraft(id = action.id, type = ActionType.RunOnce, name = action.name, icon = "terminal"),
                                                editorKey = state.editorKey + 1,
                                            )
                                        }
                                    },
                                    panes = panes,
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                if (window < 840) d.clickText("Logcat errors", content)
                check(d, "Save", content, "Actions at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Run on many.

    private val runManyPhones = com.programmersbox.scrcpyviewer.ui.devices.linkDevices(
        listOf(
            Device("R5CX12", DeviceState.Device, "device", "Pixel_8_Pro", null, 1, false, DeviceInfo("Pixel 8 Pro", "15", 35, "R5CX12")),
            Device("R5CX34", DeviceState.Device, "device", "Galaxy_A15", null, 2, false, DeviceInfo("Galaxy A15 5G", "14", 34, "R5CX34")),
            Device("192.168.1.7:5555", DeviceState.Device, "device", "moto_g_play", null, 3, true, DeviceInfo("moto g play", "13", 33, "ZY22")),
        ),
    )

    @Test
    fun `Run on many - Run at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            val state = com.programmersbox.scrcpyviewer.ui.runmany.RunManyUiState(
                phones = runManyPhones, picks = runManyPhones.mapTo(HashSet()) { it.key }, shellText = "getprop ro.build.version.release",
            )
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                com.programmersbox.scrcpyviewer.ui.runmany.RunManyScreen(state, onEvent = {})
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Run on 3", content, "Run on many at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Devices select mode - Run on phones at every window width`() {
        val ticked = devices.copy(selection = linkDevices(listOf(pixel, tablet)).mapTo(LinkedHashSet()) { it.key })
        for (window in windows) onEdt {
            val content = window - RAIL
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                DevicesContent(
                                    ticked, onSelect = {}, onOpen = {}, onQuery = {}, onGroup = {}, onToggle = { _, _ -> }, onValue = { _, _ -> },
                                    onSave = {}, onSaveAsNew = {}, onMirror = {}, panes = rememberListDetailPanes(), motion = false,
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Run on 2 phones", content, "Devices select mode at $window")
                assertTrue(d.text("2 selected").any { it.displayed(content) }, "Devices select mode at $window: the count shows")
            } finally {
                d.scene.close()
            }
        }
    }

    // Agents.

    private val agentsBoard = com.programmersbox.scrcpyviewer.agent.BoardState(
        controlling = listOf(
            com.programmersbox.scrcpyviewer.agent.ControlRow(
                "R5CX12GDWPZ", "Galaxy A15", "claude-code", "Claude Code",
                com.programmersbox.scrcpyviewer.agent.RunMode.Background, "tapped “Search”", recordingSince = MATRIX_TIME,
            ),
            com.programmersbox.scrcpyviewer.agent.ControlRow(
                "39121FDJH004AB", "Pixel 8 Pro", "codex", "Codex",
                com.programmersbox.scrcpyviewer.agent.RunMode.Window, "read logcat", recordingSince = null,
            ),
        ),
        connected = listOf(
            com.programmersbox.scrcpyviewer.agent.AgentSession("s1", "claude-code", java.time.Instant.ofEpochMilli(MATRIX_TIME), null),
            com.programmersbox.scrcpyviewer.agent.AgentSession("s2", "codex", java.time.Instant.ofEpochMilli(MATRIX_TIME - 840_000), null),
        ),
    )

    @Test
    fun `Agents - Take back at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            val d = SceneDriver(ImageComposeScene(window, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(content.dp).fillMaxHeight()) {
                                com.programmersbox.scrcpyviewer.ui.agents.AgentsScreen(
                                    agentsBoard, frames = { null },
                                    actions = com.programmersbox.scrcpyviewer.ui.agents.AgentsActions({}, { _, _ -> }, {}),
                                    panes = rememberListDetailPanes(),
                                    now = { MATRIX_TIME + 42_000 },
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                if (window < 840) d.clickText("Galaxy A15", content)
                check(d, "Take back", content, "Agents at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    private fun agentsScene(window: Int, board: com.programmersbox.scrcpyviewer.agent.BoardState) =
        SceneDriver(ImageComposeScene(window, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface {
                        Box(Modifier.width((window - RAIL).dp).fillMaxHeight()) {
                            com.programmersbox.scrcpyviewer.ui.agents.AgentsScreen(
                                board, frames = { null },
                                actions = com.programmersbox.scrcpyviewer.ui.agents.AgentsActions({}, { _, _ -> }, {}),
                                panes = rememberListDetailPanes(),
                                now = { MATRIX_TIME + 42_000 },
                            )
                        }
                    }
                }
            }
        })

    @Test
    fun `Agents - Allow on a waiting phone at every window width`() {
        val board = com.programmersbox.scrcpyviewer.agent.BoardState(
            waiting = listOf(
                com.programmersbox.scrcpyviewer.agent.ControlRow(
                    "R5CX12GDWPZ", "Galaxy A15", "Claude Code", "Claude Code",
                    com.programmersbox.scrcpyviewer.agent.RunMode.Background, null, null,
                    com.programmersbox.scrcpyviewer.agent.RowKind.Asking,
                ),
            ),
            controlling = agentsBoard.controlling.drop(1),
            asking = setOf("R5CX12GDWPZ"),
        )
        for (window in windows) onEdt {
            val content = window - RAIL
            val d = agentsScene(window, board)
            try {
                d.framesUntilStill(150)
                // The list answers at every width; no click needed.
                check(d, "Allow", content, "Agents waiting at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Agents - End session on a phone with no agent at every window width`() {
        val board = com.programmersbox.scrcpyviewer.agent.BoardState(
            idle = listOf(
                com.programmersbox.scrcpyviewer.agent.ControlRow(
                    "R5CX12GDWPZ", "Galaxy A15", "", "No agent",
                    com.programmersbox.scrcpyviewer.agent.RunMode.Background, null, null,
                    com.programmersbox.scrcpyviewer.agent.RowKind.NoAgent,
                ),
            ),
        )
        for (window in windows) onEdt {
            val content = window - RAIL
            val d = agentsScene(window, board)
            try {
                d.framesUntilStill(150)
                if (window < 840) d.clickText("Galaxy A15", content)
                check(d, "End session", content, "Agents no agent at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Settings: the sidebar is always there, so Appearance's Theme control shows beside it at every width.

    @Test
    fun `Settings - the Theme control at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            var nav by mutableStateOf(SettingsNav(selected = SettingsCategoryId.Appearance))
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val actions = SettingsActions(onSelectCategory = { nav = nav.select(it) }, onQuery = { nav = nav.withQuery(it) })
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                SettingsContent(SettingsUiState(settings = Settings()), UpdateUiState(), nav, actions)
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                val sidebar = assertNotNull(d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == SettingsSidebarTag }, "the sidebar at $window")
                assertTrue(sidebar.unclipped().width >= 64f, "sidebar at $window: ${sidebar.unclipped()}")
                check(d, "Theme", content, "Settings at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // The repro save sheet (over a mirror window): its Save button at every width.

    @Test
    fun `Repro save sheet - Save at every window width`() {
        val snap = com.programmersbox.scrcpyviewer.repro.ReproSnapshot("S", null, null, null, null, emptyList(), 0)
        for (window in windows) onEdt {
            val state = com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState(snap, com.programmersbox.scrcpyviewer.state.ReproSettings(), networkCapturing = true)
            val d = SceneDriver(ImageComposeScene(window, 900, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(window.dp).height(900.dp)) {
                                com.programmersbox.scrcpyviewer.repro.ui.ReproSaveCard(state, "Pixel 8", onSave = {}, onClose = {}, onTurnOn = {})
                            }
                        }
                    }
                }
            })
            try {
                d.frames(60)
                check(d, "Save", window, "Repro save sheet at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // An agent's question about an emulator (over any screen): both its buttons at every width, down to 480 dp high.

    @Test
    fun `Agent question - its buttons at every window width`() {
        val name = "x".repeat(80)
        val questions = listOf(
            com.programmersbox.scrcpyviewer.agent.createQuestion("claude-code", name, 1_932_735_283, "Android 15") to "Allow",
            com.programmersbox.scrcpyviewer.agent.runQuestion("claude-code", name, start = true) to "Allow",
            com.programmersbox.scrcpyviewer.agent.deleteQuestion("claude-code", name) to "Delete",
        )
        for (window in windows) for ((question, allow) in questions) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 480, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        com.programmersbox.scrcpyviewer.ui.agents.AppQuestionDialog(question.copy(id = 1), { _, _ -> }, motion = false)
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, allow, window, "Agent question at $window: ${question.title}")
                d.assertPrimary("Don't allow", window, "Agent question at $window: ${question.title}")
            } finally {
                d.scene.close()
            }
        }
    }

    // New emulator dialog (over the Devices screen): Create in its footer at every width.

    @Test
    fun `New emulator dialog - Create at every window width`() {
        fun image(major: Int, tag: String) = com.programmersbox.scrcpyviewer.emulator.ApiLevel(major).let { api ->
            com.programmersbox.scrcpyviewer.emulator.SystemImage(api, tag, tag, "x86_64", Paths.get("sdk", "system-images", api.folder, tag, "x86_64"))
        }
        val images = listOf(37, 36, 35, 34).map { image(it, "google_apis_playstore") }
        for (window in windows) onEdt {
            // Tall enough that More options isn't scrolled out of view, so it can be clicked.
            val d = SceneDriver(ImageComposeScene(window, 900, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        com.programmersbox.scrcpyviewer.ui.devices.emulators.NewEmulatorDialog(
                            visible = true, images = images, names = emptySet(), onCreate = { _, _ -> }, onDismiss = {}, motion = false,
                        )
                    }
                }
            })
            try {
                d.frames(60)
                check(d, "Create", window, "New emulator dialog at $window")
                d.clickText("More options", window)
                check(d, "Create", window, "New emulator dialog at $window, More options open")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `New emulator dialog - a download with a license at every window width`() {
        val license = com.programmersbox.scrcpyviewer.emulator.packages.License("android-sdk-arm-dbt-license", "Terms")
        val images = listOf(37, 36, 35, 34).map { emulatorDownload(it, license) }
        for (window in windows) for (freeSpace in listOf(100L shl 30, 1L shl 30)) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        com.programmersbox.scrcpyviewer.ui.devices.emulators.NewEmulatorDialog(
                            visible = true, images = images, names = emptySet(), onCreate = { _, _ -> }, onDismiss = {}, motion = false,
                            freeSpace = freeSpace, licensesToAccept = mapOf(license.id to license),
                            remote = com.programmersbox.scrcpyviewer.ui.devices.emulators.RemoteState.Failed,
                        )
                    }
                }
            })
            try {
                d.frames(60)
                for (label in listOf("Create", "Android SDK Arm DBT License", "Retry")) check(d, label, window, "New emulator dialog at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Unused Android versions: the line under the emulator rows, and the list behind Review.

    @Test
    fun `Emulators - unused Android versions at every window width`() {
        fun version(major: Int, users: List<String>) = com.programmersbox.scrcpyviewer.ui.devices.emulators.InstalledVersion(
            emulatorDownload(major, com.programmersbox.scrcpyviewer.emulator.packages.License("l", "Terms")).copy(download = null),
            users, 3_328_599_654,
        )
        val versions = listOf(version(36, listOf("Pixel 9", "Pixel Tablet")), version(34, emptyList()), version(33, emptyList()))
        val sdk = Paths.get("sdk")
        val state = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState(
            sdk = com.programmersbox.scrcpyviewer.emulator.SdkLookup.Found(
                com.programmersbox.scrcpyviewer.emulator.AndroidSdk(sdk, sdk.resolve("emulator"), "37.3.10"),
            ),
            installFolder = com.programmersbox.scrcpyviewer.emulator.InstallFolder.Ready(sdk),
            versions = versions, unused = versions.drop(1),
        )
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 480, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(12.dp)) {
                            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorSection(state, {}, {}, motion = false, now = { 0 })
                        }
                    }
                }
            })
            try {
                d.frames(60)
                check(d, "Review", window, "Unused versions notice at $window")
                d.clickText("Review", window)
                for (label in listOf("Close", "Delete 2 unused, 6.2 GB")) check(d, label, window, "Android versions at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // A new emulator's row while its Android version downloads, and one that failed.

    @Test
    fun `Emulators - a downloading and a failed row at every window width`() {
        val license = com.programmersbox.scrcpyviewer.emulator.packages.License("android-sdk-license", "Terms")
        fun pending(key: Long, name: String, state: com.programmersbox.scrcpyviewer.emulator.PendingState) =
            com.programmersbox.scrcpyviewer.emulator.PendingEmulator(
                key,
                com.programmersbox.scrcpyviewer.emulator.NewAvd(name, com.programmersbox.scrcpyviewer.emulator.deviceProfiles.first(), emulatorDownload(37, license)),
                state,
            )
        val sdk = Paths.get("sdk")
        val state = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState(
            sdk = com.programmersbox.scrcpyviewer.emulator.SdkLookup.Found(
                com.programmersbox.scrcpyviewer.emulator.AndroidSdk(sdk, sdk.resolve("emulator"), "36.5.11"),
            ),
            pending = listOf(
                pending(1, "Pixel 9 Android 17", com.programmersbox.scrcpyviewer.emulator.PendingState.Downloading(1_131_000_000, 2_326_003_186)),
                pending(2, "Pixel 9 Pro", com.programmersbox.scrcpyviewer.emulator.PendingState.Failed("Download stopped. Check your connection.")),
            ),
        )
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 500, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        // The list pane: the window less the rail, and no wider than this beside a detail.
                        Box(Modifier.width(minOf(window - RAIL, 460).dp).padding(horizontal = 12.dp)) {
                            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorSection(state, {}, {}, motion = false, now = { 0 })
                        }
                    }
                }
            })
            try {
                d.frames(60)
                for (label in listOf("Retry", "Downloading 1.1 of 2.2 GB", "Pixel 9 Android 17")) check(d, label, window, "Pending rows at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // The Emulators section on a computer that lacks an SDK, or the emulator: its cards, and the question before a start.

    @Test
    fun `Emulators - the setup cards at every window width`() {
        val root = Paths.get("sdk")
        val tools = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorTools(needed = null, emulatorInstalled = false)
        fun state(folder: com.programmersbox.scrcpyviewer.emulator.InstallFolder) =
            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState(
                sdk = com.programmersbox.scrcpyviewer.emulator.SdkLookup.NotFound("the default folder", root), installFolder = folder, tools = tools,
            )
        val cards = mapOf(
            state(com.programmersbox.scrcpyviewer.emulator.InstallFolder.Ready(root)) to "I already have the Android SDK",
            state(com.programmersbox.scrcpyviewer.emulator.InstallFolder.NotAnSdk(root)) to "Choose another folder",
            state(com.programmersbox.scrcpyviewer.emulator.InstallFolder.ReadOnly(root)) to "Choose another folder",
        )
        for (window in windows) for ((state, label) in cards) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 500, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.width(minOf(window - RAIL, 460).dp).padding(horizontal = 12.dp)) {
                            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorSection(state, {}, {}, motion = false, now = { 0 })
                        }
                    }
                }
            })
            try {
                d.frames(60)
                check(d, label, window, "Emulator card at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Emulators - Download and start at every window width`() {
        val license = com.programmersbox.scrcpyviewer.emulator.packages.License("android-sdk-license", "Terms")
        val tool = com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage(
            "emulator", com.programmersbox.scrcpyviewer.emulator.packages.Revision(37), "Android Emulator", license,
            "https://dl.google.com/e.zip", 420L shl 20, "", null, "",
        )
        val row = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorRow(
            com.programmersbox.scrcpyviewer.emulator.Avd("Pixel_9", "Pixel 9", 36, "16", com.programmersbox.scrcpyviewer.emulator.AvdKind.Phone, Paths.get("avd")),
            com.programmersbox.scrcpyviewer.emulator.AvdState.Stopped, null, com.programmersbox.scrcpyviewer.state.EmulatorPrefs(),
        )
        val state = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState(
            sdk = com.programmersbox.scrcpyviewer.emulator.SdkLookup.NoEmulator(Paths.get("sdk")),
            installFolder = com.programmersbox.scrcpyviewer.emulator.InstallFolder.Ready(Paths.get("sdk")), rows = listOf(row),
            tools = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorTools(needed = listOf(tool), emulatorInstalled = false),
            licensesToAccept = mapOf(license.id to license),
        )
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 600, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.width(minOf(window - RAIL, 460).dp).padding(horizontal = 12.dp)) {
                            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorSection(state, {}, {}, motion = false, now = { 0 })
                        }
                    }
                }
            })
            try {
                d.frames(60)
                d.clickText("Start", window)
                d.frames(60)
                for (label in listOf("Download and start", "Android SDK License")) check(d, label, window, "Download dialog at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Emulators this computer can't run yet: what their rows say, and the dialog behind Fix….

    @Test
    fun `Emulators - turning on virtualization at every window width`() {
        fun row(name: String, problem: com.programmersbox.scrcpyviewer.emulator.AccelProblem, reason: String) =
            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorRow(
                com.programmersbox.scrcpyviewer.emulator.Avd(name, name, 36, "16", com.programmersbox.scrcpyviewer.emulator.AvdKind.Phone, Paths.get(name)),
                com.programmersbox.scrcpyviewer.emulator.AvdState.Failed(reason, cold = false, problem), null,
                com.programmersbox.scrcpyviewer.state.EmulatorPrefs(),
            )
        val sdk = Paths.get("sdk")
        val featureOff = "Windows Hypervisor Platform is off."
        val noKvm = "This computer can't use KVM."
        val firmwareOff = "Virtualization is off in this computer's BIOS."
        val rows = mapOf(
            row("Pixel 9", com.programmersbox.scrcpyviewer.emulator.AccelProblem.WindowsFeatureOff, featureOff) to listOf(featureOff, "Fix…", "Retry"),
            row("Pixel 9", com.programmersbox.scrcpyviewer.emulator.AccelProblem.KvmNoAccess, noKvm) to listOf(noKvm, "Fix…", "Retry"),
            row("Pixel 9", com.programmersbox.scrcpyviewer.emulator.AccelProblem.FirmwareOff, firmwareOff) to listOf(firmwareOff, "Retry"),
        )
        for (window in windows) for ((row, labels) in rows) onEdt {
            val state = com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorsUiState(
                sdk = com.programmersbox.scrcpyviewer.emulator.SdkLookup.Found(
                    com.programmersbox.scrcpyviewer.emulator.AndroidSdk(sdk, sdk.resolve("emulator"), "37.3.10"),
                ),
                installFolder = com.programmersbox.scrcpyviewer.emulator.InstallFolder.Ready(sdk), rows = listOf(row),
            )
            val d = SceneDriver(ImageComposeScene(window, 600, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.width(minOf(window - RAIL, 460).dp).padding(horizontal = 12.dp)) {
                            com.programmersbox.scrcpyviewer.ui.devices.emulators.EmulatorSection(state, {}, {}, motion = false, now = { 0 })
                        }
                    }
                }
            })
            try {
                d.frames(60)
                for (label in labels) check(d, label, window, "Row at $window")
                if ("Fix…" in labels) {
                    d.clickText("Fix…", window)
                    d.frames(60)
                    val inDialog = if (featureOff in labels) listOf("Turn on", "Cancel") else listOf("Copy", "sudo gpasswd -a \$USER kvm", "Close")
                    for (label in inDialog) check(d, label, window, "Fix dialog at $window")
                }
            } finally {
                d.scene.close()
            }
        }
    }

    private fun emulatorDownload(major: Int, license: com.programmersbox.scrcpyviewer.emulator.packages.License) =
        com.programmersbox.scrcpyviewer.emulator.ApiLevel(major).let { api ->
            val tag = "google_apis_playstore"
            val revision = com.programmersbox.scrcpyviewer.emulator.packages.Revision(1)
            com.programmersbox.scrcpyviewer.emulator.SystemImage(
                api, tag, tag, "x86_64", Paths.get("sdk", "system-images", api.folder, tag, "x86_64"),
                com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage(
                    "android-$major", revision, "An image", license, "https://dl.google.com/image.zip", 2_326_003_186, "", null, "",
                ),
            )
        }

    // Settings › Repro: the Keep the last choice beside the sidebar at every width.

    @Test
    fun `Settings - Repro's Keep the last at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val nav = SettingsNav(selected = SettingsCategoryId.Repro)
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                SettingsContent(SettingsUiState(settings = Settings()), UpdateUiState(), nav, SettingsActions())
                            }
                        }
                    }
                }
            })
            try {
                d.frames(150)
                check(d, "Keep the last", content, "Settings › Repro at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Settings › Appearance with a built-in style picked: the Save this look as a skin… button at every width.

    @Test
    fun `Settings - Save this look at every window width`() {
        val settings = Settings().copy(themeStyle = ThemeStyle.Glass.name)
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 2000)
            }
            val d = SceneDriver(ImageComposeScene(1280, 2000, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(2000.dp)) {
                                SettingsContent(
                                    SettingsUiState(settings = settings), UpdateUiState(),
                                    SettingsNav(selected = SettingsCategoryId.Appearance), SettingsActions(),
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Save this look as a skin…", content, "Settings Save this look at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Settings › Appearance with the Custom style picked: the skin list's New skin… button at every width.

    @Test
    fun `Settings - Custom skins' New skin at every window width`() {
        val names = listOf("Equalizer", "Brutal", "Candy", "Mainframe")
        val builtins = com.programmersbox.scrcpyviewer.skins.BuiltinSkins.ids.zip(names).map { (id, name) ->
            com.programmersbox.scrcpyviewer.ui.settings.SkinRow(
                com.programmersbox.scrcpyviewer.skins.SkinEntry(
                    id, name, null, "", com.programmersbox.scrcpyviewer.skins.SkinFile(name = name), null, emptyList(),
                ),
                listOf(0xFF111111, 0xFF222222, 0xFF3366FF, 0xFFCCDDFF, 0xFFFFFFFF), null,
            )
        }
        val settings = Settings().copy(themeStyle = ThemeStyle.Custom.name, customSkin = com.programmersbox.scrcpyviewer.skins.BuiltinSkins.first.value)
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 2000)
            }
            val d = SceneDriver(ImageComposeScene(1280, 2000, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(2000.dp)) {
                                SettingsContent(
                                    SettingsUiState(settings = settings, skins = builtins), UpdateUiState(),
                                    SettingsNav(selected = SettingsCategoryId.Appearance), SettingsActions(),
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "New skin…", content, "Settings Custom skins at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Skin editor - Save at every window width`() {
        val dir = java.nio.file.Files.createTempDirectory("narrow-skin-editor")
        java.nio.file.Files.writeString(dir.resolve("mine.json"), """{"format":1,"name":"Mine"}""")
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        try {
            val skins = com.programmersbox.scrcpyviewer.skins.SkinRepository(dir, scope, installedFonts = { emptySet() })
            skins.rescan()
            for (window in windows) {
                val vm = com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), scope)
                    .also { it.open(com.programmersbox.scrcpyviewer.skins.SkinId("mine.json")) }
                // An unsaved edit, so Save is enabled and the code view is open.
                vm.edit("""{"format":1,"name":"Mine","corner":4}""")
                vm.toggleCode()
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                com.programmersbox.scrcpyviewer.ui.skins.editor.SkinEditorContent(vm, onCloseConfirmed = {})
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        check(d, "Save", window, "Skin editor at $window")
                    } finally {
                        d.scene.close()
                    }
                }
            }
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    // The skin editor with Inspect on: the inspector's first row is inside the window, for Colors & type and for a slot.
    @Test
    fun `Skin editor - inspector at every window width`() {
        val dir = java.nio.file.Files.createTempDirectory("narrow-skin-inspector")
        java.nio.file.Files.writeString(dir.resolve("mine.json"), """{"format":1,"name":"Mine"}""")
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        try {
            val skins = com.programmersbox.scrcpyviewer.skins.SkinRepository(dir, scope, installedFonts = { emptySet() })
            skins.rescan()
            val firstRows = listOf(
                com.programmersbox.scrcpyviewer.skins.editor.SkinPart.ColorsAndType to "Colors",
                com.programmersbox.scrcpyviewer.skins.editor.SkinPart.Slot(com.programmersbox.scrcpyviewer.skins.SkinSlot.Button) to "Fill",
            )
            for (window in windows) for ((part, first) in firstRows) {
                val vm = com.programmersbox.scrcpyviewer.skins.editor.SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), scope)
                    .also { it.open(com.programmersbox.scrcpyviewer.skins.SkinId("mine.json")) }
                vm.pick(part)
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                com.programmersbox.scrcpyviewer.ui.skins.editor.SkinEditorContent(vm, onCloseConfirmed = {})
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        check(d, first, window, "Skin editor inspector ($first) at $window")
                    } finally {
                        d.scene.close()
                    }
                }
            }
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    // Reports: a single list screen beside the rail; Open file… at every width, with a running job, open and recent rows.

    @Test
    fun `Reports - Open file at every window width`() {
        val zip = Paths.get("/Users/me/Downloads/Scrcpy Vwr/Bug reports/dumpstate-2026-11-30-14-02-49.zip")
        val jobs = mapOf(
            "R5CX12GDWPZ" to com.programmersbox.scrcpyviewer.bugreport.BugReportJob(
                "R5CX12GDWPZ", "Galaxy A15 5G", com.programmersbox.scrcpyviewer.bugreport.JobState.Collecting(0.42f),
            ),
        )
        val open = listOf(
            com.programmersbox.scrcpyviewer.bugreport.OpenReport(
                zip, com.programmersbox.scrcpyviewer.bugreport.ReportSource.FromDevice,
                com.programmersbox.scrcpyviewer.bugreport.ReportSection.Overview, null,
            ),
        )
        val recent = listOf(zip, Paths.get("/Users/me/Desktop/bugreport-husky-AP4A.250205.002-2026-11-21-14-01-55.zip"))
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(
                        LocalReduceMotion provides true,
                        LocalWindowInfo provides info,
                        com.programmersbox.scrcpyviewer.ui.bugreport.LocalElapsedClock provides
                            com.programmersbox.scrcpyviewer.ui.bugreport.ElapsedClock(now = { 638_000L }),
                    ) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportsScreen(
                                    jobs = jobs, open = open, recent = recent,
                                    onOpenFile = {}, onOpen = {}, onFocus = {}, onCancel = {},
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Open file…", content, "Reports at $window")
                d.assertPrimary("Cancel", content, "Reports at $window")
                d.assertPrimary("Collecting · 42%", content, "Reports at $window")
                d.assertPrimary("· 10:38", content, "Reports at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Repros: a task screen beside the rail; Open… at every width, the detail pushed or beside the list.

    @Test
    fun `Repros - Open at every window width`() {
        val now = java.time.Instant.parse("2026-12-21T12:30:00Z").toEpochMilli()
        val rows = listOf(
            com.programmersbox.scrcpyviewer.repro.library.ReproSummary(
                java.nio.file.Path.of("/r/a.vwrrepro"), java.time.Instant.ofEpochMilli(now), 1000, "Pixel 8", now, 60_000,
                "Checkout button does nothing after the card screen", listOf("Video", "Steps 14", "Logcat", "Network 38"), crash = true,
                startMs = now - 60_000,
            ),
            com.programmersbox.scrcpyviewer.repro.library.ReproSummary(
                java.nio.file.Path.of("/r/b.vwrrepro"), java.time.Instant.ofEpochMilli(now - 86_400_000), 1000, "Galaxy A15 5G",
                now - 86_400_000, 42_000, null, listOf("Video"),
            ),
        )
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                val scope = androidx.compose.runtime.rememberCoroutineScope()
                                val s = remember { com.programmersbox.scrcpyviewer.repro.library.ReprosState(scope) { true } }
                                com.programmersbox.scrcpyviewer.repro.library.ReprosScreen(
                                    s, rows, onOpen = {}, onOpenFile = {}, onOpenAsMacro = {}, picture = { _, _ -> null },
                                    panes = rememberListDetailPanes(),
                                    today = { java.time.LocalDate.of(2026, 12, 21) }, zone = java.time.ZoneOffset.UTC,
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.frames(150)
                check(d, com.programmersbox.scrcpyviewer.repro.library.OPEN_REPRO_LABEL, content, "Repros list at $window")
                d.assertPrimary("Pixel 8", content, "Repros list at $window")
                d.clickText("Galaxy A15 5G", content)
                d.assertPrimary("Open", content, "Repros detail at $window")
                d.assertNoShortTexts("Repros detail at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Traces: a task screen beside the rail; Open file… at every width, with every group and a pushed or side viewer.

    @Test
    fun `Traces - Open file at every window width`() {
        val f = com.programmersbox.scrcpyviewer.ui.traces.TracesFixture().standard()
        try {
            f.reload()
            for (window in windows) onEdt {
                val content = window - RAIL
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(window, 800)
                }
                var state: com.programmersbox.scrcpyviewer.ui.traces.TracesState? = null
                val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                            Surface {
                                Box(Modifier.width(content.dp).height(800.dp)) {
                                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                                    val s = remember { com.programmersbox.scrcpyviewer.ui.traces.TracesState(f.library, f.sessions, scope).also { state = it } }
                                    androidx.compose.runtime.DisposableEffect(s) { onDispose { s.dispose() } }
                                    com.programmersbox.scrcpyviewer.ui.traces.TracesScreen(
                                        s, f.library.entries.value, scanning = false, onOpenFile = {}, onOpenWindow = {},
                                        perfetto = remember { com.programmersbox.scrcpyviewer.traces.PerfettoLauncher(scope) },
                                        tool = f.tool, panes = rememberListDetailPanes(),
                                    )
                                }
                            }
                        }
                    }
                })
                try {
                    d.framesUntilStill(150)
                    // The list pane before any click: Open file… inside the window, no text squeezed (check does both).
                    check(d, com.programmersbox.scrcpyviewer.ui.traces.OpenTraceFileText, content, "Traces list at $window")
                    // Record trace, the header's primary action, beside it (its label may drop to an icon).
                    d.assertPrimary(com.programmersbox.scrcpyviewer.ui.traces.RecordTraceText, content, "Traces list at $window")
                    d.assertPrimary("a15-startup", content, "Traces list at $window")
                    d.clickText("a15-startup", content)
                    // The viewer (pushed, or beside the list from 840): its primary action is inside the window.
                    d.assertPrimary(com.programmersbox.scrcpyviewer.ui.traces.OpenInPerfettoText, content, "Traces viewer at $window")
                    d.assertNoShortTexts("Traces viewer at $window")
                    if (window >= 840) check(d, com.programmersbox.scrcpyviewer.ui.traces.OpenTraceFileText, content, "Traces two panes at $window")
                } finally {
                    d.scene.close()
                }
            }
        } finally {
            f.close()
        }
    }

    // Trace window: its own window (no rail), only the viewer; Open in Perfetto UI at every width.

    @Test
    fun `Trace window - Open in Perfetto UI at every window width`() {
        val f = com.programmersbox.scrcpyviewer.ui.traces.TracesFixture().standard()
        try {
            f.reload()
            val key = f.key("a15-startup")
            for (window in windows) onEdt {
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(window, 700)
                }
                val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                            Surface {
                                Box(Modifier.width(window.dp).height(700.dp)) {
                                    com.programmersbox.scrcpyviewer.ui.traces.TraceWindowContent(
                                        key = key, entry = f.library.entries.value.first { it.key == key },
                                        sessions = f.sessions, library = f.library, tool = f.tool, onClose = {},
                                    )
                                }
                            }
                        }
                    }
                })
                try {
                    d.framesUntilStill(150)
                    check(d, com.programmersbox.scrcpyviewer.ui.traces.OpenInPerfettoText, window, "Trace window at $window")
                } finally {
                    d.scene.close()
                }
            }
        } finally {
            f.close()
        }
    }

    // Trace viewer's Frames tab (in the trace window, no rail): the percentiles and the first janky frame's time (a
    // click jumps to it) inside the window at every width; the table scrolls sideways rather than squeeze its columns.

    @Test
    fun `Trace viewer - Frames tab at every window width`() {
        val ms = 1_000_000L
        val frames = (0 until 40).map { i ->
            com.programmersbox.scrcpyviewer.ui.traces.tabs.FakeFrame(i * 20 * ms, 9 * ms, if (i == 25) "App Deadline Missed" else "None")
        }
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.FramesDb(frames, List(40) { 11_111_111L })
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = true, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        d.clickTraceTab(com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Frames.label, window)
                        val where = "Frames tab at $window"
                        check(d, "p99", window, where)
                        d.assertPrimary(com.programmersbox.scrcpyviewer.bugreport.trace.formatSeconds(500 * ms), window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Trace viewer's CPU tab (in the trace window, no rail): the per-core bars and the busiest process inside the
    // window at every width; the process table scrolls sideways rather than squeeze its columns.

    @Test
    fun `Trace viewer - CPU tab at every window width`() {
        val ms = 1_000_000L
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.fakeCpuDb()
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = false, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        d.clickTraceTab(com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Cpu.label, window)
                        val where = "CPU tab at $window"
                        check(d, "CPU 3", window, where)
                        d.assertPrimary("com.example.app", window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Trace viewer's Memory tab (in the trace window, no rail): the RSS chart's title and its biggest process in the
    // legend inside the window at every width.

    @Test
    fun `Trace viewer - Memory tab at every window width`() {
        val ms = 1_000_000L
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.fakeMemoryDb()
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = false, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        val memory = com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Memory.label
                        d.clickTraceTab(memory, window)
                        val where = "Memory tab at $window"
                        check(d, com.programmersbox.scrcpyviewer.ui.traces.tabs.RssTitle, window, where)
                        d.assertPrimary("com.example.app", window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Trace viewer's Power tab (in the trace window, no rail): the battery level chart's title and its legend inside
    // the window at every width.

    @Test
    fun `Trace viewer - Power tab at every window width`() {
        val ms = 1_000_000L
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.fakePowerDb()
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = false, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        val power = com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Power.label
                        d.clickTraceTab(power, window)
                        val where = "Power tab at $window"
                        check(d, com.programmersbox.scrcpyviewer.ui.traces.tabs.LevelTitle, window, where)
                        d.assertPrimary(com.programmersbox.scrcpyviewer.ui.traces.tabs.BatteryLevelLabel, window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Trace viewer's Logcat tab (in the trace window, no rail): the search field and a line's message inside the window
    // at every width.

    @Test
    fun `Trace viewer - Logcat tab at every window width`() {
        val ms = 1_000_000L
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.fakeLogDb()
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = false, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        val logcat = com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Logcat.label
                        d.clickTraceTab(logcat, window)
                        val where = "Logcat tab at $window"
                        check(d, com.programmersbox.scrcpyviewer.ui.traces.tabs.LogSearchHint, window, where)
                        d.assertPrimary("Sync failed: timeout", window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Trace viewer's SQL tab (in the trace window, no rail): Run inside the window at every width, and after a run the
    // row count and a result cell.

    @Test
    fun `Trace viewer - SQL tab at every window width`() {
        val ms = 1_000_000L
        val source = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTimelineSource()
        for (window in windows) {
            val db = com.programmersbox.scrcpyviewer.ui.traces.tabs.fakeLogDb()
            try {
                onEdt {
                    val info = object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize get() = IntSize(window, 700)
                    }
                    val trace = com.programmersbox.scrcpyviewer.bugreport.trace.LoadedTrace(
                        db, com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline(db::query), source.bounds, source.cpuList,
                        source.trackList, hasJank = false, com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceSummary(1_000 * ms, 2, 3, 2), "v59.1",
                    )
                    val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                        ScrcpyViewerTheme(ThemeMode.Light) {
                            CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                                Surface {
                                    Box(Modifier.width(window.dp).height(700.dp)) {
                                        com.programmersbox.scrcpyviewer.ui.traces.ReadyViewer(
                                            trace, com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey.File(java.nio.file.Path.of("/tmp/a15.perfetto-trace")),
                                            com.programmersbox.scrcpyviewer.ui.traces.TraceHeader("a15", "meta"), {}, true,
                                        )
                                    }
                                }
                            }
                        }
                    })
                    try {
                        d.framesUntilStill(150)
                        val sql = com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Sql.label
                        d.clickTraceTab(sql, window)
                        val where = "SQL tab at $window"
                        check(d, com.programmersbox.scrcpyviewer.ui.traces.tabs.RunText, window, where)
                        d.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == com.programmersbox.scrcpyviewer.ui.traces.tabs.SqlFieldTag }
                            .config[SemanticsActions.SetText].action?.invoke(androidx.compose.ui.text.AnnotatedString("SELECT tag, msg FROM android_logs ORDER BY ts"))
                        d.frames(5)
                        d.clickText(com.programmersbox.scrcpyviewer.ui.traces.tabs.RunText, window)
                        check(d, "SyncJob", window, where)
                        d.assertPrimary(com.programmersbox.scrcpyviewer.ui.traces.tabs.CopyCsvText, window, where)
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                db.close()
            }
        }
    }

    // Record trace dialog: the card over the window (no rail), Record in its sticky footer at every width.

    @Test
    fun `Record trace dialog - Record at every window width`() {
        val tmp = kotlin.io.path.createTempDirectory("narrow-record")
        val adb = com.programmersbox.scrcpyviewer.traces.record.FakeTraceAdb()
        val appScope = com.programmersbox.scrcpyviewer.di.AppScope()
        val settings = com.programmersbox.scrcpyviewer.state.AppSettings(tmp.resolve("settings.json"))
        val jobs = com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs(
            adb, { s -> com.programmersbox.scrcpyviewer.apps.DeviceApps(adb, s, { null }, "5.0") }, appScope,
            com.programmersbox.scrcpyviewer.traces.TracesDir(tmp.resolve("Traces")), settings,
        )
        val android9 = Device("ANDROID9", DeviceState.Device, "device", "Moto_G7", null, 3, false, DeviceInfo("Moto G7", "9", 28))
        val old = Device("OLD8", DeviceState.Device, "device", "Nexus_5X", null, 4, false, DeviceInfo("Nexus 5X", "8.1", 27))
        try {
            for (window in windows) for (picked in listOf(pixel.serial, android9.serial)) onEdt {
                val height = 800
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(window, height)
                }
                val form = com.programmersbox.scrcpyviewer.ui.traces.record.RecordFormState(
                    settings, kotlinx.coroutines.flow.MutableStateFlow(listOf(pixel, android9, old)), picked,
                )
                form.pickPreset(com.programmersbox.scrcpyviewer.traces.record.TracePreset.AppStartup)
                val d = SceneDriver(ImageComposeScene(window, height, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                            Surface {
                                Box(Modifier.width(window.dp).height(height.dp), contentAlignment = Alignment.Center) {
                                    com.programmersbox.scrcpyviewer.ui.traces.record.RecordTraceCard(form, jobs, onClose = {}, onStarted = {})
                                }
                            }
                        }
                    }
                })
                try {
                    d.framesUntilStill(60)
                    val where = "Record trace dialog ($picked) at $window"
                    check(d, com.programmersbox.scrcpyviewer.ui.traces.record.RecordText, window, where)
                    // Advanced may be scrolled below the fold at narrow widths: clicked by its action, not by place.
                    fun SemanticsNode.hasAdvanced(): Boolean =
                        com.programmersbox.scrcpyviewer.ui.traces.record.AdvancedText in texts() || children.any { it.hasAdvanced() }
                    val advanced = assertNotNull(d.nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.hasAdvanced() }, "$where: no Advanced")
                    advanced.config[SemanticsActions.OnClick].action?.invoke()
                    d.framesUntilStill(60)
                    // Opened Advanced makes the body taller than the window: Record stays in the footer.
                    check(d, com.programmersbox.scrcpyviewer.ui.traces.record.RecordText, window, "$where, Advanced open")
                    val record = d.text(com.programmersbox.scrcpyviewer.ui.traces.record.RecordText).filter { it.displayed(window) }
                    assertTrue(record.all { it.unclipped().bottom <= height + 0.5f }, "$where: Record inside the window's height")
                } finally {
                    d.scene.close()
                }
            }
        } finally {
            jobs.shutdown()
            appScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            tmp.toFile().deleteRecursively()
        }
    }

    // Bug report window: its own window (no rail), the sidebar at every width and Search whole report.

    @Test
    fun `Report window - Search whole report at every window width`() {
        for (window in windows) onEdt {
            var selected by mutableStateOf(com.programmersbox.scrcpyviewer.bugreport.ReportSection.Overview)
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = selected, onSelect = { selected = it }, badges = mapOf(com.programmersbox.scrcpyviewer.bugreport.ReportSection.Crashes to com.programmersbox.scrcpyviewer.ui.bugreport.SectionBadge.Count(3, alert = true)), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {},
                                    menu = listOf(com.programmersbox.scrcpyviewer.ui.bugreport.ReportMenuItem("Show in Finder", toolbar = true) {}),
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Search whole report", window, "Report window at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on All services: the find field and the list at every width; a picked file's header keeps
    // Open in raw text window inside (its text is pushed over the list under two panes' width).

    @Test
    fun `Report window - All services find field and list at every window width`() {
        val section = { title: String, at: Long -> com.programmersbox.scrcpyviewer.bugreport.Section(title, "", at, at + 100) }
        val entries = listOf(
            ReportEntry("activity", EntryKind.Critical, section("DUMPSYS activity", 0), null, 100),
            ReportEntry("battery", EntryKind.Service, section("DUMPSYS battery", 200), null, 100),
            ReportEntry("SYSTEM LOG", EntryKind.Section, section("SYSTEM LOG", 400), null, 100),
            ReportEntry("FS/data/anr/anr_1", EntryKind.File, null, "FS/data/anr/anr_1", 2048),
        )
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Services,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(), servicesCount = entries.size,
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.AllServicesScreen(
                                        entries, "", textFor = { null }, onOpenRaw = {}, onShowInFinder = {},
                                    )
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                d.assertPrimary("Find in list", window, "All services at $window")
                check(d, "battery", window, "All services at $window")
                d.clickText("FS/data/anr/anr_1", window)
                check(d, "Open in raw text window", window, "All services file at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Apps: the list at every width; a picked app's page (pushed over the list under two panes'
    // width) keeps its found cards inside, nothing squeezed.

    @Test
    fun `Report window - Apps page at every window width`() {
        val pkg = "com.gabb.services"
        val app = com.programmersbox.scrcpyviewer.bugreport.sections.AppInfo(pkg, "2.1", 21, "2026-11-01 10:00:00", 33, false, false)
        val detail = com.programmersbox.scrcpyviewer.bugreport.sections.AppDetail(
            app, emptyList(),
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.ProcessExit(pkg, pkg, 1_000L, "Other", null, "remove task", null)),
            com.programmersbox.scrcpyviewer.bugreport.sections.AppJank(pkg, 12, 216, 78, 36.11), 50_000, 2, 1.5,
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.WakeLock(pkg, "*job*/x", 60_000)), 4, 2_000_000,
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.AppPermission("android.permission.ACCESS_FINE_LOCATION", true)),
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.AppOp("RUN_IN_BACKGROUND", "ignore")),
        )
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Apps,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.AppsScreen(
                                        listOf(app), "",
                                        detailFor = {
                                            kotlinx.coroutines.flow.MutableStateFlow(
                                                com.programmersbox.scrcpyviewer.ui.bugreport.SectionState.Ready(detail),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, pkg, window, "Apps list at $window")
                d.clickText(pkg, window)
                check(d, "janky frames", window, "Apps page at $window")
                d.assertPrimary("From the report", window, "Apps page at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Files: Open as tree inside at every width; the opened tree (pushed over the list under two
    // panes' width) shows its rows inside, nothing squeezed.

    @Test
    fun `Report window - Files tree at every window width`() {
        val items = listOf(
            com.programmersbox.scrcpyviewer.bugreport.ZipItem("bugreport-x.txt", 12_000_000),
            com.programmersbox.scrcpyviewer.bugreport.ZipItem("proto/activity.proto", 4096),
        )
        // Field 1 "hello"; field 2 a message of field 1 = 7.
        val bytes = byteArrayOf(0x0A, 0x05) + "hello".toByteArray() + byteArrayOf(0x12, 0x02, 0x08, 0x07)
        for (window in windows) onEdt {
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Files,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.FilesScreen(
                                        items, "", "Show in Finder", onOpen = {}, onReveal = {},
                                        treeFor = {
                                            com.programmersbox.scrcpyviewer.bugreport.sections.FileTree.Proto(
                                                com.programmersbox.scrcpyviewer.bugreport.sections.decodeProtoTree(bytes),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                val open = com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenAsTree
                d.assertPrimary(open, window, "Files at $window")
                d.assertNoShortTexts("Files at $window")
                val button = assertNotNull(
                    d.nodes().firstOrNull { n ->
                        SemanticsActions.OnClick in n.config && n.displayed(window) &&
                            (n.described(open) || n.texts().contains(open) || n.children.any { open in it.texts() })
                    },
                    "Open as tree to click at $window",
                )
                button.config[SemanticsActions.OnClick].action?.invoke()
                d.framesUntilStill(150)
                check(d, "\"hello\"", window, "Files tree at $window")
                d.assertPrimary("field 2", window, "Files tree at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Timeline: the strip inside at every width; a drag across it shows Clear range.

    @Test
    fun `Report window - Timeline Clear range at every window width`() {
        val zone = java.time.ZoneId.systemDefault()
        fun at(h: Int, m: Int) = java.time.LocalDateTime.of(2026, 12, 1, h, m).atZone(zone).toInstant().toEpochMilli()
        val data = TimelineData(
            listOf(
                TimelineEvent(at(3, 0), TimelineLane.Screen, "Screen on", ""),
                TimelineEvent(at(3, 20), TimelineLane.AppsEnded, "com.example.notes", ""),
                TimelineEvent(at(3, 40), TimelineLane.Battery, "Battery 80%", ""),
                TimelineEvent(at(4, 0), TimelineLane.Report, "Report taken", ""),
            ),
            at(3, 0), at(4, 0), emptyList(),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Timeline,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineScreen(data, "", onOpenCrash = {})
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                val strip = d.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) ==
                        com.programmersbox.scrcpyviewer.ui.bugreport.sections.TimelineStripTag
                }
                assertTrue(strip.displayed(window), "Timeline at $window: the strip inside the window")
                val b = strip.unclipped()
                d.drag(b.left + b.width / 3f, b.left + b.width * 2f / 3f, y = b.top + 10f)
                check(d, "Clear range", window, "Timeline at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on What was running: the window card inside at every width; clicking it shows its views.

    @Test
    fun `Report window - What was running window tree at every window width`() {
        val leaf = com.programmersbox.scrcpyviewer.bugreport.ViewNode(
            "android.widget.TextView", "id/title", 100, 40, "visible", mapOf("text:mText" to "Hello"), emptyList(),
        )
        val root = com.programmersbox.scrcpyviewer.bugreport.ViewNode(
            "com.android.internal.policy.DecorView", null, 720, 1560, "visible", mapOf("drawing:alpha" to "1.0"), listOf(leaf),
        )
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.RunningData(
            "com.gabb.launcherphone", "app.lawnchair.LawnchairLauncher", 9, true, 0,
            listOf(com.programmersbox.scrcpyviewer.bugreport.WindowDump("d7780d0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher", root, null, 4_096)),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-a15xus-UP1A.231005.007-2026-11-30-11-42-07.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Running,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.RunningScreen(data)
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "LawnchairLauncher", window, "What was running at $window")
                d.clickText("LawnchairLauncher", window)
                check(d, "TextView", window, "What was running tree at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on CPU: both cards inside at every width, no text squeezed.

    @Test
    fun `Report window - CPU cards at every window width`() {
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.CpuData(
            Triple(11.32, 12.14, 12.82), 8, "04:05:01 to 04:06:21",
            listOf(
                com.programmersbox.scrcpyviewer.bugreport.sections.CpuProcess("com.gabb.child", 9273, 4.8, 3.3, 1.5),
                com.programmersbox.scrcpyviewer.bugreport.sections.CpuProcess("system_server", 1202, 2.0, 0.9, 1.0),
            ),
            com.programmersbox.scrcpyviewer.bugreport.sections.Pressure(7.28, 2.65, 2.63),
            com.programmersbox.scrcpyviewer.bugreport.sections.Pressure(0.59, 0.28, 0.09),
            com.programmersbox.scrcpyviewer.bugreport.sections.Pressure(0.99, 0.39, 0.19),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Cpu,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.CpuScreen(data)
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Busiest processes", window, "CPU at $window")
                check(d, "Time stalled waiting (last 10 s)", window, "CPU stalls at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Graphics: the jank card and display facts inside at every width, no text squeezed.

    @Test
    fun `Report window - Graphics cards at every window width`() {
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.GraphicsData(
            listOf(
                com.programmersbox.scrcpyviewer.bugreport.sections.AppJank("com.gabb.services", 11960, 216, 78, 36.11),
                com.programmersbox.scrcpyviewer.bugreport.sections.AppJank("com.programmersbox.animeworld", 11629, 8859, 124, 1.40),
                com.programmersbox.scrcpyviewer.bugreport.sections.AppJank("com.android.settings", 22120, 18, 8, 44.44),
            ),
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.DisplayInfo("Built-in Screen", 720, 1560, listOf(60.0))),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Graphics,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.GraphicsScreen(data)
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Janky frames", window, "Graphics at $window")
                check(d, "Refresh rate", window, "Graphics display at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Power & Doze: the facts and the wake-source card inside at every width, no text squeezed.

    @Test
    fun `Report window - Power and Doze at every window width`() {
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.PowerData(
            com.programmersbox.scrcpyviewer.bugreport.sections.Charger.Usb, 500, 5000, 4413, "Good", "Li-ion", 32.7, 74,
            "Awake", "ACTIVE", "ACTIVE", 0, 128,
            listOf(
                com.programmersbox.scrcpyviewer.bugreport.sections.WakeSource("WLAN timeout", 44348, 15457972),
                com.programmersbox.scrcpyviewer.bugreport.sections.WakeSource("WLAN main_thread", 34072, 128569),
            ),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "bugreport-X6P_S-SP1A.210812.016-2026-12-01-04-06-31.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Power,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.PowerScreen(data)
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "USB · 500 mA max · 5 V", window, "Power & Doze charger at $window")
                check(d, "What woke the CPU most", window, "Power & Doze wake sources at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Radios: the Show private details switch and the first cards inside at every width, no text squeezed.

    @Test
    fun `Report window - Radios at every window width`() {
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData(
            com.programmersbox.scrcpyviewer.bugreport.sections.WifiInfo(
                "NETGEAR70", "24:e5:0f:2a:6d:f4", "42:96:96:99:65:ca", "192.168.86.134", -50, "Wi-Fi 5", 390, 390, 433,
                "COMPLETED",
            ),
            com.programmersbox.scrcpyviewer.bugreport.sections.CellInfo("Verizon Wireless", "IN_SERVICE", "IN_SERVICE", "LTE", -109, -93, 1),
            com.programmersbox.scrcpyviewer.bugreport.sections.BluetoothInfo(true, "Galaxy A15 5G", listOf("Pixel Buds")),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "dumpstate-2026-11-30-17-28-24.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Radios,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.RadiosScreen(data, false, {})
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Show private details", window, "Radios switch at $window")
                // One column under 700: the Bluetooth card scrolls into view below the fold at 360.
                check(d, "390 / 433 Mbps", window, "Radios Wi-Fi card at $window")
                check(d, "Verizon Wireless", window, "Radios cellular card at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Device setup: the facts and the changed-settings card inside at every width, no text squeezed.

    @Test
    fun `Report window - Device setup at every window width`() {
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.SetupData(
            listOf(com.programmersbox.scrcpyviewer.bugreport.sections.UserEntry(0, "Owner", "ADMIN|FULL|PRIMARY", true)),
            mapOf("com.google.work" to 1), "com.sds.emm.cloud.knox.samsung", emptyList(),
            listOf("com.sds.emm.cloud.knox.samsung", "com.samsung.android.kgclient"),
            listOf("com.sec.android.app.launcher", "com.android.settings"),
            listOf("com.samsung.android.honeyboard", "com.google.android.tts"),
            listOf("global/adb_enabled" to 5, "system/font_scale" to 2),
        )
        for (window in windows) onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 700)
            }
            val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(window.dp).height(700.dp)) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                    source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                    fileName = "dumpstate-2026-11-30-17-28-24.zip",
                                    selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Setup,
                                    onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                    search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                                ) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.sections.SetupScreen(data)
                                }
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "com.sds.emm.cloud.knox.samsung", window, "Device setup owner at $window")
                check(d, "Changed settings", window, "Device setup settings card at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Bug report window on Trace: Open in Perfetto UI inside at every width, the no-trace card's health link, the
    // shared viewer under the held trace's card (its Ask card's Download and open, and the Ready viewer's header), and
    // several cards with one open.

    private fun reportTraceScene(
        window: Int,
        data: com.programmersbox.scrcpyviewer.bugreport.sections.TraceData,
        held: com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile?,
        load: com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad,
        perfetto: com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen =
            com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen.Idle(),
        perfettoTrace: com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile? = null,
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(window, 700)
        }
        val handle = held?.let { com.programmersbox.scrcpyviewer.ui.bugreport.FakeReportHandle(it, load) }
        val tool = com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool(
            initial = com.programmersbox.scrcpyviewer.bugreport.trace.ToolState.NotDownloaded,
        )
        val d = SceneDriver(ImageComposeScene(window, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(window.dp).height(700.dp)) {
                            com.programmersbox.scrcpyviewer.ui.bugreport.ReportWindowContent(
                                source = com.programmersbox.scrcpyviewer.bugreport.ReportSource.Imported,
                                fileName = "dumpstate-2026-11-30-17-28-24.zip",
                                selected = com.programmersbox.scrcpyviewer.bugreport.ReportSection.Trace,
                                onSelect = {}, badges = emptyMap(), counts = emptyMap(),
                                search = "", onSearch = {}, onEnter = {}, menu = emptyList(),
                            ) {
                                com.programmersbox.scrcpyviewer.ui.bugreport.sections.ReportTraceSection(
                                    data, held, handle, tool, com.programmersbox.scrcpyviewer.ui.bugreport.rememberTestWait(tool),
                                    perfetto, perfettoTrace,
                                    onPick = {}, onOpenInPerfetto = {}, onOpenInNewWindow = {}, onReveal = {}, onShare = null,
                                    onCloseTrace = {}, onRetry = {}, onReload = {}, onOpenHealth = {},
                                )
                            }
                        }
                    }
                }
            }
        })
        try {
            d.framesUntilStill(150)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `Report window - Trace at every window width`() {
        val trace = com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile(
            "FS/data/misc/perfetto-traces/bugreport/systrace.pftrace", "systrace.pftrace", 48_200_000,
        )
        val one = com.programmersbox.scrcpyviewer.bugreport.sections.TraceData(listOf(trace), null)
        val waiting = com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad.WaitingForTool
        val ready = com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad.Ready(com.programmersbox.scrcpyviewer.ui.bugreport.emptyLoadedTrace())
        val perfetto = com.programmersbox.scrcpyviewer.ui.traces.OpenInPerfettoText
        for (window in windows) {
            // Nothing open: the card's own Open in Perfetto UI.
            reportTraceScene(window, one, held = null, load = waiting) { check(this, perfetto, window, "Trace card at $window") }
            reportTraceScene(
                window,
                com.programmersbox.scrcpyviewer.bugreport.sections.TraceData(
                    emptyList(), com.programmersbox.scrcpyviewer.bugreport.sections.NoTraceReason.SaveFailed,
                ),
                held = null, load = waiting,
            ) { check(this, "See Report health", window, "No trace at $window") }
            // The viewer's Ask card.
            reportTraceScene(window, one, held = trace, load = waiting) {
                check(this, "Download and open", window, "Trace Ask at $window")
                assertPrimary(perfetto, window, "Trace Ask at $window")
            }
            // The Ready viewer: its header's Open in Perfetto UI (a label, or an icon under 600 dp) and its tabs.
            reportTraceScene(window, one, held = trace, load = ready) {
                check(this, perfetto, window, "Trace viewer at $window")
                assertPrimary(com.programmersbox.scrcpyviewer.ui.traces.TraceTab.Overview.label, window, "Trace viewer at $window")
            }
        }
    }

    @Test
    fun `Report window - Trace with several traces at every window width`() {
        val traces = listOf("systrace.pftrace", "startup.perfetto-trace", "old.perfetto-trace").mapIndexed { i, name ->
            com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile("FS/data/misc/perfetto-traces/$name", name, 3_100_000L * (i + 1))
        }
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.TraceData(traces, null)
        val waiting = com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad.WaitingForTool
        for (window in windows) {
            reportTraceScene(window, data, held = traces[0], load = waiting) {
                check(this, "Download and open", window, "Several traces at $window")
            }
            reportTraceScene(window, data, held = null, load = waiting) {
                check(this, com.programmersbox.scrcpyviewer.ui.bugreport.sections.OpenHereText, window, "Several traces, none open, at $window")
            }
        }
    }

    /**
     * A [reveal] button inside [window] in the PortBusy status's buttons (between its note and the bottom of Open
     * ui.perfetto.dev, which wraps under it when narrow), not a card's.
     */
    private fun SceneDriver.assertRevealInStatus(reveal: String, window: Int, where: String) {
        val note = text(com.programmersbox.scrcpyviewer.ui.bugreport.sections.PortBusyText).single().boundsInRoot
        val site = text(com.programmersbox.scrcpyviewer.ui.traces.OpenPerfettoSiteText).single().boundsInRoot
        val own = (text(reveal) + described(reveal)).filter {
            val b = it.boundsInRoot
            it.displayed(window) && b.top >= note.bottom - 0.5f && b.bottom <= site.bottom + 0.5f
        }
        assertTrue(own.isNotEmpty(), "$where: the status's own \"$reveal\" is shown under its note")
    }

    @Test
    fun `Report window - Trace PortBusy status at narrow widths`() {
        val traces = listOf("systrace.pftrace", "old.perfetto-trace").mapIndexed { i, name ->
            com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile("FS/data/misc/perfetto-traces/$name", name, 3_100_000L * (i + 1))
        }
        val data = com.programmersbox.scrcpyviewer.bugreport.sections.TraceData(traces, null)
        val waiting = com.programmersbox.scrcpyviewer.bugreport.trace.TraceLoad.WaitingForTool
        val busy = com.programmersbox.scrcpyviewer.ui.bugreport.sections.PerfettoOpen.PortBusy(
            java.nio.file.Path.of("/tmp/bugreport/systrace.pftrace"),
        )
        val reveal = com.programmersbox.scrcpyviewer.ui.common.revealLabel(com.programmersbox.scrcpyviewer.ui.common.OpenPlatform.current())
        val site = com.programmersbox.scrcpyviewer.ui.traces.OpenPerfettoSiteText
        // Each width is its own scene: the window info is read once.
        for (window in listOf(360, 520)) {
            // Under the open viewer's header, for its own trace.
            reportTraceScene(window, data, held = traces[0], load = waiting, perfetto = busy, perfettoTrace = traces[0]) {
                val where = "PortBusy under the header at $window"
                assertPrimary(site, window, where)
                assertPrimary(reveal, window, where)
                assertRevealInStatus(reveal, window, where)
                assertNoShortTexts(where)
            }
            // Under its card, with no viewer open.
            reportTraceScene(window, data, held = null, load = waiting, perfetto = busy, perfettoTrace = traces[0]) {
                val where = "PortBusy under the card at $window"
                assertPrimary(site, window, where)
                assertPrimary(reveal, window, where)
                assertRevealInStatus(reveal, window, where)
                assertNoShortTexts(where)
            }
        }
    }

    // Bug report raw text window: its own window; Open in default app at every width, the jump list folding to a menu.

    @Test
    fun `Raw text window - Open in default app at every window width`() {
        val dir = kotlin.io.path.createTempDirectory("raw-narrow")
        val file = dir.resolve("bugreport.txt")
        java.nio.file.Files.writeString(file, (1..2000).joinToString("\n") { "11-30 11:40:00.000  1000  1500  1500 I ActivityManager: line $it" })
        val sections = listOf(com.programmersbox.scrcpyviewer.bugreport.Section("SYSTEM LOG", "logcat", 0, 100))
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        try {
            for (window in windows) onEdt {
                val state = com.programmersbox.scrcpyviewer.ui.bugreport.RawTextState("bugreport.txt", scope) {
                    com.programmersbox.scrcpyviewer.ui.bugreport.RawSource(file, sections)
                }
                val d = SceneDriver(ImageComposeScene(window, 640, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true) {
                            Surface {
                                Box(Modifier.width(window.dp).height(640.dp)) {
                                    com.programmersbox.scrcpyviewer.ui.bugreport.RawTextContent(state, onOpenExternally = {})
                                }
                            }
                        }
                    }
                })
                try {
                    var waited = 0
                    while (state.index.value == null && waited++ < 400) {
                        d.frames(2)
                        Thread.sleep(5)
                    }
                    d.framesUntilStill(60)
                    check(d, "Open in default app", window, "Raw text at $window")
                    d.assertPrimary("Find", window, "Raw text at $window")
                } finally {
                    d.scene.close()
                    state.close()
                }
            }
        } finally {
            scope.cancel()
            dir.toFile().deleteRecursively()
        }
    }

    // Settings › Privacy: the switches, the recent events (open) and the ID with its Reset ID button.

    @Test
    fun `Settings - Privacy's Reset ID at every window width`() {
        val recent = listOf(
            com.programmersbox.scrcpyviewer.telemetry.RecentEvent("mirror_started", java.time.Instant.now(), sent = true),
            com.programmersbox.scrcpyviewer.telemetry.RecentEvent("screenshot_taken", java.time.Instant.now(), sent = false),
        )
        val state = SettingsUiState(settings = Settings(), recent = recent, installId = "01234567-89ab-cdef-0123-456789abcdef")
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Privacy), SettingsActions())
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                d.clickText("Show", content)
                check(d, "Reset ID", content, "Privacy at $window")
                d.assertPrimary("not sent", content, "Privacy at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Settings › AI: agent access turned on, with tools connected, a secret name of the user's and some activity.

    @Test
    fun `Settings - AI agent access at every window width`() {
        val agent = com.programmersbox.scrcpyviewer.agent.AgentSettings(
            enabled = true, key = "sv_abcdefghijklmnopqrstuvwxyz3f9a", extraSecretNames = listOf("X-Api-Key"),
        )
        val state = SettingsUiState(
            settings = Settings(agent = agent),
            agent = AgentUiState(
                server = com.programmersbox.scrcpyviewer.agent.ServerState.Listening(50000, fellBack = true),
                sessions = listOf(com.programmersbox.scrcpyviewer.agent.AgentSession("1", "claude-code", java.time.Instant.now(), java.time.Instant.now())),
                activity = listOf(
                    com.programmersbox.scrcpyviewer.agent.ActivityEvent(java.time.Instant.now(), "claude-code", "list_requests", "com.example.shop → 2 requests", false),
                    com.programmersbox.scrcpyviewer.agent.ActivityEvent(java.time.Instant.now(), null, "auth", "Refused (wrong key)", true, count = 3),
                ),
                snippet = "{}",
            ),
        )
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 5000)
            }
            // Tall enough that the whole section is on screen without scrolling.
            val d = SceneDriver(ImageComposeScene(1280, 5000, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(5000.dp)) {
                                SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, AGENT_ACCESS_TITLE, content, "AI at $window")
                for (label in listOf("Add to an AI tool…", "Disconnect all", "Tools set up for 47321 need Update.")) {
                    d.assertPrimary(label, content, "AI at $window")
                }
                d.openAgentTab("Phone", content)
                check(d, "All Logs and bug reports tools", content, "AI › Phone at $window")
                d.openAgentTab("Network", content)
                check(d, "Hide secrets from agents", content, "AI › Network at $window")
                d.openAgentTab("Connection", content)
                check(d, "Apply", content, "AI › Connection at $window")
                d.assertPrimary("New key", content, "AI › Connection at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    /** Opens a Settings › AI tab, found by its description (narrow tabs show only an icon). */
    private fun SceneDriver.openAgentTab(label: String, width: Int) {
        val tab = assertNotNull(
            nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && it.described(label) && it.displayed(width) },
            "no $label tab inside $width",
        )
        tab.config[SemanticsActions.OnClick].action?.invoke()
        framesUntilStill(150)
    }

    // Settings › AI with agent access off: the master switch is the page's primary action.

    @Test
    fun `Settings - AI master switch at every window width`() {
        for (window in windows) onEdt {
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 800)
            }
            val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(800.dp)) {
                                SettingsContent(SettingsUiState(settings = Settings()), UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Ai), SettingsActions())
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                check(d, "Agent access", content, "AI master switch at $window")
                d.assertPrimary(AGENT_ACCESS_TITLE, content, "AI master switch at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // Settings › Tools: every state of the trace processor row, as a scene per window.

    @Test
    fun `Settings - Tools at every window width`() {
        val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
        val path = java.nio.file.Paths.get("/Users/someone/Library/Application Support/Scrcpy Vwr/tools/trace_processor/v59.1/trace_processor_shell")
        val ready = ToolState.Ready(path, "v59.1", build.bytes)
        val old = ToolState.Ready(path, "v58.0", build.bytes)
        // State, the label that must show, and a button to press first (to reach the remove question).
        val states = listOf(
            "Ready" to Triple(ready, "Remove", null),
            "ConfirmRemove" to Triple(ready, "Keep", "Remove"),
            "NotDownloaded" to Triple(ToolState.NotDownloaded, "Download", null),
            "Downloading" to Triple(ToolState.Downloading(4_000_000, build.bytes, 2_000_000), "Cancel", null),
            "Verifying" to Triple(ToolState.Verifying, "Checking…", null),
            "Update" to Triple(ToolState.UpdateAvailable(old, build), "Update to v59.1", null),
            "Offline" to Triple(ToolState.Failed(ToolFailure.Offline), "Try again", null),
            "Mismatch" to Triple(ToolState.Failed(ToolFailure.ChecksumMismatch), "Try again", null),
        )
        for ((name, triple) in states) for (window in windows) onEdt {
            val (toolState, primary, pressFirst) = triple
            val content = window - RAIL
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(window, 2000)
            }
            val state = SettingsUiState(tools = ToolsUiState(toolState, scanned = true, build = build))
            val d = SceneDriver(ImageComposeScene(1280, 2000, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(content.dp).height(2000.dp)) {
                                SettingsContent(state, UpdateUiState(), SettingsNav(selected = SettingsCategoryId.Tools), SettingsActions())
                            }
                        }
                    }
                }
            })
            try {
                d.framesUntilStill(150)
                pressFirst?.let { d.clickText(it, content) }
                check(d, primary, content, "Tools $name at $window")
                check(d, TRACE_PROCESSOR_TITLE, content, "Tools $name at $window")
            } finally {
                d.scene.close()
            }
        }
    }

    // The nav rail.

    private fun railTexts(window: Int): List<String> {
        var out = emptyList<String>()
        onEdt {
            val d = SceneDriver(ImageComposeScene(window, 600, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Rail(TopLevelNavigator(TopLevelRoute.Devices), settingsBadge = false, windowWidth = window.dp)
                    }
                }
            })
            try {
                d.framesUntilStill(60)
                out = d.nodes().filter { it.texts().isNotEmpty() && it.size.width > 0 }.flatMap { it.texts() }
            } finally {
                d.scene.close()
            }
        }
        return out
    }

    @Test
    fun `the rail shows its text labels in a wide window and none in a narrow one`() {
        val labels = listOf("Devices", "Presets", "Actions", "Reports", "Traces", "Settings")
        val wide = railTexts(1000)
        assertTrue(labels.all { it in wide }, "wide: $labels in $wide")
        val narrow = railTexts(360)
        assertTrue(labels.none { it in narrow }, "narrow: none of $labels in $narrow")
    }

    // The mirror sheet's tabs.

    @Test
    fun `Data - Write to device at every sheet width`() {
        for (width in listOf(360, 520, QUICK_ACTIONS_DATABASE_WIDTH.value.toInt(), 700)) onEdt {
            val (controller, _) = com.programmersbox.scrcpyviewer.ui.mirror.database.notesController()
            controller.pick(com.programmersbox.scrcpyviewer.ui.mirror.database.DEBUG_APP)
            controller.setCell(0, 1, com.programmersbox.scrcpyviewer.database.SqlValue.Text("Groceries"))
            val d = sheet(width) {
                com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseTab(controller, motion = false, onShowDebuggableApps = {})
            }
            try {
                check(d, "Write to device", width, "Data at $width")
            } finally {
                d.scene.close()
                controller.close()
            }
        }
    }

    @Test
    fun `Macros - first time and library at every sheet width`() {
        val tree = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String) = com.programmersbox.scrcpyviewer.inspect.ScreenTree(emptyList())
        }
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            val store = com.programmersbox.scrcpyviewer.actions.ActionStore(java.nio.file.Files.createTempDirectory("macros").resolve("actions.json"))
            try {
                val state = com.programmersbox.scrcpyviewer.macros.MacrosState(
                    "s", store, com.programmersbox.scrcpyviewer.actions.macros.MacroRunner({ null }, { _, _ -> "" }),
                    recordSource = {
                        com.programmersbox.scrcpyviewer.macros.RecordSource(
                            kotlinx.coroutines.flow.MutableSharedFlow(), { 1L }, { androidx.compose.ui.unit.IntSize(540, 1170) },
                            { androidx.compose.ui.unit.IntSize(1080, 2340) }, tree, "s", false, false,
                        )
                    },
                    scope = scope,
                )
                for ((label, where) in listOf("Record a macro" to "first time", "Play" to "library", "Import…" to "library")) {
                    if (where == "library") {
                        store.upsert(
                            com.programmersbox.scrcpyviewer.actions.StepsAction(
                                "m", "Log in as the test user and open the cart",
                                steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Key(4)),
                            ),
                        )
                        kotlinx.coroutines.runBlocking {
                            kotlinx.coroutines.withTimeout(5_000) {
                                while (state.screen.value != com.programmersbox.scrcpyviewer.macros.MacrosScreen.Library) kotlinx.coroutines.delay(10)
                            }
                        }
                    }
                    val d = sheet(width) { com.programmersbox.scrcpyviewer.macros.ui.MacrosTab(state, width.dp, motion = false, deviceName = "Pixel 8") }
                    try {
                        d.frames(5)
                        check(d, label, width, "Macros $where at $width")
                    } finally {
                        d.scene.close()
                    }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `Inspect - live layout chip and sheet at every sheet width`() {
        val tree = com.programmersbox.scrcpyviewer.inspect.ScreenTree(emptyList())
        val source = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String) = tree
        }
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            try {
                val fake = com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.FakeLiveControl()
                val live = com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState(fake, scope)
                val state = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState(
                    "s", source, scope, shell = { "Physical density: 480" }, deviceName = { "Pixel 8" }, live = live,
                )
                state.setOn(com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Layout, true)
                live.openSheet()
                kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { while (live.sheet.value == null) kotlinx.coroutines.delay(10) } }
                val offer = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    offer.frames(5)
                    check(offer, "Turn on", width, "Make it live sheet at $width")
                } finally {
                    offer.scene.close()
                }
                fake.state.value = com.programmersbox.scrcpyviewer.inspect.live.LiveState.On(28, 3)
                kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { while (live.sheet.value != null) kotlinx.coroutines.delay(10) } }
                val on = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    on.frames(5)
                    check(on, "Live", width, "Live chip at $width")
                } finally {
                    on.scene.close()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `Inspect - Layout off and on at every sheet width`() {
        val add = com.programmersbox.scrcpyviewer.inspect.ScreenNode(
            "android.widget.Button", "com.trailhead:id/add_to_cart_0", "Add", null,
            com.programmersbox.scrcpyviewer.inspect.Bounds(0, 0, 1080, 120), "com.trailhead",
            true, false, false, false, false, true, false, emptyList(),
        )
        val tree = com.programmersbox.scrcpyviewer.inspect.ScreenTree(listOf(add))
        val source = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String) = tree
        }
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            try {
                val state = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState("s", source, scope, shell = { "Physical density: 480" })
                val off = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    off.frames(5)
                    check(off, "Turn on", width, "Inspect off at $width")
                } finally {
                    off.scene.close()
                }
                state.setOn(com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Layout, true)
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(5_000) {
                        while (state.layout.value !is com.programmersbox.scrcpyviewer.ui.mirror.inspect.LayoutRead.Ready) kotlinx.coroutines.delay(10)
                    }
                }
                state.picked.value = add
                val on = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    on.frames(5)
                    check(on, "Copy selector", width, "Inspect Layout at $width")
                } finally {
                    on.scene.close()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `Inspect - Performance at every sheet width`() {
        val source = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String) = com.programmersbox.scrcpyviewer.inspect.ScreenTree(emptyList())
        }
        val frames = List(48) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.Frame(it.toLong(), if (it % 7 == 0) 24.0 else 9.0, it % 7 == 0) }
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            try {
                // The phone never answers: the reading is set by hand.
                val state = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState("s", source, scope, shell = { kotlinx.coroutines.awaitCancellation() })
                state.segment.value = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Performance
                val off = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    off.frames(5)
                    check(off, "Turn on", width, "Performance off at $width")
                } finally {
                    off.scene.close()
                }
                state.setOn(com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Performance, true)
                state.perf.setReadingForTest(
                    com.programmersbox.scrcpyviewer.ui.mirror.inspect.PerfReading("com.android.settings", 58, 7.5, 18.4, 182, frames, 16.67, noFrameData = false),
                )
                val on = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    on.frames(5)
                    check(on, "Record trace (10 s)", width, "Performance on at $width")
                } finally {
                    on.scene.close()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `Inspect - Accessibility check at every sheet width`() {
        fun node(cls: String, id: String?, text: String?, b: com.programmersbox.scrcpyviewer.inspect.Bounds, kids: List<com.programmersbox.scrcpyviewer.inspect.ScreenNode> = emptyList()) =
            com.programmersbox.scrcpyviewer.inspect.ScreenNode(cls, id, text, null, b, "com.trailhead", id != null, false, false, false, false, true, false, kids)
        val tree = com.programmersbox.scrcpyviewer.inspect.ScreenTree(listOf(node("android.widget.FrameLayout", null, null, com.programmersbox.scrcpyviewer.inspect.Bounds(0, 0, 1080, 2340), listOf(
            node("android.widget.Button", "com.trailhead:id/add_to_cart_0", "Add", com.programmersbox.scrcpyviewer.inspect.Bounds(0, 0, 1080, 120)),
            node("android.widget.ImageButton", "com.trailhead:id/fav_0", null, com.programmersbox.scrcpyviewer.inspect.Bounds(900, 200, 970, 270)),
        ))))
        val source = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String) = tree
        }
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            try {
                val findings = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings()
                val state = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectState("s", source, scope, shell = { "Physical density: 480" }, findings = findings)
                state.segment.value = com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Accessibility
                val off = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    off.frames(5)
                    check(off, "Turn on", width, "Accessibility off at $width")
                } finally {
                    off.scene.close()
                }
                state.setOn(com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTool.Accessibility, true)
                state.a11y.check()
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(5_000) {
                        while (state.a11y.run.value !is com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yRun.Done) kotlinx.coroutines.delay(10)
                    }
                }
                val on = sheet(width) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    on.frames(5)
                    check(on, "Check again", width, "Accessibility check at $width")
                } finally {
                    on.scene.close()
                }
                // An agent's check shows under the user's list, with its Dismiss.
                findings.put("s", "Claude Code", (state.a11y.run.value as com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yRun.Done))
                // Taller than the others: the card sits under the user's whole list, where the real sheet scrolls.
                val agent = sheet(width, height = 1400) { com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectTab(state, width.dp, motion = false, onTap = {}) }
                try {
                    agent.frames(5)
                    check(agent, "Dismiss", width, "Checked by an agent at $width")
                } finally {
                    agent.scene.close()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `Network - Start watching, then Copy as cURL, at every sheet width`() {
        for (width in listOf(360, 520, QUICK_ACTIONS_NETWORK_WIDTH.value.toInt(), 700)) onEdt {
            val rig = com.programmersbox.scrcpyviewer.ui.mirror.network.NetRig()
            try {
                rig.controller.refreshCompanion()
                rig.advance()
                val setup = sheet(width) {
                    com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkSheetTab(rig.controller, width.dp, motion = false)
                }
                try {
                    setup.frames(20)
                    check(setup, "Start watching", width, "Network setup at $width")
                } finally {
                    setup.scene.close()
                }
                rig.watching()
                rig.controller.sheet.selected = 1
                rig.controller.sheet.detailTab = com.programmersbox.scrcpyviewer.ui.mirror.network.DetailTab.Headers
                val watching = sheet(width) {
                    val panes = rememberListDetailPanes().also { it.pushed = true }
                    com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkPanel(
                        rig.controller, rig.controller.sheet, width.dp, motion = false, inWindow = false, panes = panes,
                    )
                }
                try {
                    watching.frames(40)
                    check(watching, "Copy as cURL", width, "Network detail at $width")
                } finally {
                    watching.scene.close()
                }
            } finally {
                rig.close()
            }
        }
    }

    @Test
    fun `Network - All apps keeps its app filter at every sheet width`() {
        for (width in listOf(360, 520, QUICK_ACTIONS_NETWORK_WIDTH.value.toInt(), 700)) onEdt {
            val rig = com.programmersbox.scrcpyviewer.ui.mirror.network.NetRig().watching()
            try {
                rig.controller.requestMode(com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode.All)
                rig.controller.confirmWholePhone()
                rig.advance()
                val all = sheet(width) {
                    com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkSheetTab(rig.controller, width.dp, motion = false)
                }
                try {
                    all.frames(40)
                    check(all, "Apps", width, "Network All apps at $width")
                    all.assertPrimary("Whole phone", width, "Network All apps at $width")
                } finally {
                    all.scene.close()
                }
            } finally {
                rig.close()
            }
        }
    }

    @Test
    fun `Network window - Copy as cURL at every window width, and the sheet's card keeps Watch another app`() {
        for (width in listOf(360, 520, 700, 1000)) onEdt {
            val rig = com.programmersbox.scrcpyviewer.ui.mirror.network.NetRig().watching()
            try {
                val view = rig.controller.popOut()
                view.selected = 1
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(width, 700)
                }
                val window = SceneDriver(
                    ImageComposeScene(width, 700, Density(1f)) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalClipboard provides MatrixClipboard(), LocalWindowInfo provides info) {
                            ScrcpyViewerTheme(ThemeMode.Light) {
                                val panes = rememberListDetailPanes().also { it.pushed = true }
                                com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkPanel(
                                    rig.controller, view, width.dp, motion = false, inWindow = true, panes = panes,
                                )
                            }
                        }
                    },
                )
                try {
                    window.frames(40)
                    check(window, "Copy as cURL", width, "Network window at $width")
                } finally {
                    window.scene.close()
                }
                if (width <= 700) {
                    val card = sheet(width) {
                        com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkSheetTab(rig.controller, width.dp, motion = false)
                    }
                    try {
                        card.frames(20)
                        check(card, "Watch another app", width, "Network card at $width")
                    } finally {
                        card.scene.close()
                    }
                }
            } finally {
                rig.close()
            }
        }
    }

    private fun sheet(width: Int, height: Int = 700, content: @Composable () -> Unit): SceneDriver = SceneDriver(
        ImageComposeScene(700, height, Density(1f)) {
            CompositionLocalProvider(LocalReduceMotion provides true, LocalClipboard provides MatrixClipboard()) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                            Box(Modifier.width(width.dp).height(height.dp)) { WithLogcatWrap { content() } }
                        }
                    }
                }
            }
        },
    ).also { it.frames(40) }

    @Test
    fun `Apps - Reload at every sheet width`() {
        val apps = listOf(DeviceApp("com.android.chrome", "Chrome", false, "131", 677), DeviceApp("com.android.settings", "Settings", true, "14", 34))
        for (width in listOf(280, 340, 400, QUICK_ACTIONS_APPS_WIDTH.value.toInt())) onEdt {
            val d = sheet(width) { AppsTabContent(AppsUiState(apps = apps), enabled = true, onEvent = {}) }
            try {
                check(d, "Reload app list", width, "Apps at $width")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Shell - Run at every sheet width`() {
        for (width in listOf(280, 340, 400, QUICK_ACTIONS_SHELL_WIDTH.value.toInt()).distinct()) onEdt {
            val console = ShellConsole(MatrixRunner(), ShellHistory(), CoroutineScope(Dispatchers.Unconfined), {})
            val d = sheet(width) { ShellTabContent(console, emptyList()) {} }
            try {
                check(d, "Run", width, "Shell at $width")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Files - Pull with a selection at every sheet width`() {
        val files = MatrixFiles().apply {
            dirs["/sdcard"] = Listing.Entries(listOf(DeviceEntry("Download", true, 4096, MATRIX_TIME)))
            dirs["/sdcard/Download"] = Listing.Entries(
                listOf(DeviceEntry(MATRIX_PHOTO, false, 4_300_000, MATRIX_TIME), DeviceEntry("notes.txt", false, 5_400, MATRIX_TIME)),
            )
        }
        for (width in listOf(280, 340, 400, QUICK_ACTIONS_FILES_WIDTH.value.toInt())) onEdt {
            val browser = FilesBrowser(
                "SER", files, FileTransfers(queue = null, pushTarget = "/sdcard/Download/") {}, QuickActionsMemory(),
                AppSettings(Files.createTempDirectory("matrix-files").resolve("settings.json")), "/sdcard/Download",
                CoroutineScope(Dispatchers.Unconfined), {}, enqueue = { emptyList() }, jobs = emptyFlow(),
            )
            val d = sheet(width) { FilesTab(browser, zone = ZoneOffset.UTC, locale = Locale.US, motion = false, isMac = true) }
            try {
                browser.click("notes.txt")
                browser.toggle(MATRIX_PHOTO)
                d.frames(40)
                check(d, "Pull", width, "Files at $width")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Logcat - Pause at every sheet width`() {
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(StandardTestDispatcher(scheduler))
            val source = MatrixSource()
            val controller = LogcatController(source, scope, {}, io = EmptyCoroutineContext)
            val d = sheet(width, 600) { LogcatTab(controller, width.dp, motion = false) }
            try {
                controller.play()
                repeat(3) {
                    scheduler.advanceTimeBy(100)
                    scheduler.runCurrent()
                }
                d.frames(30)
                source.streams.last().trySend(LogcatLine("11-13", "10:00:01.234", 1234, 1250, LogLevel.Warn, "OkHttp", "Sync request failed, will retry"))
                repeat(3) {
                    scheduler.advanceTimeBy(100)
                    scheduler.runCurrent()
                }
                d.framesUntilStill(60)
                check(d, "Pause logcat", width, "Logcat at $width")
            } finally {
                d.scene.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun `Links - Open on device at every sheet width`() {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val links = LinksState(
                "d1", MatrixRunner(), LinkStore(Files.createTempDirectory("links-matrix").resolve("links.json")), { emptyList() }, scope, clock = { 1L },
            ).also {
                it.onEvent(LinksEvent.ToggleDetails)
                it.onEvent(LinksEvent.SetExtra(Extra(ExtraType.String, "source", "qa")))
            }
            val d = SceneDriver(ImageComposeScene(700, 1200, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxHeight()) {
                        CompositionLocalProvider(LocalReduceMotion provides true) {
                            Box(Modifier.width(width.dp).fillMaxHeight()) {
                                LinksTabContent(links, AppsUiState(apps = emptyList()), enabled = true, onEvent = links::onEvent, motion = false, now = { 1L })
                            }
                        }
                    }
                }
            }).also { it.frames(30) }
            try {
                check(d, "Open on device", width, "Links at $width")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Send - Notification's Send at every sheet width`() {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        for (width in listOf(280, 340, 420, 600)) onEdt {
            val send = com.programmersbox.scrcpyviewer.ui.mirror.send.SendState(
                "d1", com.programmersbox.scrcpyviewer.send.SendRunner(MatrixRunner()),
                com.programmersbox.scrcpyviewer.send.SendStore(Files.createTempDirectory("send-matrix").resolve("send.json")), scope, clock = { 1L },
            ).also {
                it.pick(com.programmersbox.scrcpyviewer.ui.mirror.send.SendSegment.Notification)
                it.edit(com.programmersbox.scrcpyviewer.ui.mirror.send.NotificationForm("Order shipped", "Your tent is on its way."))
            }
            val d = SceneDriver(ImageComposeScene(700, 1200, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface(Modifier.fillMaxHeight()) {
                        CompositionLocalProvider(LocalReduceMotion provides true) {
                            Box(Modifier.width(width.dp).fillMaxHeight()) {
                                com.programmersbox.scrcpyviewer.ui.mirror.send.SendTab(send, motion = false) {}
                            }
                        }
                    }
                }
            }).also { it.frames(30) }
            try {
                check(d, "Send", width, "Send at $width")
            } finally {
                d.scene.close()
            }
        }
        scope.cancel()
    }

    @Test
    fun `Send - Broadcast and Activity at every sheet width`() {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        val extra = listOf(Extra(ExtraType.Int, "count", "3"))
        for (segment in listOf(com.programmersbox.scrcpyviewer.ui.mirror.send.SendSegment.Broadcast, com.programmersbox.scrcpyviewer.ui.mirror.send.SendSegment.Activity)) {
            for (width in listOf(280, 340, 420, 600)) onEdt {
                val send = com.programmersbox.scrcpyviewer.ui.mirror.send.SendState(
                    "d1", com.programmersbox.scrcpyviewer.send.SendRunner(MatrixRunner()),
                    com.programmersbox.scrcpyviewer.send.SendStore(Files.createTempDirectory("send-matrix").resolve("send.json")), scope, clock = { 1L },
                ).also {
                    it.pick(segment)
                    it.edit(com.programmersbox.scrcpyviewer.ui.mirror.send.BroadcastForm("com.example.DEBUG_PUSH", "com.example/.PushReceiver", extra))
                    it.edit(com.programmersbox.scrcpyviewer.ui.mirror.send.ActivityForm("com.example/.MainActivity", data = "https://example.com/item/42", extras = extra))
                }
                val d = SceneDriver(ImageComposeScene(700, 1600, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        Surface(Modifier.fillMaxHeight()) {
                            CompositionLocalProvider(LocalReduceMotion provides true) {
                                Box(Modifier.width(width.dp).fillMaxHeight()) {
                                    com.programmersbox.scrcpyviewer.ui.mirror.send.SendTab(send, motion = false, onSave = { _, _ -> }) {}
                                }
                            }
                        }
                    }
                }).also { it.frames(30) }
                try {
                    check(d, "Send", width, "Send $segment at $width")
                    assertTrue(d.text("Key").isNotEmpty() || d.described("Remove extra count").isNotEmpty(), "Send $segment at $width: the extras row shows")
                } finally {
                    d.scene.close()
                }
            }
        }
        scope.cancel()
    }

    @Test
    fun `GIF export - Export is inside a 600 by 500 window with a landscape clip`() = onEdt {
        val tmp = Files.createTempDirectory("gif-matrix")
        val state = GifExportState(tmp.resolve("clip.mp4"), RecordingInfo(18_000, 2340, 1080))
        val d = SceneDriver(ImageComposeScene(600, 500, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface(Modifier.fillMaxSize()) {
                        GifExportContent(
                            state, false, FakeExport().fn, FakeFrames(), onClose = {}, onReveal = {}, say = {},
                            modifier = Modifier.fillMaxSize(), decode = EmptyCoroutineContext,
                        )
                    }
                }
            }
        }).also { it.frames(10) }
        try {
            check(d, "Export", 600, "GIF export")
        } finally {
            d.scene.close()
        }
    }

    // The menu bar popup.

    private val popupDevices = listOf(
        PopupDevice("PIX1", "Pixel 8 Pro", PopupStatus.Mirroring, "device"),
        PopupDevice("TAB2", "Galaxy Tab", PopupStatus.Ready, "device"),
        PopupDevice("LOCK3", "Locked phone", PopupStatus.Unauthorized, "unauthorized"),
    )

    @Test
    fun `Tray popup - Bring to front at its width`() = onEdt {
        val d = sheet(360, 900) {
            TrayPopupContent(TrayPopupUiState(popupDevices, "PIX1"), sendOpen = false, onEvent = {}, modifier = Modifier.width(360.dp))
        }
        try {
            check(d, "Bring to front", 360, "Tray popup")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `each theme style renders the stage`() {
        // Custom runs with the first sample skin (Equalizer), from a repository in a temp dir.
        val dir = kotlin.io.path.createTempDirectory("skins")
        val skins = com.programmersbox.scrcpyviewer.skins.SkinRepository(dir, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)) { emptySet() }
        skins.rescan()
        for (style in ThemeStyle.entries) onEdt {
            val theme = AppTheme(mode = ThemeMode.Light, style = style)
                .withSkin(skins, com.programmersbox.scrcpyviewer.skins.BuiltinSkins.first.value)
            if (style == ThemeStyle.Custom) kotlin.test.assertNotNull(theme.skin, "Equalizer resolves")
            val d = SceneDriver(ImageComposeScene(400, 900, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(theme) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                            TrayPopupContent(TrayPopupUiState(popupDevices, "PIX1"), sendOpen = false, onEvent = {}, modifier = Modifier.width(360.dp))
                        }
                    }
                }
            }).also { it.frames(40) }
            try {
                check(d, "Bring to front", 400, "Tray popup ${style.name}")
            } finally {
                d.scene.close()
            }
        }
    }
}
