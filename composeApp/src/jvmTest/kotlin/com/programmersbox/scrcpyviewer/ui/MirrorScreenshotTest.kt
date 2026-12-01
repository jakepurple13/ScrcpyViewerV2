package com.programmersbox.scrcpyviewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.actions.Variable
import com.programmersbox.scrcpyviewer.actions.VariableKind
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellEvent
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.ui.mirror.SheetTab
import com.programmersbox.scrcpyviewer.ui.mirror.SheetWidths
import com.programmersbox.scrcpyviewer.ui.mirror.ShellConsole
import com.programmersbox.scrcpyviewer.ui.mirror.ShellHistory
import com.programmersbox.scrcpyviewer.ui.mirror.ShellTabContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import com.programmersbox.scrcpyviewer.ui.mirror.PendingRun
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.mirror.ClickIndicator
import com.programmersbox.scrcpyviewer.ui.mirror.DisplayOrientation
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorContent
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorUiState
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsUiState
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsPanel
import com.programmersbox.scrcpyviewer.ui.mirror.QUICK_ACTIONS_LOGCAT_WIDTH
import com.programmersbox.scrcpyviewer.ui.mirror.QUICK_ACTIONS_WIDTH
import com.programmersbox.scrcpyviewer.ui.mirror.QuickToggle
import com.programmersbox.scrcpyviewer.ui.mirror.TopStrip
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeLayout
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeMenu
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeState
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowCandidate
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowRole
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.SendInputMenu
import com.programmersbox.scrcpyviewer.ui.mirror.follow.followGlow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import com.programmersbox.scrcpyviewer.ui.mirror.dropHint
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.window.AppTitleBarScope
import com.programmersbox.scrcpyviewer.ui.window.WindowChrome
import org.jetbrains.skia.Bitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint
import org.jetbrains.skia.TextLine
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.programmersbox.scrcpyviewer.apps.AppFilter
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.ui.mirror.AppsUiState
import com.programmersbox.scrcpyviewer.files.DeviceEntry
import com.programmersbox.scrcpyviewer.files.DeviceFiles
import com.programmersbox.scrcpyviewer.files.DeviceSpace
import com.programmersbox.scrcpyviewer.files.JobState
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.TransferJob
import com.programmersbox.scrcpyviewer.files.TransferKind
import com.programmersbox.scrcpyviewer.files.TransferRequest
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.mirror.FileTransfers
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsMemory
import com.programmersbox.scrcpyviewer.ui.mirror.files.FilesBrowser
import com.programmersbox.scrcpyviewer.ui.mirror.files.FilesTab
import com.programmersbox.scrcpyviewer.ui.mirror.files.ComposeDragOutStarter
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotThumbnail
import com.programmersbox.scrcpyviewer.ui.mirror.shots.ScreenshotThumbnailState
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.cancel
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatSource
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatTab
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.WithLogcatWrap
import java.nio.file.Files
import java.nio.file.Paths
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/** The custom title bar's scope, without a window to mark regions in. */
private object CustomBarScope : AppTitleBarScope {
    override val chrome get() = WindowChrome.Custom
    override fun Modifier.interactive(key: String): Modifier = this
}

