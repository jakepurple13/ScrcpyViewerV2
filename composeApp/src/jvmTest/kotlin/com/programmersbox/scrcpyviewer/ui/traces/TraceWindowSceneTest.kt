package com.programmersbox.scrcpyviewer.ui.traces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceInfo
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.traces.TraceEntry
import com.programmersbox.scrcpyviewer.traces.TraceGroup
import java.nio.file.Path
import java.time.Instant
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A trace window's content over a real library and sessions whose tool is not downloaded (the trace waits on the
 * Ask card). One scene per width; reduce motion passed explicitly (CI reports it on).
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceWindowSceneTest {
    private val f = TracesFixture().standard()
    private val height = 700

    init {
        f.reload()
    }

    @AfterTest
    fun tearDown() = f.close()

    private class Ctx(val driver: SceneDriver, val width: Int, val closes: () -> Int, val show: (Boolean) -> Unit)

    private fun scene(width: Int, key: TraceKey, block: Ctx.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        var closes = 0
        var showing by mutableStateOf(true)
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(height.dp)) {
                            if (showing) {
                                TraceWindowContent(
                                    key = key,
                                    entry = f.library.entries.value.firstOrNull { it.key == key },
                                    sessions = f.sessions,
                                    library = f.library,
                                    tool = f.tool,
                                    onClose = { closes++ },
                                )
                            }
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            Ctx(d, width, { closes }) { showing = it }.block()
        } finally {
            d.scene.close()
        }
    }

    private fun Ctx.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.shown(width: Int) = bounds().let { it.width > 0f && it.height > 0f && it.left >= -0.5f && it.right <= width + 0.5f } &&
        boundsInRoot.width > 0f && boundsInRoot.height > 0f

    private fun Ctx.labelled(label: String) = nodes().filter { (label in it.texts() || label in it.described()) && it.shown(width) }

    private fun Ctx.click(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts() || label in described() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no \"$label\" to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        driver.frames(60)
    }

    private fun Ctx.assertNoShortTexts(where: String) {
        val squeezed = nodes().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun windowTitleAndNoOpenInNewWindow() {
        assertEquals("a15-startup · Trace", traceWindowTitle("a15-startup", null))
        assertEquals("a15-startup · Pixel 8 · Trace", traceWindowTitle("a15-startup", "Pixel 8"))
        val key = f.key("a15-startup")
        for (width in listOf(360, 520, 700, 1000)) scene(width, key) {
            assertTrue(labelled("a15-startup").isNotEmpty(), "the name in the header at $width")
            assertTrue(labelled(OpenInPerfettoText).isNotEmpty(), "Open in Perfetto UI inside the window at $width")
            assertTrue(labelled(TraceMenuText).isNotEmpty(), "the ⋮ menu inside the window at $width")
            assertTrue(nodes().none { OpenInNewWindowText in it.texts() || OpenInNewWindowText in it.described() }, "no Open in new window at $width")
            assertNoShortTexts("trace window at $width")
        }
    }

    @Test
    fun windowTitleHasDevice() {
        assertEquals("Login jank · Pixel 8 · Trace", traceWindowTitle("Login jank", "Pixel 8"))
        // Not repeated when the (unrenamed) name already starts with it.
        assertEquals("Pixel 8 · Scrolling and frames · Trace", traceWindowTitle("Pixel 8 · Scrolling and frames", "Pixel 8"))
        assertEquals("Login jank · Trace", traceWindowTitle("Login jank", null))
        val entry = TraceEntry(
            TraceKey.File(Path.of("/t/a.perfetto-trace")), TraceGroup.Recorded, "Login jank", "Pixel 8 · 10 s · 1.2 MB",
            Instant.EPOCH, 1, device = "Pixel 8",
        )
        assertEquals("Pixel 8", traceHeader(entry.key, entry).device)
        assertEquals(null, traceHeader(entry.key, null).device)
    }

    @Test
    fun traceInfoShowsSidecarDevice() {
        val info = TraceInfo(
            device = "samsung SM-A156U1", build = null, sdk = 36, recordedAt = null, durationNs = 1_000_000_000,
            traceBytes = null, bufferUsedPct = null, droppedEvents = 0, overruns = 0, ftraceErrors = 0, config = null,
            processorVersion = "v50",
        )
        val key = TraceKey.File(Path.of("/t/a.perfetto-trace"))
        fun device(recorded: String?) = infoRows(info, emptySet(), key, 10, recorded).first.toMap().getValue("Device")
        assertEquals("Galaxy A15", device("Galaxy A15"))
        assertEquals("samsung SM-A156U1", device(null))
        assertEquals(NotRecordedText, infoRows(info.copy(device = null), emptySet(), key, 10, null).first.toMap().getValue("Device"))
    }

    @Test
    fun closeTraceClosesWindow() {
        scene(700, f.key("a15-startup")) {
            click(TraceMenuText)
            click(CloseTraceText)
            assertEquals(1, closes())
        }
    }

    /** Review Focus 3: the panel and a window on one trace share one session; the window lets go only of its own. */
    @Test
    fun windowReleasesOnClose() {
        val key = f.key("a15-startup")
        val panel = f.sessions.acquire(key) { f.library.resolve(key) }
        try {
            scene(700, key) {
                assertEquals(setOf(key), f.sessions.loaded.value, "one session for the panel and the window")
                show(false)
                driver.frames(10)
                assertEquals(setOf(key), f.sessions.loaded.value, "closing the window leaves the panel's trace loaded")
                panel.release()
                assertTrue(f.sessions.loaded.value.isEmpty(), "the panel's release ends it")
            }
        } finally {
            panel.release()
        }
    }

    @Test
    fun windowAloneReleasesItsTrace() {
        val key = f.key("pixel-scroll")
        scene(700, key) {
            assertEquals(setOf(key), f.sessions.loaded.value)
            show(false)
            driver.frames(10)
            assertTrue(f.sessions.loaded.value.isEmpty(), "the window's trace ends with it")
        }
    }
}
