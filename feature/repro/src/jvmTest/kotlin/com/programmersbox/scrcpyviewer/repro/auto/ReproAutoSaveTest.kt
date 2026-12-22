package com.programmersbox.scrcpyviewer.repro.auto

import com.programmersbox.scrcpyviewer.repro.ReproKeepers
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReproAutoSaveTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settings = MutableStateFlow(ReproSettings(autoSaveOnCrash = true))
    private val keepers = ReproKeepers(settings, scope)
    private val requests = CopyOnWriteArrayList<ReproRequest>()
    private val saves = ReproSaves(keepers, settings, captures = null) { r ->
        requests += r
        SavedRepro(Path.of("/r/${requests.size}.vwrrepro"), r.ticked, emptyMap(), 10)
    }
    private val notices = CopyOnWriteArrayList<Pair<Path, String>>()
    private var now = 0L
    private val lines = MutableSharedFlow<String>()
    private val auto = ReproAutoSave(saves, settings, { f, app -> notices += f to app }, { lines }, clock = { now })

    private val crash = listOf(
        "  1766400000.123  4321  4321 E AndroidRuntime: FATAL EXCEPTION: main",
        "  1766400000.124  4321  4321 E AndroidRuntime: Process: com.example.shop, PID: 4321",
    )

    @AfterTest
    fun stop() = scope.cancel()

    private suspend fun crashOnce() {
        withTimeout(5_000) { while (lines.subscriptionCount.value == 0) delay(5) }
        crash.forEach { lines.emit(it) }
    }

    private suspend fun settle() = delay(150)

    @Test
    fun aCrashSavesOnceAndNotifies() = runBlocking {
        keepers.open("S", { "Pixel 8" }) { null }
        auto.watch("S", scope)
        crashOnce(); settle()
        assertEquals(1, requests.size)
        assertFalse(ReproPart.BugReport in requests.single().ticked)
        assertEquals("Pixel 8", requests.single().model)
        assertEquals(listOf(Path.of("/r/1.vwrrepro") to "com.example.shop"), notices.toList())
        assertTrue(requests.single().note!!.contains("com.example.shop"))
    }

    @Test
    fun aCrashLoopSavesOncePer30Seconds() = runBlocking {
        keepers.open("S", { "Pixel 8" }) { null }
        auto.watch("S", scope)
        for (s in 0..4) { now = s * 1_000L; crashOnce(); settle() }
        assertEquals(1, requests.size)
        now = 31_000; crashOnce(); settle()
        assertEquals(2, requests.size)
    }

    @Test
    fun offByDefaultSavesNothing() = runBlocking {
        settings.value = ReproSettings()
        keepers.open("S", { "Pixel 8" }) { null }
        auto.watch("S", scope)
        delay(200)
        assertEquals(0, lines.subscriptionCount.value, "no crash stream while auto-save is off")
    }

    @Test
    fun turningItOffStopsTheStream() = runBlocking {
        keepers.open("S", { "Pixel 8" }) { null }
        auto.watch("S", scope)
        withTimeout(5_000) { while (lines.subscriptionCount.value == 0) delay(5) }
        settings.value = settings.value.copy(autoSaveOnCrash = false)
        withTimeout(5_000) { while (lines.subscriptionCount.value != 0) delay(5) }
        settings.value = settings.value.copy(autoSaveOnCrash = true)
        withTimeout(5_000) { while (lines.subscriptionCount.value == 0) delay(5) }
    }

    @Test
    fun noWindowNoSave() = runBlocking {
        auto.watch("S", scope)
        crashOnce(); settle()
        assertTrue(requests.isEmpty())
        assertTrue(notices.isEmpty())
    }

    @Test
    fun aStreamThatEndsIsWatchedAgainWhileTheWindowIsOpen() = runBlocking {
        // A Reconnect, a USB replug or an adb restart ends the stream; the window stays and must keep watching.
        val subscriptions = java.util.concurrent.atomic.AtomicInteger()
        val ending = kotlinx.coroutines.flow.flow<String> { subscriptions.incrementAndGet() }
        val again = ReproAutoSave(saves, settings, { f, app -> notices += f to app }, { ending }, clock = { now }, retryMs = 20)
        keepers.open("S", { "Pixel 8" }) { null }
        again.watch("S", scope)
        withTimeout(5_000) { while (subscriptions.get() < 3) delay(5) }
    }

    @Test
    fun aSaveThatFinishesAfterTheWindowClosedStillNotifies() = runBlocking {
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = ReproSaves(keepers, settings, captures = null) { r ->
            release.await()
            SavedRepro(Path.of("/r/late.vwrrepro"), r.ticked, emptyMap(), 10)
        }
        val window = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val late = ReproAutoSave(slow, settings, { f, app -> notices += f to app }, { lines }, clock = { now }, saveScope = scope)
        keepers.open("S", { "Pixel 8" }) { null }
        late.watch("S", window)
        crashOnce()
        delay(100)
        window.cancel()
        delay(50)
        release.complete(Unit)
        withTimeout(5_000) { while (notices.isEmpty()) delay(10) }
        assertEquals(listOf(Path.of("/r/late.vwrrepro") to "com.example.shop"), notices.toList())
    }
}
