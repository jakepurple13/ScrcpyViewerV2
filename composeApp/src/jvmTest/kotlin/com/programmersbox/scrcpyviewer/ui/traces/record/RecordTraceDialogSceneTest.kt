package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.traces.record.FakeTraceAdb
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.traces.record.buildTraceConfig
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The record dialog's card over a real form and jobs (a fake phone). One scene per width; reduce motion passed
 * explicitly (CI reports it on).
 */
@OptIn(ExperimentalComposeUiApi::class)
class RecordTraceDialogSceneTest {
    private val tmp: Path = createTempDirectory("record-dialog")
    private val adb = FakeTraceAdb()
    private val scope = AppScope()
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val jobs = TraceRecordJobs(adb, { s -> DeviceApps(adb, s, { null }, "5.0") }, scope, TracesDir(tmp.resolve("Traces")), settings)

    private fun phone(serial: String, sdk: Int, model: String) =
        Device(serial, DeviceState.Device, "device", model, null, 1, false, DeviceInfo(model, "x", sdk))

    private val a15 = phone("R5CX12GDWPZ", 36, "Galaxy A15")
    private val android11 = phone("ANDROID11", 30, "Pixel 4a")
    private val android9 = phone("ANDROID9", 28, "Moto G7")
    private val old = phone("OLD8", 27, "Nexus 5X")

    @AfterTest
    fun tearDown() {
        jobs.jobs.value.keys.forEach(jobs::cancel)
        adb.pullGate.complete(Unit)
        adb.perfettoGate?.complete(Unit)
        scope.cancel()
        runBlocking { withTimeoutOrNull(5_000) { scope.coroutineContext[Job]!!.join() } }
        tmp.toFile().deleteRecursively()
    }

    private class Ctx(val driver: SceneDriver, val width: Int, val form: RecordFormState, val started: List<String>)

