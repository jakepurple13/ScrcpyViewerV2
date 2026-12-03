package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.actions.Variable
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
import kotlin.test.assertNull

class ActionToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private fun harness(actions: List<CustomAction>, settings: AgentSettings? = null) = AgentHarness(
        PhoneDeps(FakeAgentAdb(), { emptyList() }, null, { Path.of("") }, { Path.of("") }, { actions }, LogcatBuffers { null }),
        settings,
    ).also { harness = it }

    @Test
    fun listActionsShowsTogglesAndRunOnce(): Unit = runBlocking {
        val h = harness(
            listOf(
                ToggleAction("bt", "Bluetooth", on = "svc bluetooth enable", off = "svc bluetooth disable", read = "settings get global bluetooth_on"),
                RunOnceAction("open", "Open URL", command = "am start -d {url}", variables = mapOf("url" to Variable("URL"))),
            ),
        )
        val client = h.connect(h.start(), "claude-code")
        val actions = client.call("list_actions").ok().obj["actions"]!!.jsonArray.map { it.jsonObject }
        val toggle = actions[0]
        assertEquals("toggle", toggle["kind"]!!.jsonPrimitive.content)
        assertEquals("svc bluetooth enable", toggle["on"]!!.jsonPrimitive.content)
        assertEquals("settings get global bluetooth_on", toggle["read"]!!.jsonPrimitive.content)
        assertNull(toggle["command"])
        val once = actions[1]
        assertEquals("once", once["kind"]!!.jsonPrimitive.content)
        assertEquals("am start -d {url}", once["command"]!!.jsonPrimitive.content)
        assertEquals(listOf("url"), once["variables"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("2 actions", h.activity.events.value.single().summary)
    }

    @Test
    fun noActionsIsAnEmptyList(): Unit = runBlocking {
        val h = harness(emptyList())
        val client = h.connect(h.start(), "claude-code")
        assertEquals(0, client.call("list_actions").ok().obj["actions"]!!.jsonArray.size)
        assertEquals("0 actions", h.activity.events.value.single().summary)
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(emptyList(), base.withSwitch(AgentSwitch.ActionsList, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"See your quick actions\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("list_actions").error())
    }
}
