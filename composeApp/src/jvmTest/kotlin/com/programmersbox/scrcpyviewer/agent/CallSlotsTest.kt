package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallSlotsTest {
    private val refused = "refused"

    /** Starts [n] calls that hold their slot until [release] completes. */
    private fun kotlinx.coroutines.test.TestScope.hold(slots: CallSlots, n: Int, wait: Boolean, release: CompletableDeferred<Unit>) =
        List(n) { async { slots.run(wait, refused = { refused }) { release.await(); "done" } } }

    @Test
    fun `a fifth call waits for a free slot and runs when one frees`() = runTest {
        val slots = CallSlots(calls = 4, waits = 2, queueMs = 10_000)
        val release = CompletableDeferred<Unit>()
        val firstDone = CompletableDeferred<Unit>()
        launch { delay(3_000); firstDone.complete(Unit) }
        val first = hold(slots, 1, wait = false, firstDone)
        hold(slots, 3, wait = false, release)
        runCurrent()
        val fifth = async { slots.run(wait = false, refused = { refused }) { "ran at $currentTime" } }
        advanceTimeBy(2_999)
        assertFalse(fifth.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals("done", first.single().await())
        assertEquals("ran at 3000", fifth.await())
        release.complete(Unit)
    }

    @Test
    fun `a fifth call is refused after 10 s without a free slot`() = runTest {
        val slots = CallSlots(calls = 4, waits = 2, queueMs = 10_000)
        val release = CompletableDeferred<Unit>()
        hold(slots, 4, wait = false, release)
        runCurrent()
        val fifth = async { slots.run(wait = false, refused = { refused }) { "ran" } }
        advanceTimeBy(9_999)
        assertFalse(fifth.isCompleted)
        assertEquals(refused, fifth.await())
        assertEquals(10_000, currentTime, "refused at the 10 s mark")
        // The refused call took no slot: once one frees, the next call runs at once.
        release.complete(Unit)
        runCurrent()
        assertEquals("ran", slots.run(wait = false, refused = { refused }) { "ran" })
    }

    @Test
    fun `queued calls get slots in the order they asked`() = runTest {
        val slots = CallSlots(calls = 1, waits = 1, queueMs = 10_000)
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        val holder = async { slots.run(wait = false, refused = { -1 }) { gate.await(); 0 } }
        runCurrent()
        val queued = (1..3).map { n -> async { slots.run(wait = false, refused = { -1 }) { order += n; n } }.also { runCurrent() } }
        gate.complete(Unit)
        holder.await()
        queued.forEach { it.await() }
        assertEquals(listOf(1, 2, 3), order)
    }

    @Test
    fun `a third wait queues for a wait slot without holding a call slot`() = runTest {
        val slots = CallSlots(calls = 4, waits = 2, queueMs = 10_000)
        val release = CompletableDeferred<Unit>()
        hold(slots, 2, wait = true, release)
        runCurrent()
        val third = async { slots.run(wait = true, refused = { refused }) { "waited" } }
        runCurrent()
        // Two waits run and one waits for a wait slot: two plain calls still fit at once.
        val plain = List(2) { async { slots.run(wait = false, refused = { refused }) { "plain" } } }
        runCurrent()
        assertTrue(plain.all { it.isCompleted })
        assertFalse(third.isCompleted)
        advanceTimeBy(10_001)
        assertEquals(refused, third.await())
        release.complete(Unit)
    }

    @Test
    fun `cancelling a queued call (client gone) frees its place and takes no slot`() = runTest {
        val slots = CallSlots(calls = 1, waits = 1, queueMs = 10_000)
        val gate = CompletableDeferred<Unit>()
        val holder = async { slots.run(wait = true, refused = { refused }) { gate.await(); "held" } }
        runCurrent()
        val queued = launch { slots.run(wait = true, refused = { refused }) { "never" } }
        runCurrent()
        advanceTimeBy(1_000)
        queued.cancel()
        runCurrent()
        assertTrue(queued.isCancelled)
        gate.complete(Unit)
        assertEquals("held", holder.await())
        // Both the wait slot and the call slot are free again.
        assertEquals("next", slots.run(wait = true, refused = { refused }) { "next" })
        assertEquals(1_000, currentTime)
    }
}
