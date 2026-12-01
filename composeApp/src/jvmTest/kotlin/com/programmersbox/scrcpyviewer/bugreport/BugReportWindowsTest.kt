package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BugReportWindowsTest {
    private val dir: Path = createTempDirectory("bugreport-windows")
    private val settingsFile = dir.resolve("settings.json")
    private val settings = AppSettings(settingsFile)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val finished = MutableSharedFlow<BugReportJob>(extraBufferCapacity = 16)

    @AfterTest
    fun tearDown() = scope.cancel()

    private val telemetry = FakeTelemetry()

    private fun windows(s: AppSettings = settings) = BugReportWindows(s, finished, scope, telemetry = telemetry)

    private fun report(name: String): Path = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "bugreport-x.txt",
        "bugreport-x.txt" to "== dumpstate: 2026-11-30 11:42:07\n",
    )

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T = withTimeout(30_000) { first(predicate) }

    @Test
    fun openingTheSameReportTwiceFocusesItsWindow() = runBlocking<Unit> {
        val w = windows()
        val focus = Collections.synchronizedList(mutableListOf<Path>())
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) { w.focusRequests.collect { focus.add(it) } }
        val a = report("a.zip")
        w.open(a)
        w.open(a)
        // Opens run one at a time: once b is open, both opens of a are done.
        w.open(report("b.zip"))
        w.open.await { it.size == 2 }
        assertEquals(listOf(a, dir.resolve("b.zip")), w.open.value.map { it.zip })
        assertEquals(OpenReport(a, ReportSource.Imported, ReportSection.Overview, null), w.open.value.first())
        assertEquals(listOf(a), focus.toList())
        collector.cancel()
    }

    @Test
    fun recentKeepsTheTenNewestFirstAcrossLaunches() = runBlocking<Unit> {
        val w = windows()
        val zips = (1..12).map { report("r$it.zip") }
        zips.forEach { w.open(it) }
        w.open.await { it.size == 12 }
        val expected = zips.takeLast(10).reversed()
        assertEquals(expected, w.recent.value)
        assertEquals(expected.map { it.toString() }, settings.settings.value.recentBugReports)
        // Opening an older one again moves it to the front.
        w.close(zips[3])
        w.open(zips[3])
        w.open.await { list -> list.any { it.zip == zips[3] } }
        assertEquals(zips[3], w.recent.value.first())
        assertEquals(10, w.recent.value.size)
        val relaunched = windows(AppSettings(settingsFile))
        assertEquals(w.recent.value, relaunched.recent.value)
    }

    @Test
    fun startPrunesCacheFoldersOfReportsNotInRecent() = runBlocking<Unit> {
        val kept = report("kept.zip").toAbsolutePath().normalize()
        settings.update { it.copy(recentBugReports = listOf(kept.toString())) }
        val cache = dir.resolve("cache")
        val keptFolder = cache.resolve(BugReportFile.cacheKey(kept)).also { it.toFile().mkdirs() }
        keptFolder.resolve("bugreport-x.txt").writeText("text")
        val stale = cache.resolve("0123456789abcdef").also { it.toFile().mkdirs() }
        stale.resolve("bugreport-old.txt").writeText("old")
        BugReportWindows(settings, finished, scope, cacheDir = cache)
        withTimeout(30_000) { while (stale.toFile().exists()) kotlinx.coroutines.delay(10) }
        assertTrue(keptFolder.resolve("bugreport-x.txt").toFile().exists(), "Recent's cache stays")
    }

    private fun cacheFolder(cache: Path, zip: Path): Path =
        cache.resolve(BugReportFile.cacheKey(zip)).also { it.toFile().mkdirs(); it.resolve("bugreport-x.txt").writeText("text") }

    @Test
    fun startKeepsTheCachesOfOnlyTheTwoNewestRecentReports() = runBlocking<Unit> {
        val zips = (1..4).map { report("c$it.zip").toAbsolutePath().normalize() }
        // Newest first: c4, c3, c2, c1.
        settings.update { it.copy(recentBugReports = zips.reversed().map(Path::toString)) }
        val cache = dir.resolve("cache")
        val folders = zips.map { cacheFolder(cache, it) }
        BugReportWindows(settings, finished, scope, cacheDir = cache)
        withTimeout(30_000) { while (folders[0].toFile().exists() || folders[1].toFile().exists()) kotlinx.coroutines.delay(10) }
        assertTrue(folders[3].toFile().exists(), "the newest stays")
        assertTrue(folders[2].toFile().exists(), "the second newest stays")
    }

    @Test
    fun closingAWindowPrunesToOpenWindowsAndTwoMore() = runBlocking<Unit> {
        val cache = dir.resolve("cache")
        val w = BugReportWindows(settings, finished, scope, cacheDir = cache)
        val zips = (1..4).map { report("o$it.zip").toAbsolutePath().normalize() }
        zips.forEach { w.open(it) }
        w.open.await { it.size == 4 }
        val folders = zips.map { cacheFolder(cache, it) }
        // Recent is o4, o3, o2, o1. Closing o1, o2, o3 leaves o4 open and those three closed: the two newest stay.
        w.close(zips[0])
        w.close(zips[1])
        w.close(zips[2])
        withTimeout(30_000) { while (folders[0].toFile().exists()) kotlinx.coroutines.delay(10) }
        kotlinx.coroutines.delay(200)
        assertTrue(folders[1].toFile().exists(), "o2 is among the two newest closed")
        assertTrue(folders[2].toFile().exists(), "o3 is among the two newest closed")
        assertTrue(folders[3].toFile().exists(), "o4's window is open")
    }

    @Test
    fun cacheKeepIsOpenWindowsPlusTwoNewestOthers() {
        val p = (1..5).map { Path.of("/r/$it.zip") }
        assertEquals(listOf(p[4], p[0], p[1]), reportCacheKeep(recent = p, open = listOf(p[4])))
        assertEquals(listOf(p[0], p[1], p[2], p[3]), reportCacheKeep(recent = p, open = listOf(p[0], p[1])))
        assertEquals(listOf(p[3]), reportCacheKeep(recent = emptyList(), open = listOf(p[3])))
    }

    @Test
    fun missingFilesDropOutOfRecentOnLoad() {
        val kept = report("kept.zip")
        settings.update { it.copy(recentBugReports = listOf(kept.toString(), dir.resolve("gone.zip").toString())) }
        val w = windows()
        assertEquals(listOf(kept), w.recent.value)
        assertEquals(listOf(kept.toString()), settings.settings.value.recentBugReports)
    }

    @Test
    fun aFileThatIsNotABugReportShowsAnErrorAndOpensNothing() = runBlocking<Unit> {
        val w = windows()
        val errors = scope.async(start = CoroutineStart.UNDISPATCHED) { w.errors.first() }
        val notReport = writeFixtureZip(dir.resolve("photos.zip"), "IMG_1.jpg" to "jpeg")
        w.open(notReport)
        assertEquals("This file isn't a bug report Scrcpy Vwr can read.", withTimeout(30_000) { errors.await() })
        val errors2 = scope.async(start = CoroutineStart.UNDISPATCHED) { w.errors.first() }
        val text = dir.resolve("notes.zip").also { it.writeText("not a zip at all") }
        w.open(text)
        assertEquals("This file isn't a bug report Scrcpy Vwr can read.", withTimeout(30_000) { errors2.await() })
        assertTrue(w.open.value.isEmpty())
        assertTrue(w.recent.value.isEmpty())
    }

    @Test
    fun anOpenWithItsOwnErrorHandlerSaysItThereNotInTheMainWindow() = runBlocking<Unit> {
        val w = windows()
        val mainErrors = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) { w.errors.collect { mainErrors.add(it) } }
        val own = kotlinx.coroutines.CompletableDeferred<String>()
        w.open(writeFixtureZip(dir.resolve("photos.zip"), "IMG_1.jpg" to "jpeg"), onError = { own.complete(it) })
        assertEquals("This file isn't a bug report Scrcpy Vwr can read.", withTimeout(30_000) { own.await() })
        // Opens run in order: once this one is open, the one before it has reported.
        w.open(report("ok.zip"))
        w.open.await { it.size == 1 }
        assertEquals(emptyList(), mainErrors.toList())
        collector.cancel()
    }

    @Test
    fun aFinishedJobOpensItsReportAsFromDevice() = runBlocking<Unit> {
        val w = windows()
        val zip = report("taken.zip")
        finished.emit(BugReportJob("R5CX12GDWPZ", "Galaxy A15 5G", JobState.Done(zip)))
        finished.emit(BugReportJob("R5CX12GDWPZ", "Galaxy A15 5G", JobState.Failed("Phone disconnected")))
        val open = w.open.await { it.isNotEmpty() }
        assertEquals(listOf(OpenReport(zip, ReportSource.FromDevice, ReportSection.Overview, null)), open)
    }

    @Test
    fun eachReportThatOpensSendsBugreportOpenedWithItsSource() = runBlocking<Unit> {
        val w = windows()
        val imported = report("imported.zip")
        w.open(imported)
        w.open(imported) // already open: it comes forward, not counted again
        w.open(dir.resolve("missing.zip")) // didn't open: not counted
        dir.resolve("notes.zip").writeText("not a zip")
        w.open(dir.resolve("notes.zip"))
        finished.emit(BugReportJob("R5CX12GDWPZ", "Galaxy A15 5G", JobState.Done(report("taken.zip"))))
        w.open.await { it.size == 2 }
        assertEquals(listOf("bugreport_opened", "bugreport_opened"), telemetry.events.map { it.name })
        assertEquals(
            listOf(mapOf("source" to "imported"), mapOf("source" to "from_device")),
            telemetry.events.map { it.props() },
        )
    }

    @Test
    fun rawRequestsReplaceTheirTargetAndCloseWithTheReport() = runBlocking<Unit> {
        val w = windows()
        val zip = report("raw.zip")
        w.open(zip)
        w.open.await { it.isNotEmpty() }
        val focus = scope.async(start = CoroutineStart.UNDISPATCHED) { w.rawFocusRequests.first() }
        w.openRaw(zip, "bugreport-x.txt", RawTarget.Top)
        w.openRaw(zip, "FS/data/anr/anr_1", RawTarget.Line(3))
        w.openRaw(zip, "bugreport-x.txt", RawTarget.Byte(120))
        assertEquals(
            listOf(RawRequest(zip, "bugreport-x.txt", RawTarget.Byte(120)), RawRequest(zip, "FS/data/anr/anr_1", RawTarget.Line(3))),
            w.raw.value,
        )
        assertEquals(RawRequest(zip, "bugreport-x.txt", RawTarget.Byte(120)), withTimeout(30_000) { focus.await() })
        w.closeRaw(zip, "FS/data/anr/anr_1")
        assertEquals(listOf("bugreport-x.txt"), w.raw.value.map { it.entry })
        w.close(zip)
        assertTrue(w.open.value.isEmpty())
        assertTrue(w.raw.value.isEmpty())
    }

    @Test
    fun aLoadedReportIsKnownToItsRawWindowsUntilItCloses() = runBlocking<Unit> {
        val w = windows()
        val zip = report("loaded.zip")
        val info = LoadedReport("Galaxy A15 5G", "bugreport-x.txt", dir.resolve("cache/bugreport-x.txt"), emptyList())
        // Not open: nothing to remember it for.
        w.reportLoaded(zip, info)
        assertTrue(w.loaded.value.isEmpty())
        w.open(zip)
        w.open.await { it.isNotEmpty() }
        w.reportLoaded(dir.resolve("./loaded.zip"), info)
        assertEquals(mapOf(zip to info), w.loaded.value)
        w.close(zip)
        assertTrue(w.loaded.value.isEmpty())
    }

    @Test
    fun eachNewWindowTakesTheNextCascadeStepEvenAfterOneCloses()= runBlocking<Unit> {
        val w = windows()
        val a = report("a.zip")
        val b = report("b.zip")
        w.open(a)
        w.open(b)
        w.open.await { it.size == 2 }
        w.close(a)
        val c = report("c.zip")
        w.open(c)
        val open = w.open.await { list -> list.any { it.zip == c } }
        assertEquals(listOf(b to 1, c to 2), open.map { it.zip to it.cascade })
    }

    @Test
    fun koinCreatesWindowsAtStartAndProvidesTheCacheDir() {
        val home = createTempDirectory("bugreport-windows-koin")
        val koin = com.programmersbox.scrcpyviewer.di.startAppKoin(
            home,
            adbClientFactory = { com.programmersbox.scrcpyviewer.FakeAdbClient() },
            updateBackend = com.programmersbox.scrcpyviewer.update.FakeUpdateBackend(),
            emulatorEnvironment = com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment(home),
            telemetryConfig = com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig.Disabled,
        )
        try {
            assertEquals(home.resolve("bugreports-cache"), koin.get<BugReportCacheDir>().path)
            assertTrue(koin.get<BugReportWindows>() === koin.get<BugReportWindows>())
        } finally {
            koin.get<com.programmersbox.scrcpyviewer.di.AppScope>().cancel()
            org.koin.core.context.stopKoin()
        }
    }
}
