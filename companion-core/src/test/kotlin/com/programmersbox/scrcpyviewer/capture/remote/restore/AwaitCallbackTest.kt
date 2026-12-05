package com.programmersbox.scrcpyviewer.capture.remote.restore

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AwaitCallbackTest {
    private class Listener(val deliver: (String?) -> Unit)

    @Test fun cancellingStopsTheCallback() = runTest {
        val started = mutableListOf<Listener>()
        val stopped = mutableListOf<Listener>()
        val resolve = async(start = CoroutineStart.UNDISPATCHED) {
            awaitCallback<String?, Listener>(::Listener, start = { started += it }, stop = { stopped += it })
        }
        resolve.cancel()
        assertEquals(started, stopped, "the NSD resolve is stopped when its look is cancelled")
        assertEquals(1, stopped.size)
    }

    @Test fun answerResumesWithoutStopping() = runTest {
        val stopped = mutableListOf<Listener>()
        val result = awaitCallback<String?, Listener>(::Listener, start = { it.deliver("found") }, stop = { stopped += it })
        assertEquals("found", result)
        assertEquals(emptyList(), stopped)
    }
}
