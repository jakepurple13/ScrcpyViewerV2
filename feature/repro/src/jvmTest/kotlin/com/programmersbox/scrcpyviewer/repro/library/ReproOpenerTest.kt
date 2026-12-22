package com.programmersbox.scrcpyviewer.repro.library

import com.programmersbox.scrcpyviewer.repro.open.ReproWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReproOpenerTest {
    private val root = Files.createTempDirectory("opener")
    private val dir = Files.createDirectories(root.resolve("Scrcpy Vwr"))
    private val windows = ReproWindows(root.resolve("cache"))
    private val library = ReproLibrary(dir, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
    private val said = mutableListOf<String>()
    private val opener = ReproOpener(library, windows, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) { said.add(it) }

    @Test
    fun aReproFromElsewhereIsCopiedInThenOpened() {
        val f = Files.createDirectories(root.resolve("Desktop")).resolve("a.vwrrepro").also { writeTestRepro(it, 1_000) }
        opener.open(f)
        assertEquals(listOf(dir.resolve("a.vwrrepro")), windows.open.value.map { it.file })
        assertEquals(listOf("Copied to Downloads › Scrcpy Vwr"), said)
        assertTrue(Files.exists(f))
        assertEquals(listOf(dir.resolve("a.vwrrepro")), library.entries.value.map { it.file })
    }

    @Test
    fun aReproInTheFolderOpensInPlace() {
        val f = dir.resolve("b.vwrrepro").also { writeTestRepro(it, 1_000) }
        opener.open(f)
        assertEquals(listOf(f), windows.open.value.map { it.file })
        assertTrue(said.isEmpty())
    }

    @Test
    fun aCopyThatFailsStillOpensTheOriginal() {
        val f = root.resolve("c.vwrrepro").also { it.writeText("x") }
        val blocked = ReproOpener(ReproLibrary(root.resolve("missing").also { Files.writeString(it, "a file, not a folder") }, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined), windows, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) { said.add(it) }
        blocked.open(f)
        assertEquals(listOf(f), windows.open.value.map { it.file })
        assertEquals(listOf("Couldn't copy it to Downloads › Scrcpy Vwr"), said)
    }

    @Test
    fun openDoesNotWaitForTheCopy() = kotlinx.coroutines.runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val f = dir.resolve("slow.vwrrepro").also { writeTestRepro(it, 1_000) }
        val slow = ReproOpener(
            library, windows, CoroutineScope(Dispatchers.IO), import = { file, d -> gate.await(); importRepro(file, d) },
        ) { said.add(it) }
        // Called on the UI thread for a drop: it must return while a large file is still copying.
        slow.open(f)
        assertTrue(windows.open.value.isEmpty(), "opened before the copy finished")
        gate.countDown()
        kotlinx.coroutines.withTimeout(5_000) { while (windows.open.value.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(f), windows.open.value.map { it.file })
    }
}
