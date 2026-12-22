package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.inspect.parseWmDensity
import com.programmersbox.scrcpyviewer.inspect.parseWmSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The Inspect tab's tools, in segment order. [chipName] is how the title-bar chip names one that is on. */
enum class InspectTool(val label: String, val chipName: String) {
    Layout("Layout", "Layout"),
    Performance("Performance", "Perf HUD"),
    Accessibility("Accessibility", "A11y"),
}

/** Where the Layout tool's tree stands. */
sealed interface LayoutRead {
    /** Layout is off. */
    data object Idle : LayoutRead

    /** A read is running; [last] is the tree it replaces, null when that one went stale (a rotation). */
    data class Reading(val last: ScreenTree?) : LayoutRead

    data class Ready(val tree: ScreenTree) : LayoutRead

    /** The read failed with [reason]; [last] is the last good tree, still shown. */
    data class Failed(val reason: String, val last: ScreenTree?) : LayoutRead
}

/** Least time from one read's end to the next start, without live layout. */
private const val READ_GAP_MS = 1_000L

/** Live layout's change notices are gathered this long before a read. */
const val LIVE_DEBOUNCE_MS = 100L

/**
 * One mirror window's Inspect tab. Every tool starts off and is never remembered; minimizing the window turns them all
 * off. Layout reads [serial]'s tree from [source] when it turns on, then once per [onScreenChanged], at least
 * [READ_GAP_MS] after the last read ended, one at a time, never while frozen. [shell] runs `wm density` and `wm size`.
 * While [live] layout is on for the phone, its change notices drive the reads instead, with no gap.
 */
