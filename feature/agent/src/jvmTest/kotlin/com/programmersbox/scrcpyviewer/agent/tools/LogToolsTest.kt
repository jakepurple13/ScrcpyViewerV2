package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.logcat.LogcatEntry
import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import com.programmersbox.scrcpyviewer.logcat.parseThreadtime
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatItem
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)

    private fun l(time: String, pid: Int, level: Char, tag: String, msg: String) =
        "12-03 $time  $pid  $pid $level $tag: $msg"

    private val three = listOf(
        l("10:00:01.000", 1234, 'I', "A", "hello"),
        l("10:00:02.000", 1234, 'W', "A", "careful"),
        l("10:00:03.000", 1234, 'E', "B", "boom"),
    )
    private val ps = "PID NAME\n1234 com.a\n"

    private fun harness(
        adb: FakeAgentAdb,
        buffers: LogcatBuffers = LogcatBuffers { null },
        settings: AgentSettings? = null,
        mirror: AgentMirror = NoMirror,
    ) = AgentHarness(
        PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, buffers, mirror = mirror),
        settings,
    ).also { harness = it }

    private fun mirrorLine(seq: Long, line: String) =
        LogcatItem.Line(LogcatEntry(seq, parseThreadtime(line)!!, 0L), "com.a", "com.a")

    private fun messages(r: kotlinx.serialization.json.JsonObject) =
        r["lines"]!!.jsonArray.map { it.jsonObject["message"]!!.jsonPrimitive.content }

    @Test
    fun queryReadsTheDeviceWhenNoMirrorLogcat(): Unit = runBlocking {
        val adb = FakeAgentAdb("logcat -d" to three.joinToString("\n"), "ps" to ps)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "filter" to "package:com.a level:warn").ok().obj
        assertEquals("device", r["source"]!!.jsonPrimitive.content)
        val lines = r["lines"]!!.jsonArray
        assertEquals(listOf("warn", "error"), lines.map { it.jsonObject["level"]!!.jsonPrimitive.content })
        assertEquals("com.a", lines[0].jsonObject["pkg"]!!.jsonPrimitive.content)
        assertEquals("12-03 10:00:02.000", lines[0].jsonObject["time"]!!.jsonPrimitive.content)
        assertTrue(adb.commands.any { it == "logcat -d -v threadtime -t 5000" }, adb.commands.toString())
    }

    @Test
    fun serialLeftOutUsesTheOnlyAttachedPhone(): Unit = runBlocking {
        val h = harness(FakeAgentAdb("logcat -d" to three.joinToString("\n"), "ps" to ps))
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query").ok().obj
        assertEquals(3, r["lines"]!!.jsonArray.size)
        assertEquals("serial · 3 lines", h.activity.events.value.single().summary)
    }

    @Test
    fun queryPrefersTheMirrorBuffer(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val buffered = listOf(mirrorLine(1, three[0]), mirrorLine(2, three[1]))
        val h = harness(adb, LogcatBuffers { buffered })
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial").ok().obj
        assertEquals("mirror", r["source"]!!.jsonPrimitive.content)
        assertEquals(2, r["lines"]!!.jsonArray.size)
        assertTrue(adb.commands.isEmpty(), adb.commands.toString())
    }

    @Test
    fun badFilterIsAnError(): Unit = runBlocking {
        val h = harness(FakeAgentAdb())
        val client = h.connect(h.start(), "claude-code")
        val expected = LogcatQuery.parse("level:loud").error!!
        assertEquals(expected, client.call("logcat_query", "serial" to "serial", "filter" to "level:loud").error())
    }

    @Test
    fun limitKeepsTheNewestAndSaysSo(): Unit = runBlocking {
        val five = (1..5).map { l("10:00:0$it.000", 1234, 'I', "A", "m$it") }
        val h = harness(FakeAgentAdb("logcat -d" to five.joinToString("\n"), "ps" to ps))
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "limit" to 2).ok().obj
        assertEquals(listOf("m4", "m5"), messages(r))
        assertEquals("Showing the newest 2 of 5 matching lines.", r["note"]!!.jsonPrimitive.content)
    }

    @Test
    fun longMessagesAreCut(): Unit = runBlocking {
        val h = harness(FakeAgentAdb("logcat -d" to l("10:00:01.000", 1234, 'I', "A", "x".repeat(2500)), "ps" to ps))
        val client = h.connect(h.start(), "claude-code")
        val m = messages(client.call("logcat_query", "serial" to "serial").ok().obj).single()
        assertEquals(2001, m.length)
        assertTrue(m.endsWith("…"))
    }

    @Test
    fun sinceKeepsOnlyLaterLines(): Unit = runBlocking {
        val adb = FakeAgentAdb("logcat -d" to three.joinToString("\n"), "ps" to ps)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "since" to "12-03 10:00:01.000").ok().obj
        assertEquals(listOf("careful", "boom"), messages(r))
        assertTrue(adb.commands.any { it == "logcat -d -v threadtime -T '12-03 10:00:01.000'" }, adb.commands.toString())
    }

    @Test
    fun sinceKeepsOnlyLaterMirrorLines(): Unit = runBlocking {
        val buffered = three.mapIndexed { i, t -> mirrorLine(i + 1L, t) }
        val h = harness(FakeAgentAdb(), LogcatBuffers { buffered })
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "since" to "12-03 10:00:01.000").ok().obj
        assertEquals("mirror", r["source"]!!.jsonPrimitive.content)
        assertEquals(listOf("careful", "boom"), messages(r))
    }

    @Test
    fun ageStillFiltersMirrorLines(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val buffered = listOf(
            LogcatItem.Line(LogcatEntry(1, parseThreadtime(three[0])!!, now - 3_600_000L), "com.a", "com.a"),
            LogcatItem.Line(LogcatEntry(2, parseThreadtime(three[1])!!, now), "com.a", "com.a"),
        )
        val h = harness(FakeAgentAdb(), LogcatBuffers { buffered })
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "filter" to "age:5m").ok().obj
        assertEquals(listOf("careful"), messages(r))
    }

    @Test
    fun ageOnADeviceReadIsRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb("logcat -d" to three.joinToString("\n"), "ps" to ps)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val e = client.call("logcat_query", "serial" to "serial", "filter" to "age:5m").error()
        assertEquals("age: only works while the mirror window's Logcat tab is running. Use since on a phone read.", e)
        assertTrue(adb.commands.isEmpty(), adb.commands.toString())
    }

    @Test
    fun aCappedDeviceReadSaysHowFarItLooked(): Unit = runBlocking {
        val many = (1..5000).joinToString("\n") { l("10:00:00.000", 1234, 'I', "A", "m$it") }
        val h = harness(FakeAgentAdb("logcat -d" to many, "ps" to ps))
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_query", "serial" to "serial", "filter" to "boom").ok().obj
        assertEquals("Searched the newest 5000 lines.", r["note"]!!.jsonPrimitive.content)
        val full = client.call("logcat_query", "serial" to "serial", "limit" to 10).ok().obj
        assertTrue(full["note"]!!.jsonPrimitive.content.startsWith("Showing the newest 10 of 5000"), full.toString())
    }

    @Test
    fun badSinceIsAnError(): Unit = runBlocking {
        val h = harness(FakeAgentAdb())
        val client = h.connect(h.start(), "claude-code")
        client.call("logcat_query", "serial" to "serial", "since" to "yesterday; rm").error()
    }

    /** The phone's clock when a wait starts, and the stream that starts there. */
    private val waitStart = "12-03 10:00:00.000"
    private val waitStream = "logcat -v threadtime -T '$waitStart'"

    @Test
    fun waitReturnsTheFirstMatch(): Unit = runBlocking {
        val adb = FakeAgentAdb("ps" to ps, "date" to "$waitStart\n")
        adb.streams[waitStream] =
            flowOf(three[0] + "\n", three[1].take(20), three[1].drop(20) + "\n", three[2] + "\n")
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_wait_for", "serial" to "serial", "filter" to "level:warn").ok().obj
        assertEquals(false, r["timedOut"]!!.jsonPrimitive.boolean)
        assertEquals("careful", r["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
        assertEquals("com.a", r["line"]!!.jsonObject["pkg"]!!.jsonPrimitive.content)
        assertTrue("date '+%m-%d %H:%M:%S.000'" in adb.commands, adb.commands.toString())
    }

    @Test
    fun waitAfterClearKeepsTheFirstLine(): Unit = runBlocking {
        // After logcat -c the log is empty: the first line logcat prints from the start time is already new.
        val adb = FakeAgentAdb("ps" to ps, "date" to "$waitStart\n")
        adb.streams[waitStream] = flowOf(
            "--------- beginning of main\n",
            l("10:00:04.000", 1234, 'E', "B", "new boom") + "\n",
        )
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_wait_for", "serial" to "serial", "filter" to "boom").ok().obj
        assertEquals("new boom", r["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun waitWithoutThePhoneClockSkipsTheReplayedLine(): Unit = runBlocking {
        // `-T 1` prints the newest line already in the log before any new one: an old match is not news.
        val adb = FakeAgentAdb("ps" to ps, "date" to "date: bad format\n")
        adb.streams["logcat -v threadtime -T 1"] = flowOf(
            l("09:59:59.000", 1234, 'E', "B", "old boom") + "\n",
            l("10:00:04.000", 1234, 'E', "B", "new boom") + "\n",
        )
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_wait_for", "serial" to "serial", "filter" to "boom").ok().obj
        assertEquals("new boom", r["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun waitTimesOut(): Unit = runBlocking {
        val adb = FakeAgentAdb("ps" to ps, "date" to "$waitStart\n")
        adb.streams[waitStream] = flow { awaitCancellation() }
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_wait_for", "serial" to "serial", "filter" to "boom", "timeout_ms" to 50).ok().obj
        assertEquals(true, r["timedOut"]!!.jsonPrimitive.boolean)
        assertTrue(r["line"] == null || r["line"] is JsonNull)
    }

    /** Buffers that record [clear] calls. */
    private class ClearingBuffers : LogcatBuffers {
        val cleared = mutableListOf<String>()

        override fun lines(serial: String): List<LogcatItem.Line>? = null

        override suspend fun clear(serial: String): Boolean {
            cleared += serial
            return true
        }
    }

    private suspend fun clearClient(adb: FakeAgentAdb, buffers: LogcatBuffers): Client {
        val h = harness(adb, buffers, mirror = FakeAgentMirror(open = mutableSetOf("serial")))
        h.settings = h.settings.mode(ChangeMode.Allow)
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    @Test
    fun logcatClearClearsBoth(): Unit = runBlocking {
        val adb = FakeAgentAdb("logcat -c" to "__svwr_exit=0\n")
        val buffers = ClearingBuffers()
        val r = clearClient(adb, buffers).call("logcat_clear", "serial" to "serial").ok()
        assertEquals(listOf("logcat -c 2>&1; echo __svwr_exit=\$?"), adb.commands)
        assertEquals(listOf("serial"), buffers.cleared)
        assertTrue("Logcat tab" in r.text, r.text)
    }

    @Test
    fun logcatClearFailureLeavesTheTab(): Unit = runBlocking {
        val adb = FakeAgentAdb("logcat -c" to "failed to clear the 'main' log\n__svwr_exit=1\n")
        val buffers = ClearingBuffers()
        val e = clearClient(adb, buffers).call("logcat_clear", "serial" to "serial").error()
        assertTrue("failed to clear" in e, e)
        assertTrue(buffers.cleared.isEmpty())
    }

    @Test
    fun logcatClearNeedsItsSwitch(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val base = AgentSettings(enabled = true, key = "k", changeMode = ChangeMode.Allow).normalized()
        val h = harness(adb, settings = base.withSwitch(AgentSwitch.LogcatClear, false))
        val client = h.connect(h.start(), "claude-code")
        assertEquals(
            "\"Clear logcat\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.",
            client.call("logcat_clear", "serial" to "serial").text,
        )
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun aLineAtTheStartTimeIsNotNew(): Unit = runBlocking {
        // `-T` replays the line stamped at the start time itself: it was there before the wait began.
        val adb = FakeAgentAdb("ps" to ps, "date" to "$waitStart\n")
        adb.streams[waitStream] = flowOf(
            l("10:00:00.000", 1234, 'I', "A", "already there") + "\n",
            l("10:00:01.000", 1234, 'I', "A", "new") + "\n",
        )
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("logcat_wait_for", "serial" to "serial").ok().obj
        assertEquals("new", r["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun waitWithoutAFilterTakesAnyLine(): Unit = runBlocking {
        val adb = FakeAgentAdb("ps" to ps, "date" to "$waitStart\n")
        adb.streams[waitStream] = flowOf(three[0] + "\n", three[1] + "\n")
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val first = client.call("logcat_wait_for", "serial" to "serial").ok().obj
        assertEquals(false, first["timedOut"]!!.jsonPrimitive.boolean)
        assertEquals(parseThreadtime(three[0])!!.message, first["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
        val blank = client.call("logcat_wait_for", "serial" to "serial", "filter" to "  ").ok().obj
        assertEquals(parseThreadtime(three[0])!!.message, blank["line"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun logcatOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(FakeAgentAdb(), settings = base.withSwitch(AgentSwitch.LogcatRead, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"Read logcat\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("logcat_query", "serial" to "serial").error())
        assertEquals(msg, client.call("logcat_wait_for", "serial" to "serial", "filter" to "x").error())
    }
}
