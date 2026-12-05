package com.programmersbox.scrcpyviewer.ui.traces.record

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import com.programmersbox.scrcpyviewer.traces.record.RecordState
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.devices.info.TAB_SLIDE
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The record dialog's running states over a real form and jobs (a fake phone), and the running view alone for exact
 * states. One scene per width; reduce motion passed explicitly (CI reports it on).
 */
@OptIn(ExperimentalComposeUiApi::class)
class RecordRunningSceneTest {
    private val tmp: Path = createTempDirectory("record-running")
    private val adb = FakeTraceAdb()
    private val scope = AppScope()
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val jobs = TraceRecordJobs(adb, { s -> DeviceApps(adb, s, { null }, "5.0") }, scope, TracesDir(tmp.resolve("Traces")), settings)
    private val a15 = Device("R5CX12GDWPZ", DeviceState.Device, "device", "Galaxy A15", null, 1, false, DeviceInfo("Galaxy A15", "x", 36))

    @AfterTest
    fun tearDown() {
        jobs.jobs.value.keys.forEach(jobs::cancel)
        adb.pullGate.complete(Unit)
        adb.perfettoGate?.complete(Unit)
        scope.cancel()
        runBlocking { withTimeoutOrNull(5_000) { scope.coroutineContext[Job]!!.join() } }
        tmp.toFile().deleteRecursively()
    }

    private class Ctx(
        val driver: SceneDriver,
        val width: Int,
        val form: RecordFormState,
        val done: List<Path>,
        val closed: List<Unit>,
        val showing: List<String?> = emptyList(),
    )

    private fun scene(width: Int, reduce: Boolean, top: Boolean = false, block: Ctx.() -> Unit) {
        val form = RecordFormState(settings, MutableStateFlow(listOf(a15)), null)
        val done = mutableListOf<Path>()
        val closed = mutableListOf<Unit>()
        val showing = mutableListOf<String?>()
        render(width, reduce, { Ctx(it, width, form, done, closed, showing) }, block, top) {
            RecordTraceCard(
                form, jobs, onClose = { closed.add(Unit) }, onStarted = {}, onDone = { done.add(it) },
                onShowing = { showing.add(it) },
            )
        }
    }

    private fun running(width: Int, state: RecordState, options: TraceRecordOptions = TraceRecordOptions(), block: Ctx.() -> Unit) {
        val form = RecordFormState(settings, MutableStateFlow(listOf(a15)), null)
        render(width, true, { Ctx(it, width, form, emptyList(), emptyList()) }, block) {
            RecordRunning("Galaxy A15", state, options, onStop = {}, onTryAgain = {}, onClose = {})
        }
    }