class InspectState(
    val serial: String,
    private val source: TreeSource,
    private val scope: CoroutineScope,
    private val shell: suspend (String) -> String,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** The phone's name, for the accessibility export ("Pixel 8"). */
    val deviceName: () -> String = { serial },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    work: kotlin.coroutines.CoroutineContext = kotlinx.coroutines.Dispatchers.Default,
    /** Shows a short message in the window (Save's result). */
    val notify: (String) -> Unit = {},
    /** Agents' accessibility checks, app-wide: this window shows its phone's. */
    findings: InspectFindings = InspectFindings(),
    /** Live layout for this phone; null keeps snapshot reads only. */
    val live: com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState? = null,
) {
    /** The Performance tool. */
    val perf: PerfState = PerfState(scope, shell, clock)

    /** Opens the record dialog for a 10 s trace of a package; set by the mirror window. */
    var onRecordTrace: (pkg: String) -> Unit = {}

    /** The mirror's current frame, for contrast; set by the mirror window. */
    var frameSource: () -> com.programmersbox.scrcpyviewer.media.VideoFrame? = { null }

    private val _on = MutableStateFlow(emptySet<InspectTool>())
    val on: StateFlow<Set<InspectTool>> = _on.asStateFlow()

    /** The segment the tab shows. */
    val segment: MutableState<InspectTool> = mutableStateOf(InspectTool.Layout)

    private val _frozen = MutableStateFlow(false)
    val frozen: StateFlow<Boolean> = _frozen.asStateFlow()

    private val _layout = MutableStateFlow<LayoutRead>(LayoutRead.Idle)
    val layout: StateFlow<LayoutRead> = _layout.asStateFlow()

    /** The node under the pointer (on the mirror or a tree row), and the one picked. */
    val hovered = MutableStateFlow<ScreenNode?>(null)
    val picked = MutableStateFlow<ScreenNode?>(null)

    private val _density = MutableStateFlow<Int?>(null)

    /** The phone's dpi (`wm density`), read when Layout first turns on. */
    val densityDpi: StateFlow<Int?> = _density.asStateFlow()

    private val _screenSize = MutableStateFlow<Pair<Int, Int>?>(null)

    /** The phone's screen in natural-orientation pixels (`wm size`): what tree bounds are measured against. */
    val screenSize: StateFlow<Pair<Int, Int>?> = _screenSize.asStateFlow()

    private val _chip = MutableStateFlow<String?>(null)

    /** The title-bar chip's words ("Layout · Perf HUD on"), or null with every tool off. */
    val chip: StateFlow<String?> = _chip.asStateFlow()

    private val anyOnState = mutableStateOf(false)

    /** Some tool is on, read as Compose state (the tab's live dot). */
    val anyOn: Boolean get() = anyOnState.value

    /** The Accessibility tool. */
    val a11y: A11yState = A11yState(
        serial, source, scope, clock, wallClock,
        isOn = { InspectTool.Accessibility in _on.value },
        density = { _density.value ?: readOrNull("wm density")?.let(::parseWmDensity)?.also { _density.value = it } },
        screenSize = { _screenSize.value ?: readOrNull("wm size")?.let(::parseWmSize)?.also { _screenSize.value = it } },
        frame = { frameSource()?.grab() },
        work = work,
        findings = findings,
    )

    private val _lastReadAt = MutableStateFlow<Long?>(null)

    /** When the last read finished (wall clock ms), ready or failed. */
    val lastReadAt: StateFlow<Long?> = _lastReadAt.asStateFlow()

    private fun isLive() = live?.control?.state?.value is com.programmersbox.scrcpyviewer.inspect.live.LiveState.On

    private fun gapMs() = if (isLive()) 0L else READ_GAP_MS

    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastEnd = Long.MIN_VALUE / 2
    private var current: ScreenTree? = null

    /** Counts rotations: a read that began before one holds the old screen and is dropped when it ends. */
    private var generation = 0

    fun setOn(tool: InspectTool, on: Boolean) {
        _on.value = if (on) _on.value + tool else _on.value - tool
        val names = InspectTool.entries.filter { it in _on.value }.map { it.chipName }
        _chip.value = names.takeIf { it.isNotEmpty() }?.joinToString(" · ", postfix = " on")
        anyOnState.value = _on.value.isNotEmpty()
        if (tool == InspectTool.Layout) if (on) startLayout() else stopLayout()
        if (tool == InspectTool.Accessibility) if (on) a11y.start() else a11y.stop()
        if (tool == InspectTool.Performance) if (on) perf.start() else perf.stop()
    }

    fun setFrozen(frozen: Boolean) {
        _frozen.value = frozen
        // The screen may have moved on while frozen.
        if (!frozen) wake.trySend(Unit)
    }

    /** The mirror's picture changed; [sizeChanged] (a rotation) makes the shown tree stale at once. */
    fun onScreenChanged(sizeChanged: Boolean) {
        a11y.onScreenChanged(sizeChanged)
        if (InspectTool.Layout !in _on.value) return
        // While live, the phone's own change notices say when to read; a rotation still reads at once.
        if (!sizeChanged && isLive()) return
        // A rotation makes the shown tree stale even while frozen: its boxes would sit in the wrong places.
        if (sizeChanged) {
            generation++
            current = null
            hovered.value = null
            picked.value = null
            _layout.value = LayoutRead.Reading(null)
        }
        if (!_frozen.value) wake.trySend(Unit)
    }

    /** Minimizing (or hiding) the window turns every tool off; restoring leaves them off. */
    fun setMinimized(minimized: Boolean) {
        if (minimized) InspectTool.entries.forEach { setOn(it, false) }
    }

    fun retry() {
        if (InspectTool.Layout in _on.value) wake.trySend(Unit)
    }

    private fun startLayout() {
        if (loop?.isActive == true) return
        wake.trySend(Unit)
        live?.onShown()
        loop = scope.launch {
            live?.let { l -> launch { followLive(l) } }
            if (_density.value == null) _density.value = readOrNull("wm density")?.let(::parseWmDensity)
            if (_screenSize.value == null) _screenSize.value = readOrNull("wm size")?.let(::parseWmSize)
            for (signal in wake) {
                if (_frozen.value) continue
                val wait = lastEnd + gapMs() - clock()
                if (wait > 0) delay(wait)
                if (_frozen.value) continue
                // Changes that came while waiting are this read's: only one during the read asks for another.
                wake.tryReceive()
                _layout.value = LayoutRead.Reading(current)
                val started = generation
                val result = try {
                    LayoutRead.Ready(source.read(serial)).also {
                        // A rotation during the read made it the old screen's tree: nothing of it is kept.
                        if (started != generation) return@also
                        current = it.tree
                        // The same elements in the new tree (they may have moved); gone ones drop.
                        picked.value = picked.value?.let { old -> it.tree.match(old) }
                        hovered.value = hovered.value?.let { old -> it.tree.match(old) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TreeReadException) {
                    live?.onSnapshotFailed(e.reason)
                    LayoutRead.Failed(e.reason, current)
                } catch (e: Exception) {
                    LayoutRead.Failed(e.message ?: "Couldn't reach the phone", current)
                }
                lastEnd = clock()
                // The screen rotated during the read: this is the old screen's tree, and a new read is already asked for.
                if (started != generation) continue
                _lastReadAt.value = wallClock()
                _layout.value = result
            }
        }
    }

    /**
     * While [l] is On, change notices wake reads, at most one per [LIVE_DEBOUNCE_MS] (sampled, not debounced: a screen
     * that never stops sends a notice every 100 ms and must still read). Going On reads at once.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun followLive(l: com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState) {
        var wasOff = false
        l.control.state
            .map { it is com.programmersbox.scrcpyviewer.inspect.live.LiveState.On }
            .distinctUntilChanged()
            .collectLatest { on ->
                if (!on) {
                    wasOff = true
                    return@collectLatest
                }
                // Off to On: replace the snapshot tree now. Already On when Layout turned on: its first read covers it.
                if (wasOff && !_frozen.value) wake.trySend(Unit)
                l.control.changes().sample(LIVE_DEBOUNCE_MS).collect { if (!_frozen.value) wake.trySend(Unit) }
            }
    }

    private fun stopLayout() {
        // Cancelling drops a read in flight: its result never lands.
        loop?.cancel()
        loop = null
        // A card or menu left open would come back when Layout turns on again.
        live?.closeSheet()
        live?.menuOpen?.value = false
        current = null
        hovered.value = null
        picked.value = null
        _layout.value = LayoutRead.Idle
    }

    private suspend fun readOrNull(cmd: String): String? = try {
        shell(cmd)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

/**
 * [old]'s element in this tree: the same class, ID, text and description, nearest to where it was; null when gone.
 */
internal fun ScreenTree.match(old: ScreenNode): ScreenNode? = all().map { it.first }
    .filter { it.cls == old.cls && it.resourceId == old.resourceId && it.text == old.text && it.desc == old.desc }
    .minByOrNull { kotlin.math.abs(it.bounds.top - old.bounds.top) + kotlin.math.abs(it.bounds.left - old.bounds.left) }
