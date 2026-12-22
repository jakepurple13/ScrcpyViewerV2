package com.programmersbox.scrcpyviewer.repro.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.repro.KeptPacket
import com.programmersbox.scrcpyviewer.repro.KeptStream
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The save sheet at 360, 520, 700 and 1000 dp, its Turn on link and its saved card. */
class ReproSaveSheetTest {
    private val snap = ReproSnapshot(
        "S",
        KeptStream(null, listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(10)), 0)), 0, 0),
        null, VideoCodecMeta(1, 1080, 2400), null, emptyList(), 60_000,
    )

    private class Scene(val driver: SceneDriver, val width: Int)

    private fun scene(width: Int, state: ReproSaveState, onTurnOn: () -> Unit = {}, height: Int = 900, onOpen: (Path) -> Unit = {}, block: Scene.() -> Unit) {
        lateinit var s: Scene
        onEdt {
            s = Scene(SceneDriver(ImageComposeScene(width, height, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface {
                            Box(Modifier.size(width.dp, height.dp)) {
                                ReproSaveCard(state, "Pixel 8", onSave = {}, onClose = {}, onTurnOn = onTurnOn, onOpen = onOpen)
                            }
                        }
                    }
                }
            }), width)
            s.driver.frames(60)
        }
        try {
            s.block()
        } finally {
            onEdt { s.driver.scene.close() }
        }
    }

    private fun Scene.nodes(): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            all += n
            n.children.forEach(::walk)
        }
        onEdt { driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) } }
        return all
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.rect() = Rect(positionInRoot, size.toSize())
    private fun Scene.text(label: String) = nodes().firstOrNull { label in it.texts() && it.rect().width > 0f }

    private fun Scene.click(label: String) {
        val at = assertNotNull(text(label), "no $label").rect().center
        onEdt {
            driver.scene.sendPointerEvent(PointerEventType.Move, at)
            driver.scene.sendPointerEvent(PointerEventType.Press, at)
            driver.scene.sendPointerEvent(PointerEventType.Release, at)
            driver.frames(30)
        }
    }

    @Test
    fun everyRowAndSaveFitAtEveryWidth() {
        for (w in listOf(360, 520, 700, 1000)) scene(w, ReproSaveState(snap, ReproSettings(), networkCapturing = true)) {
            for (label in listOf("Screen video", "Taps and keys", "Logcat", "Network requests", "Screenshot", "Device info", "Screen layout", "Bug report", "Save")) {
                val n = assertNotNull(text(label), "$label at $w")
                assertTrue(n.rect().right <= w + 0.5f && n.rect().left >= 0f, "$label inside at $w: ${n.rect()}")
                // "Save" is shorter than 40 px at its natural size; the row labels must not be squeezed under it.
                if (label != "Save") assertTrue(n.rect().width >= 40f, "$label squeezed at $w: ${n.rect()}")
            }
            assertNotNull(text("What happened"), "the note at $w")
        }
    }

    @Test
    fun aShortWindowStillShowsSave() {
        // A landscape phone's mirror window at its 360 dp minimum height: the list gives up room, Save stays inside.
        scene(360, ReproSaveState(snap, ReproSettings(), networkCapturing = true), height = 360) {
            for (label in listOf("What happened", "Save")) {
                val n = assertNotNull(text(label), label).rect()
                assertTrue(n.bottom <= 360f && n.top >= 0f, "$label inside the window: $n")
            }
        }
    }

    @Test
    fun turnOnOpensSettings() {
        var opened = 0
        scene(700, ReproSaveState(snap, ReproSettings(logcat = false), networkCapturing = true), onTurnOn = { opened++ }) {
            click("Turn on")
            assertEquals(1, opened)
        }
    }

    @Test
    fun savedShowsTheFileActions() {
        val state = ReproSaveState(snap, ReproSettings(), networkCapturing = true)
        state.phase = SavePhase.Saved(Path.of("/tmp/repro-Pixel_8-1221-1230.vwrrepro"))
        scene(520, state) {
            for (label in listOf("Open", "Copy path", "Show in folder", "Share")) assertNotNull(text(label), label)
            assertNotNull(text("repro-Pixel_8-1221-1230.vwrrepro"))
        }
    }

    @Test
    fun savedOpens() {
        val state = ReproSaveState(snap, ReproSettings(), networkCapturing = true)
        val file = Path.of("/tmp/repro-Pixel_8-1221-1230.vwrrepro")
        state.phase = SavePhase.Saved(file)
        val opened = mutableListOf<Path>()
        scene(520, state, onOpen = { opened.add(it) }) { click("Open") }
        assertEquals(listOf(file), opened)
    }
}
