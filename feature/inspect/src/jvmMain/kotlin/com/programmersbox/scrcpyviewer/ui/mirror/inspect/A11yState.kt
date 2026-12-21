package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the Accessibility tool's check stands. */
sealed interface A11yRun {
    data object NotChecked : A11yRun
    data object Checking : A11yRun

    /** The issues found on [app]'s screen at [at] (epoch ms), in check order: labels, targets, contrast. */
    data class Done(val issues: List<A11yIssue>, val app: String, val at: Long) : A11yRun

    data class Failed(val reason: String) : A11yRun
}

/** Least time from one automatic check's end to the next start. */
private const val CHECK_GAP_MS = 1_000L

/**
 * The Accessibility tool of one window: [check] reads the tree once and grabs the mirror's frame for contrast. With
 * [autoCheck] on, [onScreenChanged] checks again (one at a time, [CHECK_GAP_MS] apart, never while frozen).
 */
class A11yState internal constructor(
    private val serial: String,
    private val source: TreeSource,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val wallClock: () -> Long,
    private val isOn: () -> Boolean,
    private val frozen: () -> Boolean,
    private val density: suspend () -> Int?,
    private val screenSize: suspend () -> Pair<Int, Int>?,
    private val frame: () -> Pixels?,
    /** Where the frame is grabbed and sampled: off the UI thread. */
    private val work: kotlin.coroutines.CoroutineContext,
) {
    private val _run = MutableStateFlow<A11yRun>(A11yRun.NotChecked)
    val run: StateFlow<A11yRun> = _run.asStateFlow()

    /** The filter chip picked; null is All. */
    val filter = MutableStateFlow<IssueKind?>(null)

    /** The issue whose row is open (and whose node is boxed on the mirror). */
    val expanded = MutableStateFlow<A11yIssue?>(null)

    /** "Check again when the screen changes": off until the user turns it on. */
    val autoCheck = MutableStateFlow(false)

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val oneAtATime = Mutex()
    private var loop: Job? = null
    private var manual: Job? = null
    private var lastEnd = Long.MIN_VALUE / 2

    /** The issues the filter lets through. */
    fun shown(): List<A11yIssue> {
        val done = _run.value as? A11yRun.Done ?: return emptyList()
        val f = filter.value ?: return done.issues
        return done.issues.filter { it.kind == f }
    }

    fun check() {
        if (!isOn()) return
        manual?.cancel()
        manual = scope.launch { runCheck() }
    }

    internal fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            for (signal in wake) {
                if (!autoCheck.value || frozen()) continue
                val wait = lastEnd + CHECK_GAP_MS - clock()
                if (wait > 0) delay(wait)
                if (!autoCheck.value || frozen()) continue
                wake.tryReceive()
                runCheck()
            }
        }
    }

    internal fun onScreenChanged() {
        if (isOn() && autoCheck.value && !frozen()) wake.trySend(Unit)
    }

    /** Off: drops a check in flight and what was found. */
    fun stop() {
        loop?.cancel()
        manual?.cancel()
        loop = null
        manual = null
        _run.value = A11yRun.NotChecked
        expanded.value = null
        filter.value = null
    }

    private suspend fun runCheck() = oneAtATime.withLock {
        _run.value = A11yRun.Checking
        val result = try {
            val tree = source.read(serial)
            val dpi = density()
            val size = screenSize()
            val pixels = withContext(work) { frame() }
            val issues = labelIssues(tree) + (dpi?.let { targetIssues(tree, it) } ?: emptyList()) +
                contrast(tree, pixels, size, dpi ?: 160)
            A11yRun.Done(issues, app(tree), wallClock())
        } catch (e: CancellationException) {
            throw e
        } catch (e: TreeReadException) {
            A11yRun.Failed(e.reason)
        } catch (e: Exception) {
            A11yRun.Failed(e.message ?: "Couldn't reach the phone")
        }
        lastEnd = clock()
        expanded.value = null
        _run.value = result
    }

    private fun contrast(tree: ScreenTree, pixels: Pixels?, size: Pair<Int, Int>?, dpi: Int): List<A11yIssue> {
        pixels ?: return emptyList()
        val (sw, sh) = size ?: tree.size?.let { it.right to it.bottom } ?: return emptyList()
        return tree.all().map { it.first }.filter { !it.text.isNullOrBlank() }.mapNotNull { node ->
            val region = pixels.region(treeToFrame(node.bounds, sw, sh, pixels.width, pixels.height))
            contrastIssue(node, region, node.bounds.height, dpi)
        }.toList()
    }

    private fun app(tree: ScreenTree): String =
        tree.all().mapNotNull { it.first.pkg }.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: ""
}
