package com.programmersbox.scrcpyviewer.open

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenFileHandoffTest {
    private val root = Files.createTempDirectory("handoff")
    private val inbox = root.resolve("open-inbox")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterTest
    fun stop() = scope.cancel()

    private fun repro(name: String): Path = root.resolve(name).also { it.writeText("zip") }

    @Test
    fun onlyExistingReprosAreTakenFromTheArguments() {
        val a = repro("a.vwrrepro")
        val b = repro("B.VWRREPRO")
        val other = repro("c.zip")
        val args = arrayOf("-psn_0_123", a.toString(), other.toString(), b.toString(), root.resolve("missing.vwrrepro").toString())
        assertEquals(listOf(a, b), reproArgs(args))
    }

    @Test
    fun withNoRunningCopyNothingIsHandedOff() {
        assertFalse(OpenFileHandoff(inbox).handOff(listOf(repro("a.vwrrepro"))))
    }

    @Test
    fun aSecondCopyHandsItsFilesToTheRunningOne() = runBlocking {
        val running = OpenFileHandoff(inbox, pollMs = 20)
        assertTrue(running.claim())
        val got = CopyOnWriteArrayList<Path>()
        running.watch(scope) { got.add(it) }
        val a = repro("a.vwrrepro")
        val b = repro("b c.vwrrepro")
        assertTrue(OpenFileHandoff(inbox).handOff(listOf(a, b)), "a running copy holds the lock")
        withTimeout(5_000) { while (got.size < 2) delay(10) }
        assertEquals(listOf(a, b), got.toList())
        // Each handoff is read once, then removed.
        withTimeout(5_000) { while (inbox.listDirectoryEntries("*.open").isNotEmpty()) delay(10) }
    }
}
