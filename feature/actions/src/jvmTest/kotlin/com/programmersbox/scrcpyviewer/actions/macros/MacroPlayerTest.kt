package com.programmersbox.scrcpyviewer.actions.macros

import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MacroPlayerTest {
    private val addAt1800 = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Add to cart"))
    private val empty = screen()
    private val add = StepTarget(resourceId = "com.x:id/add", text = "Add to cart")

    private suspend fun TestScope.play(
        tree: FakeTree, steps: List<MacroStep>, input: FakeStepInput = FakeStepInput(),
        timing: PlayTiming = PlayTiming.KeepMyTiming, texts: Map<Int, String> = emptyMap(), onStep: (Int) -> Unit = {},
    ) = MacroPlayer(tree, { IntSize(1080, 2340) }) { testScheduler.currentTime }.play("s", steps, timing, input, texts, onStep)

    @Test
    fun tapsTheElementWhereItIsNow() = runTest {
        val input = FakeStepInput()
        assertEquals(PlayResult.Done, play(FakeTree(addAt1800), listOf(Tap(Point(0.5f, 0.2f), add)), input))
        assertEquals(listOf("tap 0.50,0.79"), input.calls)
    }

    @Test
    fun waitsForTheElement() = runTest {
        val tree = FakeTree(empty, empty, addAt1800)
        assertEquals(PlayResult.Done, play(tree, listOf(Tap(Point(0.5f, 0.2f), add))))
        assertEquals(3, tree.reads)
    }

    @Test
    fun missingElementFailsAfterFiveSeconds() = runTest {
        val tree = FakeTree(empty)
        val r = play(tree, listOf(Key(4), Tap(Point(0.5f, 0.2f), add)))
        assertEquals(PlayResult.Failed(2, "Step 2: couldn't find “Add to cart”"), r)
        assertTrue(testScheduler.currentTime <= 6_000, "stopped at ${testScheduler.currentTime}")
    }

    @Test
    fun unreadableScreenNamesTheReason() = runTest {
        val r = play(FakeTree(TreeReadException("null root node")), listOf(Tap(Point(0.5f, 0.2f), add)))
        assertEquals(PlayResult.Failed(1, "Step 1: couldn't read the screen (null root node)"), r)
    }

    @Test
    fun positionStepUsesTheCurrentScreen() = runTest {
        val tree = FakeTree(addAt1800)
        val input = FakeStepInput()
        assertEquals(PlayResult.Done, play(tree, listOf(Tap(Point(0.25f, 0.5f), target = null)), input))
        assertEquals(listOf("tap 0.25,0.50"), input.calls)
        assertEquals(0, tree.reads)
    }

    @Test
    fun leftOutTextComesFromTexts() = runTest {
        val steps = listOf(Key(4), Key(4), Type(null))
        val input = FakeStepInput()
        assertEquals(PlayResult.Done, play(FakeTree(empty), steps, input, texts = mapOf(3 to "pw")))
        assertEquals("type pw", input.calls.last())
        assertEquals(PlayResult.Failed(3, "Step 3: the text was left out of this macro"), play(FakeTree(empty), steps))
    }

    @Test
    fun adbCantTypeFailsTheStep() = runTest {
        val r = play(FakeTree(empty), listOf(Type("héllo")), FakeStepInput(viaSession = false, canTypeAll = false))
        assertEquals(PlayResult.Failed(1, "Step 1: adb can't type this text (emoji or accents). Open the mirror window to play it."), r)
    }

    @Test
    fun waitForTextTimesOut() = runTest {
        assertEquals(PlayResult.Failed(1, "Step 1: “Added” didn't show in 3 s"), play(FakeTree(empty), listOf(WaitForText("Added", 3000))))
        val shows = FakeTree(empty, screen(xmlNode("[0,100][1080,200]", text = "Added to cart")))
        assertEquals(PlayResult.Done, play(shows, listOf(WaitForText("Added", 3000))))
    }

    @Test
    fun aReadThatFailsAtOnceIsNotRetriedInATightLoop() = runTest {
        var reads = 0
        val fast = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String): com.programmersbox.scrcpyviewer.inspect.ScreenTree {
                check(++reads < 1_000) { "spinning" }
                throw TreeReadException("null root node")
            }
        }
        val r = MacroPlayer(fast, { IntSize(1080, 2340) }) { testScheduler.currentTime }
            .play("s", listOf(WaitForText("Added", 3000)), PlayTiming.KeepMyTiming, FakeStepInput())
        assertEquals(PlayResult.Failed(1, "Step 1: couldn't read the screen (null root node)"), r)
        assertTrue(reads in 2..20, "$reads reads in 3 s")
    }

    @Test
    fun aHungReadDoesNotStretchTheFindWindow() = runTest {
        val hung = object : com.programmersbox.scrcpyviewer.inspect.TreeSource {
            override suspend fun read(serial: String): com.programmersbox.scrcpyviewer.inspect.ScreenTree = kotlinx.coroutines.awaitCancellation()
        }
        val r = MacroPlayer(hung, { IntSize(1080, 2340) }) { testScheduler.currentTime }
            .play("s", listOf(Tap(Point(0.5f, 0.2f), add)), PlayTiming.KeepMyTiming, FakeStepInput())
        assertEquals(PlayResult.Failed(1, "Step 1: couldn't read the screen (the phone took too long to answer)"), r)
        assertTrue(testScheduler.currentTime <= FIND_TIMEOUT_MS + 3_000, "stopped at ${testScheduler.currentTime}")
    }

    @Test
    fun waitForTextIgnoresTextScrolledOffScreen() = runTest {
        val off = screen(xmlNode("[0,2400][1080,2500]", text = "Added to cart"))
        assertEquals(PlayResult.Failed(1, "Step 1: “Added” didn't show in 3 s"), play(FakeTree(off), listOf(WaitForText("Added", 3000))))
    }

    @Test
    fun closedSessionFailsTheStep() = runTest {
        val r = play(FakeTree(empty), listOf(Tap(Point(0.5f, 0.5f))), FakeStepInput(closeAfter = 0))
        assertEquals(PlayResult.Failed(1, "Step 1: the mirror window closed"), r)
    }

    @Test
    fun timingModes() = runTest {
        val input = FakeStepInput()
        val start = testScheduler.currentTime
        play(FakeTree(empty), listOf(Key(4, delayMs = 700)), input, PlayTiming.KeepMyTiming)
        assertEquals(700, testScheduler.currentTime - start)
        assertFalse("settle" in input.calls)

        val screenInput = FakeStepInput()
        play(FakeTree(empty), listOf(Key(4, delayMs = 700), Key(3)), screenInput, PlayTiming.WaitForScreen)
        assertEquals(listOf("settle", "key 4", "settle", "key 3"), screenInput.calls)
    }

    @Test
    fun onStepCountsUp() = runTest {
        val seen = mutableListOf<Int>()
        play(FakeTree(empty), listOf(Key(4), Key(3), WaitFor(10)), onStep = { seen += it })
        assertEquals(listOf(1, 2, 3), seen)
    }

    @Test
    fun lostPhoneFailsTheStep() = runTest {
        val input = object : StepInput by FakeStepInput() {
            override suspend fun key(keycode: Int) = throw java.io.IOException("closed")
        }
        val r = MacroPlayer(FakeTree(empty), { IntSize(1080, 2340) }) { testScheduler.currentTime }
            .play("s", listOf(Key(4)), PlayTiming.KeepMyTiming, input)
        assertEquals(PlayResult.Failed(1, "Step 1: couldn't reach the phone (closed)"), r)
    }

    @Test
    fun refusedInputNamesWhy() = runTest {
        val input = object : StepInput by FakeStepInput() {
            override suspend fun key(keycode: Int) = throw InputRefusedException("SecurityException: requires INJECT_EVENTS")
        }
        val r = MacroPlayer(FakeTree(empty), { IntSize(1080, 2340) }) { testScheduler.currentTime }
            .play("s", listOf(Key(4)), PlayTiming.KeepMyTiming, input)
        assertEquals(PlayResult.Failed(1, "Step 1: the phone refused the input (SecurityException: requires INJECT_EVENTS)"), r)
    }

    @Test
    fun overAdbProblemsNamesSteps() {
        assertEquals(listOf(2, 3), overAdbProblems(listOf(Type("ok"), Type("👋"), Type(null)), mapOf(3 to "é")))
    }
}
