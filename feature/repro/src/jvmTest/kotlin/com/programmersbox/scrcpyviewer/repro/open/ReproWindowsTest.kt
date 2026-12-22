package com.programmersbox.scrcpyviewer.repro.open

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
}
