package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorSession
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTimeline
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineModel
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.TraceTimelineView
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Draws a real trace's timeline with a real trace_processor_shell, 1000×700, and saves it as a PNG to look at
 * (`scrcpyviewer.timelinePng`, else the temp folder). Local only: skipped unless `-PtraceProcessor=PATH` and
 * `-PtraceProcessorTrace=PATH` are given.
 */
@OptIn(ExperimentalComposeUiApi::class)
class TraceTimelineRealTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val trace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)

    @Test
    fun drawsTheRealTrace() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && trace != null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = runBlocking { TraceProcessorSession.start(binary!!, trace!!) }
        try {
            val timeline = TraceTimeline(session::query)
            val model = runBlocking {
                TraceTimelineModel(timeline, timeline.bounds(), timeline.cpus(), timeline.tracks(), timeline.hasJank(), scope)
            }
            val out = System.getProperty("scrcpyviewer.timelinePng")?.let(Path::of)
                ?: Path.of(System.getProperty("java.io.tmpdir"), "timeline-real.png")
            onEdt {
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(1000, 700)
                }
                val scene = ImageComposeScene(1000, 700, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                            Surface(Modifier.fillMaxSize()) {
                                Box(Modifier.padding(16.dp)) { TraceTimelineView(model, onOpenInPerfetto = {}, perfetto = true) }
                            }
                        }
                    }
                }
                try {
                    var time = 0L
                    fun frame() = scene.render(16_000_000L * ++time).close()
                    repeat(5) { frame() }
                    // Real queries: wait (in real time) for the CPU lanes to arrive.
                    val deadline = System.nanoTime() + 30_000_000_000L
                    while ((model.frame.value.sched.isEmpty() || model.loading.value) && System.nanoTime() < deadline) {
                        Thread.sleep(50)
                        frame()
                    }
                    repeat(10) { frame() }
                    val frame = model.frame.value
                    println("timeline: ${model.cpus.size} CPUs, ${model.tracks.size} threads, sched ${frame.sched.size}, slices ${frame.slices.size}, jank ${frame.jank.size}")
                    assertTrue(frame.sched.isNotEmpty(), "CPU lanes have slices")
                    scene.render(16_000_000L * ++time).use { image ->
                        val png = image.encodeToData(EncodedImageFormat.PNG) ?: error("no PNG")
                        Files.write(out, png.bytes)
                    }
                    println("timeline PNG: $out")
                } finally {
                    scene.close()
                }
            }
        } finally {
            scope.cancel()
            session.close()
        }
    }
}
