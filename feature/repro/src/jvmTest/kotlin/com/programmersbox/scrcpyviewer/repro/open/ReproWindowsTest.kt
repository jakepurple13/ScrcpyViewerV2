package com.programmersbox.scrcpyviewer.repro.open

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ReproWindowsTest {
    private val cache = Files.createTempDirectory("repro-cache").resolve("repro")

    @Test
    fun startClearsLeftovers() {
        Files.createDirectories(cache.resolve("old"))
        cache.resolve("old/video.mp4").writeText("x")
        ReproWindows(cache)
        assertTrue(Files.notExists(cache.resolve("old")))
    }

    @Test
    fun eachOpenGetsItsOwnFolder() {
        val w = ReproWindows(cache)
        val a = w.newWorkDir()
        val b = w.newWorkDir()
        assertNotEquals(a, b)
        assertTrue(a.startsWith(cache) && b.startsWith(cache))
    }

    @Test
    fun aCancelledOpenLeavesNothing() = runBlocking {
        val w = ReproWindows(cache)
        val dir = w.newWorkDir()
        val started = CompletableDeferred<Unit>()
        val job = async {
            cleanedUpIfCancelled(dir) {
                withContext(Dispatchers.IO) {
                    started.complete(Unit)
                    // Blocking work goes on after the cancel, as a zip read does.
                    Thread.sleep(200)
                    Files.createDirectories(dir)
                    dir.resolve("video.mp4").writeText("x")
                }
            }
        }
        started.await()
        job.cancel()
        runCatching { job.await() }
        assertTrue(Files.notExists(dir), "left ${dir}")
        assertEquals(true, job.isCancelled)
    }

    @Test
    fun reopeningWhileClosingGivesAFreshWindow() = runBlocking {
        val w = ReproWindows(cache)
        val file = cache.resolveSibling("a.vwrrepro")
        w.open(file)
        val old = w.open.value.single()
        w.markClosing(old)
        val focus = async { kotlinx.coroutines.withTimeoutOrNull(100) { w.focusRequests.first() } }
        kotlinx.coroutines.yield()
        w.open(file)
        assertEquals(null, focus.await(), "a closing window must not be asked to focus")
        val windows = w.open.value
        assertEquals(2, windows.size)
        val fresh = windows.single { !it.closing }
        assertNotEquals(old.id, fresh.id)
        w.close(old)
        assertEquals(listOf(fresh.id), w.open.value.map { it.id })
    }

    @Test
    fun reopeningAnOpenWindowStillFocusesIt() = runBlocking {
        val w = ReproWindows(cache)
        val file = cache.resolveSibling("a.vwrrepro")
        w.open(file)
        val got = async { w.focusRequests.first() }
        kotlinx.coroutines.yield()
        w.open(file)
        assertEquals(1, w.open.value.size)
        assertEquals(w.open.value.single().file, kotlinx.coroutines.withTimeout(1000) { got.await() })
    }
}
