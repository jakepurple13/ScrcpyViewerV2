package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraceLibraryTest {
    private val root: Path = createTempDirectory("trace-library")
    private val tracesDir = root.resolve("Traces").createDirectories()
    private val reportsDir = root.resolve("Bug reports").createDirectories()
    private val cacheDir = root.resolve("cache")
    private val elsewhere = root.resolve("elsewhere").createDirectories()
    private val settings = AppSettings(root.resolve("settings.json"))
    private val recent = MutableStateFlow<List<Path>>(emptyList())
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "trace-library-io-test").apply { isDaemon = true } }
    private val io = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val trashed = Collections.synchronizedList(mutableListOf<Path>())
    private val trash = object : TraceTrash {
        override fun trash(path: Path) {
            trashed.add(path)
        }
    }
    private var scanThreads = Collections.synchronizedList(mutableListOf<String>())
    private val scanned = Collections.synchronizedList(mutableListOf<Path>())
    private var beforeScan: (Path) -> Unit = {}

    private fun library() = TraceLibrary(
        TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(cacheDir), recent, settings, scope, trash, io,
    ) { zip ->
        scanThreads.add(Thread.currentThread().name)
        scanned.add(zip)
        beforeScan(zip)
        scanReportZip(zip)
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        executor.shutdownNow()
        root.toFile().deleteRecursively()
    }

    private fun trace(dir: Path, name: String, ageSeconds: Long, text: String = name): Path =
        dir.resolve(name).also {
            it.writeText(text)
            it.setLastModifiedTime(FileTime.fromMillis(1_700_000_000_000L - ageSeconds * 1000))
        }

    private fun reportZip(name: String, ageSeconds: Long, vararg traces: Pair<String, String>): Path {
        val zip = writeFixtureZip(
            reportsDir.resolve(name),
            "main_entry.txt" to "main.txt",
            "main.txt" to "text",
            *traces.map { (n, c) -> "FS/data/misc/perfetto-traces/$n" to c }.toTypedArray(),
        )
        zip.setLastModifiedTime(FileTime.fromMillis(1_700_000_000_000L - ageSeconds * 1000))
        return zip
    }

    private fun <T> await(timeoutMs: Long = 10_000, block: suspend () -> T): T = runBlocking { withTimeout(timeoutMs) { block() } }

    private fun TraceLibrary.settled(): List<TraceEntry> = await {
        scanningReports.first { !it }
        entries.value
    }

    /** Refreshes and waits for the scan to finish. */
    private fun TraceLibrary.reload(): List<TraceEntry> {
        refresh()
        return settled()
    }

    @Test
    fun groupsAndOrder() {
        trace(tracesDir, "old.pftrace", 100)
        trace(tracesDir, "new.pftrace", 10)
        val opened = trace(elsewhere, "mine.perfetto-trace", 50)
        reportZip("r.zip", 5, "bugreport/snap.pftrace" to "x")
        val lib = library()
        assertEquals(emptyList(), lib.addOpened(listOf(opened)))
        val entries = lib.reload()
        assertEquals(
            listOf(
                TraceGroup.Recorded to "new", TraceGroup.Recorded to "old",
                TraceGroup.Opened to "mine.perfetto-trace", TraceGroup.InReports to "snap.pftrace",
            ),
            entries.map { it.group to it.name },
        )
        assertEquals("r.zip", entries.last().reportName)
        assertEquals(
            TraceKey.File(tracesDir.toAbsolutePath().normalize().resolve("new.pftrace")),
            entries.first().key,
        )
    }

    @Test
    fun ignoresNonTraceFiles() {
        trace(tracesDir, "a.pftrace", 1)
        trace(tracesDir, "notes.txt", 2)
        val zip = elsewhere.resolve("x.zip").also { it.writeText("zip") }
        val lib = library()
        assertEquals(listOf("a"), lib.reload().map { it.name })
        assertEquals(listOf(zip), lib.addOpened(listOf(zip)))
        assertEquals(emptyList(), settings.settings.value.openedTraces)
    }

    @Test
    fun missingOpenedFileDropsOut() {
        val opened = trace(elsewhere, "gone.pftrace", 1)
        val lib = library()
        lib.addOpened(listOf(opened))
        assertEquals(1, lib.reload().size)
        assertEquals(1, settings.settings.value.openedTraces.size)
        opened.deleteExisting()
        assertEquals(emptyList(), lib.reload())
        assertEquals(emptyList(), settings.settings.value.openedTraces)
    }

    @Test
    fun renameKeepsFile() {
        val rec = trace(tracesDir, "a.pftrace", 1, "rec")
        val opened = trace(elsewhere, "b.pftrace", 2, "opened")
        val lib = library()
        lib.addOpened(listOf(opened))
        val (recEntry, openedEntry) = lib.reload()
        lib.rename(recEntry.key, "Startup")
        lib.rename(openedEntry.key, "Scroll")
        assertEquals(listOf("Startup", "Scroll"), lib.entries.value.map { it.name })
        assertEquals("rec", rec.readText())
        assertEquals("opened", opened.readText())
        assertTrue(rec.exists() && opened.exists())
        lib.rename(recEntry.key, " ")
        assertEquals("a", lib.entries.value.first().name)
    }

    @Test
    fun removeRecordedTrashesOnCommit() {
        val rec = trace(tracesDir, "a.pftrace", 1)
        val lib = library()
        val key = lib.reload().single().key
        lib.remove(key)
        assertEquals(emptyList(), lib.entries.value)
        assertEquals(emptyList(), trashed.toList())
        lib.undoRemove(key)
        assertEquals(1, lib.entries.value.size)
        lib.commitRemove(key)
        assertEquals(emptyList(), trashed.toList(), "commit after undo trashes nothing")
        lib.remove(key)
        lib.commitRemove(key)
        await { while (trashed.isEmpty()) kotlinx.coroutines.yield() }
        assertEquals(listOf(rec.toAbsolutePath().normalize()), trashed.toList())
    }

    @Test
    fun removeOpenedForgets() {
        val opened = trace(elsewhere, "b.pftrace", 1)
        val lib = library()
        lib.addOpened(listOf(opened))
        val key = lib.reload().single().key
        lib.remove(key)
        lib.commitRemove(key)
        assertEquals(emptyList(), lib.entries.value)
        assertEquals(emptyList(), settings.settings.value.openedTraces)
        assertEquals(emptyList(), lib.reload())
        assertTrue(opened.exists())
        assertEquals(emptyList(), trashed.toList())
    }

    @Test
    fun resolveReportEntryCopiesOut() {
        val zip = reportZip("r.zip", 1, "bugreport/snap.pftrace" to "TRACEBYTES")
        val lib = library()
        val entry = lib.reload().single()
        val path = await { lib.resolve(entry.key) }
        assertEquals("TRACEBYTES", path.readText())
        assertTrue(path.startsWith(cacheDir.parent), "copied into the cache area")
        assertEquals(path, await { lib.resolve(entry.key) })
        assertFailsWith<NoSuchFileException> {
            await { lib.resolve(TraceKey.File(elsewhere.resolve("nope.pftrace").toAbsolutePath().normalize())) }
        }
        assertEquals(zip.toAbsolutePath().normalize(), (entry.key as TraceKey.InReport).zip)
    }

    @Test
    fun reportScanIsBackground() {
        trace(tracesDir, "a.pftrace", 1)
        val opened = trace(elsewhere, "b.pftrace", 2)
        repeat(30) { reportZip("r$it.zip", it + 10L, "t$it.pftrace" to "x") }
        val gate = CountDownLatch(1)
        beforeScan = { check(gate.await(10, TimeUnit.SECONDS)) }
        val lib = library()
        lib.addOpened(listOf(opened))
        lib.refresh()
        val early = await { lib.scanningReports.first { it }; lib.entries.first { e -> e.size == 2 } }
        assertEquals(listOf(TraceGroup.Recorded, TraceGroup.Opened), early.map { it.group })
        assertTrue(lib.scanningReports.value, "reports still scanning")
        gate.countDown()
        val all = lib.settled()
        assertEquals(32, all.size)
        assertTrue(scanThreads.all { it.startsWith("trace-library-io-test") }, "scan ran on the io dispatcher: $scanThreads")
        assertEquals(30, scanned.size)

        scanned.clear()
        assertEquals(32, lib.reload().size)
        assertEquals(emptyList(), scanned.toList(), "unchanged zips are not read again")

        reportZip("r0.zip", 999, "t0.pftrace" to "x", "t0b.pftrace" to "y")
        lib.reload()
        assertEquals(1, scanned.size, "only the changed zip is read")
        assertFalse(lib.scanningReports.value)
    }

    @Test
    fun staleReportTraceCachePruned() {
        val keep = reportZip("keep.zip", 1, "a.pftrace" to "A")
        val old = reportZip("old.zip", 2, "b.pftrace" to "B")
        val lib = library()
        val entries = lib.reload()
        val paths = entries.map { e -> await { lib.resolve(e.key) } }
        val extractRoot = cacheDir.resolveSibling("report-traces-cache")
        assertEquals(2, extractRoot.toFile().list()!!.size)
        // old.zip is re-saved (new size, so a new cache key) and a deleted zip leaves a folder too.
        old.deleteExisting()
        reportZip("old.zip", 2, "b.pftrace" to "BBBB")
        val gone = reportZip("gone.zip", 3, "c.pftrace" to "C")
        val goneEntry = lib.reload().single { it.reportName == "gone.zip" }
        await { lib.resolve(goneEntry.key) }
        gone.deleteExisting()
        lib.reload()
        val names = extractRoot.toFile().list()!!.toSet()
        assertEquals(setOf(com.programmersbox.scrcpyviewer.bugreport.BugReportFile.cacheKey(keep)), names, "only the current zip's folder stays")
        assertTrue(paths.first { it.toString().contains("a.pftrace") }.exists(), "current zip's copy stays")
    }

    @Test
    fun mutatorsDoNotWaitOnScan() {
        val opened = trace(elsewhere, "b.pftrace", 2)
        trace(tracesDir, "a.pftrace", 1)
        reportZip("r.zip", 1, "t.pftrace" to "x")
        val gate = CountDownLatch(1)
        beforeScan = { check(gate.await(10, TimeUnit.SECONDS)) }
        val lib = library()
        lib.refresh()
        await { lib.entries.first { it.isNotEmpty() } }
        val key = lib.entries.value.first().key
        await(2_000) {
            // Runs on a plain thread pool thread: the scan holds the io thread, so any wait on it would time out.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                assertEquals(emptyList(), lib.addOpened(listOf(opened)))
                lib.rename(key, "Named")
                lib.remove(key)
                lib.undoRemove(key)
            }
        }
        gate.countDown()
        val after = lib.settled()
        assertEquals(listOf("Named", "b.pftrace", "t.pftrace"), after.map { it.name })
    }

    @Test
    fun staleScanNeverOverwritesNewerState() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val multi = pool.asCoroutineDispatcher()
            val multiScope = CoroutineScope(SupervisorJob() + multi)
            val a = trace(elsewhere, "a.pftrace", 1)
            val b = trace(elsewhere, "b.pftrace", 2)
            val gate = CountDownLatch(1)
            var first = true
            val lib = TraceLibrary(
                TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(cacheDir), recent, settings, multiScope, trash, multi,
            ) { zip ->
                // Only scan A (the first zip read) is held.
                val hold = synchronized(this) { first.also { first = false } }
                if (hold) check(gate.await(10, TimeUnit.SECONDS))
                scanReportZip(zip)
            }
            reportZip("r.zip", 1, "t.pftrace" to "x")
            lib.addOpened(listOf(a))
            await { lib.entries.first { e -> e.any { it.name == "a.pftrace" } } }
            // Scan A has published its local list and is held reading the zip. Mutate, which starts scan B.
            lib.addOpened(listOf(b))
            lib.remove(TraceKey.File(a.toAbsolutePath().normalize()))
            await { lib.entries.first { e -> e.map { it.name } == listOf("b.pftrace", "t.pftrace") } }
            gate.countDown()
            val settled = await { lib.scanningReports.first { !it }; lib.entries.value }
            assertEquals(listOf("b.pftrace", "t.pftrace"), settled.map { it.name })
            assertEquals(listOf(b.toAbsolutePath().normalize().toString()), settings.settings.value.openedTraces)
            multiScope.cancel()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun unreadableZipIsRetried() {
        val bad = reportZip("bad.zip", 1, "t.pftrace" to "x")
        var fail = true
        val lib = TraceLibrary(
            TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(cacheDir), recent, settings, scope, trash, io,
        ) { zip -> if (fail) throw java.io.IOException("locked") else scanReportZip(zip) }
        assertEquals(emptyList(), lib.reload())
        fail = false
        assertEquals(listOf("t.pftrace"), lib.reload().map { it.name })
        assertTrue(bad.exists())
    }

    @Test
    fun scanTraceFilesInZipIgnoresOtherEntries() {
        val zip = reportZip("r.zip", 1, "snap.pftrace" to "abc")
        assertEquals(listOf(TraceFile("FS/data/misc/perfetto-traces/snap.pftrace", "snap.pftrace", 3)), scanReportZip(zip))
    }
}
