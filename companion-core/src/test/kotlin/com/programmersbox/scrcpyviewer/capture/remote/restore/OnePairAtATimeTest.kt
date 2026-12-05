package com.programmersbox.scrcpyviewer.capture.remote.restore

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class OnePairAtATimeTest {
    private val pairs = OnePairAtATime()

    /** A pair that blocks its thread (as Kadb's does) until [release] opens. */
    private val release = CountDownLatch(1)
    private val started = CountDownLatch(1)
    private val stuck: suspend () -> Boolean = {
        started.countDown()
        release.await(30, TimeUnit.SECONDS)
        true
    }

    @Test fun timeoutReturnsAtOnce(): Unit = runBlocking {
        val began = System.nanoTime()
        assertNull(pairs.run(200.milliseconds, stuck))
        assertTrue(System.nanoTime() - began < 2_000_000_000L, "returned after the timeout, not when the pair ended")
        release.countDown()
    }

    @Test fun cancelReturnsAtOnce(): Unit = runBlocking {
        val done = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO) {
            try {
                pairs.run(30.seconds, stuck)
            } finally {
                done.complete(Unit)
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancel()
        withTimeout(1.seconds) { done.await() }
        release.countDown()
    }

    @Test fun aSecondPairWhileOneIsStuckFailsFast(): Unit = runBlocking {
        assertNull(pairs.run(100.milliseconds, stuck))
        val began = System.nanoTime()
        assertFailsWith<IOException> { pairs.run(30.seconds) { true } }
        assertTrue(System.nanoTime() - began < 1_000_000_000L)
        // Once the stuck pair ends, pairs work again.
        release.countDown()
        withTimeout(5.seconds) {
            while (true) {
                val ok = runCatching { pairs.run(5.seconds) { true } }.getOrNull()
                if (ok == true) break
                kotlinx.coroutines.delay(20)
            }
        }
        assertEquals(true, pairs.run(5.seconds) { true })
    }
}
