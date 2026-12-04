package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.bugreport.trace.TraceKey
import com.programmersbox.scrcpyviewer.ui.traces.TracesFixture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The open trace windows: one per trace, a second open brings the first forward. */
class TraceWindowsTest {
    private val f = TracesFixture()
    private val windows = TraceWindows(f.sessions)

    @AfterTest
    fun tearDown() = f.close()

    // Keys as TraceWindows stores them: absolute and normalized. On Windows `/tmp/...` isn't absolute (it becomes
    // `C:\tmp\...`), so a raw literal would never equal the stored key. The paths don't exist on disk.
    private val a = TraceKey.File(absolute("/tmp/trace-windows-test/traces/a.pftrace"))
    private val b = TraceKey.InReport(absolute("/tmp/trace-windows-test/r.zip"), "FS/data/misc/perfetto-traces/b.pftrace")

    private fun absolute(path: String): Path = Path.of(path).toAbsolutePath().normalize()

    @Test
    fun openTwiceFocuses() = runBlocking {
        val asked = mutableListOf<TraceKey>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { windows.focusRequests.collect { asked += it } }
        windows.open(a)
        // The same file by another spelling is the same window.
        windows.open(TraceKey.File(Path.of("/tmp/trace-windows-test/traces/../traces/a.pftrace")))
        yield()
        assertEquals(listOf(a), windows.open.value.map { it.key }, "one window")
        assertEquals(listOf<TraceKey>(a), asked, "the second open asks it to come forward")
        collector.cancel()
    }

    @Test
    fun cascadeCountsUp() {
        windows.open(a)
        windows.open(b)
        assertEquals(listOf(0, 1), windows.open.value.map { it.cascade })
        windows.close(a)
        windows.open(a)
        assertEquals(listOf(b to 1, a to 2), windows.open.value.map { it.key to it.cascade }, "never lands on an open one's step")
    }

    @Test
    fun reopenWhileClosingMakesANewWindow() = runBlocking {
        val asked = mutableListOf<TraceKey>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { windows.focusRequests.collect { asked += it } }
        windows.open(a)
        val first = windows.open.value.single()
        windows.closing(a)
        windows.open(a)
        yield()
        val second = windows.open.value.single()
        assertEquals(a, second.key)
        assertNotEquals(first, second, "a new window, not a focus request")
        assertTrue(asked.isEmpty())
        // The old window's fade ends: the new one stays.
        windows.closed(first)
        assertEquals(listOf(second), windows.open.value)
        // The new window is not closing: a second open focuses it.
        windows.open(a)
        yield()
        assertEquals(listOf<TraceKey>(a), asked)
        windows.closed(second)
        assertTrue(windows.open.value.isEmpty())
        collector.cancel()
    }

    @Test
    fun closeRemoves() {
        windows.open(a)
        windows.open(b)
        windows.close(TraceKey.File(Path.of("/tmp/trace-windows-test/traces/./a.pftrace")))
        assertEquals(listOf<TraceKey>(b), windows.open.value.map { it.key })
        // Closing one that isn't open does nothing.
        windows.close(a)
        assertEquals(listOf<TraceKey>(b), windows.open.value.map { it.key })
    }
}
