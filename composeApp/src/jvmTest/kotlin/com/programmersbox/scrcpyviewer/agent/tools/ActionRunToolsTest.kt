package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.OutputTarget
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.actions.Variable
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
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ActionRunToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")

    private val wifi = ToggleAction("wifi", "Wi-Fi", on = "svc wifi enable", off = "svc wifi disable")
    private val broadcast = RunOnceAction(
        "ping", "Ping app", command = "am broadcast -a {action} -p {package}",
        variables = mapOf("action" to Variable("Action", default = "com.x.PING"), "package" to Variable("Package")),
    )
    private val wipe = RunOnceAction("wipe", "Wipe cache", command = "pm trim-caches 1G", confirm = true)
    private val dump = RunOnceAction("dump", "Dump", command = "dumpsys activity", output = OutputTarget.None)

    private suspend fun client(
        adb: FakeAgentAdb,
        actions: List<CustomAction> = listOf(wifi, broadcast, wipe, dump),
        mode: ChangeMode = ChangeMode.Allow,
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val h = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { actions }, LogcatBuffers { null }, mirror = mirror),
        ).also { harness = it }
        h.settings = configure(h.settings.copy(changeMode = mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    private fun wrapped(cmd: String) = "{ $cmd\n} 2>&1; echo __svwr_exit=\$?"

    @Test
    fun togglesRunOnAndOff(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ svc wifi" to "__svwr_exit=0\n")
        val c = client(adb)
        c.call("run_action", "id" to "wifi", "on" to true).ok()
        c.call("run_action", "name" to "Wi-Fi", "on" to false).ok()
        assertEquals(listOf(wrapped("svc wifi enable"), wrapped("svc wifi disable")), adb.commands)
        val e = c.call("run_action", "id" to "wifi").error()
        assertTrue("on" in e, e)
        assertEquals(2, adb.commands.size, "a toggle without on runs nothing")
    }

    @Test
    fun runOnceSubstitutesValues(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ am broadcast" to "Broadcast completed: result=0\n__svwr_exit=0\n")
        val c = client(adb)
        val r = c.call("run_action", "id" to "ping", "values" to mapOf("package" to "com.example.app")).ok().obj
        assertEquals("Broadcast completed: result=0", r["output"]!!.jsonPrimitive.content)
        // The user's default stays as written; the agent's value is quoted.
        c.call("run_action", "id" to "ping", "values" to mapOf("action" to "a; reboot", "package" to "com.example.app")).ok()
        assertEquals(
            listOf(
                wrapped("am broadcast -a com.x.PING -p 'com.example.app'"),
                wrapped("am broadcast -a 'a; reboot' -p 'com.example.app'"),
            ),
            adb.commands,
        )
    }

    @Test
    fun missingValueIsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val e = c.call("run_action", "id" to "ping").error()
        assertTrue("package" in e && "action" !in e.substringAfter("package"), e)
        val missing = c.call("run_action", "name" to "Nope").error()
        assertTrue("Wi-Fi" in missing && "Ping app" in missing && "Wipe cache" in missing, missing)
        c.call("run_action").error()
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "bad arguments never ask")
    }

    @Test
    fun confirmActionsAlwaysAsk(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ pm trim-caches" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Allow)
        repeat(2) { i ->
            val call = h.bg().async { c.call("run_action", "id" to "wipe") }
            h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
            assertEquals("Let Claude Code run quick actions on Galaxy A15?", h.onUi { h.controller.confirm!!.title })
            assertEquals(i, adb.commands.size, "nothing runs before the user answers")
            h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
            withTimeout(10_000) { call.await() }.ok()
            assertEquals(i + 1, adb.commands.size)
        }
        // Don't allow refuses and runs nothing.
        val call = h.bg().async { c.call("run_action", "id" to "wipe") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.denyAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }
        assertEquals(2, adb.commands.size)
    }

    @Test
    fun confirmActionsAskEvenAfterAGrant(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ svc wifi" to "__svwr_exit=0\n", "{ pm trim-caches" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val first = h.bg().async { c.call("run_action", "id" to "wifi", "on" to true) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { first.await() }.ok()
        val call = h.bg().async { c.call("run_action", "id" to "wipe") }
        h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
        assertEquals(1, adb.commands.size)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
        assertEquals(2, adb.commands.size)
    }

    @Test
    fun outputIsCapped(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ dumpsys" to "x".repeat(10_000) + "\n__svwr_exit=0\n")
        val r = client(adb).call("run_action", "id" to "dump").ok().obj
        assertEquals(8 * 1024, r["output"]!!.jsonPrimitive.content.length)
        assertTrue("8192" in r["note"]!!.jsonPrimitive.content, r.toString())
    }

    @Test
    fun failureIsAnErrorWithTheOutput(): Unit = runBlocking {
        val adb = FakeAgentAdb("{ dumpsys" to "dumpsys: nope\n__svwr_exit=1\n")
        val e = client(adb).call("run_action", "id" to "dump").error()
        assertTrue("dumpsys: nope" in e && "Dump" in e, e)
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb) { it.withSwitch(AgentSwitch.RunActions, false) }
        assertEquals(
            "\"Run quick actions\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.",
            c.call("run_action", "id" to "wifi", "on" to true).text,
        )
        assertTrue(adb.commands.isEmpty())
    }
}
