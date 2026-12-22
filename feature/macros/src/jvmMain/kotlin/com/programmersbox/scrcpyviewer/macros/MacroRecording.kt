package com.programmersbox.scrcpyviewer.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

private const val SAMPLE_MS = 100L
private const val READ_EVERY_MS = 1_000L

/**
 * What a recording watches. [signature] fingerprints the latest frame (null: none); [frameSize] is the frame;
 * [display] reads the phone's display in its current rotation.
 */
class RecordSource(
    val sent: Flow<ControlMessage>,
    val signature: () -> Long?,
    val frameSize: () -> IntSize?,
    val display: suspend () -> IntSize,
    val tree: TreeSource,
    val serial: String,
    val uhidMouse: Boolean,
    val uhidKeyboard: Boolean,
    /** False for a view-only window: it sends nothing to record. */
    val controlEnabled: Boolean = true,
    /** The window shows a camera, so positions don't map to the phone's screen. */
    val camera: Boolean = false,
)

/** Why this window can't record, or null when it can: a uhid mouse sends touches the recording can't read. */
fun cantRecord(source: RecordSource): String? = when {
    !source.controlEnabled -> "This window is view only, so there's nothing to record."
    source.camera -> "This window shows a camera, not the phone's screen, so taps can't be recorded."
    source.uhidMouse ->
        "This window's mouse works as a hardware (uhid) mouse, so taps can't be recorded. Turn it off in the device's options to record."
    else -> null
}

/** Shown while recording: the mouse wheel sends scrolls, which replay can't repeat at the same distance. */
const val SCROLL_NOTE = "Wheel scrolling isn't recorded. Drag to scroll instead."

/** A note for a window whose typing goes as a uhid keyboard, which the recording can't read. */
fun typingNote(source: RecordSource): String? =
    if (source.uhidKeyboard) "Typing isn't recorded: this window's keyboard works as a hardware (uhid) keyboard." else null

/**
 * A live recording of one mirror window. Three jobs run on [scope] until [stop]:
 * - the screen watch samples the frame's signature every 100 ms and counts changes (the generation);
 * - the reader reads the layout when the screen changed since the last read began, at most once a second, beside
 *   the input; it re-reads the display size when the frame turns;
 * - the input collector turns what the window sends into steps, skipping it while a macro [playing].
 */
class MacroRecording(private val source: RecordSource, scope: CoroutineScope, private val clock: () -> Long) {
    private val recorder = StepRecorder()
    val steps: StateFlow<List<MacroStep>> = recorder.steps
    val startedAt: Long = clock()

    /** True while a macro plays in this window: what it sends isn't the user's. */
    val playing = MutableStateFlow(false)

    private val generation = AtomicLong(0)

    @Volatile
    private var display = IntSize.Zero

    @Volatile
    private var latest: Snapshot? = null
    private val lock = Any()

    private val job = scope.launch {
        // Input first, so taps made while the display size is still being read are kept.
        launch(start = CoroutineStart.UNDISPATCHED) {
            source.sent.collect { msg ->
                if (!playing.value) synchronized(lock) { recorder.onSent(msg, clock(), generation.get(), latest) }
            }
        }
        readDisplay()
        launch {
            var last = source.signature()
            var landscape = source.frameSize()?.let { it.width > it.height }
            while (true) {
                delay(SAMPLE_MS)
                val now = source.signature()
                if (now != last) generation.incrementAndGet()
                last = now
                // A turn changes the display's width and height: read it again here, not between layout reads.
                val turned = source.frameSize()?.let { it.width > it.height }
                if (turned != null && turned != landscape) {
                    landscape = turned
                    readDisplay()
                    // A read that started before the new size was known would pair the turned screen with the old
                    // size: count the screen as changed again so it's read anew.
                    generation.incrementAndGet()
                }
            }
        }
        launch {
            var readGen = -1L
            var readStart = Long.MIN_VALUE / 2
            while (true) {
                val gen = generation.get()
                if (gen != readGen && clock() - readStart >= READ_EVERY_MS) {
                    readGen = gen
                    readStart = clock()
                    try {
                        val size = display
                        latest = Snapshot(source.tree.read(source.serial), gen, size)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A read that failed (or adb that dropped) keeps the last snapshot; taps on this screen go
                        // by position, and the recording goes on.
                    }
                } else {
                    delay(SAMPLE_MS)
                }
            }
        }
    }

    /** Reads the display size; a failure keeps the last one. */
    private suspend fun readDisplay() {
        try {
            display = source.display()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the last size.
        }
    }

    fun addWait(text: String) = synchronized(lock) { recorder.addWait(text) }

    fun undo() = synchronized(lock) { recorder.undo() }

    /** Stops watching and returns the steps (a held press ends now). */
    fun stop(): List<MacroStep> {
        job.cancel()
        return synchronized(lock) { recorder.finish(clock()) }
    }
}