    private fun scene(width: Int, reduce: Boolean, devices: List<Device> = listOf(a15), block: Ctx.() -> Unit) = onEdt {
        val height = 800
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val form = RecordFormState(settings, MutableStateFlow(devices), null)
        val started = mutableListOf<String>()
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            RecordTraceCard(form, jobs, onClose = {}, onStarted = { started += it })
                        }
                    }
                }
            }
        })
        try {
            d.frames(60)
            Ctx(d, width, form, started).block()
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
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())
    private fun Ctx.withText(label: String) = nodes().filter { label in it.texts() && it.bounds().height > 0f }
    private fun Ctx.tagged(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun Ctx.click(label: String, frames: Int = 60) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no \"$label\" to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        driver.frames(frames)
    }

    /** The chip for [tab] in "You'll get these tabs": its state description says lit or dimmed. */
    private fun Ctx.chipState(tab: String): String? {
        fun SemanticsNode.has(): Boolean = tab in texts() || children.any { it.has() }
        val chip = assertNotNull(nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.StateDescription) != null && it.has() }, "no $tab chip")
        return chip.config.getOrNull(SemanticsProperties.StateDescription)
    }

    @Test
    fun coldStartShowsOnlyForAppStartup() {
        scene(700, reduce = false) {
            assertEquals(null, tagged(ColdStartTag), "no cold start outside App startup")
            click("App startup", frames = 3)
            val mid = assertNotNull(tagged(ColdStartTag), "cold start shows").size.height
            driver.frames(60)
            val full = assertNotNull(tagged(ColdStartTag)).size.height
            assertTrue(mid in 1 until full, "expanding: $mid strictly between 0 and $full")
            assertTrue(withText(ColdStartText).isNotEmpty(), "the cold start option")
            click("Scrolling and frames")
            assertEquals(null, tagged(ColdStartTag), "gone again after the collapse")
        }
        scene(700, reduce = true) {
            click("App startup", frames = 1)
            val first = assertNotNull(tagged(ColdStartTag), "cold start shows").size.height
            driver.frames(60)
            assertEquals(first, assertNotNull(tagged(ColdStartTag)).size.height, "snaps under reduce motion")
            assertTrue(first > 0)
        }
    }

    @Test
    fun advancedCollapsedByDefault() {
        scene(1000, reduce = true) {
            assertTrue(withText("Scheduling and thread states").isEmpty(), "the checklist starts hidden")
            assertTrue(withText(AdvancedText).isNotEmpty())
            click(AdvancedText)
            assertTrue(withText("Scheduling and thread states").isNotEmpty(), "the checklist after opening Advanced")
            assertTrue(withText("Buffer").isNotEmpty(), "the buffer size")
        }
    }

    @Test
    fun configTextMatchesBuilder() {
        scene(1000, reduce = true) {
            assertTrue(withText(buildTraceConfig(TraceRecordOptions(), 36)).isNotEmpty(), "the default config")
            click("Memory")
            val memory = form.options.value
            assertTrue(withText(buildTraceConfig(memory, 36)).isNotEmpty(), "the Memory config")
        }
    }

    @Test
    fun youllGetDimsUnfedTabs() {
        scene(1000, reduce = true) {
            assertEquals(TabLit, chipState("Frames"))
            assertEquals(TabDimmed, chipState("Power"))
            click("Battery and power")
            assertEquals(TabLit, chipState("Power"))
            assertEquals(TabDimmed, chipState("Frames"))
        }
    }

    @Test
    fun frameTimelineDisabledOnAndroid11() {
        scene(1000, reduce = true, devices = listOf(android11)) {
            click(AdvancedText)
            fun SemanticsNode.has(): Boolean = "Frame timeline" in texts() || children.any { it.has() }
            val row = assertNotNull(nodes().lastOrNull { SemanticsProperties.ToggleableState in it.config && it.has() }, "the Frame timeline row")
            assertTrue(SemanticsProperties.Disabled in row.config, "Frame timeline is disabled on Android 11")
            assertTrue(withText("Needs Android 12 or newer").isNotEmpty(), "with its reason")
            assertEquals(TabDimmed, chipState("Frames"), "no Frames tab from it")
            assertTrue(TraceSource.FrameTimeline in form.options.value.sources, "the preset keeps it ticked")
        }
    }

    @Test
    fun recordStartsAndRemembers() {
        scene(700, reduce = true) {
            click("Memory")
            adb.perfettoGate = kotlinx.coroutines.CompletableDeferred()
            assertEquals(null, settings.settings.value.lastTraceRecord)
            click(RecordText)
            assertEquals(listOf(a15.serial), started)
            assertEquals(form.options.value, settings.settings.value.lastTraceRecord)
            // perfetto is held at its start, so the job is still listed.
            assertEquals(form.options.value, jobs.jobs.value[a15.serial]?.options, "the job started with the form's options")
        }
    }

    @Test
    fun oldPhoneDisabledInMenu() {
        scene(1000, reduce = true, devices = listOf(a15, old)) {
            click("Galaxy A15 · Android x")
            fun SemanticsNode.has(text: String): Boolean = text in texts() || children.any { it.has(text) }
            val item = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has("Nexus 5X · Android x") }, "the old phone is listed")
            assertTrue(SemanticsProperties.Disabled in item.config, "the old phone can't be picked")
            assertTrue(item.has("Needs Android 9 or newer"), "with its reason")
        }
    }

    @Test
    fun android9CheckboxSetsEnableTraced() {
        scene(1000, reduce = true, devices = listOf(android9)) {
            assertTrue(form.enableTraced.value)
            click(TurnOnTracingText)
            assertEquals(false, form.enableTraced.value)
            click(TurnOnTracingText)
            assertEquals(true, form.enableTraced.value)
        }
    }

    @Test
    fun lengthChipsShowAllAndWrap() {
        val labels = TraceLength.entries.map { it.label }
        scene(1000, reduce = true) {
            val tops = labels.map { l ->
                val n = assertNotNull(withText(l).firstOrNull(), "$l shows at 1000")
                assertTrue(n.bounds().width > 0f && n.bounds().right <= width + 0.5f, "$l inside the window")
                n.bounds().top
            }
            assertEquals(1, tops.distinct().size, "one row at 1000: $tops")
        }
        scene(360, reduce = true) {
            val tops = labels.map { l -> assertNotNull(withText(l).firstOrNull(), "$l shows at 360").bounds().top }
            assertTrue(tops.distinct().size > 1, "the chips wrap at 360: $tops")
            assertNoShortTexts("Length at 360")
        }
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
}
