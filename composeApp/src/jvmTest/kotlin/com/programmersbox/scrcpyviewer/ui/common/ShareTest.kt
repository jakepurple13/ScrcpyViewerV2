package com.programmersbox.scrcpyviewer.ui.common

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import com.programmersbox.scrcpyviewer.files.DRAG_SWEEP_MIN_AGE_MILLIS
import dev.nucleusframework.share.ShareAnchor
import dev.nucleusframework.share.ShareError
import dev.nucleusframework.share.ShareException
import dev.nucleusframework.share.ShareItem
import dev.nucleusframework.share.ShareRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareTest {
    private val property = "scrcpyviewer.cacheDir"
    private lateinit var tempDir: Path
    private lateinit var root: Path
    private var previous: String? = null

    @BeforeTest
    fun pointCacheAtTemp() {
        previous = System.getProperty(property)
        tempDir = Files.createTempDirectory("share-test")
        root = tempDir.resolve("cache")
        System.setProperty(property, root.toString())
    }

    @AfterTest
    fun restoreCache() {
        if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun mimeForKnownExtensions() {
        fun mime(name: String) = mimeFor(Paths.get(name))
        assertEquals("image/png", mime("a.png"))
        assertEquals("image/jpeg", mime("a.jpg"))
        assertEquals("image/jpeg", mime("a.jpeg"))
        assertEquals("image/gif", mime("a.gif"))
        assertEquals("video/mp4", mime("a.mp4"))
        assertEquals("application/zip", mime("a.zip"))
        assertEquals("text/plain", mime("a.txt"))
        assertEquals("application/json", mime("a.logcat"))
        assertEquals("application/json", mime("a.har"))
        assertEquals("application/json", mime("a.json"))
        assertEquals("application/octet-stream", mime("x.bin"))
        assertEquals("application/octet-stream", mime("noextension"))
        assertEquals("image/png", mime("A.PNG"))
    }

    @Test
    fun shareErrorTextWording() {
        assertEquals("No app can receive this", shareErrorText(ShareException(ShareError.NoHandler)))
        assertEquals("Sharing isn't available here", shareErrorText(ShareException(ShareError.Unsupported)))
        assertEquals("Couldn't read the file to share", shareErrorText(ShareException(ShareError.Io)))
        assertEquals("A share sheet is already open", shareErrorText(ShareException(ShareError.AlreadyOpen)))
        assertEquals("Couldn't share: boom", shareErrorText(ShareException(ShareError.Platform, "boom")))
    }

    @Test
    fun newFileKeepsNameInOwnFolder() {
        val a = ShareFiles.newFile("a.png")
        val b = ShareFiles.newFile("a.png")
        assertEquals("a.png", a.fileName.toString())
        assertEquals("a.png", b.fileName.toString())
        assertTrue(a.parent != b.parent)
        val dir = ShareFiles.dir()
        assertTrue(a.startsWith(dir) && b.startsWith(dir))
        assertTrue(Files.isDirectory(a.parent))
    }

    @Test
    fun clearStaleEmptiesShareDir() {
        val file = ShareFiles.newFile("old.txt")
        Files.writeString(file, "x")
        Files.setLastModifiedTime(file.parent, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 2 * DRAG_SWEEP_MIN_AGE_MILLIS))
        ShareFiles.clearStale()
        assertTrue(Files.isDirectory(ShareFiles.dir()))
        Files.list(ShareFiles.dir()).use { assertEquals(0, it.count()) }
    }

    @Test
    fun clearStaleKeepsAYoungEntryAndRemovesAnOldOne() {
        val young = ShareFiles.newFile("young.txt").also { Files.writeString(it, "x") }
        val old = ShareFiles.newFile("old.txt").also { Files.writeString(it, "x") }
        Files.setLastModifiedTime(old.parent, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 2 * DRAG_SWEEP_MIN_AGE_MILLIS))
        ShareFiles.clearStale()
        assertTrue(Files.exists(young), "another instance may have just handed it to a share sheet")
        assertFalse(Files.exists(old.parent))
    }

    /** Composes a [rememberShareLauncher] with [sharer] and hands the launcher to [body]. */
    private fun withLauncher(sharer: Sharer, onFailed: (String) -> Unit = {}, body: (ShareLauncher) -> Unit) {
        var launcher: ShareLauncher? = null
        val scene = ImageComposeScene(width = 100, height = 100)
        try {
            scene.setContent {
                CompositionLocalProvider(LocalSharer provides sharer) {
                    launcher = rememberShareLauncher(onFailed)
                }
            }
            scene.render(0L)
            body(launcher!!)
        } finally {
            scene.close()
        }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out waiting for $what" }
            Thread.sleep(10)
        }
    }

    @Test
    fun secondShareWhileBusyIsIgnored() {
        val gate = CompletableDeferred<Unit>()
        val sharer = RecordingSharer(gate = gate)
        withLauncher(sharer) { launcher ->
            assertFalse(launcher.busy)
            launcher.share { text("one") }
            assertTrue(launcher.busy)
            waitUntil("first share") { sharer.requests.size == 1 }
            launcher.share { text("two") }
            Thread.sleep(100)
            assertEquals(1, sharer.requests.size)
            assertTrue(launcher.busy)
            gate.complete(Unit)
            waitUntil("busy to clear") { !launcher.busy }
            assertEquals(1, sharer.requests.size)
        }
    }

    @Test
    fun prepareRunsOnTheCallersDispatcherAndMayUseIo() {
        val sharer = RecordingSharer()
        withLauncher(sharer) { launcher ->
            launcher.share {
                val text = withContext(Dispatchers.IO) { "from io" }
                title = "T"
                text(text)
                file("/x/a.png", "image/png")
            }
            waitUntil("share") { sharer.requests.size == 1 && !launcher.busy }
            val request: ShareRequest = sharer.requests.single()
            assertEquals("T", request.title)
            assertEquals(
                listOf<ShareItem>(ShareItem.Text("from io"), ShareItem.File("/x/a.png", "image/png")),
                request.items,
            )
            assertEquals(listOf<ShareAnchor?>(null), sharer.anchors)
        }
    }

    @Test
    fun failureReportsMessage() {
        val failing = object : Sharer {
            override val supported = true
            override suspend fun share(request: ShareRequest, anchor: ShareAnchor?) {
                throw ShareException(ShareError.NoHandler)
            }
        }
        val messages = java.util.Collections.synchronizedList(mutableListOf<String>())
        withLauncher(failing, onFailed = { messages += it }) { launcher ->
            launcher.share { text("x") }
            waitUntil("failure") { messages.isNotEmpty() && !launcher.busy }
            assertEquals(listOf("No app can receive this"), messages)
        }
    }

    @Test
    fun unsupportedSharerIsIgnored() {
        val sharer = RecordingSharer(supported = false)
        withLauncher(sharer) { launcher ->
            assertFalse(launcher.supported)
            launcher.share { text("x") }
            assertFalse(launcher.busy)
            assertEquals(0, sharer.requests.size)
        }
    }

    private fun failingPrepare(error: Exception): Pair<List<String>, Boolean> {
        val sharer = RecordingSharer()
        val messages = java.util.Collections.synchronizedList(mutableListOf<String>())
        var busyAfter = true
        withLauncher(sharer, onFailed = { messages += it }) { launcher ->
            launcher.share { throw error }
            waitUntil("failure") { messages.isNotEmpty() && !launcher.busy }
            busyAfter = launcher.busy
            assertEquals(0, sharer.requests.size)
        }
        return messages.toList() to busyAfter
    }

    @Test
    fun anUnexpectedPrepareFailureIsReportedAndClearsBusy() {
        val (messages, busy) = failingPrepare(IllegalStateException("boom"))
        assertEquals(listOf("Couldn't share"), messages)
        assertFalse(busy)
    }

    @Test
    fun anIoFailureInPrepareIsReportedAndClearsBusy() {
        val (messages, busy) = failingPrepare(java.io.IOException("disk"))
        assertEquals(listOf("Couldn't prepare the file to share"), messages)
        assertFalse(busy)
    }

    @Test
    fun cancellationClearsBusy() {
        val gate = CompletableDeferred<Unit>()
        val sharer = RecordingSharer(gate = gate)
        var launcher: ShareLauncher? = null
        val scene = ImageComposeScene(width = 100, height = 100)
        try {
            scene.setContent {
                CompositionLocalProvider(LocalSharer provides sharer) { launcher = rememberShareLauncher() }
            }
            scene.render(0L)
            launcher!!.share { text("x") }
            waitUntil("share") { sharer.requests.size == 1 }
            assertTrue(launcher!!.busy)
        } finally {
            scene.close()
        }
        waitUntil("busy to clear") { !launcher!!.busy }
    }
}
