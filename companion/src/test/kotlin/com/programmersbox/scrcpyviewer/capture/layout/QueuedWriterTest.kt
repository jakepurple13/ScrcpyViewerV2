package com.programmersbox.scrcpyviewer.capture.layout

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueuedWriterTest {
    @Test
    fun aStuckWriteNeverBlocksTheCaller() {
        val release = CountDownLatch(1)
        val written = mutableListOf<String>()
        val done = CountDownLatch(3)
        val w = QueuedWriter(write = { release.await(); synchronized(written) { written += it }; done.countDown() }, onFailure = {})
        val start = System.nanoTime()
        repeat(3) { assertTrue(w.offer("line $it")) }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 500, "offer returned while the write was stuck")
        release.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("line 0", "line 1", "line 2"), written)
        w.close()
    }

    @Test
    fun aFullQueueRefusesInsteadOfWaiting() {
        val release = CountDownLatch(1)
        val w = QueuedWriter(write = { release.await() }, onFailure = {}, capacity = 2)
        // One is taken by the stuck write; two wait; the next is refused.
        val results = (0 until 6).map { w.offer("x") }
        assertFalse(results.last())
        release.countDown()
        w.close()
    }

    @Test
    fun aFailedWriteReportsOnceAndStops() {
        var failures = 0
        val failed = CountDownLatch(1)
        val w = QueuedWriter(write = { throw java.io.IOException("broken pipe") }, onFailure = { failures++; failed.countDown() })
        w.offer("a")
        assertTrue(failed.await(5, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertFalse(w.offer("b"))
        assertEquals(1, failures)
    }
}
