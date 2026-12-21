package com.programmersbox.scrcpyviewer.scrcpy

import com.programmersbox.scrcpyviewer.options.OptionValues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SessionSentTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun session(vararg options: Pair<String, String?>) =
        // The session connects as it's made: a launcher that never returns keeps it open (one that throws tears it
        // down, and offer then refuses, racing the test).
        ScrcpySession("s1", OptionValues(mapOf(*options)), { _, _ -> awaitCancellation() }, { _, _ -> null }, { _, _ -> null }, scope)

    @Test
    fun queuedMessagesArePublished(): Unit = runBlocking {
        val s = session()
        val key = ControlMessage.InjectKeycode(0, 4, 0, 0)
        val seen = scope.async(start = CoroutineStart.UNDISPATCHED) { s.sent.first() }
        assertTrue(s.offer(key))
        assertEquals(SentInput(key, InputSender.You), withTimeout(5_000) { seen.await() })
    }

    @Test
    fun offerCarriesItsSender(): Unit = runBlocking {
        val s = session()
        val m1 = ControlMessage.InjectKeycode(0, 4, 0, 0)
        val m2 = ControlMessage.InjectKeycode(1, 4, 0, 0)
        val seen = scope.async(start = CoroutineStart.UNDISPATCHED) { s.sent.take(2).toList() }
        assertTrue(s.offer(m1, InputSender.Agent("Claude Code")))
        assertTrue(s.offer(m2))
        assertEquals(listOf(SentInput(m1, InputSender.Agent("Claude Code")), SentInput(m2, InputSender.You)), withTimeout(5_000) { seen.await() })
    }

    @Test
    fun viewOnlyPublishesNothing(): Unit = runBlocking {
        val s = session("no-control" to null)
        val got = scope.launch(start = CoroutineStart.UNDISPATCHED) { s.sent.first() }
        s.offer(ControlMessage.InjectKeycode(0, 4, 0, 0))
        assertNull(withTimeoutOrNull(300) { got.join() })
        got.cancel()
    }
}
