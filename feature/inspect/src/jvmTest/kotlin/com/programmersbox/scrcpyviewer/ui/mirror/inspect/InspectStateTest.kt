package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.TreeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class InspectStateTest {
    private fun node(cls: String = "A") = ScreenNode(cls, null, null, null, Bounds(0, 0, 10, 10), "p", false, false, false, false, false, true, false, emptyList())
    private val tree = ScreenTree(listOf(node()))

    /** Answers after [readMs]; the [results] in turn, then [tree]. Counts calls and the most at once. */
    private class FakeSource(val readMs: Long = 500, val results: ArrayDeque<Any> = ArrayDeque(), val tree: ScreenTree) : TreeSource {
        var calls = 0
        var running = 0
        var most = 0
        override suspend fun read(serial: String): ScreenTree {
            calls++
            running++
            most = maxOf(most, running)
            try {
                delay(readMs)
                return when (val r = results.removeFirstOrNull()) {
                    is Throwable -> throw r
                    is ScreenTree -> r
                    else -> tree
                }
            } finally {
                running--
            }
        }
    }

    /** Runs the loop (it lives in backgroundScope, which advanceUntilIdle skips) well past any read and gap. */
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private fun TestScope.state(src: TreeSource, shell: suspend (String) -> String = { "" }) =
        InspectState("s", src, backgroundScope, shell, clock = { testScheduler.currentTime })

    private val live = com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.FakeLiveControl()

    private fun TestScope.liveState(src: TreeSource): Pair<InspectState, com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState> {
        val l = com.programmersbox.scrcpyviewer.ui.mirror.inspect.live.LiveLayoutState(live, backgroundScope)
        val s = InspectState(
            "s", src, backgroundScope, { "" }, clock = { testScheduler.currentTime }, wallClock = { testScheduler.currentTime },
            live = l,
        )
        return s to l
    }

    private val on = com.programmersbox.scrcpyviewer.inspect.live.LiveState.On(10, 1)

    @Test
    fun liveChangesTriggerReadsWithoutTheOneSecondGap() = runTest {
        live.state.value = on
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        assertEquals(1, src.calls)
        live.changeFlow.emit(1)
        advanceTimeBy(300); runCurrent() // t = 400: debounced 100 ms, read 200..250
        assertEquals(2, src.calls)
        live.changeFlow.emit(2)
        advanceTimeBy(300); runCurrent() // t = 700: a 1 s gap would hold this read until 1250
        assertEquals(3, src.calls)
    }

    @Test
    fun changesAreDebouncedAndFrozenStopsThem() = runTest {
        live.state.value = on
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        repeat(5) { live.changeFlow.emit(it.toLong()); advanceTimeBy(10) }
        advanceTimeBy(500); runCurrent()
        // Sampled every 100 ms: five notices in 50 ms read once or twice, never five times.
        assertTrue(src.calls in 2..3, "five changes: ${src.calls - 1} reads")
        val beforeFreeze = src.calls
        s.setFrozen(true)
        live.changeFlow.emit(9)
        advanceTimeBy(500); runCurrent()
        assertEquals(beforeFreeze, src.calls)
    }

    @Test
    fun mirrorFrameChangesDontReadWhileLive() = runTest {
        live.state.value = on
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        repeat(3) { s.onScreenChanged(false) }
        settle()
        assertEquals(1, src.calls)
    }

    @Test
    fun droppingToOffReturnsToTheOneSecondGap() = runTest {
        live.state.value = on
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        live.state.value = com.programmersbox.scrcpyviewer.inspect.live.LiveState.Off; runCurrent()
        s.onScreenChanged(false)
        advanceTimeBy(500); runCurrent() // t = 600: inside the second after the read ended at 50
        assertEquals(1, src.calls)
        advanceTimeBy(600); runCurrent()
        assertEquals(2, src.calls)
        live.changeFlow.emit(1)
        settle()
        assertEquals(2, src.calls, "no notices once off")
    }

    @Test
    fun aScreenThatNeverStopsStillGetsReads() = runTest {
        // The phone sends a notice at most every 100 ms: a steady stream must still read, not wait for quiet.
        live.state.value = on
        val src = FakeSource(readMs = 30, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        // 90 ms apart: the phone's 100 ms gap plus adb jitter either way.
        repeat(22) { live.changeFlow.emit(it.toLong()); advanceTimeBy(90); runCurrent() }
        assertTrue(src.calls >= 10, "reads during 2 s of notices: ${src.calls}")
    }

    @Test
    fun goingLiveReadsAtOnce() = runTest {
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        assertEquals(1, src.calls)
        live.state.value = on; runCurrent()
        advanceTimeBy(200); runCurrent()
        assertEquals(2, src.calls, "the snapshot tree is replaced without waiting for a change")
    }

    @Test
    fun turningLayoutOffClosesTheCardAndMenu() = runTest {
        val (s, l) = liveState(FakeSource(tree = tree))
        s.setOn(InspectTool.Layout, true)
        l.openSheet(); runCurrent()
        l.menuOpen.value = true
        s.setOn(InspectTool.Layout, false); runCurrent()
        assertNull(l.sheet.value)
        assertEquals(false, l.menuOpen.value)
    }

    @Test
    fun turningLayoutOnProbes() = runTest {
        val (s, _) = liveState(FakeSource(tree = tree))
        s.setOn(InspectTool.Layout, true)
        settle()
        assertEquals(1, live.probeSoons)
    }

    @Test
    fun anAnimatingSnapshotFailureReachesTheHint() = runTest {
        val src = FakeSource(results = ArrayDeque(listOf(TreeReadException("ERROR: could not get idle state."))), tree = tree)
        val (s, l) = liveState(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        assertTrue(l.hintShown.value)
    }

    @Test
    fun lastReadAtIsSetAfterEachRead() = runTest {
        val src = FakeSource(readMs = 50, tree = tree)
        val (s, _) = liveState(src)
        assertEquals(null, s.lastReadAt.value)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100); runCurrent()
        assertEquals(50L, s.lastReadAt.value)
    }

    @Test
    fun turningOnReadsOnce() = runTest {
        val src = FakeSource(tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        assertEquals(1, src.calls)
        assertEquals(LayoutRead.Ready(tree), s.layout.value)
    }

    @Test
    fun noReadWhileOffFrozenOrMinimized() = runTest {
        val src = FakeSource(tree = tree)
        val s = state(src)
        s.onScreenChanged(false)
        settle()
        assertEquals(0, src.calls, "off")
        s.setOn(InspectTool.Layout, true)
        settle()
        assertEquals(1, src.calls)
        s.setFrozen(true)
        s.onScreenChanged(false)
        settle()
        assertEquals(1, src.calls, "frozen")
        s.setFrozen(false)
        settle()
        val afterThaw = src.calls
        s.setMinimized(true)
        s.onScreenChanged(false)
        settle()
        assertEquals(afterThaw, src.calls, "minimized")
    }

    @Test
    fun changeWaitsOneSecondAfterLastRead() = runTest {
        val src = FakeSource(readMs = 500, tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(700)
        runCurrent()
        assertEquals(1, src.calls)
        repeat(3) { s.onScreenChanged(false) }
        advanceTimeBy(799) // t = 1499: still inside the second after the read ended at 500
        runCurrent()
        assertEquals(1, src.calls)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(2, src.calls)
        settle()
        assertEquals(2, src.calls, "three changes, one read")
    }

    @Test
    fun neverTwoAtOnce() = runTest {
        val src = FakeSource(readMs = 3000, tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100)
        s.onScreenChanged(false)
        s.retry()
        settle()
        assertEquals(1, src.most)
    }

    @Test
    fun offDuringReadDropsResult() = runTest {
        val src = FakeSource(readMs = 500, tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100)
        s.picked.value = node("Old")
        s.setOn(InspectTool.Layout, false)
        settle()
        assertEquals(LayoutRead.Idle, s.layout.value)
        assertNull(s.picked.value)
        assertNull(s.hovered.value)
    }

    @Test
    fun minimizeTurnsAllOffAndRestoreLeavesOff() = runTest {
        val s = state(FakeSource(tree = tree))
        s.setOn(InspectTool.Layout, true)
        s.setMinimized(true)
        assertEquals(emptySet(), s.on.value)
        s.setMinimized(false)
        assertEquals(emptySet(), s.on.value)
    }

    @Test
    fun sizeChangeHidesTreeAndReads() = runTest {
        val src = FakeSource(tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        s.picked.value = node()
        s.onScreenChanged(true)
        assertEquals(LayoutRead.Reading(null), s.layout.value)
        assertNull(s.picked.value)
        settle()
        assertEquals(2, src.calls)
        assertEquals(LayoutRead.Ready(tree), s.layout.value)
    }

    @Test
    fun failureKeepsLastTree() = runTest {
        val src = FakeSource(results = ArrayDeque(listOf(tree, TreeReadException("x"))), tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        s.onScreenChanged(false)
        settle()
        assertEquals(LayoutRead.Failed("x", tree), s.layout.value)
    }

    @Test
    fun retryReads() = runTest {
        val src = FakeSource(results = ArrayDeque(listOf(TreeReadException("x"))), tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        assertIs<LayoutRead.Failed>(s.layout.value)
        s.retry()
        settle()
        assertEquals(2, src.calls)
        assertEquals(LayoutRead.Ready(tree), s.layout.value)
    }

    @Test
    fun chipNamesLayout() = runTest {
        val s = state(FakeSource(tree = tree))
        assertNull(s.chip.value)
        s.setOn(InspectTool.Layout, true)
        assertEquals("Layout on", s.chip.value)
    }

    @Test
    fun readsDensityAndSizeOnce() = runTest {
        val cmds = mutableListOf<String>()
        val s = state(FakeSource(tree = tree)) { cmd ->
            cmds += cmd
            if (cmd == "wm density") "Physical density: 440" else "Physical size: 1080x2340"
        }
        s.setOn(InspectTool.Layout, true)
        settle()
        s.setOn(InspectTool.Layout, false)
        s.setOn(InspectTool.Layout, true)
        settle()
        assertEquals(440, s.densityDpi.value)
        assertEquals(1080 to 2340, s.screenSize.value)
        assertEquals(listOf("wm density", "wm size"), cmds)
    }

    @Test
    fun freezingDuringTheGapSkipsTheRead() = runTest {
        val src = FakeSource(readMs = 100, tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(150) // the first read ends at 100 ms
        runCurrent()
        assertEquals(1, src.calls)
        s.onScreenChanged(false) // waits out the 1 s gap
        advanceTimeBy(300)
        runCurrent()
        s.setFrozen(true)
        settle()
        assertEquals(1, src.calls, "no read once frozen")
    }

    private fun button(id: String, top: Int) =
        ScreenNode("android.widget.Button", id, "Add", null, Bounds(0, top, 100, top + 40), "p", true, false, false, false, false, true, false, emptyList())

    @Test
    fun aNewReadKeepsThePickedElementAtItsNewPlace() = runTest {
        val before = ScreenTree(listOf(button("p:id/add", 100), button("p:id/other", 300)))
        val after = ScreenTree(listOf(button("p:id/other", 0), button("p:id/add", 60)))
        val src = FakeSource(results = ArrayDeque(listOf<Any>(before, after)), tree = after)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        s.picked.value = before.roots[0]
        s.hovered.value = before.roots[1]
        s.onScreenChanged(false)
        settle()
        assertEquals(after.roots[1], s.picked.value, "the same button, moved")
        assertEquals(after.roots[0], s.hovered.value)
    }

    @Test
    fun aNewReadDropsAPickedElementThatIsGone() = runTest {
        val before = ScreenTree(listOf(button("p:id/add", 100)))
        val after = ScreenTree(listOf(button("p:id/other", 0)))
        val src = FakeSource(results = ArrayDeque(listOf<Any>(before, after)), tree = after)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        s.picked.value = before.roots[0]
        s.onScreenChanged(false)
        settle()
        assertNull(s.picked.value)
    }

    @Test
    fun aReadStartedBeforeARotationNeverLands() = runTest {
        val before = ScreenTree(listOf(node("Before")))
        val after = ScreenTree(listOf(node("After")))
        val src = FakeSource(readMs = 500, results = ArrayDeque(listOf(before, after)), tree = after)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        advanceTimeBy(100)
        runCurrent()
        s.onScreenChanged(true)
        // The old read ends at 500: its tree is the pre-rotation screen.
        advanceTimeBy(450)
        runCurrent()
        assertEquals(LayoutRead.Reading(null), s.layout.value, "the pre-rotation tree must not land")
        settle()
        assertEquals(LayoutRead.Ready(after), s.layout.value)
    }

    @Test
    fun rotatingWhileFrozenDropsTheOldTree() = runTest {
        val src = FakeSource(tree = tree)
        val s = state(src)
        s.setOn(InspectTool.Layout, true)
        settle()
        s.picked.value = node()
        s.setFrozen(true)
        s.onScreenChanged(true)
        settle()
        assertEquals(LayoutRead.Reading(null), s.layout.value, "old boxes would point at the wrong places")
        assertNull(s.picked.value)
        assertEquals(1, src.calls, "still frozen: no read")
        s.setFrozen(false)
        settle()
        assertEquals(LayoutRead.Ready(tree), s.layout.value)
    }
}
