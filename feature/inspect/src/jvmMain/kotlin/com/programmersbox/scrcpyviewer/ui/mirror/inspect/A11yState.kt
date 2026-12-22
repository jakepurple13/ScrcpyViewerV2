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
    /** A check running; [previous] stays on screen meanwhile. */
    data class Checking(val previous: Done?) : A11yRun

    /**
     * The issues found on [app]'s screen at [at] (epoch ms), in check order: labels, targets, contrast. [skipped] names
     * each check that couldn't run, with why ("no mirror frame"). [stale] once the screen rotated after the check.
     */
    data class Done(
        val issues: List<A11yIssue>,
        val app: String,
        val at: Long,
        val skipped: Map<IssueKind, String> = emptyMap(),
        val stale: Boolean = false,
    ) : A11yRun

    /** What to show: the finished check, or the last one while checking again. */
    val result: Done? get() = this as? Done ?: (this as? Checking)?.previous

    data class Failed(val reason: String) : A11yRun
}

/** Least time from one automatic check's end to the next start. */
private const val CHECK_GAP_MS = 1_000L

/**
 * The Accessibility tool of one window: [check] reads the tree once and grabs the mirror's frame for contrast. With
 * [autoCheck] on, [onScreenChanged] checks again (one at a time, [CHECK_GAP_MS] after the last check ended, manual or
 * automatic). Layout's Freeze screen doesn't pause it: freezing belongs to Layout's own reads.
 */
class A11yState internal constructor(
    private val serial: String,
    private val source: TreeSource,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val wallClock: () -> Long,
    private val isOn: () -> Boolean,
    private val density: suspend () -> Int?,
    private val screenSize: suspend () -> Pair<Int, Int>?,
    private val frame: () -> Pixels?,
    /** Where the frame is grabbed and sampled: off the UI thread. */
    private val work: kotlin.coroutines.CoroutineContext,
    private val findings: InspectFindings = InspectFindings(),
) {
    /** The newest agent `check_accessibility` of this phone, for the "Checked by <agent>" card. */
    val agentCheck: StateFlow<AgentCheck?> = findings.of(serial)

    /** Dismisses the agent's check. */
    fun dismissAgentCheck() = findings.clear(serial)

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
        val done = _run.value.result ?: return emptyList()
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
                if (!autoCheck.value) continue
                runCheck(autoGap = true)
            }
        }
    }

    internal fun onScreenChanged(sizeChanged: Boolean) {
        // A rotation moves everything: the old pins would point at the wrong things.
        if (sizeChanged) (_run.value as? A11yRun.Done)?.let { _run.value = it.copy(stale = true) }
        if (isOn() && autoCheck.value) wake.trySend(Unit)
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
        autoCheck.value = false
    }

    private suspend fun runCheck(autoGap: Boolean = false) = oneAtATime.withLock {
        if (autoGap) {
            // Counted from the end of the last check, which may be a manual one that ended while this waited its turn.
            val wait = lastEnd + CHECK_GAP_MS - clock()
            if (wait > 0) delay(wait)
            if (!autoCheck.value || !isOn()) return@withLock
            // Changes that came while waiting are this check's.
            wake.tryReceive()
        }
        val previous = _run.value.result
        _run.value = A11yRun.Checking(previous)
        var tree: ScreenTree? = null
        val result = try {
            // The frame first: the read takes 0.5 to 2 s, and contrast should sample the screen the check began on.
            // A frame released between the lookup and the copy gives null: one more try.
            val pixels = withContext(work) { frame() ?: frame() }
            val read = source.read(serial).also { tree = it }
            // Everything after the dump (shell reads, the rules) stays off the UI thread.
            withContext(work) { analyze(read, pixels) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TreeReadException) {
            A11yRun.Failed(e.reason)
        } catch (e: Exception) {
            A11yRun.Failed(e.message ?: "Couldn't reach the phone")
        }
        lastEnd = clock()
        // Off while the answer was on its way (an error can arrive just after): nothing to show.
        if (!isOn()) return@withLock
        // The open issue stays open when the same element still has it.
        val open = expanded.value
        val read = tree
        expanded.value = if (open != null && read != null && result is A11yRun.Done) {
            val node = read.match(open.node)
            result.issues.firstOrNull { it.kind == open.kind && it.node == node }
        } else {
            null
        }
        _run.value = result
    }

    private suspend fun analyze(tree: ScreenTree, pixels: Pixels?): A11yRun.Done {
        val dpi = runCatching { density() }.getOrNull()
        val size = runCatching { screenSize() }.getOrNull()
        return checkScreen(tree, dpi, size, pixels, wallClock())
    }
}

/**
 * Every check on [tree]: labels always, targets with [densityDpi], contrast with [pixels] (the screen's frame, any
 * scale) and [screenSize] (else the tree's root bounds). A check it can't run is named in [A11yRun.Done.skipped].
 * The tab and the agent's `check_accessibility` both use it.
 */
fun checkScreen(tree: ScreenTree, densityDpi: Int?, screenSize: Pair<Int, Int>?, pixels: Pixels?, at: Long): A11yRun.Done {
    val skipped = LinkedHashMap<IssueKind, String>()
    val targets = if (densityDpi != null) targetIssues(tree, densityDpi) else emptyList<A11yIssue>().also { skipped[IssueKind.Targets] = "screen density unknown" }
    val size = screenSize ?: tree.size?.let { it.right to it.bottom }
    val contrast = when {
        pixels == null -> emptyList<A11yIssue>().also { skipped[IssueKind.Contrast] = "no mirror frame" }
        size == null -> emptyList<A11yIssue>().also { skipped[IssueKind.Contrast] = "screen size unknown" }
        else -> contrastIssues(tree, pixels, size, densityDpi ?: 160)
    }
    return A11yRun.Done(labelIssues(tree) + targets + contrast, mainApp(tree), at, skipped)
}

private fun contrastIssues(tree: ScreenTree, pixels: Pixels, size: Pair<Int, Int>, dpi: Int): List<A11yIssue> {
    val (sw, sh) = size
    return tree.all().map { it.first }.filter { !it.text.isNullOrBlank() }.mapNotNull { node ->
        val region = pixels.region(treeToFrame(node.bounds, sw, sh, pixels.width, pixels.height))
        contrastIssue(node, region, node.bounds.height, dpi)
    }.toList()
}

private fun mainApp(tree: ScreenTree): String =
    tree.all().mapNotNull { it.first.pkg }.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: ""