/** Excluded from the default `jvmTest` run; run with `./gradlew :composeApp:jvmTest -Pscreenshots`. */
class MirrorScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots")

    /** A lock-screen-like 1344x2992 frame. */
    private fun syntheticFrame(): VideoFrame {
        val w = 1344
        val h = 2992
        val bitmap = Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)) }
        // Vertical teal-to-navy gradient, written as BGRA pixels.
        val pixels = ByteArray(w * h * 4)
        for (y in 0 until h) {
            val t = y.toFloat() / h
            val r = (0x12 + (0x05 - 0x12) * t).toInt()
            val g = (0x40 + (0x0D - 0x40) * t).toInt()
            val b = (0x3F + (0x14 - 0x3F) * t).toInt()
            for (x in 0 until w) {
                val i = (y * w + x) * 4
                pixels[i] = b.toByte(); pixels[i + 1] = g.toByte(); pixels[i + 2] = r.toByte(); pixels[i + 3] = -1
            }
        }
        bitmap.installPixels(pixels)
        val canvas = Canvas(bitmap)
        val white = Paint().apply { color = 0xFFE6F2F1.toInt() }
        canvas.drawTextLine(TextLine.make("9:41", Font(null, 260f)), 100f, 520f, white)
        canvas.drawTextLine(TextLine.make("Friday, October 23", Font(null, 64f)), 110f, 640f, white)
        val icon = Paint().apply { color = 0x29FFFFFF }
        for (row in 0 until 2) for (col in 0 until 4) {
            canvas.drawCircle(220f + col * 300f, 2300f + row * 300f, 110f, icon)
        }
        return VideoFrame.of(bitmap)
    }

    private val state = MirrorUiState(
        model = "Pixel 8 Pro",
        details = "Android 15 · USB",
        status = SessionStatus.Running,
        frameSize = IntSize(1344, 2992),
        maxSize = 1920,
        codec = "H.264",
        bitRate = "8 Mbps",
        fps = 59.8,
        fittedScale = 0.37f,
        command = "scrcpy -s 39121FDJH004AB --max-size=1920",
    )

    private fun render(name: String, mode: ThemeMode, state: MirrorUiState = this.state, clickIndicator: ClickIndicator? = null, width: Int = 1280, height: Int = 800, showTopStrip: Boolean = true, settleMillis: Long = 0, shellConsole: ShellConsole? = null, theme: AppTheme = AppTheme(mode)) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        renderToPng(width, height, out, settleMillis) {
            ScrcpyViewerTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    MirrorContent(
                        state, frame, {}, {}, {}, {}, {}, {}, clickIndicator = clickIndicator, showTopStrip = showTopStrip,
                        shellConsole = shellConsole,
                    )
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    /**
     * The markup editor's window content at [width] x [height], with a pen stroke, an arrow, a box and a pixelated
     * line, drawn with the pointer unless not [draw] (the scene's frames are virtual, so the animations settle).
     * [confirm] shows the discard prompt.
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun renderEditor(
        name: String,
        mode: ThemeMode,
        width: Int = com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.EDITOR_TOOLBAR_WIDTH,
        height: Int = 980,
        confirm: Boolean = false,
        draw: Boolean = true,
    ) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        val timers = CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher())
        val thumbnail = ScreenshotThumbnailState(timers, clock = { 0L })
        val bitmap = checkNotNull(com.programmersbox.scrcpyviewer.media.Screenshot.copyLatest { frame.value })
        val shot = checkNotNull(thumbnail.keep(Paths.get("/tmp/Pixel 8 Pro.png"), bitmap, thumbnail.begin()))
        var editor: com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.MarkupEditorState? = null
        val scene = androidx.compose.ui.ImageComposeScene(width, height, androidx.compose.ui.unit.Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode)) {
                val s = com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.rememberMarkupEditorState(shot)
                editor = s
                com.programmersbox.scrcpyviewer.ui.mirror.shots.markup.MarkupEditorContent(
                    shot, motion = true, onCopy = { _, _ -> true }, onSave = { _, _ -> true }, onClose = {},
                    leases = thumbnail, modifier = Modifier.fillMaxSize(), state = s,
                )
            }
        }
        try {
            val d = SceneDriver(scene)
            d.frames(40)
            fun nodes(): List<androidx.compose.ui.semantics.SemanticsNode> {
                val all = mutableListOf<androidx.compose.ui.semantics.SemanticsNode>()
                fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
                    all += n
                    n.children.forEach(::walk)
                }
                scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                return all
            }
            fun described(label: String) = nodes().last {
                it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.contains(label) == true
            }
            fun press(at: Offset) {
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
            }
            fun release(at: Offset) {
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                d.frames(2)
            }
            fun click(label: String) {
                val at = described(label).boundsInRoot.center
                press(at)
                release(at)
            }
            val c = described("Screenshot").boundsInRoot
            fun at(x: Float, y: Float) = Offset(c.left + c.width * x, c.top + c.height * y)
            fun drag(points: List<Offset>) {
                press(points.first())
                d.frame()
                points.drop(1).forEach {
                    scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, it, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
                    d.frame()
                }
                release(points.last())
            }
            if (draw) {
            // Pixelate the date, box the clock, an arrow at it in yellow, and a pen loop around an icon in blue.
            click("Pixelate")
            drag(listOf(at(0.06f, 0.18f), at(0.62f, 0.23f)))
            click("Box")
            drag(listOf(at(0.05f, 0.08f), at(0.55f, 0.19f)))
            click("Arrow")
            click("Yellow")
            drag(listOf(at(0.85f, 0.45f), at(0.6f, 0.2f)))
            click("Circle")
            click("Red")
            drag(listOf(at(0.55f, 0.5f), at(0.7f, 0.56f), at(0.9f, 0.62f)))
            click("Pen")
            click("Blue")
            drag((0..24).map { i ->
                val a = i / 24f * 2 * Math.PI
                at(0.165f + 0.11f * kotlin.math.cos(a).toFloat(), 0.77f + 0.05f * kotlin.math.sin(a).toFloat())
            })
            }
            // Pointer off the tools, so no tooltip shows.
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at(0.5f, 0.6f), type = androidx.compose.ui.input.pointer.PointerType.Mouse)
            if (confirm) checkNotNull(editor).requestClose()
            d.frames(60)
            val image = scene.render(10_000_000_000L)
            val data = checkNotNull(image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG))
            Files.createDirectories(out.parent)
            Files.write(out, data.bytes)
        } finally {
            scene.close()
            thumbnail.dispose()
            timers.cancel()
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `mirror screenshot markup editor`() = onEdt {
        renderEditor("mirror-markup-editor-light.png", ThemeMode.Light)
        renderEditor("mirror-markup-editor-dark.png", ThemeMode.Dark)
        renderEditor("mirror-markup-editor-discard-light.png", ThemeMode.Light, confirm = true)
        renderEditor("mirror-markup-editor-small-dark.png", ThemeMode.Dark, width = 360, height = 420, draw = false)
    }

    /** The window after a toolbar screenshot: the thumbnail in the video area's corner, its ring two thirds full. */
    private fun renderThumbnail(name: String, mode: ThemeMode, copied: Boolean = false, edited: Boolean = false, editing: Boolean = false) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        val timers = CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher()) // never advanced: nothing expires
        var now = 0L
        val thumbnail = ScreenshotThumbnailState(timers, clock = { now })
        val bitmap = checkNotNull(com.programmersbox.scrcpyviewer.media.Screenshot.copyLatest { frame.value })
        if (edited) {
            thumbnail.showEdited(Paths.get("/tmp/Pixel 8 Pro-edited.png"), bitmap, Paths.get("/tmp/Pixel 8 Pro.png"))
        } else {
            thumbnail.show(Paths.get("/tmp/Pixel 8 Pro.png"), bitmap)
        }
        if (copied) thumbnail.markCopied()
        now = 2_000
        if (editing) thumbnail.editing(thumbnail.shown.value)
        try {
            renderToPng(1280, 800, out, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        MirrorContent(
                            state, frame, {}, {}, {}, {}, {}, {}, showTopStrip = false,
                            stageOverlay = {
                                ScreenshotThumbnail(
                                    thumbnail, motion = true, onCopy = { true }, onReveal = {}, onOpen = {},
                                    dragStarter = ComposeDragOutStarter(),
                                    modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd),
                                )
                            },
                        )
                    }
                }
            }
        } finally {
            thumbnail.dispose()
            timers.cancel()
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    /** The window after a recording: the recording thumbnail (first frame, length, Export GIF), [makingGif] dimmed. */
    private fun renderRecordingThumbnail(name: String, mode: ThemeMode, makingGif: Boolean = false) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        val timers = CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher()) // never advanced: nothing expires
        var now = 0L
        val thumbnail = ScreenshotThumbnailState(timers, clock = { now })
        val bitmap = checkNotNull(com.programmersbox.scrcpyviewer.media.Screenshot.copyLatest { frame.value })
        thumbnail.showRecording(
            Paths.get("/tmp/Pixel 8 Pro.mp4"), bitmap,
            com.programmersbox.scrcpyviewer.media.RecordingInfo(18_030, 1344, 2992),
        )
        now = 2_000
        if (makingGif) thumbnail.makingGif(thumbnail.shown.value!!.id, true)
        try {
            renderToPng(1280, 800, out, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        MirrorContent(
                            state, frame, {}, {}, {}, {}, {}, {}, showTopStrip = false,
                            stageOverlay = {
                                ScreenshotThumbnail(
                                    thumbnail, motion = true, onCopy = { true }, onReveal = {}, onOpen = {},
                                    dragStarter = ComposeDragOutStarter(),
                                    modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd),
                                )
                            },
                        )
                    }
                }
            }
        } finally {
            thumbnail.dispose()
            timers.cancel()
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `mirror recording thumbnail`() {
        renderRecordingThumbnail("mirror-recording-thumbnail-light.png", ThemeMode.Light)
        renderRecordingThumbnail("mirror-recording-thumbnail-dark.png", ThemeMode.Dark)
        renderRecordingThumbnail("mirror-recording-thumbnail-making-gif-light.png", ThemeMode.Light, makingGif = true)
        renderRecordingThumbnail("mirror-recording-thumbnail-making-gif-dark.png", ThemeMode.Dark, makingGif = true)
    }

    private enum class GifStage { Idle, Exporting, Done, TooLong }

    /**
     * The Export GIF window's content at its opening size (less the title bar): the synthetic frame as the preview, a
     * strip of tinted copies, trimmed to 0:03.0–0:12.0; then exporting at 42%, or done, or a clip over 60 s.
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun renderGifWindow(name: String, mode: ThemeMode, stage: GifStage) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        val first = checkNotNull(com.programmersbox.scrcpyviewer.media.Screenshot.copyLatest { frame.value })
        val tmp = Files.createTempDirectory("gif-shot")
        val duration = if (stage == GifStage.TooLong) 84_000L else 18_000L
        val state = com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.GifExportState(
            tmp.resolve("Pixel 8 Pro-20261115-114210.mp4"),
            com.programmersbox.scrcpyviewer.media.RecordingInfo(duration, 1344, 2992),
        )
        if (stage != GifStage.TooLong) {
            state.trimStart(3_000)
            state.trimEnd(12_000)
        }
        // The strip: the frame, each tinted a little differently.
        fun png(i: Int): ByteArray {
            val w = 120
            val h = 267
            val b = Bitmap().apply { allocN32Pixels(w, h) }
            val c = Canvas(b)
            c.drawImageRect(org.jetbrains.skia.Image.makeFromBitmap(first.asSkiaBitmap()), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, h * (i / 12f), w.toFloat(), 18f), Paint().apply { color = 0x66FFFFFF })
            return org.jetbrains.skia.Image.makeFromBitmap(b).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
        }
        val frames = com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.FakeFrames { n -> (0 until n.coerceAtMost(12)).map(::png) }
        val export = com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.FakeExport()
        val scene = androidx.compose.ui.ImageComposeScene(665, 502, androidx.compose.ui.unit.Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    com.programmersbox.scrcpyviewer.ui.mirror.shots.gif.GifExportContent(
                        state, motion = true, export = export.fn, frames = frames,
                        onClose = {}, onReveal = {}, say = {},
                        modifier = Modifier.fillMaxSize(),
                        firstFrame = first,
                        decode = kotlin.coroutines.EmptyCoroutineContext,
                    )
                }
            }
        }
        try {
            val d = SceneDriver(scene)
            d.frames(30)
            if (stage == GifStage.Exporting || stage == GifStage.Done) {
                val export0 = checkNotNull(scene.semanticsOwners.flatMap { o ->
                    val all = mutableListOf<androidx.compose.ui.semantics.SemanticsNode>()
                    fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
                        all += n
                        n.children.forEach(::walk)
                    }
                    walk(o.unmergedRootSemanticsNode)
                    all
                }.firstOrNull { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == "Export" } == true })
                val at = export0.boundsInRoot.center
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                d.frames(4)
                export.progress!!(com.programmersbox.scrcpyviewer.media.GifExporter.Phase.Encode, 0.275f)
                if (stage == GifStage.Done) {
                    val gif = Files.write(tmp.resolve("Pixel 8 Pro-20261115-114210.gif"), ByteArray(4_300_000))
                    export.gate.complete(Result.success(gif))
                    repeat(200) {
                        if (state.done != null) return@repeat
                        d.frame()
                        Thread.sleep(10)
                    }
                }
                // Pointer off the button, so no hover shows.
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, Offset(5f, 5f), type = androidx.compose.ui.input.pointer.PointerType.Mouse)
            }
            d.frames(60)
            val image = scene.render(10_000_000_000L)
            val data = checkNotNull(image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG))
            Files.createDirectories(out.parent)
            Files.write(out, data.bytes)
        } finally {
            scene.close()
            first.asSkiaBitmap().close()
            tmp.toFile().deleteRecursively()
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `mirror export gif window`() = onEdt {
        renderGifWindow("mirror-gif-window-light.png", ThemeMode.Light, GifStage.Idle)
        renderGifWindow("mirror-gif-window-dark.png", ThemeMode.Dark, GifStage.Idle)
        renderGifWindow("mirror-gif-window-exporting-light.png", ThemeMode.Light, GifStage.Exporting)
        renderGifWindow("mirror-gif-window-exporting-dark.png", ThemeMode.Dark, GifStage.Exporting)
        renderGifWindow("mirror-gif-window-done-light.png", ThemeMode.Light, GifStage.Done)
        renderGifWindow("mirror-gif-window-done-dark.png", ThemeMode.Dark, GifStage.Done)
        renderGifWindow("mirror-gif-window-too-long-light.png", ThemeMode.Light, GifStage.TooLong)
    }

    @Test
    fun `mirror screenshot thumbnail`() {
        renderThumbnail("mirror-thumbnail-light.png", ThemeMode.Light)
        renderThumbnail("mirror-thumbnail-dark.png", ThemeMode.Dark)
        renderThumbnail("mirror-thumbnail-copied-dark.png", ThemeMode.Dark, copied = true)
        renderThumbnail("mirror-thumbnail-edited-light.png", ThemeMode.Light, edited = true)
        renderThumbnail("mirror-thumbnail-editing-light.png", ThemeMode.Light, editing = true)
        renderThumbnail("mirror-thumbnail-editing-dark.png", ThemeMode.Dark, editing = true)
    }

    @Test
    fun `mirror light`() = render("mirror-light.png", ThemeMode.Light)

    @Test
    fun `mirror dark`() = render("mirror-dark.png", ThemeMode.Dark)

    @Test
    fun `mirror neon synthwave`() = render(
        "mirror-neon-synthwave.png", ThemeMode.Dark, theme = AppTheme(ThemeMode.Dark, ThemePalette.Synthwave), settleMillis = 1_000,
    )

    /** The window's content when the strip is drawn by the window's title bar instead. */
    @Test
    fun `mirror without top strip`() {
        render("mirror-no-strip-light.png", ThemeMode.Light, showTopStrip = false)
        render("mirror-no-strip-dark.png", ThemeMode.Dark, showTopStrip = false)
    }

    private fun renderCustomStrip(name: String, mode: ThemeMode) {
        val out = outDir.resolve(name)
        renderToPng(640, 40, out) {
            ScrcpyViewerTheme(mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 80.dp)) {
                    CustomBarScope.TopStrip(state) {}
                }
            }
        }
        assertTrue(Files.size(out) > 1_000, "$name should not be blank")
    }

    /** [TopStrip] as the custom title bar paints it: on the bar's `surfaceContainer`, 40dp tall, after an 80dp control inset. */
    @Test
    fun `mirror top strip in custom title bar`() {
        renderCustomStrip("mirror-strip-custom-light.png", ThemeMode.Light)
        renderCustomStrip("mirror-strip-custom-dark.png", ThemeMode.Dark)
    }

    // --- Send input to other windows ------------------------------------------------------------------------------

    private val others = listOf(
        FollowCandidate("P9", "Pixel 9 · emulator"),
        FollowCandidate("TAB", "Pixel Tablet · emulator"),
    )

    private fun followStrip(role: FollowRole, leaderTitle: String? = null, layoutDiffers: Boolean = false, captureOn: Boolean = false, others: List<FollowCandidate> = this.others) =
        FollowStrip(role, others, captureOn, leaderTitle, layoutDiffers, onChange = {})

    /** The title bar as the custom bar paints it, at [width] (an 80dp control inset first). */
    private fun renderFollowStrip(name: String, mode: ThemeMode, follow: FollowStrip, width: Int) {
        val out = outDir.resolve(name)
        renderToPng(width, 40, out) {
            ScrcpyViewerTheme(mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 80.dp)) {
                    CustomBarScope.TopStrip(state, follow) {}
                }
            }
        }
        assertTrue(Files.size(out) > 1_000, "$name should not be blank")
    }

    /** A whole follower window: its title bar, then the content, under the glowing border (at rest). */
    private fun renderFollowerWindow(name: String, mode: ThemeMode, follow: FollowStrip, width: Int = 900, height: Int = 760) {
        val out = outDir.resolve(name)
        val frame = mutableStateOf<VideoFrame?>(syntheticFrame())
        renderToPng(width, height, out) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Column {
                        Box(Modifier.fillMaxWidth().height(40.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 80.dp)) {
                            CustomBarScope.TopStrip(state, follow) {}
                        }
                        // As the window draws it: the glow is on the content, under the title bar.
                        Box(Modifier.followGlow(active = true, reduceMotion = false)) {
                            MirrorContent(state, frame, {}, {}, {}, {}, {}, {}, showTopStrip = false)
                        }
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 10_000, "$name should not be blank")
    }

    @Test
    fun `mirror follow leader idle`() {
        renderFollowStrip("mirror-follow-leader-idle-light.png", ThemeMode.Light, followStrip(FollowRole.None), width = 900)
        renderFollowStrip("mirror-follow-leader-idle-dark.png", ThemeMode.Dark, followStrip(FollowRole.None), width = 900)
        // Below 620dp the words go; below 480dp it moves into the overflow menu.
        renderFollowStrip("mirror-follow-leader-idle-compact.png", ThemeMode.Light, followStrip(FollowRole.None), width = 80 + 560)
        renderFollowStrip("mirror-follow-leader-idle-700.png", ThemeMode.Light, followStrip(FollowRole.None), width = 80 + 700)
        renderFollowStrip("mirror-follow-leader-idle-1100.png", ThemeMode.Light, followStrip(FollowRole.None), width = 1100)
        renderFollowStrip("mirror-follow-leader-idle-narrow.png", ThemeMode.Light, followStrip(FollowRole.None), width = 80 + 420)
        // One mirror open: no button, today's cutoffs (details and copy at 820 like the plain strip).
        val alone = followStrip(FollowRole.None, others = emptyList())
        renderFollowStrip("mirror-follow-single-window-900.png", ThemeMode.Light, alone, width = 80 + 820)
        renderFollowStrip("mirror-follow-single-window-640.png", ThemeMode.Light, alone, width = 80 + 640)
    }

    @Test
    fun `mirror follow leader sending`() {
        val sending = followStrip(FollowRole.Leader(setOf("P9", "TAB")))
        renderFollowStrip("mirror-follow-leader-sending-light.png", ThemeMode.Light, sending, width = 900)
        renderFollowStrip("mirror-follow-leader-sending-dark.png", ThemeMode.Dark, sending, width = 900)
        renderFollowStrip("mirror-follow-leader-sending-compact.png", ThemeMode.Light, sending, width = 80 + 560)
        // The menu as it opens under the button: two windows checked, the capture note at the bottom.
        val out = outDir.resolve("mirror-follow-menu.png")
        renderToPng(420, 300, out, settleMillis = 600) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    SendInputMenu(true, {}, FollowRole.Leader(setOf("P9")), others, captureOn = true, onChange = {})
                }
            }
        }
        assertTrue(Files.size(out) > 1_000)
    }

    @Test
    fun `mirror follow follower`() {
        val f = followStrip(FollowRole.Follower("A15"), "Galaxy A15 5G")
        for (w in listOf(420, 560, 900, 1200)) renderFollowStrip("mirror-follow-follower-strip-$w.png", ThemeMode.Light, f, width = 80 + w)
        renderFollowerWindow("mirror-follow-follower-light.png", ThemeMode.Light, followStrip(FollowRole.Follower("A15"), "Galaxy A15 5G"))
        renderFollowerWindow("mirror-follow-follower-dark.png", ThemeMode.Dark, followStrip(FollowRole.Follower("A15"), "Galaxy A15 5G"))
    }

    @Test
    fun `mirror follow follower layout differs`() {
        val differs = followStrip(FollowRole.Follower("A15"), "Galaxy A15 5G", layoutDiffers = true)
        renderFollowerWindow("mirror-follow-follower-layout-differs-light.png", ThemeMode.Light, differs)
        renderFollowerWindow("mirror-follow-follower-layout-differs-dark.png", ThemeMode.Dark, differs)
        for (w in listOf(420, 560, 900, 1200)) renderFollowStrip("mirror-follow-follower-layout-differs-strip-$w.png", ThemeMode.Light, differs, width = 80 + w)
        renderFollowStrip("mirror-follow-follower-layout-differs-strip-320.png", ThemeMode.Light, differs, width = 80 + 320)
    }

    // --- Arrange mirror windows ------------------------------------------------------------------------------------

    private fun arrangeStrip(state: ArrangeState = ArrangeState()) =
        ArrangeStrip(state, onPick = {}, onKeepTiled = {})

    /** The title bar with the Arrange button (and [follow]'s send button), as the custom bar paints it, at [width]. */
    private fun renderArrangeStrip(name: String, mode: ThemeMode, follow: FollowStrip?, width: Int) {
        val out = outDir.resolve(name)
        renderToPng(width, 40, out, settleMillis = 600) {
            ScrcpyViewerTheme(mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 80.dp)) {
                    CustomBarScope.TopStrip(state, follow, arrangeStrip()) {}
                }
            }
        }
        assertTrue(Files.size(out) > 1_000, "$name should not be blank")
    }

    @Test
    fun `mirror arrange title bar`() {
        val idle = followStrip(FollowRole.None)
        renderArrangeStrip("mirror-arrange-strip-1100-light.png", ThemeMode.Light, idle, width = 1100)
        renderArrangeStrip("mirror-arrange-strip-1100-dark.png", ThemeMode.Dark, idle, width = 1100)
        renderArrangeStrip("mirror-arrange-strip-800.png", ThemeMode.Light, idle, width = 80 + 800)
        // At the Fit cutoff (480 + 42): the send icon, Fit and Arrange still fit; 1 dp less and both go into ⋮.
        renderArrangeStrip("mirror-arrange-strip-522.png", ThemeMode.Light, idle, width = 80 + 522)
        renderArrangeStrip("mirror-arrange-strip-narrow-420.png", ThemeMode.Light, idle, width = 80 + 420)
        // A no-control window (no send button) and a follower arrange too.
        renderArrangeStrip("mirror-arrange-strip-no-send-700.png", ThemeMode.Light, null, width = 80 + 700)
        renderArrangeStrip(
            "mirror-arrange-strip-follower-900.png", ThemeMode.Light,
            followStrip(FollowRole.Follower("A15"), "Galaxy A15 5G"), width = 80 + 900,
        )
    }

    private fun renderArrangeMenu(name: String, mode: ThemeMode, arrange: ArrangeStrip) {
        val out = outDir.resolve(name)
        renderToPng(440, 420, out, settleMillis = 600) {
            ScrcpyViewerTheme(mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    ArrangeMenu(true, {}, arrange)
                }
            }
        }
        assertTrue(Files.size(out) > 1_000, "$name should not be blank")
    }

    @Test
    fun `mirror arrange menu`() {
        // Grid checked, Keep tiled on.
        val grid = arrangeStrip(ArrangeState(layout = ArrangeLayout.Grid, keepTiled = true))
        renderArrangeMenu("mirror-arrange-menu-light.png", ThemeMode.Light, grid)
        renderArrangeMenu("mirror-arrange-menu-dark.png", ThemeMode.Dark, grid)
        // As placed: Keep tiled is disabled (no layout to keep).
        renderArrangeMenu("mirror-arrange-menu-default.png", ThemeMode.Light, arrangeStrip())
        // Wayland: positions don't take, so the layouts are disabled under the note.
        renderArrangeMenu("mirror-arrange-menu-not-movable.png", ThemeMode.Light, arrangeStrip(ArrangeState(movable = false)))
        renderArrangeMenu("mirror-arrange-menu-not-movable-dark.png", ThemeMode.Dark, arrangeStrip(ArrangeState(movable = false)))
    }

    @Test
    fun `mirror disconnected`() = render(
        "mirror-disconnected.png", ThemeMode.Light,
        state.copy(status = SessionStatus.Disconnected, error = "video: Connection reset", fps = 0.0, canReconnect = true, actionsEnabled = false),
    )

    @Test
    fun `mirror disconnected waiting dark`() = render(
        "mirror-disconnected-dark.png", ThemeMode.Dark,
        state.copy(status = SessionStatus.Disconnected, fps = 0.0, canReconnect = false, actionsEnabled = false),
    )

    @Test
    fun `mirror display-orientation 90`() = render(
        "mirror-orientation-90.png", ThemeMode.Light, state.copy(orientation = DisplayOrientation.R90),
    )

    @Test
    fun `mirror display-orientation flip0`() = render(
        "mirror-orientation-flip0.png", ThemeMode.Light, state.copy(orientation = DisplayOrientation.Flip0),
    )

    @Test
    fun `mirror show-touches click dot`() {
        // A press on the clock of the 1344x2992 frame, letterboxed in the 1152x712 stage of a 1280x800 window.
        val view = Rect(0f, 0f, 1152f, 712f)
        val mapper = InputMapper(frameSize = { IntSize(1344, 2992) }, viewRect = { view })
        val dots = ClickIndicator(mapper::displayedRect).apply { press(Offset(560f, 120f)) }
        render("mirror-show-touches.png", ThemeMode.Light, clickIndicator = dots)
    }

    @Test
    fun `mirror drop overlay mixed`() = render(
        "mirror-drop-mixed.png", ThemeMode.Light,
        state.copy(transferEnabled = true, dropHint = dropHint(listOf(Paths.get("/x/app.apk"), Paths.get("/x/a.jpg"), Paths.get("/x/b.txt")), "/sdcard/Download/", true) { false }),
    )

    @Test
    fun `mirror drop overlay push dark`() = render(
        "mirror-drop-push-dark.png", ThemeMode.Dark,
        state.copy(transferEnabled = true, dropHint = dropHint(listOf(Paths.get("/x/photo.jpg")), "/sdcard/Download/", true) { false }),
    )

    @Test
    fun `mirror drop overlay apk narrow`() = render(
        "mirror-drop-apk-420x800.png", ThemeMode.Light,
        state.copy(transferEnabled = true, dropHint = dropHint(listOf(Paths.get("/x/app.apk")), "/sdcard/Download/", true) { false }),
        width = 420, height = 800,
    )

    @Test
    fun `mirror drop overlay disconnected`() = render(
        "mirror-drop-disconnected.png", ThemeMode.Light,
        state.copy(status = SessionStatus.Disconnected, fps = 0.0, actionsEnabled = false, dropHint = dropHint(listOf(Paths.get("/x/app.apk")), "/sdcard/Download/", false) { false }),
    )

    @Test
    fun `mirror transfer buttons and progress`() = render(
        "mirror-transfer-progress.png", ThemeMode.Light,
        state.copy(transferEnabled = true, transferLabel = "Pushing 2 of 3: photo.jpg…"),
    )

    @Test
    fun `mirror transfer buttons short window dark`() = render(
        "mirror-transfer-short-640x560-dark.png", ThemeMode.Dark,
        state.copy(transferEnabled = true, transferLabel = "Installing app.apk…"),
        width = 640, height = 560,
    )

    @Test
    fun `mirror narrow 320`() = render("mirror-narrow-320x700.png", ThemeMode.Light, width = 320, height = 700)

    @Test
    fun `mirror narrow 420`() = render("mirror-narrow-420x800.png", ThemeMode.Light, width = 420, height = 800)

    @Test
    fun `mirror narrow 560`() = render("mirror-narrow-560x900.png", ThemeMode.Light, width = 560, height = 900)

    @Test
    fun `mirror narrow 640`() = render("mirror-narrow-640x900.png", ThemeMode.Light, width = 640, height = 900)

    @Test
    fun `mirror narrow 700`() = render("mirror-narrow-700x900.png", ThemeMode.Light, width = 700, height = 900)

    @Test
    fun `mirror narrow 760`() = render("mirror-narrow-760x900.png", ThemeMode.Light, width = 760, height = 900)

    @Test
    fun `mirror narrow 420 long model dark`() = render(
        "mirror-narrow-420x800-long-dark.png", ThemeMode.Dark,
        state.copy(model = "Samsung Galaxy S24 Ultra (SM-S928U1)", recordingLabel = "● REC 01:23", audioNote = "No audio from device"),
        width = 420, height = 800,
    )

    @Test
    fun `mirror zoom 200`() = render("mirror-zoom-200.png", ThemeMode.Light, state.copy(zoom = 2f))

    @Test
    fun `mirror zoom 50`() = render("mirror-zoom-50.png", ThemeMode.Light, state.copy(zoom = 0.5f))

    private val quickActionsOpen = QuickActionsUiState(
        open = true,
        enabled = true,
        toggles = mapOf(QuickToggle.DarkMode to false, QuickToggle.WiFi to true, QuickToggle.AirplaneMode to false, QuickToggle.ShowTaps to null, QuickToggle.AutoRotate to false),
        pending = setOf(QuickToggle.AirplaneMode),
    )

    @Test
    fun `mirror quick actions open`() = render("mirror-quick-actions.png", ThemeMode.Light, state.copy(quickActions = quickActionsOpen))

    @Test
    fun `mirror quick actions floating and full in narrow windows`() {
        render("mirror-quick-actions-floating-450.png", ThemeMode.Light, state.copy(quickActions = quickActionsOpen), width = 450, height = 760)
        render(
            "mirror-quick-actions-full-344-files.png", ThemeMode.Dark,
            state.copy(quickActions = quickActionsOpen.copy(tab = SheetTab.Files, filesTransfersRunning = 2)), width = 344, height = 760,
        )
    }

    @Test
    fun `mirror quick actions open dark`() = render("mirror-quick-actions-dark.png", ThemeMode.Dark, state.copy(quickActions = quickActionsOpen))

    private val customActions = listOf(
        ToggleAction(id = "stay", name = "Stay awake", icon = "bolt", on = "a", off = "b"),
        RunOnceAction(
            id = "clear", name = "Clear data", icon = "delete", command = "pm clear {pkg}", confirm = true,
            variables = mapOf("pkg" to Variable(label = "App to clear", kind = VariableKind.App)),
        ),
    )

    private val tilesState = quickActionsOpen.copy(
        pending = emptySet(),
        custom = customActions,
        customState = mapOf("stay" to true),
    )

    @Test
    fun `mirror quick actions tiles`() {
        render("mirror-quick-actions-tiles.png", ThemeMode.Light, state.copy(quickActions = tilesState), height = 1000)
        render("mirror-quick-actions-tiles-dark.png", ThemeMode.Dark, state.copy(quickActions = tilesState), height = 1000)
    }

    @Test
    fun `mirror quick actions wide`() {
        // Dragged to 520 dp: four tile columns; the stage gives up the width.
        val wide = state.copy(quickActions = tilesState.copy(widths = SheetWidths(actions = 520.dp)))
        render("mirror-quick-actions-wide.png", ThemeMode.Light, wide, height = 1000)
        render("mirror-quick-actions-wide-dark.png", ThemeMode.Dark, wide, height = 1000)
    }

    @Test
    fun `mirror quick actions prompt`() {
        val prompt = PendingRun(customActions[1] as RunOnceAction, needsValues = true, needsConfirm = true, values = mapOf("pkg" to ""))
        val packages = listOf("com.android.chrome", "com.example.notes", "com.spotify.music", "org.mozilla.firefox")
        render(
            "mirror-quick-actions-prompt.png", ThemeMode.Light,
            state.copy(quickActions = tilesState.copy(prompt = prompt, packages = packages)), height = 1000, settleMillis = 1000,
        )
    }

    /** Streams the scripted events for each command, then waits forever when [hang]. */
    private class ScriptRunner(private val script: Map<String, List<ShellEvent>>, private val hang: Boolean = false) :
        ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "serial") {
        override fun stream(cmd: String): Flow<ShellEvent> = flow {
            script[cmd].orEmpty().forEach { emit(it) }
            if (hang) awaitCancellation()
        }
    }

    private fun renderShell(name: String, mode: ThemeMode, console: ShellConsole, chips: List<RunOnceAction>) {
        renderToPng(400, 640, outDir.resolve(name)) {
            ScrcpyViewerTheme(mode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                    ShellTabContent(console, chips) {}
                }
            }
        }
    }

    private val shellChips = listOf(
        RunOnceAction(id = "bugreport", name = "Bug report", command = "bugreportz"),
        RunOnceAction(id = "clear", name = "Clear data", command = "pm clear {pkg}"),
    )

    @Test
    fun `mirror shell finished`() {
        val runner = ScriptRunner(
            mapOf(
                "wm size" to listOf(ShellEvent.Output("Physical size: 1344x2992\n"), ShellEvent.Exit(0, 48)),
                "getprop ro.product.model" to listOf(ShellEvent.Output("Pixel 9 Pro\n"), ShellEvent.Exit(0, 31)),
                "cat /missing" to listOf(ShellEvent.Output("cat: /missing: No such file or directory\n"), ShellEvent.Exit(1, 22)),
            ),
        )
        val console = ShellConsole(runner, ShellHistory(), CoroutineScope(Dispatchers.Unconfined), {})
        for (cmd in listOf("wm size", "getprop ro.product.model", "cat /missing")) {
            console.input = cmd
            console.submit()
        }
        renderShell("mirror-shell-finished.png", ThemeMode.Light, console, shellChips)
        renderShell("mirror-shell-finished-dark.png", ThemeMode.Dark, console, shellChips)
    }

    @Test
    fun `mirror shell streaming`() {
        val runner = ScriptRunner(
            mapOf(
                "logcat" to listOf(
                    ShellEvent.Output("I/ActivityManager( 612): Start proc 4121:com.example.notes/u0a212\n"),
                    ShellEvent.Output("D/WindowManager( 612): Relayout Window{4f2a u0 com.example.notes}\n"),
                    ShellEvent.Output("I/ActivityManager( 612): Start proc 4188:com.spotify.music/u0a198\n"),
                    ShellEvent.Output("W/System( 4121): ClassLoader referenced unknown path\n"),
                    ShellEvent.Output("I/ActivityManager( 612): Start proc 4230:com.android.chrome/u0a101\n"),
                ),
            ),
            hang = true,
        )
        val console = ShellConsole(runner, ShellHistory(), CoroutineScope(Dispatchers.Unconfined), {})
        console.input = "logcat"
        console.submit()
        console.filter = "Start proc"
        renderShell("mirror-shell-streaming.png", ThemeMode.Light, console, shellChips)
        renderShell("mirror-shell-streaming-dark.png", ThemeMode.Dark, console, shellChips)
        console.stop()
    }

    /** A plain [argb] square standing in for an app icon read from an APK. */
    private fun fakeIcon(argb: Int): androidx.compose.ui.graphics.ImageBitmap =
        org.jetbrains.skia.Surface.makeRasterN32Premul(96, 96).use { s ->
            s.canvas.clear(argb)
            s.canvas.drawCircle(48f, 48f, 26f, org.jetbrains.skia.Paint().apply { color = 0xFFFFFFFF.toInt() })
            s.makeImageSnapshot().toComposeImageBitmap()
        }

    @Test
    fun `mirror quick actions apps tab`() {
        val apps = listOf(
            DeviceApp("com.android.chrome", "Chrome", false, "131.0.6778.135", 677813533),
            DeviceApp("com.sec.android.app.camera", "Camera", true, "14.1.01.67", 1410167),
            DeviceApp("com.google.android.gm", "Gmail", false, "2024.11.24.703081498", 64972154),
            DeviceApp("com.gabb.messenger.android.app", "Gabb Messenger", true, "3.8.2", 30802),
            DeviceApp("com.google.android.apps.maps", "Maps", false, "11.157.0102", 1066178372),
            DeviceApp("com.android.settings", "Settings", true, "14", 34),
            DeviceApp("com.spotify.music", "Spotify", false, null, null),
            DeviceApp("com.samsung.android.app.notes", "Samsung Notes With A Long Name", false, "4.4.26.13", 442613000),
        )
        val appsState = AppsUiState(
            apps = apps,
            icons = mapOf(
                "com.android.chrome" to fakeIcon(0xFF1F6FEB.toInt()),
                "com.google.android.gm" to fakeIcon(0xFFD93025.toInt()),
                "com.spotify.music" to fakeIcon(0xFF1DB954.toInt()),
            ),
            busy = setOf("com.google.android.apps.maps"),
        )
        val tab = state.copy(quickActions = tilesState.copy(tab = SheetTab.Apps, apps = appsState))
        render("mirror-quick-actions-apps.png", ThemeMode.Light, tab, settleMillis = 1000)
        render("mirror-quick-actions-apps-dark.png", ThemeMode.Dark, tab, settleMillis = 1000)
        val filtered = tab.copy(quickActions = tab.quickActions.copy(apps = appsState.copy(query = "android", filter = AppFilter.System)))
        render("mirror-quick-actions-apps-filtered.png", ThemeMode.Dark, filtered, settleMillis = 1000)
        render("mirror-quick-actions-apps-loading.png", ThemeMode.Dark, tab.copy(quickActions = tab.quickActions.copy(apps = AppsUiState(loading = true))), settleMillis = 600)
    }

    @Test
    fun `mirror quick actions shell tab running`() {
        val runner = ScriptRunner(
            mapOf("logcat" to listOf(ShellEvent.Output("I/ActivityManager( 612): Start proc 4121:com.example.notes/u0a212\n"))),
            hang = true,
        )
        val console = ShellConsole(runner, ShellHistory(), CoroutineScope(Dispatchers.Unconfined), {})
        console.input = "logcat"
        console.submit()
        val shell = state.copy(
            quickActions = tilesState.copy(tab = SheetTab.Shell, consoleRunning = true),
        )
        render("mirror-quick-actions-shell.png", ThemeMode.Light, shell, shellConsole = console)
        render("mirror-quick-actions-shell-dark.png", ThemeMode.Dark, shell, shellConsole = console)
        console.stop()
    }

    // Files tab, at the sheet's default 440 dp width.

    private class FilesShotDevice : DeviceFiles(ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "serial"), {}) {
        private fun file(name: String, size: Long) = DeviceEntry(name, false, size, 1_731_000_000_000)
        private fun folder(name: String) = DeviceEntry(name, true, 4096, 1_731_000_000_000)
        override suspend fun list(dir: String): Listing = when (dir) {
            "/sdcard/Download" -> Listing.Entries(
                listOf(
                    folder("Telegram"), folder("Screenshots"),
                    file("a-very-long-file-name-for-a-holiday-photo-album-2024.jpg", 4_200_000),
                    file("notes.txt", 5_400), file("app-release.apk", 48_000_000), file("trip.mp4", 380_000_000),
                    file("voice.ogg", 91_000), file("report.pdf", 1_200_000), file("backup.zip", 22_000_000),
                ),
            )
            "/sdcard/Documents" -> Listing.Entries(emptyList())
            else -> Listing.Blocked("ls: $dir: Permission denied")
        }
        override suspend fun counts(dir: String, folders: List<String>): Map<String, Int> = folders.associateWith { 7 }
        override suspend fun freeSpace() = DeviceSpace(44_236_955_648, 122_880_000_000)
    }

    private fun filesTransfers() = FileTransfers(queue = null, pushTarget = "/sdcard/Download/") {}

    private fun filesBrowser(start: String, transfers: FileTransfers = filesTransfers()) = FilesBrowser(
        "SER", FilesShotDevice(), transfers, QuickActionsMemory(),
        AppSettings(Files.createTempDirectory("files-shot").resolve("settings.json")), start,
        CoroutineScope(Dispatchers.Unconfined), {}, enqueue = { emptyList() }, jobs = emptyFlow(),
    )

    private fun renderFiles(name: String, theme: AppTheme, browser: FilesBrowser, width: Int = 440) {
        val out = outDir.resolve(name)
        renderToPng(width, 800, out, settleMillis = 1_000) {
            ScrcpyViewerTheme(theme) {
                Box(Modifier.fillMaxSize().styleBackdrop()) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                        FilesTab(browser, zone = ZoneOffset.UTC, locale = Locale.US, motion = false)
                    }
                }
            }
        }
        assertTrue(Files.size(out) > 5_000, "$name should not be blank")
    }

    /** The five Files tab states in [style]; [onlySelection] renders just the list with a selection. */
    private fun filesStates(style: ThemeStyle, onlySelection: Boolean) {
        val tag = style.name.lowercase()
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val theme = AppTheme(mode, style = style)
            val m = mode.name.lowercase()
            renderFiles("mirror-files-$tag-selection-$m.png", theme, filesBrowser("/sdcard/Download").apply {
                click("Telegram"); toggle("notes.txt"); toggle("app-release.apk")
            })
            if (onlySelection) continue
            renderFiles("mirror-files-$tag-empty-$m.png", theme, filesBrowser("/sdcard/Documents"))
            renderFiles("mirror-files-$tag-blocked-$m.png", theme, filesBrowser("/sdcard/Android/data"))
            renderFiles("mirror-files-$tag-delete-$m.png", theme, filesBrowser("/sdcard/Download").apply {
                click("notes.txt"); toggle("Telegram"); askDelete()
            })
            val transfers = filesTransfers()
            transfers.jobs = listOf(
                TransferJob(
                    1, TransferRequest(Paths.get("/Users/me/trip.mp4"), TransferKind.Push),
                    JobState.Running, 120_000_000, 380_000_000, 18_000_000,
                ),
            )
            renderFiles("mirror-files-$tag-tray-$m.png", theme, filesBrowser("/sdcard/Download", transfers))
        }
    }

    // Logcat tab, at the own window's default 720 dp width.

    private class LogcatShotSource(private val shot: List<LogcatLine>) : LogcatSource(object : AdbClient(adbPath = { error("no adb") }) {}, "SER") {
        override fun lines(since: String?): Flow<LogcatLine> = flow {
            shot.forEach { emit(it) }
            awaitCancellation()
        }
        override suspend fun processes(): Map<Int, String> =
            mapOf(4121 to "com.example.notes", 612 to "system_server", 1890 to "com.android.systemui")
    }

    private fun logLine(time: String, pid: Int, tid: Int, level: LogLevel, tag: String, message: String) =
        LogcatLine("11-13", time, pid, tid, level, tag, message)

    private val logcatShot: List<LogcatLine> = listOf(
        logLine("10:41:02.118", 612, 640, LogLevel.Info, "ActivityManager", "Start proc 4121:com.example.notes/u0a212 for activity"),
        logLine("10:41:02.402", 4121, 4121, LogLevel.Debug, "NotesRepo", "Loaded 128 notes from cache in 14ms"),
        logLine("10:41:02.517", 4121, 4133, LogLevel.Verbose, "SyncWorker", "Sync started: 3 dirty notes"),
        logLine("10:41:02.733", 1890, 1890, LogLevel.Debug, "Choreographer", "Skipped 38 frames!  The application may be doing too much work on its main thread."),
        logLine("10:41:03.020", 4121, 4133, LogLevel.Warn, "OkHttp", "Sync request failed, will retry"),
        logLine("10:41:03.020", 4121, 4133, LogLevel.Warn, "OkHttp", "java.net.SocketTimeoutException: timeout"),
        logLine("10:41:03.020", 4121, 4133, LogLevel.Warn, "OkHttp", "\tat okhttp3.internal.http2.Http2Stream.waitForIo(Http2Stream.kt:675)"),
        logLine("10:41:03.311", 4121, 4121, LogLevel.Info, "NoteListViewModel", "Showing 128 notes"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "FATAL EXCEPTION: main"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "Process: com.example.notes, PID: 4121"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "java.lang.IllegalStateException: Note 42 has no body"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "\tat com.example.notes.NotesRepo.load(NotesRepo.kt:118)"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "\tat com.example.notes.NoteListViewModel.open(NoteListViewModel.kt:57)"),
        logLine("10:41:04.006", 4121, 4121, LogLevel.Error, "AndroidRuntime", "\tat android.os.Handler.dispatchMessage(Handler.java:99)"),
        logLine("10:41:04.215", 612, 1204, LogLevel.Warn, "ActivityManager", "Process com.example.notes (pid 4121) has died: fg TOP"),
        logLine("10:41:04.330", 1890, 1890, LogLevel.Info, "SystemUI", "Notes keeps stopping: dialog shown"),
    )

    /** The Logcat tab: [setup] plays, pauses or leaves the controller as it is before the frame. */
    private fun renderLogcat(name: String, mode: ThemeMode, setup: (LogcatController) -> Unit) {
        val out = outDir.resolve(name)
        val scope = CoroutineScope(Dispatchers.Unconfined + kotlinx.coroutines.Job())
        val controller = LogcatController(LogcatShotSource(logcatShot), scope, {}, io = kotlin.coroutines.EmptyCoroutineContext)
        setup(controller)
        try {
            renderToPng(720, 640, out, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                        WithLogcatWrap { LogcatTab(controller, 720.dp, motion = false) }
                    }
                }
            }
        } finally {
            scope.cancel()
        }
        assertTrue(Files.size(out) > 5_000, "$name should not be blank")
    }

    @Test
    fun `mirror logcat tab`() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val m = mode.name.lowercase()
            renderLogcat("mirror-logcat-running-$m.png", mode) {
                it.pick("com.example.notes")
                it.query = ""
                it.play()
            }
            renderLogcat("mirror-logcat-paused-$m.png", mode) {
                it.play()
                it.pause()
            }
            renderLogcat("mirror-logcat-start-$m.png", mode) {}
        }
    }

    @Test
    fun `mirror logcat own window card`() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val name = "mirror-logcat-own-window-${mode.name.lowercase()}.png"
            val out = outDir.resolve(name)
            val scope = CoroutineScope(Dispatchers.Unconfined + kotlinx.coroutines.Job())
            val controller = LogcatController(LogcatShotSource(logcatShot), scope, {}, io = kotlin.coroutines.EmptyCoroutineContext)
            controller.play()
            controller.popOut()
            val state = QuickActionsUiState(
                open = true, enabled = true, tab = SheetTab.Logcat, logcatPopped = true, logcatLive = true,
            )
            try {
                renderToPng(QUICK_ACTIONS_LOGCAT_WIDTH.value.toInt(), 640, out, settleMillis = 1_000) {
                    ScrcpyViewerTheme(AppTheme(mode)) {
                        Surface(Modifier.fillMaxSize()) {
                            QuickActionsPanel(state, {}, console = null, logcat = controller)
                        }
                    }
                }
            } finally {
                scope.cancel()
            }
            assertTrue(Files.size(out) > 5_000, "$name should not be blank")
            // At the Actions width the Logcat segment shows the window icon with the live badge instead of its label.
            val narrow = outDir.resolve("mirror-logcat-own-window-narrow-${mode.name.lowercase()}.png")
            renderToPng(QUICK_ACTIONS_WIDTH.value.toInt(), 160, narrow, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize()) {
                        QuickActionsPanel(state.copy(tab = SheetTab.Actions), {}, console = null)
                    }
                }
            }
        }
    }

    @Test
    fun `mirror files tab material`() = filesStates(ThemeStyle.Material, onlySelection = false)

    @Test
    fun `mirror files tab glass`() = filesStates(ThemeStyle.Glass, onlySelection = true)

    @Test
    fun `mirror files tab retro`() = filesStates(ThemeStyle.Retro, onlySelection = true)

    /** The Files tab in a narrow sheet: 360 dp (dates under names) and 280 dp (everything folded). */
    @Test
    fun `mirror files tab narrow`() {
        for (width in listOf(360, 280)) {
            for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
                val theme = AppTheme(mode)
                val m = mode.name.lowercase()
                renderFiles("mirror-files-narrow-$width-selection-$m.png", theme, filesBrowser("/sdcard/Download").apply {
                    click("Telegram"); toggle("notes.txt"); toggle("app-release.apk")
                }, width)
                renderFiles("mirror-files-narrow-$width-delete-$m.png", theme, filesBrowser("/sdcard/Download").apply {
                    click("notes.txt"); toggle("Telegram"); askDelete()
                }, width)
                val transfers = filesTransfers()
                transfers.jobs = listOf(
                    TransferJob(
                        1, TransferRequest(Paths.get("/Users/me/trip.mp4"), TransferKind.Push),
                        JobState.Running, 120_000_000, 380_000_000, 18_000_000,
                    ),
                )
                renderFiles("mirror-files-narrow-$width-tray-$m.png", theme, filesBrowser("/sdcard/Download", transfers), width)
            }
        }
    }

    /** Answers `am start -W` with [answer]. */
    private class LinksShotRunner(private val answer: String) :
        ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "R5CX12GDWPZ") {
        override suspend fun run(cmd: String, timeoutMs: Long) = com.programmersbox.scrcpyviewer.adb.ShellResult(answer, 0, 1)
    }

    private fun renderLinks(name: String, mode: ThemeMode, answer: String, setUp: (com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState) -> Unit) {
        val now = System.currentTimeMillis()
        val store = com.programmersbox.scrcpyviewer.links.LinkStore(java.nio.file.Files.createTempDirectory("links-shot").resolve("links.json"))
        val starred = com.programmersbox.scrcpyviewer.links.LinkEntry("https://example.com/login?next=/account", "com.android.chrome", "Chrome", ok = true, at = now - 720_000)
        store.record("R5CX12GDWPZ", com.programmersbox.scrcpyviewer.links.LinkEntry("https://www.youtube.com/@AndroidDevelopers", ok = true, appLabel = "YouTube", at = now - 86_400_000))
        store.record("R5CX12GDWPZ", com.programmersbox.scrcpyviewer.links.LinkEntry("market://details?id=com.android.chrome", ok = false, at = now - 3_600_000))
        store.record("R5CX12GDWPZ", starred)
        store.star(starred, true)
        val apps = listOf(
            DeviceApp("com.android.chrome", "Chrome", system = true, versionName = null, versionCode = null),
            DeviceApp("com.google.android.youtube", "YouTube", system = true, versionName = null, versionCode = null),
        )
        val scope = CoroutineScope(Dispatchers.Unconfined + kotlinx.coroutines.Job())
        val links = com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState("R5CX12GDWPZ", LinksShotRunner(answer), store, { apps }, scope)
        setUp(links)
        val state = QuickActionsUiState(open = true, enabled = true, tab = SheetTab.Links, apps = AppsUiState(apps = apps))
        val out = outDir.resolve(name)
        try {
            renderToPng(com.programmersbox.scrcpyviewer.ui.mirror.QUICK_ACTIONS_LINKS_WIDTH.value.toInt(), 900, out, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize()) {
                        QuickActionsPanel(state, { (it as? com.programmersbox.scrcpyviewer.ui.mirror.QuickActionEvent.Links)?.let { e -> links.onEvent(e.event) } }, console = null, links = links, motion = false)
                    }
                }
            }
        } finally {
            scope.cancel()
        }
        assertTrue(Files.size(out) > 5_000, "$name should not be blank")
    }

    @Test
    fun `mirror links tab`() {
        val ok = "Starting: Intent { act=android.intent.action.VIEW dat=https://example.com/... }\nStatus: ok\nLaunchState: COLD\n" +
            "Activity: com.android.chrome/com.google.android.apps.chrome.Main\nTotalTime: 412\nWaitTime: 420\nComplete"
        val error = "Starting: Intent { act=android.intent.action.VIEW dat=myapp://settings/profile }\n" +
            "Error: Activity not started, unable to resolve Intent { act=android.intent.action.VIEW dat=myapp://settings/profile flg=0x10000000 }"
        fun send(l: com.programmersbox.scrcpyviewer.ui.mirror.links.LinksState, e: com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent) = l.onEvent(e)
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val m = mode.name.lowercase()
            renderLinks("mirror-links-idle-$m.png", mode, ok) {
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetText("https://example.com/orders/1042"))
            }
            renderLinks("mirror-links-success-$m.png", mode, ok) {
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetText("https://example.com/orders/1042"))
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetPackage("com.android.chrome"))
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetBefore(com.programmersbox.scrcpyviewer.links.Before.ForceStop))
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.Open)
            }
            renderLinks("mirror-links-failure-$m.png", mode, error) {
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetText("myapp://settings/profile"))
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.Open)
            }
            renderLinks("mirror-links-details-$m.png", mode, ok) {
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetText("https://example.com/orders/1042"))
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.ToggleDetails)
                send(it, com.programmersbox.scrcpyviewer.ui.mirror.links.LinksEvent.SetExtra(
                    com.programmersbox.scrcpyviewer.links.Extra(com.programmersbox.scrcpyviewer.links.ExtraType.String, "source", "qa"),
                ))
            }
            // The narrowest sheet: six icons, the Shell dot, Files badge and Logcat's window icon with its live badge.
            val narrow = outDir.resolve("mirror-sheet-tabs-icons-$m.png")
            renderToPng(QUICK_ACTIONS_WIDTH.value.toInt(), 160, narrow, settleMillis = 1_000) {
                ScrcpyViewerTheme(AppTheme(mode)) {
                    Surface(Modifier.fillMaxSize()) {
                        QuickActionsPanel(
                            QuickActionsUiState(
                                open = true, enabled = true, tab = SheetTab.Actions, consoleRunning = true, filesTransfersRunning = 2,
                                logcatPopped = true, logcatLive = true,
                            ),
                            {}, console = null,
                        )
                    }
                }
            }
            assertTrue(Files.size(narrow) > 2_000)
        }
    }
}
