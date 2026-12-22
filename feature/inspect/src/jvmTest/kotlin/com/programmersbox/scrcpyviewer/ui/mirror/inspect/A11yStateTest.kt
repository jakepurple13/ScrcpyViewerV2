package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import com.programmersbox.scrcpyviewer.media.VideoFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.IRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class A11yStateTest {
    private fun n(
        cls: String, id: String? = null, text: String? = null, desc: String? = null, b: Bounds, clickable: Boolean = true,
        pkg: String = "com.trailhead", children: List<ScreenNode> = emptyList(),
    ) = ScreenNode(cls, id, text, desc, b, pkg, clickable, false, false, false, false, true, false, children)

    private val unlabeled = n("android.widget.ImageButton", "p:id/search_btn", b = Bounds(0, 0, 200, 200))
    private val small = n("android.widget.ImageButton", "p:id/fav_1", desc = "Save", b = Bounds(300, 0, 320, 20))
    private val note = n("android.widget.TextView", text = "Free shipping", b = Bounds(0, 200, 1080, 260), clickable = false)
    private val tree = ScreenTree(listOf(n("android.widget.FrameLayout", b = Bounds(0, 0, 1080, 2340), clickable = false, children = listOf(unlabeled, small, note))))

    private class Source(val tree: ScreenTree, val readMs: Long = 500) : TreeSource {
        var calls = 0
        override suspend fun read(serial: String): ScreenTree {
            calls++
            delay(readMs)
            return tree
        }
    }

    private val shellCalls = mutableListOf<String>()
    private fun shell(cmd: String): String {
        shellCalls += cmd
        return when (cmd) {
            "wm density" -> "Physical density: 160\n"
            "wm size" -> "Physical size: 1080x2340\n"
            else -> ""
        }
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private val workThread = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "a11y-work") }
    private val shellThreads = mutableListOf<String>()

    @kotlin.test.AfterTest
    fun stopWork() = workThread.shutdown()

    private fun TestScope.state(src: TreeSource = Source(tree), density: String? = "Physical density: 160\n", offThread: Boolean = false) =
        InspectState(
            "s", src, backgroundScope, { cmd ->
                // The coroutine debug agent adds " @coroutine#n".
                shellThreads += Thread.currentThread().name.substringBefore(" @")
                if (cmd == "wm density") shell(cmd).let { density ?: error("no density") } else shell(cmd)
            }, clock = { testScheduler.currentTime },
            work = if (offThread) workThread.asCoroutineDispatcher() else kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
        )

    /** A 540 × 1170 frame (half the screen): white, with rows 100 to 130 30 % grey text. */
    private fun halfFrame(): VideoFrame = VideoFrame.of(
        Bitmap().apply {
            allocN32Pixels(540, 1170)
            erase(0xFFFBFAF6.toInt())
            erase(0xFFB5B3AA.toInt(), IRect.makeXYWH(0, 100, 100, 30))
        },
    )

    @Test
    fun checkReadsOnceAndListsIssuesInOrder() = runTest {
        val src = Source(tree)
        val s = state(src)
        s.frameSource = { halfFrame() }
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        assertEquals(1, src.calls)
        val done = assertIs<A11yRun.Done>(s.a11y.run.value)
        assertEquals(listOf(IssueKind.Labels, IssueKind.Targets, IssueKind.Contrast), done.issues.map { it.kind })
    }

    @Test
    fun checkNeedsAccessibilityOn() = runTest {
        val src = Source(tree)
        val s = state(src)
        s.a11y.check()
        settle()
        assertEquals(0, src.calls)
        assertEquals(A11yRun.NotChecked, s.a11y.run.value)
    }

    @Test
    fun offDuringCheckDropsResult() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(A11yRun.Checking(null), s.a11y.run.value)
        s.setOn(InspectTool.Accessibility, false)
        settle()
        assertEquals(A11yRun.NotChecked, s.a11y.run.value)
    }

    @Test
    fun densityIsReadWhenLayoutHasNot() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        s.a11y.check()
        settle()
        assertEquals(1, shellCalls.count { it == "wm density" })
        assertEquals(160, s.densityDpi.value)
    }

    @Test
    fun noFrameSkipsContrastOnly() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        val done = assertIs<A11yRun.Done>(s.a11y.run.value)
        assertEquals(listOf(IssueKind.Labels, IssueKind.Targets), done.issues.map { it.kind })
    }

    @Test
    fun contrastSamplesAScaledFrame() = runTest {
        val s = state()
        s.frameSource = { halfFrame() }
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        val contrast = assertIs<A11yRun.Done>(s.a11y.run.value).issues.single { it.kind == IssueKind.Contrast }
        assertEquals(note, contrast.node)
        assertTrue("#B5B3AA on #FBFAF6" in contrast.detail, contrast.detail)
    }

    @Test
    fun autoCheckFollowsScreenChanges() = runTest {
        val src = Source(tree)
        val s = state(src)
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        s.onScreenChanged(false)
        settle()
        assertEquals(1, src.calls, "auto check is off")
        s.a11y.autoCheck.value = true
        s.onScreenChanged(false)
        settle()
        assertEquals(2, src.calls)
        // Freeze screen belongs to Layout: it doesn't pause this tool's own check.
        s.setFrozen(true)
        s.onScreenChanged(false)
        settle()
        assertEquals(3, src.calls, "frozen Layout doesn't pause the accessibility check")
    }

    @Test
    fun appIsTheMostCommonPackage() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        assertEquals("com.trailhead", assertIs<A11yRun.Done>(s.a11y.run.value).app)
    }

    @Test
    fun filterAndShown() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        s.a11y.filter.value = IssueKind.Targets
        assertEquals(listOf(small), s.a11y.shown().map { it.node })
    }

    @Test
    fun grabReadsArgb() {
        val p = assertIs<Pixels>(halfFrame().grab())
        assertEquals(540, p.width)
        assertEquals(0xFFB5B3AA.toInt(), p.argb[100 * 540 + 5])
        assertEquals(0xFFFBFAF6.toInt(), p.argb[5])
        val r = p.region(Bounds(500, 1160, 600, 1200))
        assertEquals(40 to 10, r.width to r.height)
    }

    // Review 1: Check again keeps the last list (and the open issue) on screen.
    @Test
    fun recheckKeepsTheLastResultAndTheOpenIssue() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        val first = assertIs<A11yRun.Done>(s.a11y.run.value)
        s.a11y.expanded.value = first.issues[1]
        s.a11y.check()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(A11yRun.Checking(first), s.a11y.run.value)
        assertEquals(first.issues[1], s.a11y.expanded.value)
        settle()
        assertIs<A11yRun.Done>(s.a11y.run.value)
        assertEquals(small, s.a11y.expanded.value?.node)
    }

    // Review 2: everything after the dump (density, rules, frame) runs on the work context.
    @Test
    fun workAfterTheDumpRunsOffTheCaller() = runTest {
        val s = state(offThread = true)
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)) {
            kotlinx.coroutines.withTimeout(5_000) { while (s.a11y.run.value !is A11yRun.Done) kotlinx.coroutines.delay(10) }
        }
        assertEquals(listOf("a11y-work"), shellThreads.distinct())
    }

    // Review 3: a check that couldn't run says so.
    @Test
    fun skippedChecksAreNamed() = runTest {
        val s = state(density = null)
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        val done = assertIs<A11yRun.Done>(s.a11y.run.value)
        assertEquals(setOf(IssueKind.Contrast, IssueKind.Targets), done.skipped.keys)
        assertEquals("no mirror frame", done.skipped[IssueKind.Contrast])
        assertEquals("screen density unknown", done.skipped[IssueKind.Targets])
    }

    // Review 6: a rotation leaves the old pins pointing at the wrong things.
    @Test
    fun rotationMarksTheResultStale() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        s.onScreenChanged(sizeChanged = true)
        assertTrue(assertIs<A11yRun.Done>(s.a11y.run.value).stale)
    }

    // Review 18: tools start off and aren't remembered.
    @Test
    fun offForgetsAutoCheck() = runTest {
        val s = state()
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.autoCheck.value = true
        s.setOn(InspectTool.Accessibility, false)
        assertEquals(false, s.a11y.autoCheck.value)
    }

    @Test
    fun anErrorThatArrivesAfterOffIsIgnored() = runTest {
        val late = object : TreeSource {
            override suspend fun read(serial: String): ScreenTree {
                // The phone's answer comes whatever the caller does.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delay(500) }
                throw com.programmersbox.scrcpyviewer.inspect.TreeReadException("late failure")
            }
        }
        val s = state(late)
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        advanceTimeBy(100)
        runCurrent()
        s.setOn(InspectTool.Accessibility, false)
        settle()
        assertEquals(A11yRun.NotChecked, s.a11y.run.value, "no failure while the tool is off")
    }

    @Test
    fun autoCheckKeepsItsGapAfterAManualCheck() = runTest {
        val starts = mutableListOf<Long>()
        val src = object : TreeSource {
            override suspend fun read(serial: String): ScreenTree {
                starts += testScheduler.currentTime
                delay(500)
                return tree
            }
        }
        val s = state(src)
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.autoCheck.value = true
        s.a11y.check()
        advanceTimeBy(100)
        runCurrent()
        // The screen changes while the manual check runs; its automatic check must wait a second after it ends.
        s.onScreenChanged(false)
        settle()
        assertEquals(2, starts.size, starts.toString())
        assertTrue(starts[1] - (starts[0] + 500) >= 1_000, "gap after the manual check: $starts")
    }

    @Test
    fun theFrameIsGrabbedBeforeTheTreeIsRead() = runTest {
        val events = mutableListOf<String>()
        val src = object : TreeSource {
            override suspend fun read(serial: String): ScreenTree {
                events += "read"
                delay(500)
                return tree
            }
        }
        val s = state(src)
        s.frameSource = { events += "frame"; halfFrame() }
        s.setOn(InspectTool.Accessibility, true)
        s.a11y.check()
        settle()
        assertEquals(listOf("frame", "read"), events)
        assertTrue(assertIs<A11yRun.Done>(s.a11y.run.value).issues.any { it.kind == IssueKind.Contrast })
    }
}
