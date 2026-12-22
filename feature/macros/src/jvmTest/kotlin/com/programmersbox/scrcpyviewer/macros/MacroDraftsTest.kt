package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MacroDraftsTest {
    private val store = ActionStore(Files.createTempDirectory("drafts").resolve("actions.json"))
    private val drafts = MacroDrafts(store, CoroutineScope(Job()), Dispatchers.Unconfined)
    private val steps = listOf<MacroStep>(Key(4), Key(3))

    private fun saved() = store.actions.value.filterIsInstance<StepsAction>()

    @Test
    fun goesToThatPhonesWindow() {
        val got = mutableListOf<Pair<String, List<MacroStep>>>()
        drafts.join("A") { name: String, s: List<MacroStep> -> got.add(name to s) }
        assertEquals(MacroDraftPlace.MirrorWindow, drafts.offer("A", "Repro Dec 21, 12:30", steps))
        assertEquals(listOf("Repro Dec 21, 12:30" to steps), got)
        assertTrue(saved().isEmpty(), "a window draft is not saved yet")
    }

    @Test
    fun otherPhoneGetsNothing() {
        var called = false
        drafts.join("B") { _, _ -> called = true }
        assertEquals(MacroDraftPlace.Library, drafts.offer("A", "Repro", steps))
        assertEquals(false, called)
        assertEquals(listOf("Repro" to steps), saved().map { it.name to it.steps })
    }

    @Test
    fun noSerialGoesToTheLibrary() {
        drafts.join("A") { _, _ -> error("not for a window") }
        assertEquals(MacroDraftPlace.Library, drafts.offer(null, "Repro", steps))
        assertEquals(1, saved().size)
    }

    @Test
    fun leftWindowNoLongerTakes() {
        drafts.join("A") { _, _ -> error("left") }.close()
        assertEquals(MacroDraftPlace.Library, drafts.offer("A", "Repro", steps))
        // A second save of the same name gets its own.
        drafts.offer("A", "Repro", steps)
        assertEquals(2, saved().map { it.name }.toSet().size)
    }

    @Test
    fun theLibraryWriteLeavesTheCallersThreadAndKeepsOrder() {
        val gate = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            pool.submit { gate.await() }
            val off = MacroDrafts(store, CoroutineScope(Job()), pool.asCoroutineDispatcher())
            assertEquals(MacroDraftPlace.Library, off.offer(null, "Repro", steps))
            assertEquals(MacroDraftPlace.Library, off.offer(null, "Repro", steps))
            assertTrue(saved().isEmpty(), "offer wrote on the caller's thread")
            gate.countDown()
            pool.submit { }.get()
            assertEquals(listOf("Repro", "Repro (2)"), saved().map { it.name })
        } finally {
            gate.countDown()
            pool.shutdown()
        }
    }
}
