package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.logcat.LogLevel
import com.programmersbox.scrcpyviewer.logcat.LogcatLine
import com.programmersbox.scrcpyviewer.logcat.LogcatSource
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RegistrySource : LogcatSource(object : AdbClient(adbPath = { error("no adb") }) {}, "SER") {
    val stream = Channel<LogcatLine>(Channel.UNLIMITED)

    override fun lines(since: String?): Flow<LogcatLine> = stream.consumeAsFlow()

    override suspend fun processes(): Map<Int, String> = emptyMap()
}

@OptIn(ExperimentalCoroutinesApi::class)
class LogcatBufferRegistryTest {
    private class Env(val controller: LogcatController, val source: RegistrySource)

    private fun TestScope.env(notify: (String) -> Unit = {}): Env {
        val source = RegistrySource()
        val controller = LogcatController(
            source = source, scope = backgroundScope, notify = notify, clock = { testScheduler.currentTime },
            io = StandardTestDispatcher(testScheduler), now = { LocalDateTime.of(2026, 12, 3, 10, 0, 0) },
        )
        return Env(controller, source)
    }

    private fun TestScope.feed(e: Env) {
        if (e.controller.run != LogcatRun.Running) e.controller.play()
        e.source.stream.trySend(LogcatLine("12-03", "10:00:01.000", 100, 100, LogLevel.Info, "Tag", "hello"))
        testScheduler.advanceTimeBy(100)
        testScheduler.runCurrent()
    }

    @Test
    fun `a running tab gives its lines`() = runTest {
        val e = env()
        feed(e)
        val reg = LogcatBufferRegistry()
        reg.register("s", e.controller)
        assertEquals(listOf("hello"), reg.lines("s")!!.map { it.entry.line.message })
    }

    @Test
    fun `unregistering a stale controller keeps the newer one`() = runTest {
        val old = env()
        val newer = env()
        feed(old)
        feed(newer)
        val reg = LogcatBufferRegistry()
        reg.register("s", old.controller)
        reg.register("s", newer.controller)
        reg.unregister("s", old.controller)
        assertNotNull(reg.lines("s"))
        reg.unregister("s", newer.controller)
        assertNull(reg.lines("s"))
    }

    @Test
    fun `a tab with no lines gives null`() = runTest {
        val e = env()
        e.controller.play()
        val reg = LogcatBufferRegistry()
        reg.register("s", e.controller)
        assertNull(reg.lines("s"))
        assertNull(reg.lines("other"))
    }

    @Test
    fun `a paused or left tab gives null`() = runTest {
        val paused = env()
        feed(paused)
        paused.controller.pause()
        val left = env()
        feed(left)
        left.controller.stopForLeaving()
        val reg = LogcatBufferRegistry()
        reg.register("a", paused.controller)
        reg.register("b", left.controller)
        assertTrue(paused.controller.items.isNotEmpty())
        assertNull(reg.lines("a"))
        assertNull(reg.lines("b"))
    }

    @Test
    fun `clear empties a running tab only`() = runTest {
        val toasts = mutableListOf<String>()
        val running = env(toasts::add)
        feed(running)
        val paused = env()
        feed(paused)
        paused.controller.pause()
        val reg = LogcatBufferRegistry(ui = Dispatchers.Unconfined)
        reg.register("a", running.controller)
        reg.register("b", paused.controller)
        assertTrue(reg.clear("a"))
        assertTrue(running.controller.items.isEmpty())
        // The phone's buffer was cleared too: no "older lines stay on the device" toast.
        assertEquals(listOf("Log cleared on the phone."), toasts)
        assertFalse(reg.clear("b"))
        assertTrue(paused.controller.items.isNotEmpty())
        assertFalse(reg.clear("other"))
    }

    @Test
    fun `logcat_query reads the phone when the tab is paused`() = runTest {
        val reg = LogcatBufferRegistry()
        val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
        val adb = FakeAgentAdb("logcat -d" to "12-03 10:00:01.000  1  1 I A: from phone\n", "ps" to "PID NAME\n")
        val e = env()
        feed(e)
        e.controller.pause()
        reg.register("serial", e.controller)
        val h = AgentHarness(PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, reg))
        try {
            // Real time for the MCP round trip: runTest would skip its timeouts.
            withContext(Dispatchers.Default) {
                val client = h.connect(h.start(), "claude-code")
                val r = client.call("logcat_query", "serial" to "serial").ok().obj
                assertEquals("device", r["source"]!!.jsonPrimitive.content)
            }
        } finally {
            h.close()
        }
    }
}
