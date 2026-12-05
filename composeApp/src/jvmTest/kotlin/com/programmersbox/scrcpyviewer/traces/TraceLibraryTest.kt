package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.sections.TraceFile
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.record.TraceSidecar
import com.programmersbox.scrcpyviewer.traces.record.sidecarPath
import com.programmersbox.scrcpyviewer.traces.record.writeSidecar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
    @Volatile private var trashWorks = true
    private val trash = object : TraceTrash {
        override fun trash(path: Path): Boolean {
            trashed.add(path)
            return trashWorks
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
    fun trashFailureBringsTheRowBack() {
        trace(tracesDir, "a.pftrace", 1)
        val lib = library()
        val key = lib.reload().single().key
        lib.rename(key, "Startup")
        trashWorks = false
        val failed = CountDownLatch(1)
        lib.remove(key)
        lib.commitRemove(key) { failed.countDown() }
        assertTrue(failed.await(10, TimeUnit.SECONDS), "the failure is reported")
        val entries = lib.settled()
        assertEquals(listOf("Startup"), entries.map { it.name }, "the row is back, with its name")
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
        assertEquals(zip.toRealPath(), (entry.key as TraceKey.InReport).zip, "keyed by the real path, as TraceSessions keys it")
    }

    @Test
    fun concurrentResolvesOfOneReportTraceShareOneCopy() {
        val body = "T".repeat(4_000_000)
        reportZip("r.zip", 1, "bugreport/big.pftrace" to body)
        val lib = library()
        val key = lib.reload().single().key
        val paths = await {
            kotlinx.coroutines.coroutineScope {
                List(6) { async(kotlinx.coroutines.Dispatchers.Default) { lib.resolve(key) } }.awaitAll()
            }
        }
        assertEquals(1, paths.toSet().size)
        assertEquals(body, paths.first().readText())
        val leftovers = paths.first().parent.toFile().listFiles().orEmpty().filter { it.name.endsWith(".part") }
        assertEquals(emptyList(), leftovers)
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
        assertEquals(setOf(com.programmersbox.scrcpyviewer.bugreport.BugReportFile.cacheKey(keep.toRealPath())), names, "only the current zip's folder stays")
        assertTrue(paths.first { it.toString().contains("a.pftrace") }.exists(), "current zip's copy stays")
    }

    @Test
    fun openReportKeepsItsTraceCacheOutOfTheRecents() {
        // A report opened from elsewhere: listed through the recents, not the Bug reports folder.
        val zip = writeFixtureZip(
            elsewhere.resolve("open.zip"),
            "main_entry.txt" to "main.txt",
            "main.txt" to "text",
            "FS/data/misc/perfetto-traces/o.pftrace" to "O",
        )
        val open = mutableListOf(zip)
        val lib = TraceLibrary(
            TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(cacheDir), recent, settings, scope, trash, io,
            openReports = { open.toList() },
        ) { scanReportZip(it) }
        recent.value = listOf(zip)
        val entry = lib.reload().single { it.reportName == "open.zip" }
        val path = await { lib.resolve(entry.key) }
        // It drops out of the recents while its window stays open: the extracted trace stays.
        recent.value = emptyList()
        lib.reload()
        assertTrue(path.exists(), "the open report's extracted trace stays")
        // Once the window closes, the next refresh prunes it.
        open.clear()
        lib.reload()
        assertFalse(path.exists(), "pruned after the report closes")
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

    /** A 4-thread io pool whose idleness (nothing running or queued) is observable. */
    private class Pool {
        val executor = Executors.newFixedThreadPool(4) as ThreadPoolExecutor
        val dispatcher = executor.asCoroutineDispatcher()
        val idle get() = executor.activeCount == 0 && executor.queue.isEmpty()
    }

    /** Library on [pool] whose local scan blocks on [gate] in its first call only. */
    private fun heldLibrary(pool: Pool, poolScope: CoroutineScope, gate: CountDownLatch, held: CountDownLatch): TraceLibrary {
        val calls = AtomicInteger()
        return TraceLibrary(
            TracesDir(tracesDir), BugReportSaveDir(reportsDir), BugReportCacheDir(cacheDir), recent, settings, poolScope, trash,
            pool.dispatcher,
            afterLocalRead = {
                if (calls.incrementAndGet() == 1) {
                    held.countDown()
                    check(gate.await(10, TimeUnit.SECONDS))
                }
            },
        ) { scanReportZip(it) }
    }

    @Test
    fun staleScanNeverOverwritesNewerState() {
        val pool = Pool()
        val poolScope = CoroutineScope(SupervisorJob() + pool.dispatcher)
        try {
            val a = trace(elsewhere, "a.pftrace", 1)
            val b = trace(elsewhere, "b.pftrace", 2)
            val gate = CountDownLatch(1)
            val held = CountDownLatch(1)
            val lib = heldLibrary(pool, poolScope, gate, held)
            // Scan A starts, reads the opened list ([a]) and is held before it publishes.
            settings.update { it.copy(openedTraces = listOf(a.toAbsolutePath().normalize().toString())) }
            lib.refresh()
            assertTrue(held.await(10, TimeUnit.SECONDS))
            // Mutators run meanwhile: add b, forget a. The newer scan publishes the new list.
            lib.addOpened(listOf(b))
            lib.remove(TraceKey.File(a.toAbsolutePath().normalize()))
            await { lib.scanningReports.first { !it } }
            assertEquals(listOf("b.pftrace"), lib.entries.value.map { it.name })
            // Release A: its stale list (with a) must not land over it.
            gate.countDown()
            await { while (!pool.idle) kotlinx.coroutines.yield() }
            assertEquals(listOf("b.pftrace"), lib.entries.value.map { it.name })
            assertEquals(listOf(b.toAbsolutePath().normalize().toString()), settings.settings.value.openedTraces)
        } finally {
            poolScope.cancel()
            pool.executor.shutdownNow()
        }
    }

    @Test
    fun missingPrunePreservesConcurrentAdd() {
        val pool = Pool()
        val poolScope = CoroutineScope(SupervisorJob() + pool.dispatcher)
        try {
            val c = trace(elsewhere, "c.pftrace", 1)
            val missing = elsewhere.resolve("missing.pftrace").toAbsolutePath().normalize().toString()
            settings.update { it.copy(openedTraces = listOf(missing)) }
            val gate = CountDownLatch(1)
            val held = CountDownLatch(1)
            val lib = heldLibrary(pool, poolScope, gate, held)
            lib.refresh()
            // Scan A has read [missing] and is held before it prunes it.
            assertTrue(held.await(10, TimeUnit.SECONDS))
            lib.addOpened(listOf(c))
            // Scan B (started by the add) prunes and publishes while A is still held.
            await { lib.entries.first { e -> e.map { it.name } == listOf("c.pftrace") } }
            assertEquals(listOf(c.toAbsolutePath().normalize().toString()), settings.settings.value.openedTraces)
            gate.countDown()
            await { lib.scanningReports.first { !it } }
            await { while (!pool.idle) kotlinx.coroutines.yield() }
            assertEquals(listOf(c.toAbsolutePath().normalize().toString()), settings.settings.value.openedTraces)
            assertEquals(listOf("c.pftrace"), lib.entries.value.map { it.name })
        } finally {
            poolScope.cancel()
            pool.executor.shutdownNow()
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

    /** A recorded trace of [bytes] bytes with its sidecar, as TraceRecordJobs leaves it. */
    private fun recorded(name: String, bytes: Int, sidecar: TraceSidecar, ageSeconds: Long = 1): Path =
        trace(tracesDir, name, ageSeconds, "x".repeat(bytes)).also { writeSidecar(it, sidecar) }

    @Test
    fun sidecarNamesRecordedRow() {
        recorded("2026-12-03_10-00-00_Pixel-8.perfetto-trace", 1_200_000, TraceSidecar("Pixel 8", "Scrolling", 10))
        val row = library().reload().single()
        assertEquals("Pixel 8 · Scrolling and frames", row.name)
        assertEquals("Pixel 8 · 10 s · 1.2 MB", row.detail)
        assertEquals("Pixel 8", row.device)
        assertEquals(TraceGroup.Recorded, row.group)
    }

    @Test
    fun incompleteRecordingSaysSoInItsRow() {
        recorded("a.perfetto-trace", 1_200_000, TraceSidecar("Pixel 8", "Scrolling", 10, incomplete = true))
        assertEquals("May be incomplete · Pixel 8 · 10 s · 1.2 MB", library().reload().single().detail)
    }

    @Test
    fun sidecarWithUnknownPresetShowsItAsIs() {
        recorded("a.perfetto-trace", 500, TraceSidecar("Pixel 8", "Lunar", 75))
        val row = library().reload().single()
        assertEquals("Pixel 8 · Lunar", row.name)
        assertEquals("Pixel 8 · 1 min 15 s · 500 B", row.detail)
    }

    @Test
    fun rowWithoutSidecarIsUnchanged() {
        trace(tracesDir, "a.perfetto-trace", 1, "abc")
        val row = library().reload().single()
        assertEquals("a", row.name)
        assertEquals("3 B", row.detail)
        assertEquals(null, row.device)
    }

    @Test
    fun renameKeepsSidecar() {
        val file = recorded("a.perfetto-trace", 1_200_000, TraceSidecar("Pixel 8", "Scrolling", 10))
        val before = sidecarPath(file).readText()
        val lib = library()
        val key = lib.reload().single().key
        lib.rename(key, "Login jank")
        val row = lib.entries.value.single()
        assertEquals("Login jank", row.name)
        assertEquals("Pixel 8 · 10 s · 1.2 MB", row.detail)
        assertEquals("Pixel 8", row.device)
        assertEquals(before, sidecarPath(file).readText(), "the sidecar is never rewritten")
        assertEquals(mapOf(key.settingsKey() to "Login jank"), settings.settings.value.traceNames)
        lib.rename(key, "")
        assertEquals("Pixel 8 · Scrolling and frames", lib.entries.value.single().name)
    }

    @Test
    fun deleteTrashesSidecarToo() {
        val file = recorded("a.perfetto-trace", 10, TraceSidecar("Pixel 8", "Scrolling", 10)).toAbsolutePath().normalize()
        val lib = library()
        val key = lib.reload().single().key
        lib.remove(key)
        lib.commitRemove(key)
        await { while (trashed.size < 2) kotlinx.coroutines.yield() }
        assertEquals(listOf(file, sidecarPath(file)), trashed.toList())
    }

    @Test
    fun failedTrashKeepsBoth() {
        val file = recorded("a.perfetto-trace", 10, TraceSidecar("Pixel 8", "Scrolling", 10)).toAbsolutePath().normalize()
        val lib = library()
        val key = lib.reload().single().key
        trashWorks = false
        val failed = CountDownLatch(1)
        lib.remove(key)
        lib.commitRemove(key) { failed.countDown() }
        assertTrue(failed.await(10, TimeUnit.SECONDS))
        assertEquals(listOf(file), trashed.toList(), "the sidecar isn't touched when the trace stays")
        assertTrue(file.exists() && sidecarPath(file).exists())
        assertEquals(listOf("Pixel 8 · Scrolling and frames"), lib.settled().map { it.name })
    }

    @Test
    fun undoRestoresBoth() {
        val file = recorded("a.perfetto-trace", 10, TraceSidecar("Pixel 8", "Scrolling", 10))
        val lib = library()
        val key = lib.reload().single().key
        lib.remove(key)
        assertEquals(emptyList(), lib.entries.value)
        lib.undoRemove(key)
        lib.commitRemove(key)
        val row = lib.entries.value.single()
        assertEquals("Pixel 8 · Scrolling and frames", row.name)
        assertEquals("Pixel 8", row.device)
        assertEquals(emptyList(), trashed.toList())
        assertTrue(file.exists() && sidecarPath(file).exists())
    }

    @Test
    fun sidecarNotListedAsTrace() {
        val file = recorded("a.perfetto-trace", 10, TraceSidecar("Pixel 8", "Scrolling", 10))
        // An orphan sidecar (its trace gone) is not a row either.
        writeSidecar(tracesDir.resolve("gone.perfetto-trace"), TraceSidecar("Pixel 8", "Memory", 5))
        val lib = library()
        assertEquals(listOf(file.toAbsolutePath().normalize()), lib.reload().map { (it.key as TraceKey.File).path })
        assertEquals(listOf(sidecarPath(file)), lib.addOpened(listOf(sidecarPath(file))))
    }

    @Test
    fun scanTraceFilesInZipIgnoresOtherEntries() {
        val zip = reportZip("r.zip", 1, "snap.pftrace" to "abc")
        assertEquals(listOf(TraceFile("FS/data/misc/perfetto-traces/snap.pftrace", "snap.pftrace", 3)), scanReportZip(zip))
    }
}
