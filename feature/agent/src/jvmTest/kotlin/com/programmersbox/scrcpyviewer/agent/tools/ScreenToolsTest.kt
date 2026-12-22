package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val dump = checkNotNull(javaClass.getResource("/agent/window_dump.xml")).readText()

    private fun harness(
        adb: FakeAgentAdb,
        settings: AgentSettings? = null,
        dumper: com.programmersbox.scrcpyviewer.inspect.ScreenDumper? = null,
    ) = AgentHarness(
        PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, dumper = dumper),
        settings,
    ).also { harness = it }

    @Test
    fun uiTreeComesFromTheDumper(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val h = harness(adb, dumper = { dump })
        val r = h.connect(h.start(), "claude-code").call("ui_tree", "serial" to "serial").ok().obj
        assertEquals("5", r["count"]!!.jsonPrimitive.content)
        assertTrue(adb.commands.none { "uiautomator" in it }, adb.commands.toString())
    }

    @Test
    fun uiTreeReadsTheScreen(): Unit = runBlocking {
        val adb = FakeAgentAdb("uiautomator dump" to dump)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("ui_tree", "serial" to "serial").ok().obj
        assertEquals("5", r["count"]!!.jsonPrimitive.content)
        assertEquals("Settings", r["nodes"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("serial · 5 nodes", h.activity.events.value.single().summary)
        val command = adb.commands.single()
        val file = Regex("""/data/local/tmp/svwr_ui_\w+\.xml""").find(command)?.value
        assertTrue(file != null && command.startsWith("uiautomator dump $file") && "rm -f $file" in command, command)
        h.close()
        val second = FakeAgentAdb("uiautomator dump" to dump)
        val h2 = harness(second)
        h2.connect(h2.start(), "claude-code").call("ui_tree", "serial" to "serial").ok()
        assertTrue(file != Regex("""/data/local/tmp/svwr_ui_\w+\.xml""").find(second.commands.single())?.value, "file name is reused")
    }

    @Test
    fun uiTreeFiltersByTextAndPackage(): Unit = runBlocking {
        val h = harness(FakeAgentAdb("uiautomator dump" to dump))
        val client = h.connect(h.start(), "claude-code")
        val byText = client.call("ui_tree", "serial" to "serial", "text" to "save").ok().obj
        assertEquals(1, byText["nodes"]!!.jsonArray.size)
        val byPkg = client.call("ui_tree", "serial" to "serial", "package" to "com.android.systemui").ok().obj
        assertEquals("12:00", byPkg["nodes"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun dumpFailureIsExplained(): Unit = runBlocking {
        val h = harness(FakeAgentAdb("uiautomator dump" to "ERROR: could not get idle state.\n"))
        val client = h.connect(h.start(), "claude-code")
        assertEquals(
            "The phone couldn't read the screen layout (a secure screen, or the screen kept animating). Try again in a moment.",
            client.call("ui_tree", "serial" to "serial").error(),
        )
    }

    @Test
    fun aDoctypeDumpIsRefused(): Unit = runBlocking {
        val bad = """<?xml version="1.0"?><!DOCTYPE hierarchy [<!ENTITY x SYSTEM "file:///etc/passwd">]><hierarchy/>"""
        val h = harness(FakeAgentAdb("uiautomator dump" to bad))
        val client = h.connect(h.start(), "claude-code")
        assertTrue("DOCTYPE" in client.call("ui_tree", "serial" to "serial").error())
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(FakeAgentAdb(), base.withSwitch(AgentSwitch.ScreenLayout, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"Screen layout\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("ui_tree", "serial" to "serial").error())
    }
}
