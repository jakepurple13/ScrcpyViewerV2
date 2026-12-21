package com.programmersbox.scrcpyviewer.scrcpy

import com.programmersbox.scrcpyviewer.options.OptionValues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SessionSentTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun session(vararg options: Pair<String, String?>) =
        ScrcpySession("s1", OptionValues(mapOf(*options)), { _, _ -> error("not started") }, { _, _ -> null }, { _, _ -> null }, scope)

    @Test
    fun queuedMessagesArePublished(): Unit = runBlocking {
        val s = session()
        val key = ControlMessage.InjectKeycode(0, 4, 0, 0)
        // Unconfined: the collector resumes inside offer's emit, not on a busy Default pool later.
        val seen = scope.async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { s.sent.first() }
        s.offer(key)
        assertEquals(key, withTimeout(10_000) { seen.await() })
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
