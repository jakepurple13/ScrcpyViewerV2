package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.devices.linkDevices
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode

/** A ready phone (or one in [state]) whose info has loaded. */
internal fun phone(serial: String, name: String, tcp: Boolean = false, state: DeviceState = DeviceState.Device) =
    Device(serial, state, "device", name.replace(' ', '_'), null, null, tcp, DeviceInfo(name, "15", 35, serial))

/** [count] phones: two on USB, one on Wi-Fi, an emulator, then more on USB. */
internal fun phones(count: Int): List<Device> {
    val base = listOf(
        phone("R5CX12", "Pixel 8 Pro"),
        phone("R5CX34", "Galaxy A15 5G"),
        phone("192.168.1.7:5555", "moto g play", tcp = true),
        phone("emulator-5554", "sdk gphone64"),
    )
    return (base + (5..count).map { phone("SER$it", "Phone $it") }).take(count)
}

/** The screen's state with [count] phones, all picked. */
internal fun pickedState(count: Int = 4): RunManyUiState {
    val linked = linkDevices(phones(count))
    return RunManyUiState(phones = linked, picks = linked.mapTo(HashSet()) { it.key })
}

/** A scene showing the Run on many screen, its state and the colors it drew with. */
@OptIn(ExperimentalComposeUiApi::class)
internal class RunManyScene(val driver: SceneDriver, val state: MutableState<RunManyUiState>, val width: Int, val height: Int, private val palette: Array<Color>) {
    /** The theme's error color, as the screen drew with it. */
    val error: Color get() = palette[0]
    val primary: Color get() = palette[1]

    fun close() = driver.scene.close()

    fun nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    fun mergedNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        driver.scene.semanticsOwners.forEach { walk(it.rootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    fun texts(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    /** Nodes showing [label] as a text, with a size. */
    fun text(label: String) = nodes().filter { label in texts(it) && it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }

    fun described(label: String) = nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    fun tagged(tag: String): SemanticsNode = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    fun unclipped(node: SemanticsNode) = Rect(node.positionInRoot, node.size.toSize())

    /** Clicks the clickable node that holds [label] (as a text or a description). */
    fun click(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts(this) ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true || children.any { it.has() }
        val node = nodes().last { SemanticsActions.OnClick in it.config && it.has() }
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    /** No text longer than 3 characters squeezed into under 40 px (wrapped or cut mid-word). */
    fun squeezedTexts(): List<Pair<List<String>, Int>> = nodes().filter { node ->
        if (node.size.width !in 1..39 || node.size.height <= 0 || texts(node).none { it.length > 3 }) return@filter false
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
    }.map { texts(it) to it.size.width }
}

/**
 * Lays the screen out offscreen at [width] × [height] (1 px = 1 dp) showing [start]; [onEvent] may change the state.
 * Reduce motion is passed explicitly: CI runners report it on. Call on the Swing thread.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun runManyScene(
    width: Int,
    start: RunManyUiState,
    reduceMotion: Boolean = false,
    height: Int = 800,
    onEvent: RunManyScene.(RunManyEvent) -> Unit = {},
): RunManyScene {
    val state = mutableStateOf(start)
    // Filled while composing, which starts before the scene object exists.
    val palette = arrayOf(Color.Unspecified, Color.Unspecified)
    lateinit var scene: RunManyScene
    val image = ImageComposeScene(width, height, Density(1f)) {
        ScrcpyViewerTheme(ThemeMode.Light) {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                palette[0] = MaterialTheme.colorScheme.error
                palette[1] = MaterialTheme.colorScheme.primary
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        RunManyScreen(state.value, onEvent = { scene.onEvent(it) })
                    }
                }
            }
        }
    }
    scene = RunManyScene(SceneDriver(image), state, width, height, palette)
    return scene
}