    private fun render(width: Int, reduce: Boolean, ctx: (SceneDriver) -> Ctx, block: Ctx.() -> Unit, top: Boolean = false, content: @Composable () -> Unit) = onEdt {
        val height = 800
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        val d = SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.fillMaxSize(), contentAlignment = if (top) Alignment.TopCenter else Alignment.Center) { content() }
                    }
                }
            }
        })
        try {
            d.frames(60)
            ctx(d).block()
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

    /** Pumps frames (real time passes: the job runs on its own threads) until [done], or fails after 10 s. */
    private fun Ctx.waitFor(what: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            assertTrue(System.nanoTime() < deadline, "timed out waiting for $what (texts ${nodes().flatMap { it.texts() }})")
            driver.frame()
            Thread.sleep(10)
        }
    }

    @Test
    fun formSlidesToRecording() {
        adb.perfettoGate = CompletableDeferred()
        scene(700, reduce = false) {
            assertEquals(null, tagged(RecordRunningTag), "the form first")
            click(RecordText, frames = 1)
            val xs = mutableListOf<Float>()
            repeat(60) {
                driver.frame()
                tagged(RecordRunningTag)?.let { xs += it.positionInRoot.x }
            }
            val settled = xs.last()
            val slide = TAB_SLIDE.value
            assertTrue(xs.any { it > settled + 0.5f && it < settled + slide - 0.5f }, "slides in from the end: $xs (settled $settled)")
            assertTrue(withText(StopNowText).isNotEmpty(), "Stop now shows")
            assertTrue(withText(RecordText).isEmpty(), "the form left")
        }
        jobs.cancel(a15.serial)
        // Top-aligned, so the form stays put under the cross-fade and its pixels can be compared. A settled pass finds
        // where Stop now lands; the fading pass then reads only that one pixel per frame (whole frames ran out of heap).
        var stopBounds: Rect? = null
        scene(700, reduce = true, top = true) {
            click(RecordText)
            stopBounds = assertNotNull(withText(StopNowText).firstOrNull()).bounds()
        }
        jobs.cancel(a15.serial)
        val stop = assertNotNull(stopBounds)
        val x = (stop.left - 12f).toInt() // in the button's padding, left of its text
        val y = stop.center.y.toInt()
        scene(700, reduce = true, top = true) {
            val from = driver.pixel(x, y)
            click(RecordText, frames = 0)
            val mids = List(20) { driver.pixel(x, y) }
            val first = assertNotNull(tagged(RecordRunningTag), "the running view at once").positionInRoot.x
            driver.frames(60)
            assertEquals(first, assertNotNull(tagged(RecordRunningTag)).positionInRoot.x, "no slide under reduce motion")
            assertEquals(stop, assertNotNull(withText(StopNowText).firstOrNull()).bounds(), "Stop now where the settled pass found it")
            // The view's opacity, read at a point inside Stop now: how far each frame's pixel has gone from the form's
            // pixel there toward the settled one, on the channel that differs most.
            val to = driver.pixel(x, y)
            val channels = listOf<(androidx.compose.ui.graphics.Color) -> Float>({ it.red }, { it.green }, { it.blue })
            val ch = channels.maxBy { kotlin.math.abs(it(to) - it(from)) }
            assertTrue(kotlin.math.abs(ch(to) - ch(from)) > 0.2f, "the form and Stop now differ there: $from vs $to")
            val alphas = mids.map { (ch(it) - ch(from)) / (ch(to) - ch(from)) }
            assertTrue(alphas.any { it > 0.05f && it < 0.95f }, "fades in: $alphas")
            assertEquals(1f, alphas.last(), 0.02f, "then fully shown")
        }
    }

    @Test
    fun stopNowCallsStop() {
        scene(700, reduce = true) {
            click(RecordText)
            waitFor("perfetto running") { adb.polls() > 0 }
            assertEquals(0, adb.terms())
            click(StopNowText)
            waitFor("kill -TERM") { adb.terms() > 0 }
            // The job's own state, not the "Copying from phone" text: that is also a step label, shown all along. The
            // pull waits on the gate, so the job stays Copying until the view has drawn it.
            waitFor("Copying from phone") { jobs.jobs.value[a15.serial]?.state is RecordState.Copying }
            driver.frames(2)
            adb.pullGate.complete(Unit)
            // From Copying to Done the running view holds: it never slides back to the form before the dialog closes.
            waitFor("onDone") {
                assertTrue(tagged(RecordRunningTag) != null && withText(RecordText).isEmpty(), "the running view holds")
                done.isNotEmpty()
            }
            driver.frames(60)
            assertTrue(tagged(RecordRunningTag) != null && withText(RecordText).isEmpty(), "still held after Done")
            assertTrue(Files.exists(done.single()), "the trace is saved: ${done.single()}")
            assertEquals(a15.serial, showing.last(), "tells the owner which phone it shows")
        }
    }

    @Test
    fun copyingShowsBytes() {
        running(700, RecordState.Copying(1_200_000, 3_400_000)) {
            assertTrue(withText(CopyingTitle).isNotEmpty())
            assertTrue(withText("1.2 MB of 3.4 MB").isNotEmpty(), "bytes of total: ${nodes().flatMap { it.texts() }}")
            assertTrue(withText(StopNowText).isEmpty(), "nothing to stop while copying")
        }
        running(700, RecordState.Recording(7_000, 10_000, null)) {
            assertTrue(withText("0:07").isNotEmpty())
            assertTrue(withText("of 0:10").isNotEmpty())
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("Buffer") } }, "no buffer row without a reading")
        }
        running(700, RecordState.Recording(7_000, 600_000, null), TraceRecordOptions(length = TraceLength.UntilStop)) {
            assertTrue(withText("0:07").isNotEmpty())
            assertTrue(nodes().none { n -> n.texts().any { it.startsWith("of ") } }, "Until I stop shows no total")
        }
        assertEquals("Recording 0:07 / 0:10", recordStepText(RecordState.Recording(7_000, 10_000, null), TraceRecordOptions()))
        assertEquals("Recording 0:07", recordStepText(RecordState.Recording(7_000, 600_000, null), TraceRecordOptions(length = TraceLength.UntilStop)))
        assertEquals("Copying 1.2 MB of 3.4 MB", recordStepText(RecordState.Copying(1_200_000, 3_400_000), TraceRecordOptions()))
        assertEquals("Opening", recordStepText(RecordState.Opening, TraceRecordOptions()))
    }

    @Test
    fun failedOffersTryAgainWithSameOptions() {
        adb.startOutput = "perfetto: traced not running\n"
        scene(700, reduce = true) {
            click("Memory")
            click(RecordText)
            waitFor("Try again") { withText(TryAgainText).isNotEmpty() }
            assertTrue(withText("The phone couldn't start the trace: perfetto: traced not running").isNotEmpty(), "the message")
            click(TryAgainText)
            assertTrue(withText(RecordText).isNotEmpty(), "back to the form")
            assertTrue(withText(TryAgainText).isEmpty())
            assertEquals(TracePreset.Memory, form.options.value.preset, "the same options")
            assertTrue(done.isEmpty())
        }
    }

    @Test
    fun reopenShowsRunning() {
        adb.perfettoGate = CompletableDeferred()
        assertEquals(TraceRecordJobs.StartResult.Started, jobs.start(a15, TraceRecordOptions(length = TraceLength.UntilStop)))
        val name = assertNotNull(jobs.jobs.value[a15.serial]).deviceName
        scene(700, reduce = true) {
            assertTrue(withText(StopNowText).isNotEmpty(), "the running view")
            assertTrue(withText(RecordText).isEmpty(), "not the form")
            assertTrue(withText(recordingOnText(name)).isNotEmpty())
        }
        assertTrue(a15.serial in jobs.jobs.value, "closing the dialog leaves the job running")
    }

    @Test
    fun runningFitsEveryWidth() {
        adb.perfettoGate = CompletableDeferred()
        jobs.start(a15, TraceRecordOptions())
        for (w in listOf(360, 520, 700, 1000)) scene(w, reduce = true) {
            val stop = assertNotNull(withText(StopNowText).firstOrNull(), "$w: Stop now")
            assertTrue(stop.bounds().left >= -0.5f && stop.bounds().right <= w + 0.5f, "$w: Stop now inside: ${stop.bounds()}")
            assertNoShortTexts("running at $w")
        }
        for (w in listOf(360, 1000)) running(w, RecordState.Failed("Galaxy A15 disconnected. The trace stopped.")) {
            val again = assertNotNull(withText(TryAgainText).firstOrNull(), "$w: Try again")
            assertTrue(again.bounds().right <= w + 0.5f)
            assertNoShortTexts("failed at $w")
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
